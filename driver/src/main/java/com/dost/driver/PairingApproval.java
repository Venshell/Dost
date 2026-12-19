package com.dost.driver;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The pairing-link approval card. An agent that opened the one-time
 * /pair link waits here while the user decides on the phone: with the
 * overlay permission (or the accessibility overlay) the floating
 * approval card shows over whatever is on screen; without it the
 * request waits in-app (Compose dialog via DostHost snapshot) behind a
 * heads-up notification. Pairing always asks — the Autonomous policy
 * never auto-approves a new client. Untouched, the card denies itself
 * (floating card clocks) or the in-app wait expires.
 */
final class PairingApproval {
    private static final String TAG = "Dost";
    private static final int NOTIFICATION_ID = 4711;
    private static final long IN_APP_WAIT_MS = 120_000L;

    private static final AtomicReference<PairingDecision> inFlight = new AtomicReference<>();
    static final int OUTCOME_APPROVED = 1;
    static final int OUTCOME_DENIED = 2;
    static final int OUTCOME_BUSY = 3;
    static final int OUTCOME_UNAVAILABLE = 4;

    /** True while any pairing card waits: policy freezes model input. */
    static boolean isPending() {
        return inFlight.get() != null;
    }

    static void cancelPending() {
        PairingDecision decision = inFlight.get();
        if (decision != null) decision.finish(false);
    }

    private PairingApproval() {}

    static String pendingClientName() {
        PairingDecision decision = inFlight.get();
        return decision == null ? "" : decision.dialogName;
    }

    static boolean decide(boolean approved) {
        PairingDecision decision = inFlight.get();
        return decision != null && !decision.dialogName.isEmpty() && decision.finish(approved);
    }

    /**
     * Blocks the RPC thread until the user decides. True only on an
     * explicit approval; deny, timeout and unavailable UI all fail closed.
     */
    static boolean request(Context ctx, String clientName) {
        return requestOutcome(ctx, clientName) == OUTCOME_APPROVED;
    }

    static int requestOutcome(Context ctx, String clientName) {
        // One pairing decision at a time, floating or in-app: concurrent
        // /pair requests used to stack cards and both mint tokens.
        PairingDecision decision = new PairingDecision();
        if (!inFlight.compareAndSet(null, decision)) return OUTCOME_BUSY;
        try {
            String name = clientName == null || clientName.isBlank()
                    ? "Agent" : clientName.trim();
            FloatingUi ui = ApprovalGate.get().currentUi();
            boolean canOverlay = ui != null
                    && (Settings.canDrawOverlays(ctx)
                            || PhoneAccessibilityService.instance != null);
            if (canOverlay) {
                return requestFloating(ui, name, decision)
                        ? OUTCOME_APPROVED : OUTCOME_DENIED;
            }
            return requestInApp(ctx, name, decision)
                    ? OUTCOME_APPROVED : OUTCOME_DENIED;
        } finally {
            inFlight.compareAndSet(decision, null);
        }
    }

    private static boolean requestFloating(FloatingUi ui, String name, PairingDecision decision) {
        ApprovalGate.Request req = new ApprovalGate.Request(
                "允许 " + name + " 连接？",
                name + " 请求配对这台手机。批准后它拿到连接令牌，可通过 Dost 操作手机。",
                "批准即完成配对；拒绝则什么都不会发生。",
                "配对请求",
                ApprovalGate.Risk.HIGH);
        req.toolName = "pairing";
        decision.arm(ApprovalGate.CLICK_WINDOW_MS);
        req.onTouch = () -> decision.arm(60_000L);
        try {
            ui.showApprovalCard(req, result -> decision.finish("approved".equals(result)));
            return decision.await();
        } catch (Throwable t) {
            Log.e(TAG, "pairing card failed to show", t);
            return false;
        } finally {
            req.cancelled = true;
            Runnable dismiss = req.dismissUi;
            if (dismiss != null) {
                try { dismiss.run(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean requestInApp(Context ctx, String name, PairingDecision decision) {
        decision.arm(IN_APP_WAIT_MS);
        decision.dialogName = name;
        try {
            notifyPending(ctx, name);
            return decision.await();
        } finally {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        }
    }
    private static void notifyPending(Context ctx, String name) {
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            PendingIntent pi = launch == null ? null : PendingIntent.getActivity(ctx, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, BridgeService.ALERT_CHANNEL_ID)
                    : new Notification.Builder(ctx);
            Notification n = b.setContentTitle("配对请求")
                    .setContentText(name + " 请求连接这台手机，点开 Dost 批准或拒绝。")
                    .setSmallIcon(R.drawable.ic_stat_dost)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(NOTIFICATION_ID, n);
        } catch (Exception e) {
            Log.w(TAG, "pairing notification failed: " + e.getClass().getSimpleName());
        }
    }
}
