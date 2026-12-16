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
 * Tier 2 (Shizuku shell): watchdog tightens to 15s, the shell assists
 * revival (am start-foreground-service bypasses background-start limits)
 * and applies the full policy below — shell uid can set all of it.
 * Tier 3 (root uid 0): same, plus the bridge holds a partial wake lock
 * (tier 2 too) so doze cannot freeze the funnel child.
 * Policy: deviceidle whitelist, background appops allow, active standby
 * bucket — so am kill / vendor reclaim recovers in seconds.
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
        return effectiveTier(ctx) >= 2 ? 15_000L : 60_000L;
    }

    /** Last tier-policy application (process-local; death resets it). */
    private static volatile long lastPolicyApplyMs = 0L;

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean wasRunning = BridgeState.get().serviceRunning;
        int tier = effectiveTier(context);
        Log.i(TAG, "watchdog tick tier=" + tier + " running=" + wasRunning);
        BridgeService.ensureStarted(context);
        if (!wasRunning && tier >= 2) shellRevive(context);
        // Vendor reclaim sometimes strips the whitelist/appops behind our
        // back; re-assert the policy periodically (and on the first tick
        // after a process revival, when the static timestamp reset).
        if (tier >= 2 && SystemClock.elapsedRealtime() - lastPolicyApplyMs > 600_000L) {
            applyTierPolicy(context);
        }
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
        lastPolicyApplyMs = SystemClock.elapsedRealtime();
        new Thread(() -> {
            String pkg = app.getPackageName();
            try {
                // Shell uid (tier 2) can set every one of these; root
                // (tier 3) is not required. The deviceidle whitelist is
                // the load-bearing one: it exempts the app from doze
                // freezing and from the allowWhileIdle alarm quota.
                ShizukuShell.exec(app,
                        "dumpsys deviceidle whitelist +" + pkg
                                + "; cmd appops set " + pkg + " RUN_IN_BACKGROUND allow"
                                + "; cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow"
                                + "; am set-standby-bucket " + pkg + " active",
                        15_000, 4096);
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
            // One-shot allowWhileIdle chain, re-armed on every tick:
            // setInexactRepeating is batched and deferred for minutes by
            // doze and ColorOS, which is exactly when revival matters.
            // No exact-alarm permission needed; the tier 2/3 deviceidle
            // whitelist lifts the while-idle quota.
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + intervalMs(ctx), pi);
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
