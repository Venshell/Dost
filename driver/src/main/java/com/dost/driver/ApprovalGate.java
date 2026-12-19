package com.dost.driver;

import android.content.Context;
import android.util.Log;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Bottom-sheet approval for consequential agent actions.
 *
 * <p>Three user modes (Prefs): {@code ask} (default: every gated action
 * shows the card), {@code delegate} (low-risk gated actions auto-approve
 * and are logged; money/irreversible ones still card), {@code full} (no
 * cards; entering it needs a second confirmation in Settings and the ball
 * ring stays red). Requests queue and show one card at a time. A card the
 * user never touches is denied by default after {@link #CLICK_WINDOW_MS}
 * from being shown, and the whole untouched wait (queue included) is
 * capped at {@link #TOTAL_CAP_MS}; both report {@code approval_timeout}.
 * Touching the card means the user is reading it: the countdown stops and
 * the wait has no cap until they explicitly approve or reject. An explicit
 * reject reports {@code approval_denied}, and no floating UI (the
 * accessibility service is off) {@code approval_unavailable}.
 *
 * <p>Real trigger points wired in M1.5: shell commands that install
 * packages, delete recursively, reboot, or write system settings, and
 * opening a Sensitive App Guard package on the virtual display while the
 * guard is off. TODO(M2): send-message, payment, delete-file and
 * change-settings actions in the main-screen tools should gate here too;
 * they need action-level detection that does not exist yet, so they are
 * deliberately not claimed as covered.
 */
final class ApprovalGate {
    /** Set by the driver adapter while a policy-adjudicated call executes:
     *  inner triggers must not raise a second card. */
    static final ThreadLocal<Boolean> POLICY_APPROVED = new ThreadLocal<>();
    private static final String TAG = "Dost";
    private static final ApprovalGate INSTANCE = new ApprovalGate();
    /** Untouched card: default-deny this long after it is shown. */
    static final long CLICK_WINDOW_MS = 10_000;
    /** Untouched wait cap, queue time included. Touching the card lifts it. */
    static final long TOTAL_CAP_MS = 20_000;

    static ApprovalGate get() {
        return INSTANCE;
    }

    /** Risk classes: delegate mode auto-approves LOW only. */
    enum Risk { LOW, HIGH }

    static final class Request {
        final String title;
        final String detail;
        final String consequence;
        final String sourceLabel;
        final Risk risk;
        /** Plain-language final purpose headline (shell cards); null = use title. */
        volatile String purpose;
        /** Raw shell statement; card hides it at the simple detail level. */
        volatile String command;
        /** Immutable tool/target shown on every card (audit S-H5): the
         *  agent-written purpose/title can lie, these cannot. */
        volatile String toolName;
        volatile String targetPackage;
        volatile Runnable dismissUi;
        volatile boolean cancelled;
        /** Set by the UI on first touch: user is considering, stop the clock. */
        volatile boolean touched;
        /** M2: every card touch, for the policy 60s-deadline reset. */
        volatile Runnable onTouch;
        /** Cards queued incl. this one at present time; >1 shows reject-all. */
        volatile int queueTotal = 1;
        volatile Runnable onRejectAll;
        /** When the card became visible (0 while queued). */
        volatile long shownAtMs;

        Request(String title, String detail, String consequence, String sourceLabel, Risk risk) {
            this.title = title;
            this.detail = detail;
            this.consequence = consequence;
            this.sourceLabel = sourceLabel;
            this.risk = risk;
        }
    }

    private final ArrayDeque<Request> queue = new ArrayDeque<>();
    private FloatingUi ui;
    private boolean showing;

    private ApprovalGate() {
    }

    synchronized void attachUi(FloatingUi floatingUi) {
        ui = floatingUi;
        GuardWiring wiring = GuardWiring.peek();
        if (wiring != null) wiring.attachUi(floatingUi);
    }

    /** The currently attached floating UI, if any. GuardWiring is
     *  created lazily on the first RPC, which can be after the
     *  accessibility service attached its UI; it pulls from here
     *  instead of depending on attach order. */
    synchronized FloatingUi currentUi() {
        return ui;
    }

    synchronized void detachUi(FloatingUi floatingUi) {
        if (ui == floatingUi) ui = null;
        GuardWiring wiring = GuardWiring.peek();
        if (wiring != null) wiring.detachUi(floatingUi);
    }

    /** True while an approval card is waiting on the user (ball expression). */
    synchronized boolean hasPending() {
        GuardWiring wiring = GuardWiring.peek();
        return wiring != null ? wiring.hasPendingApproval() : (showing || !queue.isEmpty());
    }

    /**
     * Blocks the calling (RPC) thread until the user decides. Returns
     * normally when approved; throws a not-sent BridgeException otherwise,
     * so the tool result carries a clear error code and nothing ran.
     */
    void requireApproval(Context ctx, Request req) throws BridgeException {
        // M2: adjudication and clocks live in :policy. This gate is only a
        // trigger shim for driver-internal call sites.
        if (Boolean.TRUE.equals(POLICY_APPROVED.get())) return;
        GuardWiring wiring = GuardWiring.peek();
        if (wiring == null) {
            throw BridgeException.notSent("approval_unavailable",
                    "Approval UI is not ready. Nothing ran.");
        }
        wiring.syncPolicyFromPrefs();
        com.dost.contract.ToolResult result = wiring.policy.requestApproval(
                req.title, req.detail, req.consequence, req.sourceLabel,
                req.risk == Risk.HIGH ? com.dost.contract.RiskLevel.SENSITIVE
                        : com.dost.contract.RiskLevel.WRITE,
                req.purpose, req.command);
        if (result instanceof com.dost.contract.ToolResult.Err) {
            com.dost.contract.ToolResult.Err err = (com.dost.contract.ToolResult.Err) result;
            String code = err.getError().getCode();
            String legacy = code.contains("TIMEOUT") ? "approval_timeout"
                    : code.contains("GUARD_UNAVAILABLE") ? "approval_unavailable"
                    : "approval_denied";
            throw BridgeException.notSent(legacy, err.getMessage());
        }
    }

    /** Shows queued cards one at a time, in arrival order. */
    private void pump(FloatingUi floating, Request mine, CompletableFuture<String> decision) {
        synchronized (this) {
            if (showing || queue.peekFirst() != mine) {
                // Another card is up; retry shortly until this request is head.
                new Thread(() -> {
                    try {
                        while (true) {
                            Thread.sleep(400);
                            synchronized (ApprovalGate.this) {
                                if (!showing && queue.peekFirst() == mine) break;
                                if (!queue.contains(mine)) return;
                            }
                        }
                    } catch (InterruptedException e) {
                        return;
                    }
                    pump(floating, mine, decision);
                }, "dost-approval-queue").start();
                return;
            }
            showing = true;
        }
        try {
            floating.showApprovalCard(mine, outcome -> {
                synchronized (ApprovalGate.this) {
                    queue.remove(mine);
                    showing = false;
                }
                decision.complete(outcome);
            });
        } catch (Throwable t) {
            // A card that fails to show must never take the process down
            // with it: report unavailable, run nothing.
            Log.e(TAG, "approval card failed to show", t);
            synchronized (this) {
                queue.remove(mine);
                showing = false;
            }
            decision.complete("unavailable");
        }
    }
}
