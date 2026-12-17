package com.dost.driver;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Public facade over the driver for the app layer (M3 Compose shell).
 * {@link Prefs} and friends stay package-private; everything the UI needs
 * to read or flip goes through here so the assembly boundary is one file.
 * All methods are safe to call from the main thread: reads are
 * SharedPreferences / PackageManager queries, and the one blocking path
 * (emergency stop tearing the virtual display down) runs on its own
 * thread.
 */
public final class DostHost {
    private static final String TAG = "Dost";

    private DostHost() {
    }

    /** Point-in-time view of everything the shell renders. Plain fields, no live binding. */
    public static final class Snapshot {
        /** Permission tier: 1 accessibility, 2 Shizuku, 3 root. */
        public int tier;
        /** Approval mode: "ask" | "delegate" | "full" (see Prefs.APPROVAL_*). */
        public String approvalMode;
        /** Shell approval-card detail: "simple" (purpose only) | "detailed" (purpose + statement). */
        public String approvalDetailLevel;
        public boolean paused;
        /** Emergency stop locked in policy; recovery is manual (resumeFromEstop). */
        public boolean estopLocked;
        /** Floating ball master switch; off hides the ball entirely. */
        public boolean ballEnabled;
        /** Floating ball always shown vs active-only. */
        public boolean ballAlways;
        /** Eyes follow the finger (touch gaze). */
        public boolean ballGaze;
        /** Ball stays where released instead of snapping to the edge. */
        public boolean ballFreeMove;
        /** Built-in ball body colour (ARGB) and picker shape key. */
        public int ballColor;
        public String ballShape;
        /**
         * User-picked ball image in app-private storage ("" = none).
         * Priority: custom (while active) &gt; agent art &gt; built-in
         * colour/shape ball. Version busts preview caches on re-pick.
         */
        public String ballCustomImagePath = "";
        public long ballCustomImageVersion;
        public boolean ballCustomActive;
        /** Agent-uploaded ball art for preview ("" = none received). */
        public String ballAgentImagePath = "";
        public long ballAgentImageVersion;
        /** Edge glow / status label / agent cursor overlay. */
        public boolean showOverlay;
        public boolean shizukuEnabled;
        /** Our accessibility service is enabled in system settings. */
        public boolean accessibilityOn;
        /** The service is actually bound (instance live). Granted-but-unbound
         *  after an overlay install reads on=true, bound=false. */
        public boolean accessibilityBound;
        public boolean setupCompleted;
        /**
         * Dual-track overlay switch. Default false = existing View overlay.
         * True currently still runs the View overlay (the Compose overlay
         * has not landed yet); the state is readable/writable so the shell
         * can offer the toggle before the renderer swaps.
         */
        public boolean useComposeOverlay;
        /** Agent may run arbitrary shell commands (dost_shell). See Prefs.genericShell. */
        public boolean genericShell;
        /** 0 = notification access not granted, 1 = granted but listener not connected, 2 = connected. */
        public int notificationState;
        public String pairingCode;
        /** One-time pairing-link token for the connection prompt (15 min TTL). */
        public String pairingToken;
        /** Client name waiting on the in-app pairing dialog; empty when none. */
        public String pendingPairingName;
        public String hostname;
        /** Virtual display session is up (probe alive and display running). */
        public boolean virtualRunning;
        /** BridgeService (tsfunnel/Tailscale + Funnel) alive in this process. */
        public boolean serviceRunning;
        /** SYSTEM_ALERT_WINDOW granted (floating ball / preview / cards). */
        public boolean overlayGranted;
        public boolean shizukuBinderAlive;
        public boolean shizukuGranted;
        /** Shizuku server uid: 0 = root mode (tier 3), 2000 = shell, -1 unknown. */
        public int shizukuUid = -1;
        /** Tailscale login URL while the node waits for auth; empty otherwise. */
        public String authUrl;
        /** Node logged in (backend Running), even before Funnel is ready. */
        public boolean tsLoggedIn;
        public boolean funnelReady;
        public String mcpUrl;
        /** ACME certificate for the funnel hostname still being provisioned. */
        public boolean certProvisioning;
        /** Non-empty while Funnel/MagicDNS/HTTPS is not enabled for the tailnet. */
        public String setupError;
        /** Battery-optimization whitelist granted. */
        public boolean batteryExempt;
        /** Optional vendor rows already handled (see Prefs keys). */
        public boolean autostartHandled;
        public boolean bgPopupHandled;
        /** Paired clients holding a token, as reported by tsfunnel; -1 unknown. */
        public int clientCount = -1;
        /** Those clients' display names, comma separated. */
        public String clientNames = "";
        /** Wall clock ms of the last agent tool call this process, 0 if none. */
        public long lastAgentCallAtMs;
        public String lastAgentName = "";
    }

    public static Snapshot snapshot(Context ctx) {
        Context app = ctx.getApplicationContext();
        // Keep BridgeState's Tailscale health fresh while the shell is on
        // screen: login completion must show up without waiting for the
        // service's 5-minute sync. Throttled inside pollControl.
        if (BridgeState.get().serviceRunning) ControlClient.pollControl(app);
        Snapshot s = new Snapshot();
        s.tier = Prefs.permissionTier(app);
        s.approvalMode = Prefs.approvalMode(app);
        s.approvalDetailLevel = Prefs.approvalDetailLevel(app);
        s.paused = Prefs.isPaused(app);
        GuardWiring wiring = GuardWiring.peek();
        s.estopLocked = wiring != null && wiring.estopLocked();
        s.ballEnabled = Prefs.ballEnabled(app);
        s.ballAlways = Prefs.ballAlwaysShow(app);
        s.ballGaze = Prefs.ballGazeEnabled(app);
        s.ballFreeMove = Prefs.ballFreeMove(app);
        s.ballColor = Prefs.ballColor(app);
        s.ballShape = Prefs.ballShape(app);
        java.io.File custom = BallIconStore.customFile(app);
        if (custom != null) {
            s.ballCustomImagePath = custom.getAbsolutePath();
            s.ballCustomImageVersion = custom.lastModified() * 31 + custom.length();
            s.ballCustomActive = Prefs.ballIconManual(app);
        }
        java.io.File agent = BallIconStore.agentPreviewFile(app);
        if (agent != null) {
            s.ballAgentImagePath = agent.getAbsolutePath();
            s.ballAgentImageVersion = agent.lastModified() * 31 + agent.length();
        }
        s.showOverlay = Prefs.showOverlayEnabled(app);
        s.shizukuEnabled = Prefs.shizukuEnabled(app);
        s.accessibilityOn = accessibilityOn(app);
        s.accessibilityBound = PhoneAccessibilityService.instance != null;
        s.setupCompleted = Prefs.setupCompleted(app);
        s.useComposeOverlay = Prefs.useComposeOverlay(app);
        s.genericShell = Prefs.genericShell(app);
        s.notificationState = notificationState(app);
        s.pairingCode = Prefs.getPairingCode(app);
        s.pairingToken = Prefs.getPairingLinkToken(app);
        s.pendingPairingName = PairingApproval.pendingClientName();
        s.hostname = Prefs.hostname(app);
        VirtualDisplayClient vd = VirtualDisplayClient.get();
        s.virtualRunning = vd.isAlive() && vd.wasDisplayRunning();
        BridgeState bs = BridgeState.get();
        s.serviceRunning = bs.serviceRunning;
        s.authUrl = bs.authUrl;
        s.tsLoggedIn = bs.funnelReady
                || ("Running".equals(bs.tsBackendState) && bs.tsOnline && !bs.tsKeyExpired);
        s.funnelReady = bs.funnelReady;
        s.mcpUrl = bs.mcpUrl;
        s.certProvisioning = bs.certProvisioning;
        s.setupError = bs.setupError;
        s.overlayGranted = Settings.canDrawOverlays(app);
        s.shizukuBinderAlive = ShizukuShell.binderAlive();
        s.shizukuGranted = ShizukuShell.permissionGranted();
        s.shizukuUid = ShizukuShell.uid();
        s.batteryExempt = KeepAlive.batteryExempt(app);
        s.autostartHandled = Prefs.optionalHandled(app, Prefs.KEY_OPT_AUTOSTART_DONE);
        s.bgPopupHandled = Prefs.optionalHandled(app, Prefs.KEY_OPT_BG_POPUP_DONE);
        s.clientCount = bs.clientCount;
        s.clientNames = bs.clientNames;
        s.lastAgentCallAtMs = GuardWiring.lastAgentCallAtMs();
        s.lastAgentName = GuardWiring.lastAgentName();
        return s;
    }

    /**
     * Starts BridgeService if it is not running: tsfunnel (Tailscale login
     * state + Funnel) lives there, so opening the app must bring it up —
     * the legacy MainActivity did this in onCreate/onResume and the
     * Compose shell must too, or an overlay install leaves the node
     * offline with no way to pair. Safe to call repeatedly.
     */
    public static void ensureServiceStarted(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (!BridgeState.get().serviceRunning) BridgeService.ensureStarted(app);
        BridgeService.refreshPowerAndDataState(app);
        BridgeService.refreshAlertNotification(app);
    }

    /** Triggers Shizuku's own permission dialog (tier 2/3 grant). No-op when Shizuku is not running. */
    public static void requestShizukuPermission() {
        ShizukuShell.requestPermission();
    }

    /**
     * Tier 2/3 one-tap self-grant: with the Shizuku/root backend already
     * approved, grant Dost's own runtime permissions, appops,
     * accessibility + notification-listener entries and battery
     * whitelist via shell, instead of sending the user through system
     * settings row by row. Blocking (shell round-trips) — call off the
     * main thread. Returns a zh-CN per-item summary from re-checked
     * state. See {@link AutoGrant} for scope and what stays manual.
     */
    public static String autoGrant(Context ctx) {
        return AutoGrant.run(ctx);
    }

    /** In-app pairing dialog decision (no-overlay fallback). */
    public static void decidePairing(boolean approved) {
        PairingApproval.decide(approved);
    }

    // ------------------------------------------------------------- setters

    /** Records the tier; tier >= 2 also turns the Shizuku backend switch on (Prefs semantics). */
    public static void setTier(Context ctx, int tier) {
        Context app = ctx.getApplicationContext();
        Prefs.setPermissionTier(app, tier);
        // Keep-alive strategy follows the chosen tier immediately.
        KeepAlive.applyTierPolicy(app);
    }

    /** "ask" | "delegate" | "full"; unknown values read back as "ask". */
    public static void setApprovalMode(Context ctx, String mode) {
        Prefs.setApprovalMode(ctx.getApplicationContext(), mode);
    }

    /** "simple" | "detailed" shell approval-card detail level. */
    public static void setApprovalDetailLevel(Context ctx, String level) {
        Prefs.setApprovalDetailLevel(ctx.getApplicationContext(), level);
    }

    /**
     * Kill switch. Unpausing is also the manual recovery from an
     * emergency stop: it asks the policy to resume (its 3 s cooldown
     * still applies, so an unpause inside the cooldown leaves the policy
     * locked until the next unpause or a fresh client session).
     */
    public static void setPaused(Context ctx, boolean paused) {
        if (!paused && !resumeFromEstop(ctx)) {
            // Inside the estop cooldown: stay paused rather than
            // unpausing into a still-locked policy with no visible state.
            Log.i(TAG, "unpause held: estop cooldown");
            return;
        }
        BridgeService.setPaused(ctx, paused);
    }

    /**
     * Manual emergency-stop recovery (Home button / ball single tap).
     * False while the 3 s cooldown runs; caller keeps the paused state
     * and the UI keeps showing the locked banner with this entry point.
     */
    public static boolean resumeFromEstop(Context ctx) {
        GuardWiring wiring = GuardWiring.peek();
        if (wiring == null || !wiring.estopLocked()) return true;
        boolean resumed = wiring.policy.resume();
        Log.i(TAG, "estop manual resume: " + resumed);
        if (resumed) BridgeService.setPaused(ctx, false);
        return resumed;
    }

    public static void setBallEnabled(Context ctx, boolean enabled) {
        Prefs.setBallEnabled(ctx.getApplicationContext(), enabled);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    public static void setBallAlways(Context ctx, boolean always) {
        Prefs.setBallAlwaysShow(ctx.getApplicationContext(), always);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    /** Optional vendor row handled ("autostart" / "bg_popup"). */
    public static void markOptionalHandled(Context ctx, String which) {
        Prefs.setOptionalHandled(ctx.getApplicationContext(),
                "bg_popup".equals(which)
                        ? Prefs.KEY_OPT_BG_POPUP_DONE
                        : Prefs.KEY_OPT_AUTOSTART_DONE);
    }

    public static void setBallGaze(Context ctx, boolean enabled) {
        Prefs.setBallGazeEnabled(ctx.getApplicationContext(), enabled);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    public static void setBallFreeMove(Context ctx, boolean enabled) {
        Prefs.setBallFreeMove(ctx.getApplicationContext(), enabled);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    public static void setBallColor(Context ctx, int argb) {
        Prefs.setBallColor(ctx.getApplicationContext(), argb);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    public static void setBallShape(Context ctx, String shape) {
        Prefs.setBallShape(ctx.getApplicationContext(), shape);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    /**
     * Stores a user-picked ball image in app-private storage and makes
     * it the active source (ahead of agent art). Blocking IO — call off
     * the main thread. False leaves the previous image untouched.
     */
    public static boolean saveBallCustomImage(Context ctx, java.io.InputStream in) {
        return BallIconStore.saveCustom(ctx.getApplicationContext(), in);
    }

    /** Switches the ball source to/from the retained user pick. */
    public static void setBallCustomActive(Context ctx, boolean active) {
        BallIconStore.setCustomActive(ctx.getApplicationContext(), active);
    }

    /** Deletes the user pick; agent art (if any) or the default ball shows. */
    public static void clearBallCustomImage(Context ctx) {
        BallIconStore.clearCustom(ctx.getApplicationContext());
    }

    /** Colour + shape back to the default black circle. */
    public static void resetBallAppearance(Context ctx) {
        Context app = ctx.getApplicationContext();
        Prefs.setBallColor(app, Prefs.DEFAULT_BALL_COLOR);
        Prefs.setBallShape(app, Prefs.BALL_SHAPE_CIRCLE);
        PhoneAccessibilityService.applyFloatingBallPrefs();
    }

    public static void setShowOverlay(Context ctx, boolean enabled) {
        Prefs.setShowOverlay(ctx.getApplicationContext(), enabled);
    }

    /** See {@link Snapshot#useComposeOverlay}: state only until the Compose overlay lands. */
    public static void setUseComposeOverlay(Context ctx, boolean enabled) {
        Prefs.setUseComposeOverlay(ctx.getApplicationContext(), enabled);
    }

    public static void setGenericShell(Context ctx, boolean enabled) {
        Prefs.setGenericShell(ctx.getApplicationContext(), enabled);
    }

    public static void setSetupCompleted(Context ctx, boolean completed) {
        Prefs.setSetupCompleted(ctx.getApplicationContext(), completed);
    }

    // -------------------------------------------------------- emergency stop

    /**
     * Emergency stop, from any trigger (ball triple-tap, volume-key
     * double-tap, shell UI): pause at once (the pref gates RPC
     * immediately), then on a background thread clear the approval queue
     * and lock the policy, and destroy the virtual display. The display
     * teardown can block for seconds on a wedged probe, so it never runs
     * on the caller's thread; the pause and the policy lock are what the
     * user feels, and both land before teardown finishes. Recovery is
     * manual only, via {@link #setPaused} false.
     */
    public static void emergencyStop(Context ctx) {
        final Context app = ctx.getApplicationContext();
        BridgeService.setPaused(app, true);
        // A waiting pairing card must not mint a token during estop.
        PairingApproval.cancelPending();
        Log.w(TAG, "emergency stop");
        Thread t = new Thread(() -> {
            GuardWiring wiring = GuardWiring.peek();
            if (wiring != null) {
                try {
                    // Dismisses pending cards and destroys the virtual
                    // display the policy is tracking.
                    wiring.policy.emergencyStop();
                } catch (Throwable e) {
                    Log.e(TAG, "policy emergencyStop failed", e);
                }
            }
            // A display the policy never tracked (created before the
            // wiring existed, or no wiring at all) still has to die.
            VirtualDisplayClient vd = VirtualDisplayClient.get();
            if (vd.wasDisplayRunning()) {
                try {
                    vd.stop("emergency_stop");
                } catch (Exception ignored) {
                    // Probe already gone; noteDisplayStopped settles state.
                }
                vd.noteDisplayStopped();
            }
        }, "dost-estop");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------- sensitive list

    /**
     * User-set per-package sensitive modes (pkg -> "ALWAYS_ASK" |
     * "FORBIDDEN"). Packages not in the map follow the global policy
     * ("FOLLOW"). Persisted in dost_prefs under sensitive_modes_json.
     */
    public static Map<String, String> sensitiveModes(Context ctx) {
        return Prefs.sensitiveModes(ctx.getApplicationContext());
    }

    /** mode: "FOLLOW" (removes the entry) | "ALWAYS_ASK" | "FORBIDDEN". */
    public static void setSensitiveMode(Context ctx, String pkg, String mode) {
        Prefs.setSensitiveMode(ctx.getApplicationContext(), pkg, mode);
    }

    /**
     * Apps with a launcher entry, as [label, package] pairs sorted by
     * label. One row per package even if it exposes several launcher
     * activities. QUERY_ALL_PACKAGES is declared by the app manifest.
     */
    public static List<String[]> installedApps(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(main, 0);
        Map<String, String> byPackage = new java.util.LinkedHashMap<>();
        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || byPackage.containsKey(pkg)) continue;
            CharSequence label = ri.loadLabel(pm);
            byPackage.put(pkg, label == null ? pkg : label.toString());
        }
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, String> e : byPackage.entrySet()) {
            out.add(new String[] {e.getValue(), e.getKey()});
        }
        out.sort(Comparator
                .comparing((String[] row) -> row[0], String.CASE_INSENSITIVE_ORDER)
                .thenComparing(row -> row[1]));
        return out;
    }

    // ------------------------------------------------------------ state probes

    /**
     * 0 = notification access not granted, 1 = granted but the listener
     * service is not connected yet (e.g. right after an app update),
     * 2 = granted and connected.
     */
    public static int notificationState(Context ctx) {
        if (!NotificationBridgeService.isGranted(ctx)) return 0;
        return NotificationBridgeService.instance != null ? 2 : 1;
    }

    /**
     * Whether our accessibility service is enabled, read from
     * Settings.Secure. The manifest component lives in the app layer
     * (a thin subclass of PhoneAccessibilityService), which the driver
     * cannot reference, so any enabled accessibility service in our own
     * package counts — there is exactly one.
     */
    public static boolean accessibilityOn(Context ctx) {
        String enabled = Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        String own = ctx.getPackageName();
        for (String flat : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(flat);
            if (cn != null && own.equals(cn.getPackageName())) return true;
        }
        return false;
    }

    /** NotificationManager grant check, shared with NotificationBridgeService. */
    static boolean notificationAccessGranted(Context ctx) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        return nm.isNotificationListenerAccessGranted(
                new ComponentName(ctx, NotificationBridgeService.class));
    }
}
