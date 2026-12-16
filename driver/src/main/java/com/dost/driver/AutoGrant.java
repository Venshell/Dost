package com.dost.driver;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * One-tap self-grant for tier 2 (Shizuku shell) / tier 3 (root): the user
 * already approved the privileged backend, so Dost uses it to grant
 * itself the permissions onboarding would otherwise send the user
 * through system settings for, one by one.
 *
 * <p>Scope is strictly Dost's own package and components:
 * <ul>
 *   <li>runtime (dangerous) permissions declared in the manifest —
 *       {@code pm grant} (today: POST_NOTIFICATIONS);</li>
 *   <li>appops: SYSTEM_ALERT_WINDOW (floating ball), POST_NOTIFICATION,
 *       RUN_IN_BACKGROUND / RUN_ANY_IN_BACKGROUND;</li>
 *   <li>accessibility service + notification listener, by merging our
 *       component into the existing secure-settings lists — entries
 *       belonging to other apps are preserved verbatim, never replaced;</li>
 *   <li>battery-optimization whitelist ({@code dumpsys deviceidle}) and
 *       the active standby bucket.</li>
 * </ul>
 *
 * <p>What this deliberately cannot do: approve Shizuku/root itself (the
 * backend's own dialog), vendor autostart / background-popup switches
 * (ColorOS &amp; friends expose no shell API), and the default-assistant
 * role (a user-visible role change stays a manual settings action).
 * Those rows keep their manual path in onboarding.
 *
 * <p>Every action is audit-logged (logcat {@code audit auto_grant …} and
 * appended to {@code files/auto-grant-audit.log}). Blocking: call off
 * the main thread. Each step is independent — one failure does not stop
 * the rest, and the returned summary re-checks real grant state rather
 * than trusting exit codes.
 */
final class AutoGrant {
    private static final String TAG = "Dost";

    private AutoGrant() {
    }

    /** Runs all steps; returns a zh-CN summary for the UI. */
    static String run(Context ctx) {
        Context app = ctx.getApplicationContext();
        String pkg = app.getPackageName();
        int uid = ShizukuShell.uid();
        audit(app, "start tier=" + Prefs.permissionTier(app) + " backend_uid=" + uid);
        if (!ShizukuShell.permissionGranted()) {
            audit(app, "abort reason=shizuku_not_granted");
            return "Shizuku 尚未授权，批准后再自动授权。";
        }
        grantRuntimePermissions(app, pkg);
        step(app, "悬浮窗",
                "cmd appops set --uid " + pkg + " SYSTEM_ALERT_WINDOW allow",
                "cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow");
        step(app, "通知开关",
                "cmd appops set " + pkg + " POST_NOTIFICATION allow");
        enableAccessibility(app, pkg);
        enableNotificationListener(app, pkg);
        step(app, "电池优化白名单",
                "dumpsys deviceidle whitelist +" + pkg);
        step(app, "后台运行",
                "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow");
        step(app, "任意后台运行",
                "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow");
        step(app, "待机分组",
                "am set-standby-bucket " + pkg + " active");
        healNotificationBinding(app, pkg);
        healAccessibilityBinding(app, true);
        // Backend side of the optional vendor rows is covered above
        // (RUN_IN_BACKGROUND / RUN_ANY_IN_BACKGROUND / standby bucket /
        // overlay appop); mark them handled so they do not hang.
        Prefs.setOptionalHandled(app, Prefs.KEY_OPT_AUTOSTART_DONE);
        Prefs.setOptionalHandled(app, Prefs.KEY_OPT_BG_POPUP_DONE);
        KeepAlive.applyTierPolicy(app);

        // Honest summary from re-checked state, not exit codes.
        StringBuilder out = new StringBuilder();
        out.append(check("无障碍服务", DostHost.accessibilityOn(app)));
        // Granted-but-unbound (1) is NOT done: the row shows 去修复, so
        // the summary must not claim ✓ for it either.
        out.append(check("通知访问", DostHost.notificationState(app) == 2));
        out.append(check("悬浮窗", Settings.canDrawOverlays(app)));
        out.append(check("电池优化白名单", KeepAlive.batteryExempt(app)));
        out.append(check("通知权限",
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED));
        audit(app, "done " + out.toString().replace('\n', ' ').trim());
        return out.toString().trim();
    }

    /**
     * Granted-but-unbound listener: requestRebind alone is a no-op in
     * practice (it only undoes requestUnbind). Toggling the component
     * enabled state via shell is the programmatic equivalent of the
     * user flipping the settings switch off/on — grant storage is
     * separate, so access is not lost — and the system rebinds.
     */
    private static void healNotificationBinding(Context app, String pkg) {
        NotificationBridgeService.ensureBound(app);
        if (DostHost.notificationState(app) != 1) return;
        String component = pkg + "/" + NotificationBridgeService.class.getName();
        exec(app, "notification_rebind_off", "pm disable " + component);
        exec(app, "notification_rebind_on", "pm enable " + component);
        NotificationBridgeService.ensureBound(app);
        for (int i = 0; i < 10 && DostHost.notificationState(app) == 1; i++) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        audit(app, "notification_binding state=" + DostHost.notificationState(app));
    }

    // ------------------------------------------------ accessibility heal
    private static long a11yUnboundSinceMs;
    private static long a11yLastHealMs;

    /**
     * Accessibility keep-alive for tier 2/3 (user directive: 自启动并且
     * 保活). Two failure shapes after an overlay install on ColorOS:
     * the grant survives in {@code enabled_accessibility_services} but
     * the service is never rebound, or the grant itself is dropped and
     * accessibility simply shows as off. Either way
     * {@code PhoneAccessibilityService.instance} stays null — no
     * floating ball, no approval presenter, policy guard fail-closed
     * on every write tool.
     *
     * <p>The tier 2/3 user already approved the privileged backend and
     * auto-grant, so keep-alive re-grants and rebinds on its own:
     * merge our component back into the secure-settings list (other
     * apps' entries preserved verbatim); when the grant was present
     * but unbound, first write the list without our entry so the
     * system sees a real off→on transition and rebinds. One shell
     * chain, so the restore half survives even if this process dies
     * mid-heal.
     *
     * <p>Never {@code pm disable} the accessibility component (the
     * m3.15 stage 0): disabling it makes the system prune the grant
     * from {@code enabled_accessibility_services} — the heal itself
     * turned accessibility off, and with the grant gone the old code
     * returned early forever. The notification listener tolerates
     * component toggling because its grant lives in separate storage;
     * accessibility does not.
     *
     * <p>Throttled: first attempt after 5s unbound (the system may
     * still rebind on its own), then at most once per 30s while it
     * stays down. Tier 1 has no shell; the settings toggle remains
     * its path. Blocking: call off the main thread.
     */
    static void healAccessibilityBinding(Context ctx, boolean force) {
        Context app = ctx.getApplicationContext();
        if (PhoneAccessibilityService.instance != null) {
            a11yUnboundSinceMs = 0L;
            return;
        }
        if (Prefs.permissionTier(app) < 2) return; // tier 1: manual path
        if (!ShizukuShell.permissionGranted()) return; // no backend yet
        long now = SystemClock.elapsedRealtime();
        if (a11yUnboundSinceMs == 0L) a11yUnboundSinceMs = now;
        if (!force && (now - a11yUnboundSinceMs < 5_000L
                || now - a11yLastHealMs < 30_000L)) return;
        a11yLastHealMs = now;
        String pkg = app.getPackageName();
        String component = accessibilityComponent(app, pkg);
        boolean granted = DostHost.accessibilityOn(app);
        String current = Settings.Secure.getString(
                app.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String merged = mergeComponentList(current, component);
        if (merged == null) {
            audit(app, "accessibility_heal abort=unsafe_list_value");
            return;
        }
        audit(app, "accessibility_heal granted=" + granted
                + " component=" + component);
        StringBuilder chain = new StringBuilder();
        if (granted) {
            // Present but unbound: force an off→on transition.
            StringBuilder without = new StringBuilder();
            for (String entry : current.split(":")) {
                ComponentName cn = ComponentName.unflattenFromString(entry);
                if (cn != null && pkg.equals(cn.getPackageName())) continue;
                if (without.length() > 0) without.append(':');
                without.append(entry);
            }
            chain.append("settings put secure enabled_accessibility_services ")
                    .append(without.length() == 0 ? "''" : without.toString())
                    .append("; sleep 1; ");
        }
        chain.append("settings put secure enabled_accessibility_services ")
                .append(merged)
                .append("; settings put secure accessibility_enabled 1");
        exec(app, "accessibility_keepalive", chain.toString());
        for (int i = 0; i < 20 && PhoneAccessibilityService.instance == null; i++) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        boolean bound = PhoneAccessibilityService.instance != null;
        audit(app, "accessibility_binding bound=" + bound
                + " granted=" + DostHost.accessibilityOn(app));
        if (bound) a11yUnboundSinceMs = 0L;
    }

    private static String check(String label, boolean ok) {
        return label + (ok ? " ✓\n" : " ✗（需手动开启）\n");
    }

    /** pm grant every dangerous permission the manifest declares. */
    private static void grantRuntimePermissions(Context app, String pkg) {
        try {
            PackageManager pm = app.getPackageManager();
            PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            if (info.requestedPermissions == null) return;
            for (String perm : info.requestedPermissions) {
                PermissionInfo pi;
                try {
                    pi = pm.getPermissionInfo(perm, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    continue;
                }
                if ((pi.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                        != PermissionInfo.PROTECTION_DANGEROUS) continue;
                if (app.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
                    audit(app, "pm_grant perm=" + perm + " skipped=already_granted");
                    continue;
                }
                step(app, "运行时权限 " + perm,
                        "pm grant " + pkg + " " + perm);
            }
        } catch (Exception e) {
            audit(app, "pm_grant failed=" + e.getClass().getSimpleName());
        }
    }

    /**
     * Merges our accessibility component into
     * enabled_accessibility_services. The current list is read in-app and
     * written back with our entry appended; other apps' entries are
     * preserved verbatim. accessibility_enabled is set to 1 because the
     * list is non-empty afterwards (ours at minimum).
     */
    private static void enableAccessibility(Context app, String pkg) {
        String component = accessibilityComponent(app, pkg);
        String current = Settings.Secure.getString(
                app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String merged = mergeComponentList(current, component);
        if (merged == null) {
            audit(app, "accessibility abort=unsafe_list_value");
            return;
        }
        if (merged.equals(current)) {
            audit(app, "accessibility skipped=already_enabled");
        } else {
            step(app, "无障碍服务",
                    "settings put secure enabled_accessibility_services " + merged);
        }
        step(app, "无障碍总开关",
                "settings put secure accessibility_enabled 1");
    }

    /** Our accessibility service component, discovered from the manifest. */
    private static String accessibilityComponent(Context app, String pkg) {
        Intent intent = new Intent("android.accessibilityservice.AccessibilityService");
        intent.setPackage(pkg);
        List<ResolveInfo> resolved =
                app.getPackageManager().queryIntentServices(intent, 0);
        for (ResolveInfo ri : resolved) {
            ServiceInfo si = ri.serviceInfo;
            if (si != null && pkg.equals(si.packageName)) {
                return new ComponentName(pkg, si.name).flattenToString();
            }
        }
        return pkg + "/com.dost.app.DostAccessibilityService";
    }

    /**
     * Notification listener: prefer {@code cmd notification
     * allow_listener} (the system merges atomically); fall back to
     * merging enabled_notification_listeners ourselves, preserving
     * other apps' entries.
     */
    private static void enableNotificationListener(Context app, String pkg) {
        String component = new ComponentName(pkg, NotificationBridgeService.class.getName())
                .flattenToString();
        if (DostHost.notificationState(app) > 0) {
            audit(app, "notification_listener skipped=already_granted");
            return;
        }
        if (exec(app, "notification_listener",
                "cmd notification allow_listener " + component)) {
            return;
        }
        String current = Settings.Secure.getString(
                app.getContentResolver(), "enabled_notification_listeners");
        String merged = mergeComponentList(current, component);
        if (merged == null) {
            audit(app, "notification_listener abort=unsafe_list_value");
            return;
        }
        step(app, "通知访问",
                "settings put secure enabled_notification_listeners " + merged);
    }

    /**
     * Returns {@code current} with {@code component} appended (or
     * unchanged if already present), or null when the existing value
     * contains characters that are not safe to pass through {@code sh -c}
     * unquoted — in that case we refuse rather than risk mangling
     * another app's entry.
     */
    static String mergeComponentList(String current, String component) {
        if (!isShellSafe(component)) return null;
        if (current == null || current.isEmpty()) return component;
        if (!isShellSafe(current)) return null;
        for (String entry : current.split(":")) {
            ComponentName a = ComponentName.unflattenFromString(entry);
            ComponentName b = ComponentName.unflattenFromString(component);
            if (a != null && a.equals(b)) return current;
            if (entry.equals(component)) return current;
        }
        return current + ":" + component;
    }

    private static boolean isShellSafe(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '/' || c == ':' || c == '$';
            if (!ok) return false;
        }
        return !s.isEmpty();
    }

    /** Runs a step, trying fallbacks in order until one exits 0. */
    private static void step(Context app, String label,
                             String... commands) {
        for (String command : commands) {
            if (exec(app, label, command)) return;
        }
    }

    /** One audited shell action. Returns true on exit code 0. */
    private static boolean exec(Context app, String label, String command) {
        try {
            ShizukuShell.Result r = ShizukuShell.exec(app, command, 10_000, 4096);
            audit(app, "step=" + label + " cmd=" + command
                    + " exit=" + r.exitCode + (r.timedOut ? " timed_out" : ""));
            return !r.timedOut && r.exitCode == 0;
        } catch (Throwable t) {
            audit(app, "step=" + label + " cmd=" + command
                    + " failed=" + t.getClass().getSimpleName());
            return false;
        }
    }

    /** Audit trail: logcat + durable append-only file in app storage. */
    private static void audit(Context app, String event) {
        Log.i(TAG, "audit auto_grant " + event);
        try {
            File file = new File(app.getFilesDir(), "auto-grant-audit.log");
            String stamp = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
                    .format(new Date());
            try (FileWriter w = new FileWriter(file, true)) {
                w.write(stamp + " " + event + "\n");
            }
        } catch (Exception ignored) {
            // Logcat line above is the fallback record.
        }
    }
}
