package com.dost.driver;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

    /** In-app pending request, read by DostHost.snapshot for the dialog. */
    static final class Pending {
        final String clientName;
        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean approved;

        Pending(String clientName) {
            this.clientName = clientName;
        }
    }

    private static final AtomicReference<Pending> pending = new AtomicReference<>();
    /** Floating-card request currently up (single-flight, audit S-M1). */
    private static final AtomicReference<ApprovalGate.Request> floating =
            new AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicBoolean inFlight =
            new java.util.concurrent.atomic.AtomicBoolean();

    static final int OUTCOME_APPROVED = 1;
    static final int OUTCOME_DENIED = 2;
    static final int OUTCOME_BUSY = 3;
    static final int OUTCOME_UNAVAILABLE = 4;

    /** True while any pairing card waits: policy freezes model input. */
    static boolean isPending() {
        return inFlight.get();
    }

    /** Emergency stop: deny and dismiss any waiting pairing card. */
    static void cancelPending() {
        Pending p = pending.get();
        if (p != null) {
            p.approved = false;
            p.latch.countDown();
        }
        ApprovalGate.Request req = floating.get();
        if (req != null && req.dismissUi != null) {
            try { req.dismissUi.run(); } catch (Throwable ignored) {}
        }
    }

    private PairingApproval() {}

    static String pendingClientName() {
        Pending p = pending.get();
        return p == null ? "" : p.clientName;
    }

    /** In-app dialog decision. Returns false when nothing is waiting. */
    static boolean decide(boolean approved) {
        Pending p = pending.get();
        if (p == null) return false;
        p.approved = approved;
        p.latch.countDown();
        return true;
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
        if (!inFlight.compareAndSet(false, true)) return OUTCOME_BUSY;
        try {
            String name = clientName == null || clientName.isBlank()
                    ? "Agent" : clientName.trim();
            FloatingUi ui = ApprovalGate.get().currentUi();
            boolean canOverlay = ui != null
                    && (Settings.canDrawOverlays(ctx)
                            || PhoneAccessibilityService.instance != null);
            if (canOverlay) {
                return requestFloating(ui, name)
                        ? OUTCOME_APPROVED : OUTCOME_DENIED;
            }
            return requestInApp(ctx, name)
                    ? OUTCOME_APPROVED : OUTCOME_DENIED;
        } finally {
            inFlight.set(false);
            floating.set(null);
        }
    }

    private static boolean requestFloating(FloatingUi ui, String name) {
        ApprovalGate.Request req = new ApprovalGate.Request(
                "允许 " + name + " 连接？",
                name + " 请求配对这台手机。批准后它拿到连接令牌，可通过 Dost 操作手机。",
                "批准即完成配对；拒绝则什么都不会发生。",
                "配对请求",
                ApprovalGate.Risk.HIGH);
        req.toolName = "pairing";
        floating.set(req);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> outcome = new AtomicReference<>("unavailable");
        try {
            ui.showApprovalCard(req, result -> {
                outcome.set(result);
                latch.countDown();
            });
        } catch (Throwable t) {
            Log.e(TAG, "pairing card failed to show", t);
            return false;
        }
        try {
            // The card carries its own untouched/touched clocks and always
            // answers; this bound only guards a wedged UI.
            if (!latch.await(10, TimeUnit.MINUTES)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return "approved".equals(outcome.get());
    }

    private static boolean requestInApp(Context ctx, String name) {
        Pending mine = new Pending(name);
        if (!pending.compareAndSet(null, mine)) {
            // One pairing decision at a time.
            return false;
        }
        notifyPending(ctx, name);
        try {
            if (!mine.latch.await(IN_APP_WAIT_MS, TimeUnit.MILLISECONDS)) return false;
            return mine.approved;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            pending.compareAndSet(mine, null);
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
