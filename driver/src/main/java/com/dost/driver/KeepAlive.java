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
 * Aggressive keep-alive (plan §5, tightened in m2.3). Anchors, in order
 * of strength: START_STICKY foreground service, system rebind of the
 * accessibility and notification-listener services (each revives the
 * bridge on connect), BootReceiver, a one-shot alarm ~1s after task
 * removal / service destroy, and this 60s inexact watchdog as the last
 * resort. Force-stop is user intent: alarms do not fire after force-stop
 * and nothing here bypasses it.
 */
public class KeepAlive extends BroadcastReceiver {
    private static final String TAG = "Dost";
    static final String ACTION_WATCHDOG = "com.dost.app.WATCHDOG";
    private static final long INTERVAL_MS = 60_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i(TAG, "watchdog tick; ensuring bridge");
        BridgeService.ensureStarted(context);
        schedule(context);
    }

    static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(ctx, KeepAlive.class).setAction(ACTION_WATCHDOG);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 7, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            // Inexact: no exact-alarm permission, vendor friendly.
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL_MS, INTERVAL_MS, pi);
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
