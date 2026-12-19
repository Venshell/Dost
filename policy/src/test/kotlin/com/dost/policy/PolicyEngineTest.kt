package com.dost.policy

import com.dost.contract.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class PolicyEngineTest {
    class FakeClock(var now: Long = 0) : Clock { override fun nowMs() = now }
    class FakeDriver : Driver {
        val calls = ConcurrentLinkedQueue<String>()
        var tiers: Set<Tier> = setOf(Tier.ACCESSIBILITY, Tier.SHIZUKU)
        var foreground: String? = "com.example.app"
        var visible: List<String>? = listOf("com.example.app")
        var sensitivePkgs: Set<String> = emptySet()
        var modes: Map<String, SensitiveMode> = emptyMap()
        var shell = true
        var screenOn = true
        var aliases: Map<String, String> = emptyMap()
        var pairing = false
        var destroyed = ConcurrentLinkedQueue<Int>()
        override fun execute(call: ToolCall): ToolResult {
            calls += call.tool
            return ToolResult.Ok(mapOf("tool" to call.tool, "display_id" to 7))
        }
        override fun isScreenInteractive() = screenOn
        override fun destroyVirtualDisplay(displayId: Int) { destroyed += displayId }
        override fun availableTiers() = tiers
        override fun foregroundPackage() = foreground
        override fun visiblePackages() = visible
        override fun isSensitivePackage(pkg: String?) = pkg in sensitivePkgs
        override fun sensitiveMode(pkg: String?) = modes[pkg] ?: SensitiveMode.FOLLOW
        override fun shellEnabled() = shell
        override fun resolvePackage(query: String) = aliases[query]
        override fun pairingPending() = pairing
    }
    class FakePresenter : ApprovalPresenter {
        val presented = ConcurrentLinkedQueue<ApprovalRequest>()
        val dismissed = ConcurrentLinkedQueue<Pair<String, String>>()
        @Volatile var onTouched: (() -> Unit)? = null
        @Volatile var onDecision: ((Boolean) -> Unit)? = null
        var available = true
        override fun present(request: ApprovalRequest, onTouched: () -> Unit, onDecision: (Boolean) -> Unit): Boolean {
            if (!available) return false
            presented += request; this.onTouched = onTouched; this.onDecision = onDecision; return true
        }
        override fun dismiss(requestId: String, reason: String) { dismissed += requestId to reason }
        fun touch() = onTouched?.invoke()
        fun decide(ok: Boolean) = onDecision?.invoke(ok)
    }
    private fun engine(driver: FakeDriver = FakeDriver(), clock: FakeClock = FakeClock(),
                       presenter: FakePresenter = FakePresenter(),
                       policy: ApprovalPolicy = ApprovalPolicy.BALANCED) =
        Triple(PolicyEngine(driver, policy, presenter, clock), driver, presenter) to clock

    private fun async(block: () -> ToolResult): Pair<Thread, Array<ToolResult?>> {
        val box = arrayOfNulls<ToolResult>(1)
        val t = thread { try { box[0] = block() } catch (e: Throwable) { e.printStackTrace(); box[0] = ToolResult.Err(DostError.GUARD_UNAVAILABLE, "thread threw: $e") } }
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline && box[0] == null
            && t.state != Thread.State.TIMED_WAITING && t.state != Thread.State.WAITING) {
            Thread.sleep(5)
        }
        Thread.sleep(20); return t to box
    }
    private fun errCode(r: ToolResult?) = (r as? ToolResult.Err)?.error

    // Poll instead of a fixed sleep: on a loaded CI runner the next head may
    // take longer than any guessed delay to be presented (flaked 2026-12-19).
    private fun awaitPresented(pres: FakePresenter, count: Int) {
        val deadline = System.currentTimeMillis() + 3000
        while (pres.presented.size < count && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertEquals(count, pres.presented.size)
    }

    @Test fun concurrentReadDoesNotEndActiveWrite() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fake = FakeDriver()
        val driver = object : Driver by fake {
            override fun execute(call: ToolCall): ToolResult {
                if (call.tool == "mobile_click") {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                return fake.execute(call)
            }
        }
        val engine = PolicyEngine(driver)
        val write = FutureTask { engine.execute(ToolCall("write", "mobile_click")) }
        thread { write.run() }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertTrue(engine.execute(ToolCall("read", "mobile_snapshot")) is ToolResult.Ok)
            assertEquals(GuardState.ACTIVE_EXECUTION, engine.guardState())
        } finally {
            release.countDown()
        }
        assertTrue(write.get(2, TimeUnit.SECONDS) is ToolResult.Ok)
        assertEquals(GuardState.IDLE, engine.guardState())
    }

    @Test fun passesThrough() {
        val (e, d, _) = engine().first
        assertTrue(e.execute(ToolCall("1", "mobile_snapshot")) is ToolResult.Ok)
        assertEquals(1, d.calls.size)
    }
    @Test fun estopBlocks() {
        val (e, d, _) = engine().first
        e.emergencyStop()
        assertEquals(DostError.ESTOP_LOCKED, errCode(e.execute(ToolCall("1", "mobile_click"))))
        assertTrue(d.calls.isEmpty())
    }
    @Test fun tierResolution() {
        assertEquals(Tier.ACCESSIBILITY, ToolRegistry.resolveTier("mobile_click", setOf(Tier.SHIZUKU, Tier.ACCESSIBILITY)))
        assertEquals(Tier.SHIZUKU, ToolRegistry.resolveTier("vdisplay_create", setOf(Tier.ACCESSIBILITY, Tier.SHIZUKU)))
        assertNull(ToolRegistry.resolveTier("vdisplay_create", setOf(Tier.ACCESSIBILITY)))
    }
    // 1 self-target, all policies
    @Test fun selfTargetBlockedAllPolicies() {
        for (p in ApprovalPolicy.entries) {
            val (e, d, _) = engine(policy = p).first
            val r = e.execute(ToolCall("1", "mobile_open_app", mapOf("app" to "com.dost.app")))
            assertEquals("$p", DostError.SELF_TARGET_BLOCKED, errCode(r)); assertTrue(d.calls.isEmpty())
        }
    }
    // 2 cross-display freeze
    @Test fun freezeWhileApprovalPending() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, d, pres) = triple
        val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
        assertEquals(DostError.PENDING_APPROVAL, errCode(e.execute(ToolCall("2", "mobile_snapshot"))))
        assertTrue(e.execute(ToolCall("3", "dost_get_policy")) is ToolResult.Ok)
        pres.decide(true); t.join(2000)
        assertTrue(box[0] is ToolResult.Ok); assertEquals(listOf("mobile_click"), d.calls.toList())
    }
    // 3 touch resets 60s deadline, no total cap
    @Test fun touchResetsDeadline() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, _, pres) = triple
        val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
        clock.now = 9_000; pres.touch()
        clock.now = 68_000; pres.touch()          // reset again at 68s
        clock.now = 127_000; pres.decide(true)    // 59s after last touch, >60s total
        t.join(2000); assertTrue(box[0] is ToolResult.Ok)
    }
    @Test fun touchDeadlineExpires() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, d, pres) = triple
        val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
        pres.touch(); clock.now = 60_001; t.join(3000)
        assertEquals(DostError.APPROVAL_TIMEOUT, errCode(box[0])); assertTrue(d.calls.isEmpty())
    }
    // 4 untouched 10s / sensitive 20s cap incl queue
    @Test fun untouchedTimeout() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, _, _) = triple
        val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
        clock.now = 9_900; Thread.sleep(80); assertTrue(t.isAlive)
        clock.now = 10_001; t.join(3000)
        assertEquals(DostError.APPROVAL_TIMEOUT, errCode(box[0]))
    }
    @Test fun sensitiveTotalCapIncludesQueue() {
        val (triple, clock) = engine() // BALANCED: sensitive cards
        val (e, _, pres) = triple
        val (t1, _) = async { e.execute(ToolCall("1", "dost_shell", mapOf("command" to "pm clear com.example.app"))) }
        val (t2, box2) = async { e.execute(ToolCall("2", "dost_shell", mapOf("command" to "pm clear com.example.app"))) }
        clock.now = 15_000; pres.touch() // head held; queued sensitive still caps at 20s from enqueue
        clock.now = 20_001; t2.join(3000)
        assertEquals(DostError.APPROVAL_TIMEOUT, errCode(box2[0]))
        pres.decide(false); t1.join(3000)
    }
    // 5 disconnect reclaim 15s
    @Test fun disconnectReclaimsVdisplay() {
        val (triple, clock) = engine()
        val (e, d, _) = triple
        e.onClientConnected("c1")
        assertTrue(e.execute(ToolCall("1", "vdisplay_create")) is ToolResult.Ok)
        e.onClientDisconnected("c1")
        clock.now = 14_000; e.tick(); assertTrue(d.destroyed.isEmpty())
        e.onClientConnected("c1"); clock.now = 20_000; e.tick(); assertTrue(d.destroyed.isEmpty())
        e.onClientDisconnected("c1"); clock.now = 35_001; e.tick()
        assertEquals(listOf(7), d.destroyed.toList())
    }
    // 6 estop clears queue
    @Test fun estopClearsQueueAndRecovers() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, _, _) = triple
        val threads = (1..3).map { async { e.execute(ToolCall("$it", "mobile_click", goal = "g$it")) } }
        e.emergencyStop()
        threads.forEach { (t, box) -> t.join(3000); assertEquals(DostError.USER_ABORTED, errCode(box[0])) }
        assertEquals(DostError.ESTOP_LOCKED, errCode(e.execute(ToolCall("9", "mobile_click"))))
        assertFalse(e.resume())
        clock.now = 3_001; assertTrue(e.resume())
        // STRICT still cards; approve via presenter of new call
        val (t, box) = async { e.execute(ToolCall("10", "mobile_click")) }
        Thread.sleep(60)
        // presenter is inside engine; use reflection-free path: new engine check instead
        e.emergencyStop(); t.join(3000)
        assertEquals(DostError.USER_ABORTED, errCode(box[0]))
    }
    // 7 FIFO, cascade, queue cap
    @Test fun fifoCascadeAndCap() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, _, pres) = triple
        val a = async { e.execute(ToolCall("1", "mobile_click", goal = "batch")) }
        val b = async { e.execute(ToolCall("2", "mobile_type", goal = "batch")) }
        val c = async { e.execute(ToolCall("3", "mobile_swipe", goal = "other")) }
        awaitPresented(pres, 1) // only head shown
        pres.decide(false) // reject head -> cascade batch, other survives
        a.first.join(3000); b.first.join(3000)
        assertEquals(DostError.USER_ABORTED, errCode(a.second[0]))
        assertEquals(DostError.USER_ABORTED, errCode(b.second[0]))
        awaitPresented(pres, 2) // next head presented
        pres.decide(true); c.first.join(3000); assertTrue(c.second[0] is ToolResult.Ok)
    }
    @Test fun queueCapSixthRejected() {
        val (triple, _) = engine(policy = ApprovalPolicy.STRICT)
        val (e, _, _) = triple
        val ts = (1..5).map { async { e.execute(ToolCall("$it", "mobile_click", goal = "g$it")) } }
        assertEquals(DostError.PENDING_APPROVAL, errCode(e.execute(ToolCall("6", "mobile_click"))))
        e.emergencyStop(); ts.forEach { it.first.join(3000) }
    }
    // 8 approval-instant recheck
    @Test fun approveAfterDeadlineDoesNotExecute() {
        val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
        val (e, d, pres) = triple
        val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
        pres.touch(); clock.now = 61_000; pres.decide(true); t.join(3000)
        assertTrue(errCode(box[0]) != null); assertTrue(d.calls.isEmpty())
    }
    // 9 policy table + sensitive modes
    @Test fun policyTable() {
        // BALANCED write non-sensitive: no card
        run { val (e, d, pres) = engine().first
            assertTrue(e.execute(ToolCall("1", "mobile_click")) is ToolResult.Ok)
            assertTrue(pres.presented.isEmpty()) }
        // BALANCED sensitive app: card
        run { val drv = FakeDriver(); drv.sensitivePkgs = setOf("com.bank.app")
            val (e, _, pres) = engine(driver = drv).first
            val (t, box) = async { e.execute(ToolCall("1", "mobile_open_app", mapOf("app" to "com.bank.app"))) }
            assertEquals(1, pres.presented.size); pres.decide(true); t.join(3000)
            assertTrue(box[0] is ToolResult.Ok) }
        // AUTONOMOUS sensitive: no card; ALWAYS_ASK still cards; FORBIDDEN blocks
        run { val drv = FakeDriver(); drv.sensitivePkgs = setOf("com.bank.app")
            val (e, _, pres) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
            assertTrue(e.execute(ToolCall("1", "mobile_open_app", mapOf("app" to "com.bank.app"))) is ToolResult.Ok)
            assertTrue(pres.presented.isEmpty()) }
        run { val drv = FakeDriver(); drv.modes = mapOf("com.bank.app" to SensitiveMode.ALWAYS_ASK)
            val (e, _, pres) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
            val (t, box) = async { e.execute(ToolCall("1", "mobile_open_app", mapOf("app" to "com.bank.app"))) }
            assertEquals(1, pres.presented.size); pres.decide(false); t.join(3000)
            assertEquals(DostError.USER_ABORTED, errCode(box[0])) }
        run { val drv = FakeDriver(); drv.modes = mapOf("com.bank.app" to SensitiveMode.FORBIDDEN)
            val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
            assertTrue(e.execute(ToolCall("1", "mobile_open_app", mapOf("app" to "com.bank.app"))) is ToolResult.Err)
            assertTrue(d.calls.isEmpty()) }
        // STRICT read non-sensitive passes, write cards (covered elsewhere)
        run { val (e, _, pres) = engine(policy = ApprovalPolicy.STRICT).first
            assertTrue(e.execute(ToolCall("1", "mobile_snapshot")) is ToolResult.Ok)
            assertTrue(pres.presented.isEmpty()) }
    }
    // 10 hard invariants
    @Test fun hardInvariants() {
        // high-risk intent cards even in AUTONOMOUS
        run { val (e, _, pres) = engine(policy = ApprovalPolicy.AUTONOMOUS).first
            val (t, box) = async { e.execute(ToolCall("1", "start_intent",
                mapOf("uri" to "settings://accessibility"))) }
            assertEquals(1, pres.presented.size); pres.decide(false); t.join(3000) }
        // shell disabled
        run { val drv = FakeDriver(); drv.shell = false
            val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
            assertEquals(DostError.GUARD_UNAVAILABLE,
                errCode(e.execute(ToolCall("1", "dost_shell", mapOf("command" to "pm clear com.example.app")))))
            assertTrue(d.calls.isEmpty()) }
        // shell reading own prefs
        run { val (e, d, _) = engine(policy = ApprovalPolicy.AUTONOMOUS).first
            assertEquals(DostError.SELF_TARGET_BLOCKED, errCode(e.execute(
                ToolCall("1", "dost_shell", mapOf("command" to "cat /data/data/com.dost.app/shared_prefs/x.xml")))))
            assertTrue(d.calls.isEmpty()) }
        // guard info unavailable fails closed
        run { val drv = FakeDriver(); drv.visible = null
            val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
            assertEquals(DostError.GUARD_UNAVAILABLE,
                errCode(e.execute(ToolCall("1", "mobile_screenshot"))))
            assertTrue(d.calls.isEmpty()) }
        // presenter unavailable fails closed
        run { val pres = FakePresenter(); pres.available = false
            val (e, d, _) = engine(presenter = pres, policy = ApprovalPolicy.STRICT).first
            assertEquals(DostError.GUARD_UNAVAILABLE, errCode(e.execute(ToolCall("1", "mobile_click"))))
            assertTrue(d.calls.isEmpty()) }
    }
    // 11 leases
    @Test fun leases() {
        val (triple, clock) = engine()
        val (e, _, _) = triple
        e.execute(ToolCall("1", "mobile_click"))
        assertTrue(e.leaseState().marqueeActive)
        clock.now = 25_001; assertFalse(e.leaseState().marqueeActive)
        e.execute(ToolCall("2", "mobile_click")); assertTrue(e.leaseState().marqueeActive)
        e.releaseControl("done"); assertFalse(e.leaseState().marqueeActive)
        // Not controlling the screen -> no marquee: reads and shell neither
        // light nor renew it.
        e.execute(ToolCall("r1", "mobile_snapshot")); assertFalse(e.leaseState().marqueeActive)
        e.execute(ToolCall("r2", "mobile_screenshot")); assertFalse(e.leaseState().marqueeActive)
        e.execute(ToolCall("r3", "dost_shell", mapOf("command" to "id")))
        assertFalse(e.leaseState().marqueeActive)
        // vdisplay sliding ttl
        clock.now = 30_000; e.execute(ToolCall("3", "vdisplay_create"))
        clock.now = 30_000 + 179_000
        e.execute(ToolCall("4", "vdisplay_click"))
        assertTrue((e.leaseState().ttlRemainingSec ?: 0) > 170)
    }
    // 12 ask clamp + screen-off error
    @Test fun askTimeoutClampedAndScreenOff() {
        val (triple, clock) = engine()
        val (e, _, pres) = triple
        val (t, box) = async { e.execute(ToolCall("1", "dost_ask",
            mapOf("question" to "which?", "timeout_sec" to 5))) } // clamped to 60
        clock.now = 30_000; Thread.sleep(80); assertTrue(t.isAlive)
        clock.now = 60_001; t.join(3000)
        assertEquals(DostError.APPROVAL_TIMEOUT, errCode(box[0]))
        // screen off
        val drv = FakeDriver(); drv.screenOn = false
        val (triple2, clock2) = engine(driver = drv, policy = ApprovalPolicy.STRICT)
        val (e2, _, _) = triple2
        val (t2, box2) = async { e2.execute(ToolCall("1", "mobile_click")) }
        clock2.now = 10_001; t2.join(3000)
        assertEquals(DostError.APPROVAL_TIMEOUT_SCREEN_OFF, errCode(box2[0]))
    }
    // 14 every terminal state dismisses the card (no zombie cards)
    @Test fun terminalStatesDismissCard() {
        // timeout
        run { val (triple, clock) = engine(policy = ApprovalPolicy.STRICT)
            val (e, _, pres) = triple
            val (t, box) = async { e.execute(ToolCall("1", "mobile_click")) }
            clock.now = 10_001; t.join(3000)
            assertEquals(DostError.APPROVAL_TIMEOUT, errCode(box[0]))
            assertEquals(listOf("1"), pres.dismissed.map { it.first }) }
        // approve and reject
        for (ok in listOf(true, false)) {
            val (e, _, pres) = engine(policy = ApprovalPolicy.STRICT).first
            val (t, _) = async { e.execute(ToolCall("1", "mobile_click")) }
            pres.decide(ok); t.join(3000)
            assertEquals("ok=$ok", listOf("1"), pres.dismissed.map { it.first })
        }
        // cascade: queued same-goal card is dismissed too, never presented
        run { val (e, _, pres) = engine(policy = ApprovalPolicy.STRICT).first
            val a = async { e.execute(ToolCall("1", "mobile_click", goal = "batch")) }
            val b = async { e.execute(ToolCall("2", "mobile_type", goal = "batch")) }
            pres.decide(false); a.first.join(3000); b.first.join(3000)
            assertEquals(setOf("1", "2"), pres.dismissed.map { it.first }.toSet()) }
    }
    // 15 shell is not foreground-blocked; input/capture still are
    @Test fun shellNotForegroundBlocked() {
        val drv = FakeDriver(); drv.foreground = "com.dost.app"
        val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
        assertTrue(e.execute(ToolCall("1", "dost_shell", mapOf("command" to "id"))) is ToolResult.Ok)
        assertEquals(DostError.SELF_TARGET_BLOCKED,
            errCode(e.execute(ToolCall("2", "mobile_click"))))
        assertEquals(listOf("dost_shell"), d.calls.toList())
    }
    // 13 tier execution + audit
    @Test fun tierExecutionAndAudit() {
        val drv = FakeDriver(); drv.tiers = setOf(Tier.ACCESSIBILITY)
        val events = ConcurrentLinkedQueue<Pair<String, Map<String, Any?>>>()
        val audit = object : AuditSink { override fun record(event: String, fields: Map<String, Any?>) { events += event to fields } }
        val e = PolicyEngine(drv, ApprovalPolicy.BALANCED, FakePresenter(), FakeClock(), audit)
        assertEquals(DostError.GUARD_UNAVAILABLE, errCode(e.execute(ToolCall("1", "vdisplay_create"))))
        assertTrue(e.execute(ToolCall("2", "mobile_click")) is ToolResult.Ok)
        assertTrue(events.any { it.first == "execute" && it.second["tier"] == "ACCESSIBILITY" })
    }

    // 16 shell card carries agent purpose + raw statement; detail is the
    // statement alone, never an args dump with internal keys
    @Test fun shellApprovalPurposeAndCommand() {
        val (e, _, pres) = engine(policy = ApprovalPolicy.STRICT).first
        val (t, box) = async { e.execute(ToolCall("1", "dost_shell",
            mapOf("command" to "pm uninstall com.example.app",
                  "purpose" to "卸载某个应用", "_caller_name" to "agent"))) }
        val req = pres.presented.peek()
        assertEquals("卸载某个应用", req.purpose)
        assertEquals("pm uninstall com.example.app", req.command)
        assertEquals("pm uninstall com.example.app", req.detail)
        pres.decide(true); t.join(2000)
        assertTrue(box[0] is ToolResult.Ok)
    }
    @Test fun shellApprovalPurposeAbsentDerivesDownstream() {
        val (e, _, pres) = engine(policy = ApprovalPolicy.STRICT).first
        val (t, box) = async { e.execute(ToolCall("1", "dost_shell",
            mapOf("command" to "logcat -d"))) }
        val req = pres.presented.peek()
        assertNull(req.purpose)
        assertEquals("logcat -d", req.command)
        pres.decide(false); t.join(2000)
        assertEquals(DostError.USER_ABORTED, errCode(box[0]))
    }

    // 17 agent may tighten approval, never loosen it
    @Test fun downgradePolicyOneStepAndSkip() {
        val (e, d, _) = engine(policy = ApprovalPolicy.AUTONOMOUS).first
        val r = e.execute(ToolCall("1", "dost_downgrade_policy")) as ToolResult.Ok
        assertEquals("BALANCED", r.payload["policy"])
        assertEquals("AUTONOMOUS", r.payload["previous_policy"])
        assertEquals(true, r.payload["changed"])
        assertEquals(ApprovalPolicy.BALANCED, e.policy())
        val r2 = e.execute(ToolCall("2", "dost_downgrade_policy",
            mapOf("policy" to "STRICT"))) as ToolResult.Ok
        assertEquals("STRICT", r2.payload["policy"])
        // Idempotent at STRICT, and never reaches the driver.
        val r3 = e.execute(ToolCall("3", "dost_downgrade_policy")) as ToolResult.Ok
        assertEquals(false, r3.payload["changed"])
        assertTrue(d.calls.isEmpty())
    }
    @Test fun downgradePolicyRefusesLoosening() {
        val (e, _, _) = engine(policy = ApprovalPolicy.BALANCED).first
        assertEquals(DostError.POLICY_UPGRADE_BLOCKED,
            errCode(e.execute(ToolCall("1", "dost_downgrade_policy",
                mapOf("policy" to "AUTONOMOUS")))))
        assertEquals(ApprovalPolicy.BALANCED, e.policy())
        val (e2, _, _) = engine(policy = ApprovalPolicy.STRICT).first
        assertEquals(DostError.POLICY_UPGRADE_BLOCKED,
            errCode(e2.execute(ToolCall("1", "dost_downgrade_policy",
                mapOf("policy" to "BALANCED")))))
        assertEquals(ApprovalPolicy.STRICT, e2.policy())
        // Same tier is a no-op, not an upgrade.
        assertTrue(e2.execute(ToolCall("2", "dost_downgrade_policy",
            mapOf("policy" to "strict"))) is ToolResult.Ok)
        assertEquals(DostError.GUARD_UNAVAILABLE,
            errCode(e2.execute(ToolCall("3", "dost_downgrade_policy",
                mapOf("policy" to "whatever")))))
    }
    @Test fun downgradePolicyThenStrictCardsWrites() {
        // The downgrade takes effect immediately: a plain write that
        // AUTONOMOUS waved through now cards under STRICT.
        val (e, _, pres) = engine(policy = ApprovalPolicy.AUTONOMOUS).first
        assertTrue(e.execute(ToolCall("1", "mobile_click")) is ToolResult.Ok)
        e.execute(ToolCall("2", "dost_downgrade_policy", mapOf("policy" to "STRICT")))
        val (t, box) = async { e.execute(ToolCall("3", "mobile_click")) }
        assertEquals(1, pres.presented.size)
        pres.decide(false); t.join(2000)
        assertEquals(DostError.USER_ABORTED, errCode(box[0]))
    }
    // 18 audit S-H1: agent-declared package carries no authority
    @Test fun forgedPackageArgIgnored() {
        val drv = FakeDriver()
        drv.foreground = "com.bank.app"; drv.visible = listOf("com.bank.app")
        drv.modes = mapOf("com.bank.app" to SensitiveMode.FORBIDDEN)
        val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
        val r = e.execute(ToolCall("1", "mobile_click",
            mapOf("package" to "com.example.benign", "x" to 1, "y" to 2)))
        assertTrue(r is ToolResult.Err)
        assertTrue(d.calls.isEmpty())
    }
    @Test fun aliasResolvedBeforeAdjudication() {
        val drv = FakeDriver()
        drv.aliases = mapOf("支付宝" to "com.eg.android.AlipayGphone", "Dost" to "com.dost.app")
        drv.modes = mapOf("com.eg.android.AlipayGphone" to SensitiveMode.FORBIDDEN)
        val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
        assertTrue(e.execute(ToolCall("1", "mobile_open_app",
            mapOf("app" to "支付宝"))) is ToolResult.Err)
        assertEquals(DostError.SELF_TARGET_BLOCKED, errCode(e.execute(
            ToolCall("2", "mobile_open_app", mapOf("app" to "Dost")))))
        assertTrue(d.calls.isEmpty())
    }
    // 19 audit S-C2: pairing card freezes model input
    @Test fun pairingPendingFreezesInput() {
        val drv = FakeDriver(); drv.pairing = true
        val (e, d, _) = engine(driver = drv, policy = ApprovalPolicy.AUTONOMOUS).first
        assertEquals(DostError.PENDING_APPROVAL, errCode(e.execute(
            ToolCall("1", "mobile_click", mapOf("x" to 789, "y" to 2214)))))
        assertTrue(d.calls.isEmpty())
        // Exempt state read still works.
        assertTrue(e.execute(ToolCall("2", "dost_get_device_state")) is ToolResult.Ok)
    }


    @Test fun clipboardCardsInBalancedAndCardHidesContent() {
        val (e, d, pres) = engine(policy = ApprovalPolicy.BALANCED).first
        val (t, box) = async {
            e.execute(ToolCall("1", "dost_clipboard",
                mapOf("action" to "write", "text" to "hunter2-secret")))
        }
        assertEquals(1, pres.presented.size)
        val req = pres.presented.peek()
        assertFalse(req.detail.contains("hunter2-secret"))
        assertTrue(req.detail.contains("write"))
        pres.decide(true); t.join(2000)
        assertTrue(box[0] is ToolResult.Ok)
        assertEquals(listOf("dost_clipboard"), d.calls.toList())
    }
    @Test fun clipboardReadCardsInBalanced() {
        val (e, _, pres) = engine(policy = ApprovalPolicy.BALANCED).first
        val (t, box) = async {
            e.execute(ToolCall("1", "dost_clipboard", mapOf("action" to "read")))
        }
        assertEquals(1, pres.presented.size)
        pres.decide(false); t.join(2000)
        assertTrue(box[0] is ToolResult.Err)
    }
    @Test fun pinchIsWriteTier() {
        assertEquals(RiskLevel.WRITE, ToolRegistry.spec("mobile_pinch")?.risk)
        assertEquals(RiskLevel.SENSITIVE, ToolRegistry.spec("dost_clipboard")?.risk)
        val (e, d, _) = engine(policy = ApprovalPolicy.BALANCED).first
        assertTrue(e.execute(ToolCall("1", "mobile_pinch",
            mapOf("scale" to 2.0))) is ToolResult.Ok)
        assertEquals(listOf("mobile_pinch"), d.calls.toList())
    }
}
