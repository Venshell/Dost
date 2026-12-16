package com.dost.driver;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/**
 * Tiered keep-alive: the strategy follows the permission tier the user
 * chose, and only the privilege actually granted counts.
 * Tier 1 (accessibility): START_STICKY foreground service + system rebind
 * of the accessibility and notification-listener services (each revives
 * the bridge on connect) + BootReceiver + 1s restart alarm + 60s watchdog.
 * Tier 2 (Shizuku shell): watchdog tightens to 30s and the shell assists
 * revival (am start-foreground-service bypasses background-start limits).
 * Tier 3 (root uid 0): watchdog 15s, shell revival, plus root policy —
 * deviceidle whitelist, background appops allow, active standby bucket —
 * so am kill / vendor reclaim recovers in seconds.
 * Force-stop is user intent: nothing here bypasses it.
 */
public class KeepAlive extends BroadcastReceiver {
    private static final String TAG = "Dost";
    static final String ACTION_WATCHDOG = "com.dost.app.WATCHDOG";
    /** Chosen tier clamped to privilege actually granted right now. */
    static int effectiveTier(Context ctx) {
        int tier = Prefs.permissionTier(ctx);
        if (tier >= 3 && ShizukuShell.permissionGranted() && ShizukuShell.uid() == 0) return 3;
        if (tier >= 2 && ShizukuShell.permissionGranted()) return 2;
        return 1;
    }

    private static long intervalMs(Context ctx) {
        switch (effectiveTier(ctx)) {
            case 3: return 15_000L;
            case 2: return 30_000L;
            default: return 60_000L;
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean wasRunning = BridgeState.get().serviceRunning;
        Log.i(TAG, "watchdog tick tier=" + effectiveTier(context)
                + " running=" + wasRunning);
        BridgeService.ensureStarted(context);
        if (!wasRunning && effectiveTier(context) >= 2) shellRevive(context);
        schedule(context);
    }

    /** Shell/root revival: start the FGS from shell, past background limits. */
    private static void shellRevive(Context ctx) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                ShizukuShell.exec(app,
                        "am start-foreground-service -n "
                                + app.getPackageName() + "/com.dost.driver.BridgeService",
                        10_000, 4096);
            } catch (Throwable t) {
                Log.w(TAG, "shell revive failed: " + t.getClass().getSimpleName());
            }
        }, "dost-shell-revive").start();
    }

    /**
     * Applies the keep-alive policy for the effective tier. Called on
     * service start and whenever the user changes tier in onboarding or
     * settings, so the chosen level takes effect immediately. Tier 1 is
     * a no-op beyond scheduling; root means are never used below tier 3.
     */
    static void applyTierPolicy(Context ctx) {
        final Context app = ctx.getApplicationContext();
        schedule(app);
        int tier = effectiveTier(app);
        Log.i(TAG, "keepalive policy tier=" + tier);
        if (tier < 2) return;
        new Thread(() -> {
            String pkg = app.getPackageName();
            try {
                if (tier >= 3) {
                    ShizukuShell.exec(app,
                            "dumpsys deviceidle whitelist +" + pkg
                                    + "; cmd appops set " + pkg + " RUN_IN_BACKGROUND allow"
                                    + "; cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow"
                                    + "; am set-standby-bucket " + pkg + " active",
                            15_000, 4096);
                } else {
                    ShizukuShell.exec(app,
                            "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow",
                            10_000, 4096);
                }
            } catch (Throwable t) {
                Log.w(TAG, "keepalive policy failed: " + t.getClass().getSimpleName());
            }
        }, "dost-keepalive-policy").start();
    }

    static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(ctx, KeepAlive.class).setAction(ACTION_WATCHDOG);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 7, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            // Inexact: no exact-alarm permission, vendor friendly.
            long interval = intervalMs(ctx);
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + interval, interval, pi);
        } catch (RuntimeException e) {
            Log.w(TAG, "watchdog schedule failed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * One-shot restart ~1s out, armed from onTaskRemoved/onDestroy so a
     * swipe-away or system reclaim revives the bridge in seconds instead
     * of waiting for the watchdog. setAndAllowWhileIdle needs no
     * exact-alarm permission; outside doze it fires promptly.
     */
    static void scheduleSoon(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(ctx, KeepAlive.class).setAction(ACTION_WATCHDOG);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 8, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 1_000L, pi);
        } catch (RuntimeException e) {
            Log.w(TAG, "watchdog soon-schedule failed: " + e.getClass().getSimpleName());
        }
    }

    /** Battery-optimization exemption state for onboarding/settings rows. */
    static boolean batteryExempt(Context ctx) {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
    }

    /** One-tap exemption request intent (returns via onResume re-check). */
    static Intent batteryExemptionIntent(Context ctx) {
        return new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:" + ctx.getPackageName()));
    }
}
