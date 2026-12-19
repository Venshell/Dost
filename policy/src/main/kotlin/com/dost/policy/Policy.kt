package com.dost.policy

import com.dost.contract.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * M2 guard state machine (plan §2). Pure JVM; all time via injected [Clock].
 * Single interception point: hard invariants -> tier -> tier policy table ->
 * approval queue (FIFO, touch resets a 60s deadline, no total cap after touch)
 * -> driver. Cross-display freeze while any approval is pending.
 */
class PolicyEngine(
    private val driver: Driver,
    @Volatile private var current: ApprovalPolicy = ApprovalPolicy.BALANCED,
    private val presenter: ApprovalPresenter? = null,
    private val clock: Clock = SystemClock,
    private val audit: AuditSink = NoopAuditSink,
) : PolicyExecutor {

    companion object {
        const val UNTOUCHED_MS = 10_000L
        const val SENSITIVE_TOTAL_MS = 20_000L
        const val TOUCH_DEADLINE_MS = 60_000L
        const val ASK_MIN_SEC = 60L
        const val ASK_MAX_SEC = 300L
        const val MARQUEE_LEASE_MS = 25_000L
        const val VDISPLAY_TTL_MS = 180_000L
        const val DISCONNECT_RECLAIM_MS = 15_000L
        const val MAX_QUEUE = 5
        const val CARD_RATE_LIMIT = 8
        const val CARD_RATE_WINDOW_MS = 60_000L
        const val CARD_COOLDOWN_MS = 60_000L
        const val ESTOP_COOLDOWN_MS = 3_000L
        private val SCREEN_TOOLS = setOf(
            "mobile_screenshot", "mobile_click", "mobile_type", "mobile_swipe", "mobile_pinch",
            "mobile_press_button", "mobile_open_app", "dost_open_url", "start_intent",
            "dost_shell", "dost_ui_dump", "dost_input_text", "mobile_snapshot",
            "wait_for_node", "vdisplay_tree",
            "vdisplay_open_app", "vdisplay_click", "vdisplay_swipe", "vdisplay_key",
            "vdisplay_type", "vdisplay_screenshot", "vdisplay_create",
        )
        /** Tools whose target app is named by the call and must be resolved
         *  before adjudication. Every other tool's target is whatever is
         *  actually on screen; an agent-supplied package arg is ignored. */
        private val OPEN_TOOLS = setOf("mobile_open_app", "vdisplay_open_app")
        /** Tools that actually control a screen; only these light/renew the marquee lease.
         *  Reads, shell, notifications and icon uploads are not driving. */
        private val CONTROL_TOOLS = setOf(
            "mobile_click", "mobile_type", "mobile_swipe", "mobile_pinch", "mobile_press_button",
            "mobile_open_app", "dost_open_url", "start_intent", "dost_input_text",
            "vdisplay_open_app", "vdisplay_click", "vdisplay_swipe", "vdisplay_key",
            "vdisplay_type",
        )
        private val FREEZE_EXEMPT = setOf("dost_get_policy", "dost_get_device_state", "dost_release_control", "dost_downgrade_policy", "vdisplay_stop")
        private val HIGH_RISK_INTENT = listOf(
            "accessibility", "notification_listener", "notification-access", "install",
            "package_installer", "application_details", "app_details", "clear_data",
            "device_admin", "vpn", "overlay_permission", "manage_unknown",
        )
    }

    private val lock = ReentrantLock()
    private val execLock = ReentrantLock()
    @Volatile var state: GuardState = GuardState.IDLE; private set
    private var estopAtMs = 0L
    private var marqueeUntilMs = 0L
    private var vdisplayId: Int? = null
    private var vdisplayTtlUntilMs = 0L
    private var disconnectedAtMs: Long? = null
    private val clients = mutableSetOf<String>()

    private inner class Pending(
        val call: ToolCall, val request: ApprovalRequest, val sensitive: Boolean,
        val enqueuedAt: Long, val askTimeoutMs: Long?,
    ) {
        val latch = CountDownLatch(1)
        @Volatile var outcome: ToolResult? = null
        @Volatile var presented = false
        @Volatile var shownAt = 0L
        @Volatile var deadline = Long.MAX_VALUE
        @Volatile var decided: Boolean? = null
        fun finish(r: ToolResult) { if (outcome == null) { outcome = r; latch.countDown() } }
    }
    private val queue = ArrayDeque<Pending>()
    private val cardHistory = mutableMapOf<String, ArrayDeque<Long>>()
    private val cardCooldownUntil = mutableMapOf<String, Long>()

    override fun policy() = current
    override fun guardState(): GuardState { tick(); return state }
    fun setPolicy(p: ApprovalPolicy) {
        lock.withLock { val old = current; current = p; audit.record("policy_change", mapOf("from" to old.name, "to" to p.name)) }
    }

    private fun err(e: DostError, m: String) = ToolResult.Err(e, m)
    private fun signals(): Map<String, Any?> {
        val now = clock.nowMs()
        return mapOf(
            "marquee_active" to (now < marqueeUntilMs),
            "virtual_display_id" to vdisplayId,
            "virtual_display_ttl_sec" to vdisplayId?.let { maxOf(0L, (vdisplayTtlUntilMs - now) / 1000) },
            "policy" to current.name,
            "guard_state" to state.name,
        )
    }
    private fun withSignals(r: ToolResult): ToolResult =
        if (r is ToolResult.Ok) r.copy(activeSignals = r.activeSignals + signals()) else r

    override fun leaseState(): LeaseState {
        tick(); val now = clock.nowMs()
        return LeaseState(now < marqueeUntilMs, vdisplayId,
            vdisplayId?.let { maxOf(0L, (vdisplayTtlUntilMs - now) / 1000) })
    }

    /** Lease/watchdog housekeeping; safe to call from any thread/timer. */
    fun tick() {
        var destroyId: Int? = null
        lock.withLock {
            val now = clock.nowMs()
            val disc = disconnectedAtMs
            if (disc != null && vdisplayId != null && now - disc >= DISCONNECT_RECLAIM_MS) {
                destroyId = vdisplayId; vdisplayId = null; disconnectedAtMs = null
                audit.record("vdisplay_reclaimed_disconnect", mapOf("display_id" to destroyId))
            }
            if (vdisplayId != null && now >= vdisplayTtlUntilMs) {
                destroyId = vdisplayId; vdisplayId = null
                audit.record("vdisplay_ttl_expired", mapOf("display_id" to destroyId))
            }
        }
        destroyId?.let { runCatching { driver.destroyVirtualDisplay(it) } }
    }

    override fun onClientConnected(clientId: String) {
        lock.withLock {
            clients += clientId; disconnectedAtMs = null
            // Emergency stop recovers only by the user's manual action;
            // a reconnecting agent must never unlock it (audit S-H10).
        }
    }
    override fun onClientDisconnected(clientId: String) {
        lock.withLock {
            clients -= clientId
            if (clients.isEmpty()) { disconnectedAtMs = clock.nowMs(); marqueeUntilMs = 0 }
        }
        tick()
    }

    override fun emergencyStop() {
        val pending: List<Pending>; var destroyId: Int?
        lock.withLock {
            state = GuardState.ESTOP_LOCKED; estopAtMs = clock.nowMs()
            pending = queue.toList(); queue.clear()
            destroyId = vdisplayId; vdisplayId = null; marqueeUntilMs = 0
        }
        pending.forEach {
            presenter?.dismiss(it.request.id, "estop")
            it.finish(err(DostError.USER_ABORTED, "Emergency stop; approval cancelled, nothing ran."))
        }
        destroyId?.let { runCatching { driver.destroyVirtualDisplay(it) } }
        audit.record("estop", mapOf("cancelled" to pending.size))
    }

    /** Manual recovery only (ball/notification/UI); model has no path here. */
    fun resume(): Boolean = lock.withLock {
        if (state != GuardState.ESTOP_LOCKED) return@withLock true
        if (clock.nowMs() - estopAtMs < ESTOP_COOLDOWN_MS) return@withLock false
        state = GuardState.IDLE; audit.record("estop_recovered_manual"); true
    }

    override fun releaseControl(reason: String) {
        lock.withLock { marqueeUntilMs = 0 }
        audit.record("release_control", mapOf("reason" to reason))
    }

    fun hasPendingApproval(): Boolean = lock.withLock { queue.isNotEmpty() }

    override fun execute(call: ToolCall): ToolResult {
        tick()
        val spec = ToolRegistry.spec(call.tool)
            ?: return err(DostError.GUARD_UNAVAILABLE, "Unknown tool: ${call.tool}")
        if (call.tool == "dost_get_policy") {
            if (state == GuardState.ESTOP_LOCKED) return err(DostError.ESTOP_LOCKED, "Emergency stop locked")
            return withSignals(ToolResult.Ok(mapOf(
                "policy" to current.name,
                "available_tiers" to driver.availableTiers().map { it.name },
                "shell_enabled" to driver.shellEnabled(),
                "approval" to "untouched 10s deny; sensitive total 20s; touch resets 60s deadline",
                "guard_state" to state.name,
            )))
        }
        if (call.tool == "dost_downgrade_policy") return downgradePolicy(call)
        if (call.tool == "dost_release_control") {
            releaseControl(call.args["reason"]?.toString() ?: "model")
            return withSignals(ToolResult.Ok(mapOf("released" to true)))
        }
        lock.withLock {
            if (state == GuardState.ESTOP_LOCKED)
                return err(DostError.ESTOP_LOCKED, "Emergency stop locked; manual recovery required.")
        }
        // Hard invariants, before any policy table.
        hardInvariant(call, spec)?.let { return it }
        val tier = ToolRegistry.resolveTier(call.tool, driver.availableTiers())
            ?: return err(DostError.GUARD_UNAVAILABLE, "No available tier can run ${call.tool}")
        val target = targetPackage(call)
        // Adjudicate what is actually on screen (visible windows +
        // foreground) plus the resolved open target — never an
        // agent-declared package, which could name a benign app while a
        // forbidden one is in front (audit S-H1).
        val candidates = LinkedHashSet<String>()
        driver.visiblePackages()?.let { candidates.addAll(it) }
        driver.foregroundPackage()?.let { candidates.add(it) }
        target?.let { candidates.add(it) }
        if (candidates.any { driver.sensitiveMode(it) == SensitiveMode.FORBIDDEN })
            return err(DostError.GUARD_UNAVAILABLE, "Target app is on the forbidden sensitive list.")
        val mode = if (candidates.any { driver.sensitiveMode(it) == SensitiveMode.ALWAYS_ASK })
            SensitiveMode.ALWAYS_ASK else SensitiveMode.FOLLOW
        // Shell classifier (fail-closed): hard-deny never runs; ALWAYS
        // cards in every tier; CARD cards outside Autonomous; clear
        // read-only / sdcard-local work is免卡 in Balanced/Autonomous.
        val shellVerdict = if (call.tool == "dost_shell")
            ShellClassifier.classify(call.args["command"]?.toString()) else null
        if (shellVerdict?.verdict == ShellClassifier.Verdict.HARD_DENY) {
            audit.record("shell_hard_denied", mapOf("reason" to shellVerdict.reason))
            return err(DostError.SHELL_BLOCKED,
                "Shell command hard-blocked (${shellVerdict.reason}). " +
                "Destructive / control-chain-cutting commands never run via dost_shell; " +
                "ask the user to do it themselves.")
        }
        val sensitive = spec.sensitive || mode == SensitiveMode.ALWAYS_ASK ||
            candidates.any { driver.isSensitivePackage(it) } || isHighRiskIntent(call)
        val needsApproval = when {
            call.tool == "dost_ask" -> true
            mode == SensitiveMode.ALWAYS_ASK -> true
            isHighRiskIntent(call) -> true
            shellVerdict != null -> when (shellVerdict.verdict) {
                ShellClassifier.Verdict.ALWAYS_CARD -> true
                ShellClassifier.Verdict.CARD -> current != ApprovalPolicy.AUTONOMOUS
                ShellClassifier.Verdict.ALLOW -> current == ApprovalPolicy.STRICT
                ShellClassifier.Verdict.HARD_DENY -> true // unreachable, returned above
            }
            spec.risk == RiskLevel.READ && !sensitive -> false
            current == ApprovalPolicy.STRICT -> spec.risk != RiskLevel.READ || sensitive
            current == ApprovalPolicy.BALANCED -> sensitive
            else -> false // AUTONOMOUS: hard invariants already applied
        }
        // Cross-display freeze while an approval is pending.
        lock.withLock {
            if ((queue.isNotEmpty() || driver.pairingPending()) && !needsApproval
                    && call.tool !in FREEZE_EXEMPT)
                return err(DostError.PENDING_APPROVAL,
                    "An approval card is pending; model input is frozen on all displays.")
        }
        var carded = false
        if (needsApproval) {
            val approval = awaitApproval(call, spec, sensitive, target, shellVerdict?.reason)
            if (approval != null) return approval
            carded = true
        }
        return runDriver(call, spec, tier, carded)
    }

    /** Strictness rank: higher = more approval. Downgrade = raise rank. */
    private fun strictness(p: ApprovalPolicy) = when (p) {
        ApprovalPolicy.AUTONOMOUS -> 0
        ApprovalPolicy.BALANCED -> 1
        ApprovalPolicy.STRICT -> 2
    }

    private fun parsePolicy(raw: String): ApprovalPolicy? = when (raw.trim().lowercase()) {
        "strict", "ask" -> ApprovalPolicy.STRICT
        "balanced", "delegate" -> ApprovalPolicy.BALANCED
        "autonomous", "full" -> ApprovalPolicy.AUTONOMOUS
        else -> null
    }

    /**
     * Agent-initiated tightening only (e.g. voice control handing back to
     * the user): AUTONOMOUS -> BALANCED -> STRICT, skipping allowed, no
     * target = one step stricter. Loosening is refused here by
     * construction — only the user in the app can raise the tier, so an
     * agent can never talk its way into more freedom. Idempotent at the
     * target / at STRICT. Persisting the new tier is the caller's job
     * (GuardWiring writes it back to prefs, the source sync reads).
     */
    private fun downgradePolicy(call: ToolCall): ToolResult {
        val raw = (call.args["policy"] ?: call.args["target"] ?: call.args["to"]
            ?: call.args["mode"])?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val target = if (raw == null) when (current) {
            ApprovalPolicy.AUTONOMOUS -> ApprovalPolicy.BALANCED
            ApprovalPolicy.BALANCED, ApprovalPolicy.STRICT -> ApprovalPolicy.STRICT
        } else parsePolicy(raw) ?: return err(DostError.GUARD_UNAVAILABLE,
            "Unknown policy \"$raw\"; use STRICT, BALANCED or AUTONOMOUS.")
        if (strictness(target) < strictness(current))
            return err(DostError.POLICY_UPGRADE_BLOCKED,
                "Agents cannot loosen the approval policy ($current -> $target refused). " +
                "Ask the user to raise it in Dost Settings (授权档位).")
        val from = current
        if (target != from) setPolicy(target)
        audit.record("policy_downgrade", mapOf(
            "from" to from.name, "to" to target.name,
            "reason" to (call.args["reason"]?.toString() ?: "")))
        return withSignals(ToolResult.Ok(mapOf(
            "policy" to target.name,
            "previous_policy" to from.name,
            "changed" to (target != from),
            "note" to "Downgrade only; loosening requires the user in Dost Settings.",
        )))
    }

    private fun targetPackage(call: ToolCall): String? {
        if (call.tool in OPEN_TOOLS) {
            val q = call.args["app"]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // Resolve alias/label first ("支付宝", "Dost"); adjudicating the
            // raw spelling let aliases slip past sensitive/own checks.
            return driver.resolvePackage(q) ?: q.takeIf { it.contains('.') }
        }
        if (call.tool == "dost_get_notifications" || call.tool == "dost_reply_notification") {
            return call.args["package_filter"]?.toString()?.takeIf { it.contains('.') }
        }
        // All other tools act on the current screen; package args are
        // agent assertions and carry no authority (audit S-H1).
        return null
    }

    private fun isHighRiskIntent(call: ToolCall): Boolean {
        if (call.tool != "start_intent" && call.tool != "dost_open_url") return false
        val text = call.args.values.joinToString(" ").lowercase()
        return HIGH_RISK_INTENT.any { it in text }
    }

    private fun hardInvariant(call: ToolCall, spec: ToolSpec): ToolResult? {
        val own = driver.ownPackage()
        val target = targetPackage(call)
        val argText = call.args.values.joinToString(" ")
        if (target == own && call.tool in SCREEN_TOOLS)
            return err(DostError.SELF_TARGET_BLOCKED, "Operating Dost itself is blocked.")
        if ((call.tool == "start_intent" || call.tool == "dost_open_url") && own in argText)
            return err(DostError.SELF_TARGET_BLOCKED, "Intent targeting Dost itself is blocked.")
        // Foreground-own blocks input/capture only. Shell is neither: it is
        // gated by its own approval + own-data read block below, and must not
        // be denied just because Dost happens to be in front.
        if (driver.foregroundPackage() == own && call.tool in setOf(
                "mobile_click", "mobile_type", "mobile_swipe", "mobile_pinch", "mobile_screenshot",
                "mobile_press_button", "dost_input_text"))
            return err(DostError.SELF_TARGET_BLOCKED, "Dost's own window is in front; input/capture blocked.")
        if (call.tool == "dost_shell" || call.tool == "dost_ui_dump") {
            if (!driver.shellEnabled())
                return err(DostError.GUARD_UNAVAILABLE,
                    "Generic shell is off (default off). Enable it in Dost Settings (通用 shell) before running shell commands.")
            val cmd = (call.args["command"]?.toString() ?: "").lowercase()
            val readsOwn = (own.lowercase() in cmd || "shared_prefs" in cmd || "dost_prefs" in cmd) &&
                listOf("cat ", "cp ", "tar", "base64", "strings", "run-as", "/data/", "shared_prefs").any { it in cmd }
            if (readsOwn) return err(DostError.SELF_TARGET_BLOCKED, "Shell access to Dost's own data is blocked.")
        }
        if (call.tool in SCREEN_TOOLS && driver.visiblePackages() == null)
            return err(DostError.GUARD_UNAVAILABLE,
                "Guard information unavailable (accessibility service not connected); failing closed.")
        return null
    }

    /**
     * Anti card-bombing (user-set 2026-12-18): one card shown, queue
     * capped at MAX_QUEUE, and per-agent rate limit with cooldown so a
     * flood cannot bury the close/reject path or fatigue the user into
     * approving. Returns an error when this card must not be shown.
     */
    private fun cardRateGate(caller: String): ToolResult? = lock.withLock {
        val now = clock.nowMs()
        val until = cardCooldownUntil[caller] ?: 0L
        if (now < until) return@withLock err(DostError.PENDING_APPROVAL,
            "Approval rate limit: too many cards from $caller; cooling down, nothing ran.")
        val hist = cardHistory.getOrPut(caller) { ArrayDeque() }
        while (hist.isNotEmpty() && now - hist.first() >= CARD_RATE_WINDOW_MS) hist.removeFirst()
        if (hist.size >= CARD_RATE_LIMIT) {
            cardCooldownUntil[caller] = now + CARD_COOLDOWN_MS
            audit.record("approval_rate_limited", mapOf("caller" to caller))
            return@withLock err(DostError.PENDING_APPROVAL,
                "Approval rate limit: $CARD_RATE_LIMIT cards/min from $caller; cooling down, nothing ran.")
        }
        hist.addLast(now)
        null
    }

    /** One-tap reject everything queued/showing (card UI + estop path). */
    fun rejectAllApprovals(): Int {
        val pres = presenter ?: return 0
        val pending: List<Pending>
        lock.withLock { pending = queue.toList() }
        pending.forEach {
            finishPending(it, err(DostError.USER_ABORTED, "User rejected all approvals; nothing ran."), pres)
        }
        if (pending.isNotEmpty()) audit.record("approval_reject_all", mapOf("count" to pending.size))
        return pending.size
    }

    /** Returns null when approved, otherwise the terminal error result. */
    private fun awaitApproval(call: ToolCall, spec: ToolSpec, sensitive: Boolean, target: String?, guardReason: String? = null): ToolResult? {
        val pres = presenter ?: return err(DostError.GUARD_UNAVAILABLE,
            "Approval required but no approval UI is available; nothing ran.")
        val now = clock.nowMs()
        val askTimeoutMs = if (call.tool == "dost_ask") {
            val sec = (call.args["timeout_sec"] as? Number)?.toLong() ?: ASK_MIN_SEC
            sec.coerceIn(ASK_MIN_SEC, ASK_MAX_SEC) * 1000
        } else null
        val shellCommand = if (call.tool == "dost_shell")
            call.args["command"]?.toString() else null
        val req = ApprovalRequest(
            id = call.id, tool = call.tool,
            title = call.args["title"]?.toString() ?: call.tool,
            detail = call.args["detail"]?.toString() ?: call.args["question"]?.toString()
                ?: if (call.tool == "dost_clipboard") {
                    val act = call.args["action"]?.toString() ?: "read"
                    val chars = (call.args["text"]?.toString()?.length ?: 0)
                    if (act == "write") "action: write ($chars chars, content not shown)"
                    else "action: read (clipboard content is not shown on this card)"
                } else null
                ?: shellCommand?.let {
                    if (it.length > 600) it.take(600) +
                        "\n…[truncated: command is ${it.length} chars, only the first 600 shown]"
                    else it
                }
                ?: call.args.filterKeys { !it.startsWith("_") }.entries
                    .joinToString("\n") { "${it.key}: ${it.value}" }.take(600),
            consequence = call.args["consequence"]?.toString()
                ?: guardReason?.let { "Guard: $it. Approve only if this is what you asked for." }
                ?: if (sensitive) "Sensitive action; approve only if this is what you asked for."
                   else "Approve to let the agent continue.",
            sourceLabel = call.args["source_label"]?.toString()
                ?: if (call.args.containsKey("display_id")) "Virtual display" else "Main display",
            goal = call.goal, targetPackage = target, risk = spec.risk,
            // Agent-stated final purpose wins; presenter derives a
            // plain-language one from the command when absent.
            purpose = call.args["purpose"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
            // Full command up to a display cap; the presenter marks
            // truncation instead of silently hiding the tail (S-H5).
            command = shellCommand?.take(4000),
        )
        cardRateGate(call.args["_caller_name"]?.toString()?.takeIf { it.isNotBlank() }
            ?: call.goal ?: "agent")?.let { return it }
        val pending = Pending(call, req, sensitive, now, askTimeoutMs)
        lock.withLock {
            if (state == GuardState.ESTOP_LOCKED)
                return err(DostError.ESTOP_LOCKED, "Emergency stop locked.")
            if (queue.size >= MAX_QUEUE)
                return err(DostError.PENDING_APPROVAL, "Approval queue is full ($MAX_QUEUE).")
            queue.addLast(pending)
            state = GuardState.AWAITING_APPROVAL
        }
        presentHead(pres)
        // Wait loop: deadlines are evaluated against the injected clock.
        while (true) {
            if (pending.latch.await(5, TimeUnit.MILLISECONDS)) break
            val t = clock.nowMs()
            val deadline = lock.withLock {
                when {
                    pending.askTimeoutMs != null -> pending.enqueuedAt + pending.askTimeoutMs
                    pending.deadline != Long.MAX_VALUE -> pending.deadline
                    pending.presented -> minOf(
                        pending.shownAt + UNTOUCHED_MS,
                        if (pending.sensitive) pending.enqueuedAt + SENSITIVE_TOTAL_MS else Long.MAX_VALUE)
                    pending.sensitive -> pending.enqueuedAt + SENSITIVE_TOTAL_MS
                    else -> Long.MAX_VALUE
                }
            }
            if (t >= deadline) {
                val screenOff = !driver.isScreenInteractive()
                finishPending(pending, err(
                    if (screenOff) DostError.APPROVAL_TIMEOUT_SCREEN_OFF else DostError.APPROVAL_TIMEOUT,
                    "Approval timed out; denied by default, nothing ran."), pres)
                break
            }
        }
        val outcome = pending.outcome
        // Approved is signalled by a sentinel Ok; anything else is terminal.
        return if (outcome is ToolResult.Ok && outcome.payload["__approved"] == true) null else outcome
    }

    private fun presentHead(pres: ApprovalPresenter) {
        val head: Pending; val pos: Int; val total: Int
        lock.withLock {
            head = queue.firstOrNull() ?: return
            if (head.presented) return
            head.presented = true; head.shownAt = clock.nowMs()
            pos = 1; total = queue.size
        }
        val req = head.request.copy(queuePosition = pos, queueTotal = total,
            deadlineMs = head.shownAt + UNTOUCHED_MS)
        val shown = runCatching {
            pres.present(req,
                onTouched = {
                    // Each touch/click on the card resets the 60s deadline; no total cap.
                    if (head.askTimeoutMs == null) head.deadline = clock.nowMs() + TOUCH_DEADLINE_MS
                },
                onDecision = { approved -> onDecision(head, approved, pres) })
        }.getOrDefault(false)
        if (!shown) finishPending(head, err(DostError.GUARD_UNAVAILABLE,
            "Approval card could not be shown; nothing ran."), pres)
    }

    private fun onDecision(pending: Pending, approved: Boolean, pres: ApprovalPresenter) {
        // Approval-instant recheck: estop / timeout / already finished.
        lock.withLock {
            if (pending.outcome != null) return
            if (state == GuardState.ESTOP_LOCKED) {
                finishPendingLocked(pending, err(DostError.USER_ABORTED, "Emergency stop; nothing ran."), pres)
                return
            }
            if (approved && pending.deadline != Long.MAX_VALUE && clock.nowMs() >= pending.deadline) {
                finishPendingLocked(pending, err(DostError.APPROVAL_TIMEOUT, "Approval arrived after the deadline; nothing ran."), pres)
                return
            }
        }
        if (approved) {
            finishPending(pending, ToolResult.Ok(mapOf("__approved" to true)), pres)
        } else {
            // Rejecting the head cascades to the same-goal batch behind it.
            val cascade: List<Pending>
            lock.withLock {
                cascade = if (pending.call.goal != null)
                    queue.filter { it !== pending && it.call.goal == pending.call.goal } else emptyList()
            }
            finishPending(pending, err(DostError.USER_ABORTED, "User rejected; nothing ran."), pres)
            cascade.forEach {
                finishPending(it, err(DostError.USER_ABORTED, "Cancelled with its batch; nothing ran."), pres)
            }
        }
    }

    private fun finishPending(pending: Pending, result: ToolResult, pres: ApprovalPresenter) {
        lock.withLock { finishPendingLocked(pending, result, pres) }
    }
    private fun finishPendingLocked(pending: Pending, result: ToolResult, pres: ApprovalPresenter) {
        if (pending.outcome != null) return
        queue.remove(pending)
        if (queue.isEmpty() && state == GuardState.AWAITING_APPROVAL) state = GuardState.IDLE
        audit.record("approval_outcome", mapOf(
            "tool" to pending.call.tool,
            "result" to if (result is ToolResult.Ok) "approved" else (result as ToolResult.Err).error.code))
        pending.finish(result)
        // Every terminal state removes the card: approved, rejected, timed
        // out, cascaded, or unpresentable. A card left behind is a zombie
        // whose clicks can land on the next request. Dismiss is idempotent
        // in the presenter (approve/reject already removed it UI-side).
        runCatching {
            pres.dismiss(pending.request.id,
                if (result is ToolResult.Ok) "approved"
                else (result as ToolResult.Err).error.code.lowercase())
        }
        // Present next head outside the lock would deadlock presenters that
        // call back synchronously; presentHead re-acquires, so defer via thread.
        if (queue.isNotEmpty()) Thread { presentHead(pres) }.apply { isDaemon = true }.start()
    }

    /**
     * Approval-only entry for driver-internal triggers (shell gate, sensitive
     * virtual open). Same queue/clocks; LOW risk auto-approves outside STRICT,
     * AUTONOMOUS auto-approves. Returns null when approved.
     */
    fun requestApproval(title: String, detail: String, consequence: String, sourceLabel: String,
                        risk: RiskLevel, purpose: String? = null,
                        command: String? = null): ToolResult? {
        if (state == GuardState.ESTOP_LOCKED)
            return err(DostError.ESTOP_LOCKED, "Emergency stop locked.")
        if (current == ApprovalPolicy.AUTONOMOUS) return null
        if (risk != RiskLevel.SENSITIVE && current != ApprovalPolicy.STRICT) return null
        val call = ToolCall("approval-${clock.nowMs()}-${title.hashCode()}", "dost_ask",
            mapOf("title" to title, "detail" to detail, "consequence" to consequence,
                "source_label" to sourceLabel, "timeout_sec" to ASK_MIN_SEC))
        // Internal triggers keep approval clocks, not ask clocks: strip timeout.
        val spec = ToolSpec("dost_ask", risk, setOf(Tier.ACCESSIBILITY))
        val pres = presenter ?: return err(DostError.GUARD_UNAVAILABLE,
            "Approval required but no approval UI is available; nothing ran.")
        cardRateGate("internal:$title")?.let { return it }
        val pending = Pending(call, ApprovalRequest(call.id, call.tool, title, detail, consequence,
            sourceLabel, risk = risk, purpose = purpose, command = command),
            sensitive = risk == RiskLevel.SENSITIVE,
            enqueuedAt = clock.nowMs(), askTimeoutMs = null)
        lock.withLock {
            if (queue.size >= MAX_QUEUE)
                return err(DostError.PENDING_APPROVAL, "Approval queue is full ($MAX_QUEUE).")
            queue.addLast(pending); state = GuardState.AWAITING_APPROVAL
        }
        presentHead(pres)
        while (true) {
            if (pending.latch.await(5, TimeUnit.MILLISECONDS)) break
            val t = clock.nowMs()
            val deadline = lock.withLock {
                when {
                    pending.deadline != Long.MAX_VALUE -> pending.deadline
                    pending.presented -> minOf(pending.shownAt + UNTOUCHED_MS,
                        if (pending.sensitive) pending.enqueuedAt + SENSITIVE_TOTAL_MS else Long.MAX_VALUE)
                    pending.sensitive -> pending.enqueuedAt + SENSITIVE_TOTAL_MS
                    else -> Long.MAX_VALUE
                }
            }
            if (t >= deadline) {
                finishPending(pending, err(
                    if (!driver.isScreenInteractive()) DostError.APPROVAL_TIMEOUT_SCREEN_OFF
                    else DostError.APPROVAL_TIMEOUT,
                    "Approval timed out; denied by default, nothing ran."), pres)
                break
            }
        }
        val o = pending.outcome
        return if (o is ToolResult.Ok) null else o
    }

    private fun runDriver(call: ToolCall, spec: ToolSpec, tier: Tier, carded: Boolean = false): ToolResult {
        // Freeze recheck at execution (audit S-H6 TOCTOU): a card may have
        // been enqueued after this call passed the freeze check. Calls
        // that just won their own card are exempt — the next card is
        // protected by the own-overlay cover check in the driver.
        if (!carded && call.tool !in FREEZE_EXEMPT) {
            lock.withLock {
                if (queue.isNotEmpty() || driver.pairingPending())
                    return err(DostError.PENDING_APPROVAL,
                        "An approval card is pending; model input is frozen on all displays.")
            }
        }
        val effectiveCall = if (carded)
            call.copy(args = call.args + ("_policy_carded" to true)) else call
        val isWrite = spec.risk != RiskLevel.READ
        val controlling = call.tool in CONTROL_TOOLS
        if (isWrite) {
            val waitMs = (call.args["queue_timeout_ms"] as? Number)?.toLong() ?: 0L
            val got = if (waitMs > 0) execLock.tryLock(waitMs, TimeUnit.MILLISECONDS) else execLock.tryLock()
            if (!got) return err(DostError.PENDING_APPROVAL, "Another write is executing; queue wait timed out.")
        }
        val started = clock.nowMs()
        lock.withLock {
            if (state == GuardState.ESTOP_LOCKED) {
                if (isWrite) execLock.unlock()
                return err(DostError.ESTOP_LOCKED, "Emergency stop locked.")
            }
            if (isWrite) state = GuardState.ACTIVE_EXECUTION
            if (controlling) marqueeUntilMs = started + MARQUEE_LEASE_MS
        }
        try {
            val result = driver.execute(effectiveCall)
            lock.withLock {
                val now = clock.nowMs()
                if (result is ToolResult.Ok) {
                    when (call.tool) {
                        "vdisplay_create" -> {
                            vdisplayId = (result.payload["display_id"] as? Number)?.toInt()
                                ?: (call.args["display_id"] as? Number)?.toInt() ?: 1
                            val ttlSec = (call.args["lease_ttl_sec"] as? Number)?.toLong()
                                ?.coerceIn(1, VDISPLAY_TTL_MS / 1000) ?: (VDISPLAY_TTL_MS / 1000)
                            vdisplayTtlUntilMs = now + ttlSec * 1000
                        }
                        "vdisplay_stop" -> vdisplayId = null
                        else -> if (vdisplayId != null && call.tool.startsWith("vdisplay_"))
                            vdisplayTtlUntilMs = now + VDISPLAY_TTL_MS
                    }
                    if (controlling) marqueeUntilMs = now + MARQUEE_LEASE_MS
                }
            }
            audit.record("execute", mapOf("tool" to call.tool, "tier" to tier.name,
                "ok" to (result is ToolResult.Ok), "took_ms" to (clock.nowMs() - started)))
            return withSignals(result)
        } finally {
            if (isWrite) {
                // Reads may complete concurrently and never own ACTIVE_EXECUTION.
                lock.withLock {
                    if (state == GuardState.ACTIVE_EXECUTION)
                        state = if (queue.isNotEmpty()) GuardState.AWAITING_APPROVAL else GuardState.IDLE
                }
                execLock.unlock()
            }
        }
    }
}
