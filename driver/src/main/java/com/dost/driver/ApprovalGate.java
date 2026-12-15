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
    private static final String TAG = "DroidPod";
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
        volatile Runnable dismissUi;
        /** Set by the UI on first touch: user is considering, stop the clock. */
        volatile boolean touched;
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
    }

    synchronized void detachUi(FloatingUi floatingUi) {
        if (ui == floatingUi) ui = null;
    }

    /** True while an approval card is waiting on the user (ball expression). */
    synchronized boolean hasPending() {
        return showing || !queue.isEmpty();
    }

    /**
     * Blocks the calling (RPC) thread until the user decides. Returns
     * normally when approved; throws a not-sent BridgeException otherwise,
     * so the tool result carries a clear error code and nothing ran.
     */
    void requireApproval(Context ctx, Request req) throws BridgeException {
        String mode = Prefs.approvalMode(ctx);
        if (Prefs.APPROVAL_FULL.equals(mode)) {
            Log.i(TAG, "approval auto (full mode): " + req.title);
            return;
        }
        if (Prefs.APPROVAL_DELEGATE.equals(mode) && req.risk == Risk.LOW) {
            Log.i(TAG, "approval auto (delegate, low risk): " + req.title);
            return;
        }
        FloatingUi floating;
        synchronized (this) {
            floating = ui;
        }
        if (floating == null) {
            throw BridgeException.notSent("approval_unavailable",
                    "This action needs on-phone approval, but the DroidPod floating UI "
                            + "is not available (accessibility service off?). Nothing ran.");
        }
        CompletableFuture<String> decision = new CompletableFuture<>();
        long startMs = System.currentTimeMillis();
        synchronized (this) {
            queue.addLast(req);
        }
        pump(floating, req, decision);
        String outcome;
        try {
            while (true) {
                try {
                    outcome = decision.get(250, TimeUnit.MILLISECONDS);
                    break;
                } catch (TimeoutException tick) {
                    if (req.touched) continue; // user is reading: no cap
                    long now = System.currentTimeMillis();
                    long deadline = startMs + TOTAL_CAP_MS;
                    if (req.shownAtMs > 0) {
                        deadline = Math.min(deadline, req.shownAtMs + CLICK_WINDOW_MS);
                    }
                    if (now < deadline) continue;
                    if (req.dismissUi != null) {
                        try { req.dismissUi.run(); } catch (Throwable ignored) {}
                    }
                    synchronized (this) {
                        queue.remove(req);
                        showing = false;
                    }
                    throw BridgeException.notSent("approval_timeout",
                            "The user did not touch the approval card within "
                                    + (CLICK_WINDOW_MS / 1000)
                                    + "s, so it was denied by default. Nothing ran.");
                }
            }
        } catch (BridgeException e) {
            throw e;
        } catch (Exception e) {
            throw BridgeException.notSent("approval_denied",
                    "Approval was interrupted. Nothing ran.");
        }
        if ("unavailable".equals(outcome)) {
            throw BridgeException.notSent("approval_unavailable",
                    "The approval card could not be shown on the phone. Nothing ran.");
        }
        if (!"approved".equals(outcome)) {
            throw BridgeException.notSent("approval_denied",
                    "The user rejected this action on the phone. Nothing ran.");
        }
        Log.i(TAG, "approval granted: " + req.title);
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
                }, "droidpod-approval-queue").start();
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
