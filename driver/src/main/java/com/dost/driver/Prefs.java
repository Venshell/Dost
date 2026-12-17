package com.dost.driver;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * What the user has set, as it is kept in SharedPreferences, and the values
 * among it that must never be read off Dost's own screen.
 */
final class Prefs {
    private static final String TAG = "Dost";

    public static final String PREFS = "dost_prefs";
    public static final String KEY_HOSTNAME = "ts_hostname";
    public static final String KEY_AUTHKEY = "ts_authkey";
    public static final String KEY_PAIRING_CODE = "pairing_code";
    /** Kill switch: while true, nothing remote reaches the phone. Survives restarts. */
    public static final String KEY_PAUSED = "paused";
    /** Sensitive App Guard, on unless the user turns it off. */
    public static final String KEY_SENSITIVE_GUARD = "sensitive_guard";
    /** On-screen edge glow, status label and agent cursor while an agent controls the phone, on by default. */
    public static final String KEY_SHOW_OVERLAY = "show_overlay";
    private static final String KEY_KEEP_SCREEN_ON = "keep_screen_on";
    /** Optional Shizuku shell backend, off unless the user enables it in Settings. */
    public static final String KEY_SHIZUKU_ENABLED = "shizuku_enabled";
    /**
     * Permission tier chosen on the setup page / in Settings: 1 accessibility
     * only (upstream behaviour), 2 Shizuku, 3 root. Tier >= 2 implies the
     * Shizuku backend switch; the switch itself stays the runtime gate so
     * existing pairings and the requireReady checks keep working unchanged.
     */
    public static final String KEY_PERMISSION_TIER = "permission_tier";
    /** Approval-card mode: ask (default), delegate, or full. See ApprovalGate. */
    public static final String KEY_APPROVAL_MODE = "approval_mode";
    public static final String APPROVAL_ASK = "ask";
    public static final String APPROVAL_DELEGATE = "delegate";
    public static final String APPROVAL_FULL = "full";
    /**
     * Approval-card detail level for shell cards: {@link #APPROVAL_DETAIL_SIMPLE}
     * shows only the plain-language purpose, {@link #APPROVAL_DETAIL_DETAILED}
     * also shows the raw command statement. Chosen in onboarding, changeable
     * in Settings. Unset reads detailed so existing installs keep seeing the
     * statement until the user picks simple.
     */
    public static final String KEY_APPROVAL_DETAIL = "approval_detail_level";
    public static final String APPROVAL_DETAIL_SIMPLE = "simple";
    public static final String APPROVAL_DETAIL_DETAILED = "detailed";
    /** Floating ball: diameter in dp, opacity 30..100, always-show vs active-only. */
    public static final String KEY_BALL_SIZE_DP = "ball_size_dp";
    public static final String KEY_BALL_ALPHA = "ball_alpha";
    public static final String KEY_BALL_ALWAYS = "ball_always";
    /** Master floating-ball switch (default on); off hides the ball entirely. */
    public static final String KEY_BALL_ENABLED = "ball_enabled";
    /** Eyes follow the finger (default on); off stops the touch-gaze stream. */
    public static final String KEY_BALL_GAZE = "ball_gaze";
    /** Free move (default off): release leaves the ball where it is instead
     *  of snapping to the nearest edge. */
    public static final String KEY_BALL_FREE_MOVE = "ball_free_move";
    /** Last settled ball position in px (both modes); absent = never dragged. */
    public static final String KEY_BALL_X = "ball_x";
    public static final String KEY_BALL_Y = "ball_y";
    /** Optional vendor rows (autostart / background popup) have no
     *  reliable detection API; once the user has been sent to the
     *  vendor page (or tier 2/3 auto-grant covered the backend side)
     *  the row is marked handled instead of hanging forever. */
    public static final String KEY_OPT_AUTOSTART_DONE = "opt_autostart_done";
    public static final String KEY_OPT_BG_POPUP_DONE = "opt_bg_popup_done";
    /** Retained user-picked ball image (manual.* in filesDir/ball/), empty = none. */
    public static final String KEY_BALL_ICON = "ball_icon";
    /**
     * The user pick is the active source and wins over agent uploads.
     * Off = agent art if present, else the built-in ball; the picked
     * file is kept so switching back needs no re-pick. See BallIconStore.
     */
    public static final String KEY_BALL_ICON_MANUAL = "ball_icon_manual";
    /** How the MCP endpoint is served: {@link #MODE_FUNNEL} (default) or {@link #MODE_TAILNET}. */
    public static final String KEY_NETWORK_MODE = "network_mode";
    public static final String MODE_FUNNEL = "funnel";
    public static final String MODE_TAILNET = "tailnet";
    /** Where new notifications are pushed. Empty means the webhook is off. */
    public static final String KEY_WEBHOOK_URL = "webhook_url";
    /** Optional HMAC-SHA256 signing secret for webhook bodies. */
    public static final String KEY_WEBHOOK_SECRET = "webhook_secret";
    /** Optional comma-separated package filter; empty pushes every app the guard allows. */
    public static final String KEY_WEBHOOK_PACKAGES = "webhook_packages";
    /**
     * Custom relay transport (fork-only): the phone dials out over WebSocket
     * to a user-run relay instead of (or alongside) Tailscale Funnel. The
     * device id and key are generated here; the key is a transport-layer
     * credential only and is redacted from Dost's own screen like the
     * webhook secret. OAuth pairing is unchanged.
     */
    public static final String KEY_RELAY_ENABLED = "relay_enabled";
    public static final String KEY_RELAY_BASE = "relay_base";
    public static final String KEY_RELAY_DEVICE_ID = "relay_device_id";
    public static final String KEY_RELAY_DEVICE_KEY = "relay_device_key";
    /** Built-in expression ball (fallback layer 3): body shape and colour. */
    public static final String KEY_BALL_SHAPE = "ball_shape";
    public static final String KEY_BALL_COLOR = "ball_color";
    /** Legacy shape values (pre-m3.25 picker); read back normalized below. */
    public static final String BALL_SHAPE_ROUND = "round";
    public static final String BALL_SHAPE_SQUIRCLE = "squircle";
    public static final String BALL_SHAPE_BLOB = "blob";
    /** The 8 picker shapes. Default is the plain circle. */
    public static final String BALL_SHAPE_CIRCLE = "circle";
    public static final String BALL_SHAPE_FLAT = "flat";
    public static final String BALL_SHAPE_ROUNDED_SQUARE = "rounded_square";
    public static final String BALL_SHAPE_CAPSULE = "capsule";
    public static final String BALL_SHAPE_TRIANGLE = "triangle";
    public static final String BALL_SHAPE_HEXAGON = "hexagon";
    public static final String BALL_SHAPE_CLOUD = "cloud";
    public static final String BALL_SHAPE_TEARDROP = "teardrop";
    public static final int DEFAULT_BALL_COLOR = 0xFF0A0A0C;
    public static final String DEFAULT_HOSTNAME = "dost";
    /** Set by MainActivity once the initial 5-step setup has completed at least once. */
    public static final String KEY_SETUP_COMPLETED = "setup_completed_once";
    /**
     * Dual-track overlay switch (M3): false (default) = the existing View
     * overlay (FloatingUi); true = Compose overlay once it lands. Until
     * then the flag is only readable/writable state and the View overlay
     * keeps running either way.
     */
    public static final String KEY_USE_COMPOSE_OVERLAY = "use_compose_overlay";
    /**
     * Generic shell (dost_shell) opt-in, spec default off. Unset means the
     * user never touched the switch: existing Shizuku users are
     * grandfathered (treated as on) so an update does not silently break
     * their shell; once explicitly set, the stored value wins. See
     * {@link #genericShell(Context)}.
     */
    public static final String KEY_GENERIC_SHELL = "generic_shell";
    /** Per-package sensitive modes as a JSON object: pkg -> ALWAYS_ASK | FORBIDDEN. */
    public static final String KEY_SENSITIVE_MODES = "sensitive_modes_json";
    public static final String SENSITIVE_FOLLOW = "FOLLOW";
    public static final String SENSITIVE_ALWAYS_ASK = "ALWAYS_ASK";
    public static final String SENSITIVE_FORBIDDEN = "FORBIDDEN";
    static final String KEY_LAST_EXIT_TS = "last_seen_exit_ts";
    private static volatile Pattern pairingCodePattern;
    /** The saved webhook URL and signing secret, blanked out of Dost's own screen like the code. */
    private static volatile String[] webhookRedactions = new String[0];

    /** The 6-digit code a client must enter on the OAuth consent page. Created on first use. */
    public static String getPairingCode(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String code = sp.getString(KEY_PAIRING_CODE, "");
            if (code.length() != 6) {
                code = newPairingCode();
                sp.edit().putString(KEY_PAIRING_CODE, code).apply();
            }
            rememberForRedaction(code);
            return code;
        }
    }

    /** Replaces the pairing code. tsfunnel reads it per approval, so this needs no restart. */
    public static String rotatePairingCode(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String code = newPairingCode();
            sp.edit().putString(KEY_PAIRING_CODE, code).apply();
            rememberForRedaction(code);
            return code;
        }
    }

    private static String newPairingCode() {
        return String.format(Locale.US, "%06d", new SecureRandom().nextInt(1_000_000));
    }

    // ------------------------------------------------------ pairing link
    // The connection prompt carries a one-time pairing link instead of
    // asking the user to click through a device-flow verification page:
    // the agent opens /pair?t=<token>, the phone shows an approval card,
    // and only an approval mints tokens. The link token is single-use
    // (rotated on approval) and short-lived, so a leaked prompt goes
    // stale on its own; the card is still the real gate.
    private static final String KEY_PAIR_LINK_TOKEN = "pair_link_token";
    private static final String KEY_PAIR_LINK_EXPIRES = "pair_link_expires";
    static final long PAIR_LINK_TTL_MS = 15 * 60_000L;

    /** Current pairing-link token, minted (or reminted) when expired. */
    public static String getPairingLinkToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String token = sp.getString(KEY_PAIR_LINK_TOKEN, "");
            long expires = sp.getLong(KEY_PAIR_LINK_EXPIRES, 0L);
            if (token.length() < 32 || System.currentTimeMillis() >= expires) {
                token = newPairingLinkToken();
                sp.edit().putString(KEY_PAIR_LINK_TOKEN, token)
                        .putLong(KEY_PAIR_LINK_EXPIRES,
                                System.currentTimeMillis() + PAIR_LINK_TTL_MS)
                        .apply();
            }
            pairLinkTokenForRedaction = token;
            return token;
        }
    }

    /** Constant-time check of a presented pairing-link token. */
    public static boolean validPairingLinkToken(Context ctx, String presented) {
        if (presented == null || presented.isEmpty()) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String token = sp.getString(KEY_PAIR_LINK_TOKEN, "");
            long expires = sp.getLong(KEY_PAIR_LINK_EXPIRES, 0L);
            if (token.isEmpty() || System.currentTimeMillis() >= expires) return false;
            return java.security.MessageDigest.isEqual(
                    token.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    presented.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** Burns the current link token after a successful pairing. */
    public static void rotatePairingLinkToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            sp.edit().putString(KEY_PAIR_LINK_TOKEN, newPairingLinkToken())
                    .putLong(KEY_PAIR_LINK_EXPIRES,
                            System.currentTimeMillis() + PAIR_LINK_TTL_MS)
                    .apply();
        }
    }

    private static String newPairingLinkToken() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        return android.util.Base64.encodeToString(b,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP
                        | android.util.Base64.NO_PADDING);
    }

    /**
     * Every caller that can put the code on screen gets it from the two
     * methods above, so the pattern is always in place before the code is.
     */
    private static void rememberForRedaction(String code) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            // Digits may be grouped or spaced out on screen ("123 456").
            if (i > 0) re.append("[\\s\\p{Z}\\p{Pd}._]*");
            re.append(code.charAt(i));
        }
        pairingCodePattern = Pattern.compile(re.toString());
    }

    /**
     * Blanks the pairing code out of text read from Dost's own screen. A
     * remote client that could read the code could pass it on and let someone
     * else pair, so no tool result may ever contain it.
     */
    public static String redactPairingCode(String s) {
        Pattern p = pairingCodePattern;
        if (p == null || s == null || s.isEmpty()) return s;
        return p.matcher(s).replaceAll("[hidden]");
    }

    /**
     * Everything that must not be read off Dost's own screen: the pairing
     * code, and the webhook URL and signing secret. A webhook URL often carries
     * a token of its own, and the secret lets its holder forge deliveries.
     */
    /** Current pairing-link token, remembered for redaction (audit S-C1). */
    private static volatile String pairLinkTokenForRedaction = "";
    private static final java.util.regex.Pattern PAIR_LINK_PATTERN =
            java.util.regex.Pattern.compile("(/pair\\?t=)[A-Za-z0-9_\\-]{16,}");

    public static String redactOwnSecrets(String s) {
        if (s == null || s.isEmpty()) return s;
        for (String secret : webhookRedactions) {
            if (s.contains(secret)) s = s.replace(secret, "[hidden]");
        }
        String tok = pairLinkTokenForRedaction;
        if (!tok.isEmpty() && s.contains(tok)) s = s.replace(tok, "[hidden]");
        s = PAIR_LINK_PATTERN.matcher(s).replaceAll("$1[hidden]");
        return redactPairingCode(redactRelayKey(s));
    }

    public static String networkMode(Context ctx) {
        String mode = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NETWORK_MODE, MODE_FUNNEL);
        return MODE_TAILNET.equals(mode) ? MODE_TAILNET : MODE_FUNNEL;
    }

    public static boolean isPaused(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAUSED, false);
    }

    public static boolean sensitiveGuardEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SENSITIVE_GUARD, true);
    }

    public static void setSensitiveGuard(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SENSITIVE_GUARD, enabled).apply();
        Log.i(TAG, "sensitive_guard=" + enabled);
    }

    public static boolean showOverlayEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_OVERLAY, true);
    }

    public static void setShowOverlay(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOW_OVERLAY, enabled).apply();
        Log.i(TAG, "show_overlay=" + enabled);
        if (!enabled) PhoneAccessibilityService.hideOverlayNow();
    }

    public static boolean shizukuEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SHIZUKU_ENABLED, false);
    }

    public static void setShizukuEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHIZUKU_ENABLED, enabled).apply();
        Log.i(TAG, "shizuku_enabled=" + enabled);
    }

    /** 1, 2 or 3; defaults from the legacy Shizuku switch so old installs keep their tier. */
    public static int permissionTier(Context ctx) {
        int tier = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_PERMISSION_TIER, 0);
        if (tier < 1 || tier > 3) return shizukuEnabled(ctx) ? 2 : 1;
        return tier;
    }

    /**
     * Records the tier and keeps the legacy switch in sync (tier >= 2 turns
     * the backend on). Downgrading never tears down a running virtual
     * display; it only stops new privileged sessions from starting.
     */
    public static void setPermissionTier(Context ctx, int tier) {
        int clamped = Math.max(1, Math.min(3, tier));
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_PERMISSION_TIER, clamped).apply();
        setShizukuEnabled(ctx, clamped >= 2);
        Log.i(TAG, "permission_tier=" + clamped);
    }

    public static String approvalMode(Context ctx) {
        // Default is delegate/BALANCED, matching the UI badge (audit A-C1:
        // unset used to read as ask while onboarding called delegate the
        // default, so the two disagreed until the user picked something).
        String mode = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_APPROVAL_MODE, APPROVAL_DELEGATE);
        return APPROVAL_ASK.equals(mode) || APPROVAL_FULL.equals(mode)
                ? mode : APPROVAL_DELEGATE;
    }

    public static void setApprovalMode(Context ctx, String mode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_APPROVAL_MODE, mode).apply();
        Log.i(TAG, "approval_mode=" + mode);
    }

    public static int ballSizeDp(Context ctx) {
        return Math.max(40, Math.min(96, ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_BALL_SIZE_DP, 56)));
    }

    public static void setBallSizeDp(Context ctx, int dp) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_BALL_SIZE_DP, Math.max(40, Math.min(96, dp))).apply();
    }

    public static int ballAlphaPercent(Context ctx) {
        return Math.max(30, Math.min(100, ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_BALL_ALPHA, 100)));
    }

    public static void setBallAlphaPercent(Context ctx, int percent) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_BALL_ALPHA, Math.max(30, Math.min(100, percent))).apply();
    }

    public static boolean ballAlwaysShow(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BALL_ALWAYS, false);
    }

    public static void setBallAlwaysShow(Context ctx, boolean always) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BALL_ALWAYS, always).apply();
    }

    public static boolean ballEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BALL_ENABLED, true);
    }

    public static void setBallEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BALL_ENABLED, enabled).apply();
    }

    /** "simple" | "detailed"; anything unknown reads detailed. */
    public static String approvalDetailLevel(Context ctx) {
        String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_APPROVAL_DETAIL, APPROVAL_DETAIL_DETAILED);
        return APPROVAL_DETAIL_SIMPLE.equals(v) ? APPROVAL_DETAIL_SIMPLE : APPROVAL_DETAIL_DETAILED;
    }

    public static void setApprovalDetailLevel(Context ctx, String level) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_APPROVAL_DETAIL,
                        APPROVAL_DETAIL_SIMPLE.equals(level)
                                ? APPROVAL_DETAIL_SIMPLE : APPROVAL_DETAIL_DETAILED)
                .apply();
    }

    public static boolean ballGazeEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BALL_GAZE, true);
    }

    public static void setBallGazeEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BALL_GAZE, enabled).apply();
    }

    public static boolean ballFreeMove(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BALL_FREE_MOVE, false);
    }

    public static void setBallFreeMove(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BALL_FREE_MOVE, enabled).apply();
    }

    /** Last settled ball position {x, y} in px, or null if never settled. */
    public static int[] ballPosition(Context ctx) {
        android.content.SharedPreferences p =
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.contains(KEY_BALL_X) || !p.contains(KEY_BALL_Y)) return null;
        return new int[] {p.getInt(KEY_BALL_X, 0), p.getInt(KEY_BALL_Y, 0)};
    }

    public static void setBallPosition(Context ctx, int x, int y) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_BALL_X, x).putInt(KEY_BALL_Y, y).apply();
    }

    public static boolean optionalHandled(Context ctx, String key) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(key, false);
    }

    public static void setOptionalHandled(Context ctx, String key) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(key, true).apply();
    }

    public static String ballIconName(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BALL_ICON, "");
    }

    public static void setBallIconName(Context ctx, String name) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_BALL_ICON, name == null ? "" : name).apply();
    }

    public static boolean ballIconManual(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BALL_ICON_MANUAL, false);
    }

    public static void setBallIconManual(Context ctx, boolean manual) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BALL_ICON_MANUAL, manual).apply();
    }

    static boolean keepScreenOn(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_SCREEN_ON, true);
    }

    static void setKeepScreenOn(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply();
        if (!enabled) PhoneAccessibilityService.releaseScreenHold();
    }

    public static String webhookUrl(Context ctx) {
        return webhookPref(ctx, KEY_WEBHOOK_URL);
    }

    public static String webhookSecret(Context ctx) {
        return webhookPref(ctx, KEY_WEBHOOK_SECRET);
    }

    public static String webhookPackages(Context ctx) {
        return webhookPref(ctx, KEY_WEBHOOK_PACKAGES);
    }

    /** Every read refreshes the redaction list, so it is in place before a value can reach the screen. */
    private static String webhookPref(Context ctx, String key) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        rememberWebhookForRedaction(sp.getString(KEY_WEBHOOK_URL, ""), sp.getString(KEY_WEBHOOK_SECRET, ""));
        return sp.getString(key, "");
    }

    private static void rememberWebhookForRedaction(String url, String secret) {
        List<String> out = new ArrayList<>();
        // Anything shorter would blank ordinary words out of the tree.
        if (url.length() >= 4) out.add(url);
        if (secret.length() >= 4) out.add(secret);
        webhookRedactions = out.toArray(new String[0]);
    }

    /** Whether url is something the webhook can be pointed at. The real checks run in tsfunnel. */
    public static boolean looksLikeWebhookUrl(String url) {
        Uri u = Uri.parse(url);
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.US);
        return ("http".equals(scheme) || "https".equals(scheme)) && u.getHost() != null && !u.getHost().isEmpty();
    }

    public static void saveWebhook(Context ctx, String url, String secret, String packages) {
        StringBuilder filter = new StringBuilder();
        for (String pkg : packages.split("[,\\s]+")) {
            if (pkg.isEmpty()) continue;
            if (filter.length() > 0) filter.append(", ");
            filter.append(pkg);
        }
        rememberWebhookForRedaction(url, secret);
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_WEBHOOK_URL, url)
                .putString(KEY_WEBHOOK_SECRET, secret)
                .putString(KEY_WEBHOOK_PACKAGES, filter.toString())
                .commit();
        BridgeState.update(bs -> {
            bs.webhookLast = "";
            bs.webhookLastOk = true;
        });
        // Never the URL or the secret: logcat is readable over adb.
        Log.i(TAG, "webhook " + (url.isEmpty() ? "off" : "saved") + " signed=" + !secret.isEmpty()
                + " filtered=" + (filter.length() > 0));
    }

    public static boolean relayEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_RELAY_ENABLED, false);
    }

    public static String relayBase(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_RELAY_BASE, "");
    }

    /** Random device id, created on first use; part of the public MCP URL. */
    public static String relayDeviceId(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String id = sp.getString(KEY_RELAY_DEVICE_ID, "");
            if (id.length() < 16) {
                id = randomToken(12);
                sp.edit().putString(KEY_RELAY_DEVICE_ID, id).apply();
            }
            return id;
        }
    }

    /** Transport-layer device key, created on first use; never logged. */
    public static String relayDeviceKey(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        synchronized (Prefs.class) {
            String key = sp.getString(KEY_RELAY_DEVICE_KEY, "");
            if (key.length() < 24) {
                key = randomToken(32);
                sp.edit().putString(KEY_RELAY_DEVICE_KEY, key).apply();
            }
            rememberRelayKeyForRedaction(key);
            return key;
        }
    }

    /** New device key; the relay still holds the old hash, so the device id
     *  rotates with it and the MCP URL changes. */
    public static void resetRelayDevice(Context ctx) {
        synchronized (Prefs.class) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_RELAY_DEVICE_ID, randomToken(12))
                    .putString(KEY_RELAY_DEVICE_KEY, randomToken(32))
                    .apply();
        }
    }

    public static void saveRelay(Context ctx, boolean enabled, String base) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_RELAY_ENABLED, enabled)
                .putString(KEY_RELAY_BASE, base)
                .commit();
        Log.i(TAG, "relay " + (enabled ? "on" : "off"));
    }

    private static volatile String relayKeyRedaction = "";

    private static void rememberRelayKeyForRedaction(String key) {
        if (key != null && key.length() >= 8) relayKeyRedaction = key;
    }

    static String redactRelayKey(String s) {
        String key = relayKeyRedaction;
        if (s == null || key.isEmpty()) return s;
        return s.contains(key) ? s.replace(key, "[hidden]") : s;
    }

    private static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return android.util.Base64.encodeToString(b,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP
                        | android.util.Base64.NO_PADDING);
    }

    /** Normalized picker shape; legacy values map to their nearest shape. */
    public static String ballShape(Context ctx) {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BALL_SHAPE, BALL_SHAPE_CIRCLE);
        if (s == null) return BALL_SHAPE_CIRCLE;
        switch (s) {
            case BALL_SHAPE_CIRCLE:
            case BALL_SHAPE_FLAT:
            case BALL_SHAPE_ROUNDED_SQUARE:
            case BALL_SHAPE_CAPSULE:
            case BALL_SHAPE_TRIANGLE:
            case BALL_SHAPE_HEXAGON:
            case BALL_SHAPE_CLOUD:
            case BALL_SHAPE_TEARDROP:
                return s;
            case BALL_SHAPE_SQUIRCLE:
                return BALL_SHAPE_ROUNDED_SQUARE;
            case BALL_SHAPE_BLOB:
                return BALL_SHAPE_FLAT;
            default:
                return BALL_SHAPE_CIRCLE;
        }
    }

    public static void setBallShape(Context ctx, String shape) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_BALL_SHAPE, shape).apply();
    }

    /** ARGB body colour of the built-in expression ball. */
    public static int ballColor(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_BALL_COLOR, DEFAULT_BALL_COLOR);
    }

    public static void setBallColor(Context ctx, int argb) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_BALL_COLOR, argb).apply();
    }

    public static boolean setupCompleted(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SETUP_COMPLETED, false);
    }

    public static void setSetupCompleted(Context ctx, boolean completed) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SETUP_COMPLETED, completed).apply();
        Log.i(TAG, "setup_completed=" + completed);
    }

    public static String hostname(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_HOSTNAME, DEFAULT_HOSTNAME);
    }

    public static boolean useComposeOverlay(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_USE_COMPOSE_OVERLAY, false);
    }

    public static void setUseComposeOverlay(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_USE_COMPOSE_OVERLAY, enabled).apply();
        Log.i(TAG, "use_compose_overlay=" + enabled);
    }

    /**
     * Whether the agent may run arbitrary shell commands (dost_shell).
     * Default OFF (audit S-H3): the old grandfather rule treated "Shizuku
     * enabled" as shell consent, so every new tier 2/3 user got arbitrary
     * shell without ever seeing the switch. Only an explicit Settings
     * opt-in turns it on now; existing users who relied on the implicit
     * on must flip the switch once (visible state, not silent loss).
     */
    public static boolean genericShell(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_GENERIC_SHELL, false);
    }

    public static void setGenericShell(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_GENERIC_SHELL, enabled).apply();
        Log.i(TAG, "generic_shell=" + enabled);
    }

    /**
     * User-set per-package sensitive modes; only non-FOLLOW entries are
     * stored. Values are {@link #SENSITIVE_ALWAYS_ASK} or
     * {@link #SENSITIVE_FORBIDDEN}; anything else in the JSON is dropped.
     */
    public static Map<String, String> sensitiveModes(Context ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        String json = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SENSITIVE_MODES, "");
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject obj = new JSONObject(json);
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                String mode = obj.optString(pkg, "");
                if (SENSITIVE_ALWAYS_ASK.equals(mode) || SENSITIVE_FORBIDDEN.equals(mode)) {
                    out.put(pkg, mode);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "sensitive_modes_json unreadable, treating as empty");
        }
        return out;
    }

    /** FOLLOW (or null/unknown) removes the entry, back to the global policy. */
    public static void setSensitiveMode(Context ctx, String pkg, String mode) {
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (Prefs.class) {
            Map<String, String> modes = sensitiveModes(ctx);
            if (SENSITIVE_ALWAYS_ASK.equals(mode) || SENSITIVE_FORBIDDEN.equals(mode)) {
                modes.put(pkg, mode);
            } else {
                modes.remove(pkg);
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SENSITIVE_MODES, new JSONObject(modes).toString()).apply();
        }
        Log.i(TAG, "sensitive_mode " + pkg + "=" + mode);
    }

    private Prefs() {
    }
}
