package com.dost.driver;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs the actions tsfunnel asks for over the local RPC link, one input at a time. */
final class RpcDispatcher {
    private static final String TAG = "Dost";
    private final Context ctx;

    RpcDispatcher(Context ctx) {
        this.ctx = ctx;
    }

    /** Where the RPC handler puts the calling client's id among an action's parameters. */
    static final String PARAM_CALLER_ID = "_caller_id";
    private static final Set<String> MUTATING = new HashSet<>(Arrays.asList(
            "click", "type", "scroll", "pinch", "global_action", "open_app", "open_url", "start_intent", "reply_notification",
            "shell", "ui_dump", "input_text", "clipboard",
            "virtual_start", "virtual_status", "virtual_open_app", "virtual_screenshot",
            "virtual_click", "virtual_swipe", "virtual_key", "virtual_stop",
            "virtual_tree", "virtual_type", "virtual_wait_for_change", "set_floating_icon"));
    private static final Set<String> OVERLAY_ACTIONS = new HashSet<>(Arrays.asList(
            "get_tree", "screenshot", "wait", "click", "type", "scroll", "pinch", "global_action", "open_app", "open_url", "start_intent",
            "shell", "ui_dump", "input_text"));
    /**
     * Actions that actually control the main screen (input or navigation).
     * Only these light the marquee: reading the screen (tree, screenshot,
     * wait) or running shell/ui_dump off-screen is not driving, so it
     * must neither start nor renew the control indicator.
     */
    private static final Set<String> CONTROL_ACTIONS = new HashSet<>(Arrays.asList(
            "click", "type", "scroll", "pinch", "global_action", "open_app", "open_url",
            "start_intent", "input_text"));
    /** Virtual-display actions that drive that screen; reads/status do not. */
    private static final Set<String> VIRTUAL_CONTROL_ACTIONS = new HashSet<>(Arrays.asList(
            "virtual_open_app", "virtual_click", "virtual_swipe", "virtual_key",
            "virtual_type"));

    /** Actions that capture or touch whatever is on screen right now. */
    private static final Set<String> SCREEN_INPUTS = new HashSet<>(Arrays.asList(
            "screenshot", "click", "type", "scroll"));
    // The condition can clear before the input returns; the original refusal still ends the hold.
    private static final Set<String> HOLD_CANCELLATIONS = new HashSet<>(Arrays.asList(
            "paused", "screen_off", "device_locked", "blocked_app", "protected_ui", "blocked_notification"));
    private static final Set<String> BLOCKED_SCHEMES = new HashSet<>(Arrays.asList(
            "intent", "android-app", "file", "content", "javascript", "data", "about", "blob"));
    private static final int JOURNAL_SIZE = 5;

    /**
     * One input at a time. A second caller is turned away at once instead of
     * queueing, because two agents driving the same screen would each act on a
     * tree the other has already changed.
     */
    private static final ReentrantLock inputLock = new ReentrantLock();
    private static volatile String busyWith = "";

    private static final class JournalEntry {
        String tool;
        long ts;
        String outcome = "in_flight";
        String summary;
        String errorCode;
        long tookMs = -1;
    }

    /** The last few inputs, so a client that got "unknown" can see what really happened. */
    private static final ArrayDeque<JournalEntry> journal = new ArrayDeque<>();

    /**
     * Runs one RPC and always answers with a result object: failures are
     * structured (outcome / error_code) rather than thrown, so the MCP client
     * can tell "nothing happened" from "something may have happened".
     */
    JSONObject dispatch(String action, JSONObject p, long deadline, String callerName, long leaseTtlMs) {
        boolean mutating = MUTATING.contains(action);
        boolean controlling = CONTROL_ACTIONS.contains(action);
        boolean showOverlay = OVERLAY_ACTIONS.contains(action);
        PhoneAccessibilityService ax = showOverlay ? PhoneAccessibilityService.instance : null;
        // A read can carry the previous control's full TTL. Never renew from the read path.
        ControlScreenHold hold = ax == null || !controlling || leaseTtlMs <= 0
                || ("global_action".equals(action) && "wake".equalsIgnoreCase(p.optString("action")))
                ? null : ax.screenHold;
        // Capture before checking pause so a quick pause/resume also invalidates this request.
        long ticket = hold == null ? 0 : hold.generation();
        // tsfunnel already refuses everything while paused; this holds even if
        // the two ever disagree. Only the consent page's code lookup passes,
        // and tsfunnel does not approve anything while paused either.
        if (Prefs.isPaused(ctx) && !"pairing_code".equals(action)) {
            return BridgeException.guarded("paused", "Dost is paused on the phone.").toJson(true);
        }
        if (!mutating) {
            boolean overlayStarted = startOverlay(ax, callerName, action, controlling);
            JSONObject result;
            try {
                result = dispatchInner(action, p, deadline);
            } catch (BridgeException e) {
                result = failure(e, p, false);
            } catch (Throwable t) {
                Log.e(TAG, "RPC " + action + " failed", t);
                result = BridgeException.failed("internal_error", String.valueOf(t)).toJson(false);
            }
            if (overlayStarted && controlling) finishOverlay(ax, result, leaseTtlMs);
            return result;
        }

        if (!inputLock.tryLock()) {
            return BridgeException.notSent("busy",
                    "Another input (phone_" + busyWith + ") is still running on the phone.").toJson(true);
        }
        JournalEntry entry = journalBegin(action, p);
        JSONObject result = null;
        boolean overlayStarted = false;
        boolean provisional = false;
        try {
            busyWith = action;
            overlayStarted = startOverlay(ax, callerName, action, controlling);
            if (hold != null && overlayStarted) provisional = hold.begin(ticket, leaseTtlMs);
            try {
                result = dispatchInner(action, p, deadline);
            } catch (BridgeException e) {
                result = failure(e, p, true);
            } catch (Throwable t) {
                // An unexpected failure mid-action says nothing about delivery.
                Log.e(TAG, "RPC " + action + " failed", t);
                result = BridgeException.unknown("internal_error", String.valueOf(t)).toJson(true);
            }
        } finally {
            if (hold != null && overlayStarted) {
                if (result != null && BridgeException.SENT.equals(result.optString("outcome"))) {
                    hold.sent(ticket, leaseTtlMs);
                } else if (provisional || result == null || HOLD_CANCELLATIONS.contains(result.optString("error_code"))) {
                    hold.cancel();
                } else {
                    // Keep only the previous timeout, and only while the display is still eligible.
                    hold.checkWindow(null);
                }
            }
            busyWith = "";
            inputLock.unlock();
        }
        if (overlayStarted && controlling) finishOverlay(ax, result, leaseTtlMs);
        journalEnd(entry, result);
        return result;
    }

    /**
     * Shows the control indicator for an action, unless a protected app is on
     * screen. In that case an indicator still up from an earlier action comes
     * down at once rather than lingering over the protected app until its
     * lease runs out.
     */
    private static boolean startOverlay(PhoneAccessibilityService ax, String callerName,
                                        String action, boolean controlling) {
        if (ax == null) return false;
        if (ax.sensitiveOnScreen() != null) {
            ax.screenHold.cancel();
            ax.hideOverlay();
            return false;
        }
        // Ball working state follows any agent action; the marquee only
        // follows actual screen control.
        ax.overlayActionStart(callerName, action, controlling);
        return true;
    }

    private void finishOverlay(PhoneAccessibilityService ax, JSONObject result, long leaseTtlMs) {
        String code = result != null ? result.optString("error_code", "") : "";
        if ("blocked_app".equals(code) || "paused".equals(code) || ax.sensitiveOnScreen() != null) {
            ax.screenHold.cancel();
            ax.hideOverlay();
            return;
        }
        ax.overlayActionEnd(leaseTtlMs);
    }

    private JSONObject failure(BridgeException e, JSONObject p, boolean mutating) {
        JSONObject out = e.toJson(mutating);
        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
        if (!p.optBoolean("return_tree", true)) {
            out.remove("screen");
        } else if (e.attachScreen && ax != null && !out.has("screen")) {
            try {
                out.put("screen", ax.captureAfterFailure(p));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static JournalEntry journalBegin(String action, JSONObject p) {
        JournalEntry e = new JournalEntry();
        e.tool = "phone_" + action;
        e.ts = System.currentTimeMillis();
        e.summary = summarize(action, p);
        synchronized (journal) {
            journal.addLast(e);
            while (journal.size() > JOURNAL_SIZE) journal.removeFirst();
        }
        return e;
    }

    private static void journalEnd(JournalEntry e, JSONObject result) {
        synchronized (journal) {
            e.outcome = result.optString("outcome", BridgeException.UNKNOWN);
            e.errorCode = result.has("error_code") ? result.optString("error_code") : null;
            e.tookMs = System.currentTimeMillis() - e.ts;
            String pkg = result.optString("package", "");
            if (!pkg.isEmpty() && !e.summary.contains(pkg)) e.summary += " -> " + pkg;
        }
    }

    private static JSONArray journalJson() throws Exception {
        JSONArray arr = new JSONArray();
        synchronized (journal) {
            for (JournalEntry e : journal) {
                JSONObject o = new JSONObject();
                o.put("tool", e.tool);
                o.put("ts", e.ts);
                o.put("outcome", e.outcome);
                o.put("summary", e.summary);
                if (e.errorCode != null) o.put("error_code", e.errorCode);
                if (e.tookMs >= 0) o.put("took_ms", e.tookMs);
                arr.put(o);
            }
        }
        return arr;
    }

    private static String shorten(String s) {
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    /** What the input was, without its payload: typed text and reply bodies stay out of the journal. */
    private static String summarize(String action, JSONObject p) {
        switch (action) {
            case "click": {
                String how;
                if (p.has("node_id")) how = "node_id=" + p.optInt("node_id");
                else if (p.has("text")) how = "text=\"" + shorten(p.optString("text")) + "\"";
                else if (p.has("res_id")) how = "res_id=" + p.optString("res_id");
                else how = "(" + p.optInt("x") + "," + p.optInt("y") + ")";
                if (p.has("text") && p.has("res_id")) how += " res_id=" + p.optString("res_id");
                return (p.optBoolean("long_click") ? "long-click " : "click ") + how;
            }
            case "type": {
                String s = p.has("text") && !p.isNull("text")
                        ? (p.optBoolean("append") ? "append " : "set ") + p.optString("text").length() + " chars"
                        : "no text";
                if (p.has("node_id")) s += " node_id=" + p.optInt("node_id");
                if (p.optBoolean("submit")) s += " +submit";
                return s;
            }
            case "scroll":
                if (p.has("x1")) {
                    return "swipe (" + p.optInt("x1") + "," + p.optInt("y1") + ")->("
                            + p.optInt("x2") + "," + p.optInt("y2") + ")";
                }
                return p.optString("direction", "down")
                        + (p.has("until_text") ? " until \"" + shorten(p.optString("until_text")) + "\"" : "");
            case "global_action":
                return p.optString("action");
            case "pinch":
                return "pinch scale=" + p.optDouble("scale", 0);
            case "clipboard":
                // Journal keeps shape only, never clipboard content.
                return "clipboard " + p.optString("action", "read")
                        + ("write".equals(p.optString("action"))
                                ? " " + p.optString("text").length() + " chars" : "");
            case "open_app":
                return p.optString("app");
            case "open_url": {
                Uri u = Uri.parse(p.optString("url"));
                return String.valueOf(u.getScheme()) + "://" + (u.getHost() == null ? "" : u.getHost());
            }
            case "reply_notification":
                return p.optString("message").length() + " chars"
                        + (p.has("operation_id") ? " op=" + shorten(p.optString("operation_id")) : "");
            case "shell":
                return "shell " + p.optString("command").length() + " chars";
            case "input_text":
                return "input_text " + p.optString("text").length() + " chars";
            case "ui_dump":
                return "ui_dump";
            case "virtual_open_app":
                return "virtual open " + p.optString("app");
            case "virtual_click":
                if (p.has("node_id")) return "virtual click node_id=" + p.optInt("node_id");
                if (p.has("text")) return "virtual click text=\"" + shorten(p.optString("text")) + "\"";
                return "virtual click (" + p.optInt("x") + "," + p.optInt("y") + ")";
            case "virtual_swipe":
                return "virtual swipe (" + p.optInt("x1") + "," + p.optInt("y1") + ")->("
                        + p.optInt("x2") + "," + p.optInt("y2") + ")";
            case "virtual_key":
                return "virtual key " + p.optString("keycode");
            case "virtual_type":
                return "virtual type " + p.optString("text").length() + " chars";
            case "set_floating_icon":
                return "set_floating_icon state=" + p.optString("state", "default");
            case "virtual_start":
            case "virtual_status":
            case "virtual_screenshot":
            case "virtual_stop":
            case "virtual_tree":
            case "virtual_wait_for_change":
                return action;
            default:
                return action;
        }
    }

    private JSONObject dispatchInner(String action, JSONObject p, long deadline) throws Exception {
        // Only tsfunnel's consent handler asks for this; it is not an MCP tool.
        if ("pairing_code".equals(action)) {
            return new JSONObject().put("code", Prefs.getPairingCode(ctx));
        }

        // Pairing link (/pair?t=…): tsfunnel forwards the presented token;
        // the phone validates it and blocks on the approval card. Only an
        // explicit approval returns approved=true, and it burns the token.
        // Not an MCP tool; paused state already refused it in dispatch().
        if ("pairing_link".equals(action)) {
            if (!Prefs.validPairingLinkToken(ctx, p.optString("token"))) {
                return new JSONObject().put("approved", false).put("error", "invalid_token");
            }
            int outcome = PairingApproval.requestOutcome(ctx, p.optString("client_name"));
            boolean approved = outcome == PairingApproval.OUTCOME_APPROVED;
            // One-time means one decision (audit S-M1): burn the token on
            // deny/timeout too, not only on approval. A busy rejection
            // (another card already up) does not burn the pending link.
            if (outcome == PairingApproval.OUTCOME_APPROVED
                    || outcome == PairingApproval.OUTCOME_DENIED) {
                Prefs.rotatePairingLinkToken(ctx);
            }
            return new JSONObject().put("approved", approved)
                    .put("error", approved ? "" : "denied");
        }

        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;

        if ("status".equals(action)) {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            BridgeService.refreshPowerAndDataState(ctx);
            boolean accessibilityEnabled = ax != null;
            boolean notifListenerEnabled = NotificationBridgeService.isGranted(ctx);
            NotificationBridgeService.ensureBound(ctx);
            boolean batteryOptIgnored = pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            boolean postNotifsGranted = postNotificationsGranted();

            BridgeState st = BridgeState.get();
            JSONObject out = new JSONObject();
            out.put("standalone_on_phone", true);
            out.put("funnel_ready", st.funnelReady);
            out.put("tailscale_online", st.tsOnline);
            out.put("tailscale_key_expired", st.tsKeyExpired);
            if (st.tsKeyExpiryAt > 0L) out.put("tailscale_key_expiry_at", st.tsKeyExpiryAt);
            if (st.tsKeyExpiringSoon) out.put("tailscale_key_expiring_soon", true);
            out.put("network_mode", Prefs.networkMode(ctx));
            out.put("mcp_url", st.mcpUrl);
            out.put("accessibility_enabled", accessibilityEnabled);
            out.put("notification_listener_enabled", notifListenerEnabled);
            out.put("notification_listener_bound", NotificationBridgeService.instance != null);
            out.put("battery_optimization_ignored", batteryOptIgnored);
            out.put("power_save_mode", st.powerSaveMode);
            out.put("background_data_restricted", st.backgroundDataRestricted);
            out.put("post_notifications_granted", postNotifsGranted);
            out.put("screen_on", pm != null && pm.isInteractive());
            out.put("is_locked", km != null && km.isKeyguardLocked());
            if (ax != null) {
                ax.fillStatus(out);
            } else {
                out.put("foreground_package", PhoneAccessibilityService.lastPackage);
            }
            boolean guard = Prefs.sensitiveGuardEnabled(ctx);
            out.put("sensitive_guard", guard);
            // Says only that a protected app is up, never what it shows.
            out.put("sensitive_app_active", ax != null
                    ? ax.sensitiveOnScreen() != null
                    : guard && SensitiveApps.isSensitive(PhoneAccessibilityService.lastPackage));
            if (inputLock.isLocked()) out.put("busy_with", "phone_" + busyWith);

            JSONArray issues = collectStatusIssues(
                    accessibilityEnabled, notifListenerEnabled, batteryOptIgnored, postNotifsGranted);
            if (issues.length() > 0) out.put("issues", issues);

            out.put("shizuku", ShizukuShell.statusJson(ctx));
            out.put("last_actions", journalJson());
            out.put("model", Build.MODEL);
            out.put("android", Build.VERSION.RELEASE);
            out.put("sdk", Build.VERSION.SDK_INT);
            return out;
        }

        if ("list_apps".equals(action)) {
            return listApps(p.optString("query", ""));
        }

        if ("open_app".equals(action)) {
            return openApp(p);
        }

        if ("open_url".equals(action) || "start_intent".equals(action)) {
            return openUrl(p);
        }

        if ("get_notifications".equals(action) || "reply_notification".equals(action)) {
            boolean reply = "reply_notification".equals(action);
            NotificationBridgeService ns = NotificationBridgeService.instance;
            if (ns == null) {
                String msg = "Notification access is not enabled for Dost on the phone.";
                throw reply ? BridgeException.notSent("notification_listener_disabled", msg)
                        : BridgeException.failed("notification_listener_disabled", msg);
            }
            if (reply) return ns.reply(p, p.optString(PARAM_CALLER_ID, ""));
            return ns.getNotifications(
                    p.optString("package_filter", ""),
                    p.optInt("limit", 30),
                    p.optBoolean("only_replyable", false));
        }

        if ("shell".equals(action) || "ui_dump".equals(action) || "input_text".equals(action)) {
            return shizukuAction(action, p, ax);
        }

        if (action.startsWith("virtual_")) {
            PhoneAccessibilityService.noteFloatingAction("phone_" + action,
                    VIRTUAL_CONTROL_ACTIONS.contains(action));
            return virtualAction(action, p);
        }

        if ("clipboard".equals(action)) {
            return clipboard(p);
        }

        if ("set_floating_icon".equals(action)) {
            return setFloatingIcon(p);
        }

        if (ax == null) {
            throw BridgeException.notSent("accessibility_disabled",
                    "The Dost accessibility service is not enabled on the phone.");
        }

        // Reading the tree of Dost's own screen is allowed (the pairing code
        // is redacted); capturing its pixels or operating it is not.
        boolean readsTree = "get_tree".equals(action) || "wait".equals(action);
        if (readsTree || SCREEN_INPUTS.contains(action)) {
            ax.guardScreen(!readsTree);
        }

        if ("get_tree".equals(action)) {
            return ax.getTree(p);
        }
        if ("screenshot".equals(action)) {
            ax.guardPixels();
            return ax.takeScreenshotBase64(p.optInt("max_width", 540), p.optInt("quality", 75));
        }
        if ("wait".equals(action)) {
            return ax.waitFor(p, deadline);
        }
        if ("click".equals(action)) {
            return ax.click(p);
        }
        if ("type".equals(action)) {
            return ax.typeText(p);
        }
        if ("scroll".equals(action)) {
            return ax.scroll(p, deadline);
        }
        if ("pinch".equals(action)) {
            return ax.pinch(p);
        }
        if ("global_action".equals(action)) {
            return ax.performGlobal(p);
        }

        throw BridgeException.notSent("unknown_action", "Unknown action: " + action);
    }

    /**
     * dost_clipboard: explicit read/write of the system clipboard.
     * Policy cards this as SENSITIVE (clipboards hold passwords and
     * codes); the internal paste-typing path above is untouched.
     * Android 10+ refuses clipboard reads from background apps that are
     * neither the focused app nor the default IME: getPrimaryClip then
     * returns null exactly as for an empty clipboard, so the two cannot
     * be told apart from here and are reported as one honest error
     * instead of a fake empty string.
     */
    private JSONObject clipboard(JSONObject p) throws Exception {
        String act = p.optString("action", "read").toLowerCase(java.util.Locale.ROOT);
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            throw BridgeException.notSent("clipboard_unavailable",
                    "The phone has no clipboard service.");
        }
        if ("write".equals(act)) {
            if (!p.has("text") || p.isNull("text")) {
                throw BridgeException.notSent("invalid_args", "text is required for clipboard write.");
            }
            String text = p.optString("text");
            try {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("dost", text));
            } catch (Exception e) {
                throw BridgeException.notSent("clipboard_write_refused",
                        "Clipboard write was refused: " + e.getMessage());
            }
            JSONObject out = new JSONObject();
            out.put("outcome", BridgeException.SENT);
            out.put("action", "write");
            out.put("chars", text.length());
            // Read-back is diagnostic only (background reads may be
            // refused even when the write landed; see inputText).
            boolean verified = false;
            try {
                android.content.ClipData back = cm.getPrimaryClip();
                CharSequence bt = back != null && back.getItemCount() > 0
                        ? back.getItemAt(0).getText() : null;
                verified = bt != null && text.equals(bt.toString());
            } catch (Exception ignored) {
            }
            out.put("verified", verified);
            return out;
        }
        if (!"read".equals(act)) {
            throw BridgeException.notSent("invalid_args",
                    "action must be read or write.");
        }
        android.content.ClipData clip;
        try {
            clip = cm.getPrimaryClip();
        } catch (Exception e) {
            throw BridgeException.notSent("clipboard_unavailable",
                    "Clipboard read was refused: " + e.getMessage());
        }
        if (clip == null || clip.getItemCount() == 0) {
            throw BridgeException.notSent("clipboard_unavailable_or_empty",
                    "Clipboard is empty, or Android refused the read because Dost "
                            + "is in the background (Android 10+ restriction). "
                            + "Bring Dost or the target app to the foreground and retry.");
        }
        CharSequence text = clip.getItemAt(0).coerceToText(ctx);
        if (text == null) {
            throw BridgeException.notSent("clipboard_not_text",
                    "The clipboard holds non-text content ("
                            + clip.getDescription().getMimeType(0) + ").");
        }
        String value = text.toString();
        // The pairing code must never leave through the clipboard either.
        String code = Prefs.getPairingCode(ctx);
        if (code != null && !code.isEmpty() && value.contains(code)) {
            throw BridgeException.guarded("protected_ui",
                    "Clipboard holds Dost's pairing code; refusing to return it.");
        }
        JSONObject out = new JSONObject();
        out.put("outcome", BridgeException.SENT);
        out.put("action", "read");
        out.put("text", value);
        out.put("chars", value.length());
        return out;
    }

    /**
     * Shizuku-backed actions. Pause is enforced in dispatch() for every
     * action; here the Sensitive App Guard and Dost's own screen get the
     * same refusal as coordinate input, because shell can read and touch
     * whatever is on screen.
     */
    private JSONObject shizukuAction(String action, JSONObject p, PhoneAccessibilityService ax)
            throws Exception {
        if (ax != null) {
            ax.guardScreen(true);
        } else {
            // Fail closed: without the accessibility service we cannot
            // verify what is on screen, so shell-class actions refuse.
            throw BridgeException.notSent("accessibility_disabled",
                    "The Dost accessibility service is not enabled on the phone.");
        }
        switch (action) {
            case "shell": {
                long timeout = Math.max(1000, Math.min(120000, p.optLong("timeout_ms", 30000)));
                String command = p.optString("command", "");
                refuseOwnDataAccess(command);
                gateShellCommand(command, p.optString("purpose", ""));
                return ShizukuShell.resultJson(ShizukuShell.exec(
                        ctx, command, timeout, ShizukuShell.MAX_OUTPUT_CHARS));
            }
            case "ui_dump": {
                // uiautomator dump briefly suspends accessibility services;
                // the dump file is read back and removed in the same command.
                String dumpPath = "/data/local/tmp/dost-dump-"
                        + java.util.UUID.randomUUID().toString().replace("-", "") + ".xml";
                String cmd = "uiautomator dump " + dumpPath + " >/dev/null 2>&1; "
                        + "cat " + dumpPath + "; rm -f " + dumpPath;
                ShizukuShell.Result r = ShizukuShell.exec(ctx, cmd, 30000, ShizukuShell.MAX_DUMP_CHARS);
                JSONObject out = ShizukuShell.resultJson(r);
                out.put("xml", r.stdout);
                out.remove("stdout");
                return out;
            }
            case "input_text": {
                String text = p.optString("text", "");
                if (text.isEmpty()) throw BridgeException.notSent("invalid_args", "text is required.");
                return inputText(text);
            }
            default:
                throw BridgeException.notSent("unknown_action", "Unknown action: " + action);
        }
    }

    /**
     * Types text the accessibility path cannot reach. Clipboard + paste is
     * tried first (it carries any Unicode, including Chinese); when the
     * clipboard write is refused from the background, ASCII falls back to
     * `input text`. The previous clipboard content is not restored.
     *
     * The write is not verified by reading the clipboard back as a gate:
     * since Android 10 a background app may write the clipboard yet read
     * back null (ColorOS enforces this), so a failed read-back proves
     * nothing about the write. Verified on device 2026-12-14: the clip
     * landed and a manual paste worked while the old read-back check
     * reported failure. Only a write that throws, or no clipboard
     * service, counts as a refused write. The read-back is kept purely
     * as the clipboard_verified diagnostic in the result; whatever it
     * returns (null, stale, or an exception) never blocks the paste.
     */
    private JSONObject inputText(String text) throws Exception {
        boolean writeOk = false;
        boolean verified = false;
        String writeError = null;
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            writeError = "no clipboard service";
        } else {
            try {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("dost", text));
                writeOk = true;
            } catch (Exception e) {
                writeError = String.valueOf(e.getMessage());
            }
        }
        if (writeOk) {
            try {
                android.content.ClipData back = cm.getPrimaryClip();
                CharSequence backText = back != null && back.getItemCount() > 0
                        ? back.getItemAt(0).getText() : null;
                verified = backText != null && text.equals(backText.toString());
            } catch (Exception ignored) {
                // Read-back refused from the background: diagnostic only.
            }
        }
        if (writeOk) {
            ShizukuShell.Result r = ShizukuShell.exec(
                    ctx, "input keyevent 279", 10000, 4096); // KEYCODE_PASTE
            JSONObject out = ShizukuShell.resultJson(r);
            out.put("method", "clipboard_paste");
            out.put("clipboard_verified", verified);
            out.put("chars", text.length());
            return out;
        }
        boolean ascii = text.chars().allMatch(c -> c < 128);
        if (!ascii) {
            throw BridgeException.notSent("input_text_unsupported",
                    "Clipboard write was refused (" + writeError
                            + ") and `input text` cannot carry non-ASCII text.");
        }
        String escaped = text.replace("'", "'\\''").replace(" ", "%s").replace("\n", "%n");
        ShizukuShell.Result r = ShizukuShell.exec(
                ctx, "input text '" + escaped + "'", 10000, 4096);
        JSONObject out = ShizukuShell.resultJson(r);
        out.put("method", "input_text");
        out.put("chars", text.length());
        return out;
    }


    /**
     * Approval-card trigger for consequential shell commands (M1.5): package
     * installs, recursive deletes, reboots and system-settings writes. The
     * card shows the frozen command; delegate mode still cards these (HIGH),
     * full mode skips. Ordinary commands are not gated.
     */
    /** C3: shell must not read Dost's own data (prefs/pairing/keys). */
    private void refuseOwnDataAccess(String command) throws Exception {
        String c = command == null ? "" : command.toLowerCase(java.util.Locale.ROOT);
        String own = ctx.getPackageName().toLowerCase(java.util.Locale.ROOT);
        if (c.contains(own) && (c.contains("/data/") || c.contains("shared_prefs")
                || c.contains("run-as") || c.contains("cat ") || c.contains("cp ")
                || c.contains("tar") || c.contains("base64") || c.contains("strings"))) {
            throw BridgeException.guarded("protected_ui",
                    "Shell access to Dost's own data is refused.");
        }
        if (c.contains("shared_prefs") && c.contains("dost")) {
            throw BridgeException.guarded("protected_ui",
                    "Shell access to Dost's own data is refused.");
        }
    }

    private void gateShellCommand(String command, String agentPurpose) throws Exception {
        String c = command == null ? "" : command;
        boolean gated = c.matches("(?s).*\\b(pm\\s+install|cmd\\s+package\\s+install)\\b.*")
                || c.matches("(?s).*\\brm\\s+-[a-zA-Z]*r.*")
                || c.matches("(?s).*\\b(reboot|svc\\s+power)\\b.*")
                || c.matches("(?s).*\\bsettings\\s+(put|delete)\\b.*");
        if (!gated) return;
        ApprovalGate.Request req = new ApprovalGate.Request(
                ctx.getString(R.string.approval_shell_title),
                c.length() > 400 ? c.substring(0, 400) + "…" : c,
                ctx.getString(R.string.approval_shell_consequence),
                ctx.getString(R.string.approval_source_main),
                ApprovalGate.Risk.HIGH);
        req.command = req.detail;
        req.purpose = agentPurpose != null && !agentPurpose.trim().isEmpty()
                ? agentPurpose.trim()
                : ShellPurpose.describe(ctx, c);
        ApprovalGate.get().requireApproval(ctx, req);
    }

    /**
     * dost_set_floating_icon: the connected agent uploads its own avatar
     * art (static or animated) for the floating ball, per state. Stored in
     * app-private storage and applied immediately; the Settings picker
     * writes the same files, so both paths coexist. Pause and scope are
     * enforced in dispatch/tsfunnel like every mutating tool.
     */
    private JSONObject setFloatingIcon(JSONObject p) throws Exception {
        String state = p.optString("state", "default").trim().toLowerCase(java.util.Locale.ROOT);
        if (!BallState.isIconState(state)) {
            throw BridgeException.notSent("invalid_args",
                    "state must be default or a canonical ball state (see BallState).");
        }
        String b64 = p.optString("image_base64", "");
        if (b64.isEmpty()) {
            throw BridgeException.notSent("invalid_args", "image_base64 is required.");
        }
        byte[] bytes;
        try {
            bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
        } catch (Exception e) {
            throw BridgeException.notSent("invalid_args", "image_base64 is not valid base64.");
        }
        if (bytes.length == 0 || bytes.length > BallIconStore.MAX_BYTES) {
            throw BridgeException.notSent("icon_too_large",
                    "Icon must be 1 byte to 2 MiB; got " + bytes.length + " bytes.");
        }
        String ext = BallIconStore.sniffExtension(bytes);
        if (ext == null) {
            throw BridgeException.notSent("icon_bad_format",
                    "Only PNG, JPEG, WebP (incl. animated) and GIF images are accepted.");
        }
        java.io.File dir = BallIconStore.dir(ctx);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw BridgeException.failed("icon_store_failed", "Could not create icon storage.");
        }
        for (String old : BallIconStore.EXTENSIONS) {
            java.io.File f = new java.io.File(dir, state + "." + old);
            if (f.isFile() && !old.equals(ext)) f.delete();
        }
        java.io.File out = new java.io.File(dir, state + "." + ext);
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
            fos.write(bytes);
        }
        PhoneAccessibilityService.reloadFloatingIcon();
        JSONObject result = new JSONObject();
        result.put("outcome", BridgeException.SENT);
        result.put("state", state);
        result.put("format", ext);
        result.put("bytes", bytes.length);
        result.put("animated", "gif".equals(ext) || isAnimatedWebp(bytes));
        return result;
    }

    private static boolean isAnimatedWebp(byte[] b) {
        // VP8X feature flags: animation bit 0x02 at offset 20.
        return b.length >= 21 && b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X'
                && (b[20] & 0x02) != 0;
    }

    /**
     * Virtual-display actions. These drive a separate hidden display owned by
     * the Shizuku probe process, so the main screen's guard and overlay do
     * not apply; instead the Sensitive App Guard is checked against the apps
     * on the virtual display itself, and launching a protected app there is
     * refused the same way as on the main screen. Pause is enforced in
     * dispatch() for every action, these included.
     */
    private JSONObject virtualAction(String action, JSONObject p) throws Exception {
        VirtualDisplayClient client = VirtualDisplayClient.get();
        if (!"virtual_status".equals(action)) client.noteAction("phone_" + action);
        switch (action) {
            case "virtual_status":
                // Read-only in effect, but control-scoped in tsfunnel; never spawns.
                return client.statusJson(ctx);
            case "virtual_stop": {
                JSONObject out = client.stop();
                client.noteDisplayStopped();
                // A protected app that was on the display is reported as
                // active, never named, same as the visible report.
                if (Prefs.sensitiveGuardEnabled(ctx)) {
                    JSONArray was = out.optJSONArray("was_visible_packages");
                    if (was != null) {
                        for (int i = 0; i < was.length(); i++) {
                            if (SensitiveApps.isSensitive(was.optString(i))) {
                                out.put("was_visible_packages", new JSONArray());
                                out.put("sensitive_app_active", true);
                                break;
                            }
                        }
                    }
                }
                out.put("outcome", BridgeException.SENT);
                return out;
            }
            case "virtual_start": {
                client.ensureProbe(ctx);
                DisplaySize mainSize = mainDisplaySize();
                String sizeSource = mainSize.source;
                boolean explicit = p.has("width") || p.has("height") || p.has("dpi");
                // Missing dimensions mean "whatever is running, or the main
                // display's size": filling them from the live session makes
                // a bare vdisplay_create idempotent at any size.
                if (!p.has("width") || !p.has("height") || !p.has("dpi")) {
                    JSONObject current = client.request("status", new JSONObject(), 10_000);
                    if (current.optBoolean("running", false)) {
                        mainSize = new DisplaySize(
                                current.optInt("width", mainSize.width),
                                current.optInt("height", mainSize.height),
                                current.optInt("dpi", mainSize.dpi),
                                current.optString("size_source", "existing"));
                        sizeSource = mainSize.source;
                    }
                }
                if (explicit) sizeSource = "explicit";
                JSONObject params = new JSONObject();
                params.put("width", p.optInt("width", mainSize.width));
                params.put("height", p.optInt("height", mainSize.height));
                params.put("dpi", p.optInt("dpi", mainSize.dpi));
                params.put("size_source", sizeSource);
                JSONObject out = client.request("start", params, 20_000);
                client.noteDisplayStarted(out.optBoolean("already_running", false));
                JSONObject restart = client.consumeRestartInfo();
                for (java.util.Iterator<String> it = restart.keys(); it.hasNext(); ) {
                    String key = it.next();
                    out.put(key, restart.get(key));
                }
                out.put("outcome", BridgeException.SENT);
                out.put("probe_stderr_tail", client.stderrJson());
                return out;
            }
            case "virtual_open_app": {
                String appQuery = p.optString("app", "");
                if (appQuery.trim().isEmpty()) {
                    throw BridgeException.notSent("invalid_args", "app is required.");
                }
                boolean guard = Prefs.sensitiveGuardEnabled(ctx);
                if (ctx.getPackageName().equalsIgnoreCase(appQuery.trim())) {
                    throw BridgeException.guarded("protected_ui",
                            "Dost itself cannot be opened on the virtual display.");
                }
                if (guard && SensitiveApps.isSensitive(appQuery.trim())) {
                    throw BridgeException.blockedApp(appQuery.trim());
                }
                String aliasPkg = virtualAppAlias(appQuery);
                String targetPkg = aliasPkg != null
                        && ctx.getPackageManager().getLaunchIntentForPackage(aliasPkg) != null
                        ? aliasPkg : resolveApp(appQuery);
                if (ctx.getPackageName().equals(targetPkg)) {
                    throw BridgeException.guarded("protected_ui",
                            "Dost itself cannot be opened on the virtual display.");
                }
                if (guard && SensitiveApps.isSensitive(targetPkg)) {
                    throw BridgeException.blockedApp(targetPkg);
                }
                if (!guard && SensitiveApps.isSensitive(targetPkg)) {
                    // Guard off is the user's choice, but opening a protected
                    // app still goes through the approval card (M1.5 trigger).
                    ApprovalGate.get().requireApproval(ctx, new ApprovalGate.Request(
                            ctx.getString(R.string.approval_open_sensitive_title),
                            targetPkg,
                            ctx.getString(R.string.approval_open_sensitive_consequence),
                            ctx.getString(R.string.approval_source_virtual,
                                    VirtualDisplayClient.get().displayId()),
                            ApprovalGate.Risk.HIGH));
                }
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(targetPkg);
                if (launch == null || launch.getComponent() == null) {
                    throw BridgeException.notSent("app_not_found",
                            "No launchable app matches \"" + appQuery + "\".");
                }
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                JSONObject params = new JSONObject();
                params.put("component", launch.getComponent().flattenToString());
                params.put("package", targetPkg);
                JSONObject out = client.request("launch", params, 20_000);
                out.put("outcome", BridgeException.SENT);
                if (aliasPkg != null && aliasPkg.equals(targetPkg)) {
                    out.put("resolved_alias", appQuery.trim());
                }
                addVisibleReport(out, client, before);
                if (p.optBoolean("screenshot_after", false)) {
                    settleVirtual();
                    addScreenshotAfter(out, client, p);
                }
                return out;
            }
            case "virtual_screenshot": {
                client.ensureProbe(ctx);
                String guardNote = guardVirtualDisplay(client).note;
                JSONObject out = virtualScreenshot(client, p);
                if (guardNote != null) out.put("guard_check", guardNote);
                return out;
            }
            case "virtual_tree": {
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
                if (ax == null) {
                    throw BridgeException.notSent("accessibility_disabled",
                            "The Dost accessibility service is not enabled on the phone.");
                }
                JSONObject status = client.request("status", new JSONObject(), 10_000);
                JSONObject out = ax.getVirtualTree(p, status.optInt("display_id", -1));
                out.put("outcome", BridgeException.SENT);
                if (before.note != null) out.put("guard_check", before.note);
                return out;
            }
            case "virtual_type": {
                String text = p.optString("text", "");
                if (text.isEmpty()) {
                    throw BridgeException.notSent("invalid_args", "text is required.");
                }
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                JSONObject params = new JSONObject();
                params.put("text", text);
                JSONObject out = client.request("type", params, 15_000);
                out.put("outcome", BridgeException.SENT);
                if (before.note != null) out.put("guard_check", before.note);
                settleVirtual();
                addVisibleReport(out, client, before);
                return out;
            }
            case "virtual_wait_for_change": {
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                long timeoutMs = Math.max(0, Math.min(p.optLong("timeout_ms", 5000), 30000));
                JSONObject params = new JSONObject();
                params.put("timeout_ms", timeoutMs);
                if (p.has("baseline_hash")) {
                    params.put("baseline_hash", p.optString("baseline_hash", ""));
                }
                JSONObject out = client.request("wait_change", params, timeoutMs + 10_000);
                out.put("outcome", BridgeException.SENT);
                if (before.note != null) out.put("guard_check", before.note);
                return out;
            }
            case "virtual_click": {
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                int[] point;
                JSONObject target = null;
                if (p.has("node_id") || p.has("text") || p.has("res_id")) {
                    PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
                    if (ax == null) {
                        throw BridgeException.notSent("accessibility_disabled",
                                "The Dost accessibility service is not enabled on the phone.");
                    }
                    JSONObject status = client.request("status", new JSONObject(), 10_000);
                    target = ax.virtualNodePoint(p, status.optInt("display_id", -1));
                    point = new int[] {target.optInt("x"), target.optInt("y")};
                } else {
                    point = virtualPoint(client, p, "x", "y");
                }
                JSONObject params = new JSONObject();
                params.put("x", point[0]);
                params.put("y", point[1]);
                JSONObject out = client.request("tap", params, 10_000);
                out.put("outcome", BridgeException.SENT);
                if (target != null) out.put("target", target);
                if (before.note != null) out.put("guard_check", before.note);
                settleVirtual();
                addVisibleReport(out, client, before);
                if (p.optBoolean("screenshot_after", false)) {
                    addScreenshotAfter(out, client, p);
                }
                return out;
            }
            case "virtual_swipe": {
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                int[] from = virtualPoint(client, p, "x1", "y1");
                int[] to = virtualPoint(client, p, "x2", "y2");
                JSONObject params = new JSONObject();
                params.put("x1", from[0]);
                params.put("y1", from[1]);
                params.put("x2", to[0]);
                params.put("y2", to[1]);
                params.put("duration_ms", p.optLong("duration_ms", 300));
                JSONObject out = client.request("swipe", params, 15_000);
                out.put("outcome", BridgeException.SENT);
                if (before.note != null) out.put("guard_check", before.note);
                settleVirtual();
                addVisibleReport(out, client, before);
                return out;
            }
            case "virtual_key": {
                client.ensureProbe(ctx);
                VirtualVisible before = guardVirtualDisplay(client);
                JSONObject params = new JSONObject();
                params.put("keycode", parseKeycode(p));
                JSONObject out = client.request("key", params, 10_000);
                out.put("outcome", BridgeException.SENT);
                if (before.note != null) out.put("guard_check", before.note);
                settleVirtual();
                addVisibleReport(out, client, before);
                return out;
            }
            default:
                throw BridgeException.notSent("unknown_action", "Unknown action: " + action);
        }
    }

    /** What is on the virtual display, for the guard and result reporting. */
    private static final class VirtualVisible {
        String note;
        JSONArray packages = new JSONArray();
        String foreground = "";
        boolean sensitiveActive;
        boolean ownActive;
    }

    /**
     * Refuses when a Sensitive App Guard package is on the virtual display.
     * The returned note says when the check could not run, so the result can
     * say the guard was best-effort rather than silently claiming it passed.
     */
    private VirtualVisible guardVirtualDisplay(VirtualDisplayClient client) throws Exception {
        VirtualVisible visible = fetchVirtualVisible(client);
        if (visible.ownActive) {
            throw BridgeException.guarded("protected_ui",
                    "Dost itself is on the virtual display; refusing.");
        }
        if (visible.note != null) {
            // Fail closed: cannot verify what is on the virtual display.
            throw BridgeException.notSent("guard_unavailable",
                    "Cannot verify the virtual display contents (" + visible.note
                            + "); refusing.");
        }
        if (Prefs.sensitiveGuardEnabled(ctx) && visible.sensitiveActive) {
            throw BridgeException.blockedApp(visible.foreground);
        }
        return visible;
    }

    private VirtualVisible fetchVirtualVisible(VirtualDisplayClient client) throws Exception {
        VirtualVisible out = new VirtualVisible();
        JSONObject visible;
        try {
            visible = client.request("visible_packages", new JSONObject(), 10_000);
        } catch (BridgeException e) {
            if ("virtual_not_started".equals(e.code)) throw e;
            out.note = "unavailable: " + e.code;
            return out;
        }
        if (!visible.optBoolean("tasks_readable", false)) {
            out.note = "unavailable: no_tasks";
            return out;
        }
        JSONArray packages = visible.optJSONArray("packages");
        if (packages != null) {
            for (int i = 0; i < packages.length(); i++) {
                String pkg = packages.optString(i);
                if (pkg.isEmpty()) continue;
                if (out.foreground.isEmpty()) out.foreground = pkg;
                if (SensitiveApps.isSensitive(pkg)) out.sensitiveActive = true;
                if (ctx.getPackageName().equals(pkg)) out.ownActive = true;
                out.packages.put(pkg);
            }
        }
        return out;
    }

    /**
     * Mirrors the main screen's settled reporting without forcing a
     * screenshot: which packages are on the virtual display now, and
     * whether the foreground one changed across the action. A protected app
     * that appeared is reported as active, never named or listed.
     */
    private void addVisibleReport(JSONObject out, VirtualDisplayClient client,
            VirtualVisible before) throws Exception {
        VirtualVisible after;
        try {
            after = fetchVirtualVisible(client);
        } catch (BridgeException e) {
            out.put("visible_packages", new JSONArray());
            out.put("visible_check", "unavailable: " + e.code);
            return;
        }
        boolean guard = Prefs.sensitiveGuardEnabled(ctx);
        if (guard && after.sensitiveActive) {
            out.put("visible_packages", new JSONArray());
            out.put("sensitive_app_active", true);
        } else {
            out.put("visible_packages", after.packages);
            out.put("foreground_package", after.foreground);
        }
        out.put("foreground_before", before.foreground);
        out.put("foreground_changed", !before.foreground.equals(after.foreground));
        if (after.note != null) out.put("visible_check", after.note);
    }

    private void settleVirtual() {
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * One virtual-display point in display pixels. coord_space
     * "screenshot" takes pixels of the last virtual screenshot image and
     * scales them, matching mobile_click's convention on the main screen.
     */
    private int[] virtualPoint(VirtualDisplayClient client, JSONObject p,
            String xKey, String yKey) throws Exception {
        int x = p.optInt(xKey, -1);
        int y = p.optInt(yKey, -1);
        if ("screenshot".equals(p.optString("coord_space", "screen"))) {
            return client.scaleScreenshotPoint(x, y);
        }
        return new int[] {x, y};
    }

    private JSONObject virtualScreenshot(VirtualDisplayClient client, JSONObject p)
            throws Exception {
        JSONObject params = new JSONObject();
        params.put("max_width", p.optInt("max_width", 540));
        params.put("quality", p.optInt("quality", 75));
        JSONObject out = client.request("screenshot", params, 15_000);
        client.noteScreenshot(out.optInt("screen_width"), out.optInt("screen_height"),
                out.optInt("image_width"), out.optInt("image_height"));
        return out;
    }

    /**
     * Merges a fresh virtual screenshot (image + meta) into an action result
     * for screenshot_after, so one round trip returns the resulting screen.
     * tsfunnel turns the base64 field into an image content block. A failed
     * screenshot is reported, not fatal: the action itself already landed.
     */
    private void addScreenshotAfter(JSONObject out, VirtualDisplayClient client, JSONObject p)
            throws Exception {
        try {
            String guardNote = guardVirtualDisplay(client).note;
            JSONObject shot = virtualScreenshot(client, p);
            for (java.util.Iterator<String> it = shot.keys(); it.hasNext(); ) {
                String key = it.next();
                if (!out.has(key)) out.put(key, shot.get(key));
            }
            out.put("screenshot_after", true);
            if (guardNote != null) out.put("guard_check", guardNote);
        } catch (BridgeException e) {
            if ("blocked_app".equals(e.code)) throw e;
            out.put("screenshot_after", false);
            out.put("screenshot_error", e.code);
        }
    }

    /**
     * Common Chinese (and a few English) app names for the virtual display,
     * resolved app-side before the label search. An alias whose package is
     * not installed falls through to the existing resolution.
     */
    private static String virtualAppAlias(String appQuery) {
        switch (appQuery.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "微信":
            case "wechat":
                return "com.tencent.mm";
            case "b站":
            case "哔哩哔哩":
            case "bilibili":
                return "tv.danmaku.bili";
            case "抖音":
            case "douyin":
                return "com.ss.android.ugc.aweme";
            case "clash":
                return "com.github.metacubex.clash.meta";
            case "计算器":
            case "calculator":
                return "com.coloros.calculator";
            case "设置":
            case "settings":
                return "com.android.settings";
            case "支付宝":
            case "alipay":
                return "com.eg.android.AlipayGphone";
            case "淘宝":
                return "com.taobao.taobao";
            case "小红书":
                return "com.xingin.xhs";
            case "微博":
                return "com.sina.weibo";
            case "qq":
                return "com.tencent.mobileqq";
            case "浏览器":
            case "chrome":
                return "com.android.chrome";
            default:
                return null;
        }
    }

    private static final class DisplaySize {
        final int width;
        final int height;
        final int dpi;
        final String source;

        DisplaySize(int width, int height, int dpi, String source) {
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.source = source;
        }
    }

    /**
     * Default virtual-display size: the main display's PHYSICAL size and
     * density when the panel is scaled (physical larger than logical, e.g.
     * 1264x2780@560 logical 1080x2376@480). M0 measured injected Y landing
     * scaled by the physical/logical ratio on a logical-sized virtual
     * display; matching the physical size is the coordinate-alignment fix
     * under test. Falls back to the logical size, and size_source says which.
     */
    private DisplaySize mainDisplaySize() {
        android.util.DisplayMetrics metrics = ctx.getResources().getDisplayMetrics();
        int logicalW = metrics.widthPixels;
        int logicalH = metrics.heightPixels;
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowManager wm = (android.view.WindowManager)
                    ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                android.graphics.Rect bounds = wm.getMaximumWindowMetrics().getBounds();
                if (bounds.width() > 0 && bounds.height() > 0) {
                    logicalW = bounds.width();
                    logicalH = bounds.height();
                }
            }
        }
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager)
                            ctx.getSystemService(Context.DISPLAY_SERVICE);
            android.view.Display display = dm == null ? null
                    : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (display != null) {
                android.graphics.Point real = new android.graphics.Point();
                display.getRealSize(real);
                android.util.DisplayMetrics realMetrics = new android.util.DisplayMetrics();
                display.getRealMetrics(realMetrics);
                if (real.x > 0 && real.y > 0
                        && (real.x != logicalW || real.y != logicalH)) {
                    int dpi = realMetrics.densityDpi > 0
                            ? realMetrics.densityDpi : metrics.densityDpi;
                    // Portrait main display: keep the virtual display portrait.
                    if (logicalH >= logicalW && real.y < real.x) {
                        return new DisplaySize(real.y, real.x, dpi, "physical");
                    }
                    return new DisplaySize(real.x, real.y, dpi, "physical");
                }
                if (real.x > 0 && real.y > 0) {
                    return new DisplaySize(real.x, real.y,
                            realMetrics.densityDpi > 0
                                    ? realMetrics.densityDpi : metrics.densityDpi,
                            "physical");
                }
            }
        } catch (Exception ignored) {
            // Logical fallback below.
        }
        return new DisplaySize(logicalW, logicalH, metrics.densityDpi, "logical");
    }

    private int parseKeycode(JSONObject p) throws BridgeException {
        Object raw = p.opt("keycode");
        if (raw instanceof Number) return ((Number) raw).intValue();
        String name = p.optString("keycode", "").trim().toLowerCase();
        switch (name) {
            case "back":
                return android.view.KeyEvent.KEYCODE_BACK;
            case "home":
                return android.view.KeyEvent.KEYCODE_HOME;
            case "enter":
                return android.view.KeyEvent.KEYCODE_ENTER;
            case "delete":
                return android.view.KeyEvent.KEYCODE_DEL;
            case "tab":
                return android.view.KeyEvent.KEYCODE_TAB;
            case "space":
                return android.view.KeyEvent.KEYCODE_SPACE;
            default:
                try {
                    return Integer.parseInt(name);
                } catch (NumberFormatException e) {
                    throw BridgeException.notSent("invalid_args",
                            "keycode must be an Android keycode number or one of "
                                    + "back/home/enter/delete/tab/space.");
                }
        }
    }

    private JSONObject listApps(String query) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
        String q = query == null ? "" : query.trim().toLowerCase();
        JSONArray arr = new JSONArray();
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString();
            String pkg = ri.activityInfo.packageName;
            if (!q.isEmpty() && !label.toLowerCase().contains(q) && !pkg.toLowerCase().contains(q)) {
                continue;
            }
            JSONObject item = new JSONObject();
            item.put("name", label);
            item.put("package", pkg);
            arr.put(item);
        }
        JSONObject out = new JSONObject();
        out.put("count", arr.length());
        out.put("apps", arr);
        return out;
    }

    /** Launching into a dark or locked screen does nothing an agent could use. */
    private void requireUsableScreen() throws BridgeException {
        if (!PhoneAccessibilityService.wakeScreen(ctx)) {
            throw BridgeException.notSent("wake_failed",
                    "The screen is off and this device does not let a background service wake it.");
        }
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) {
            throw BridgeException.notSent("device_locked", "The phone is locked.");
        }
    }

    /**
     * Policy-side resolution (audit S-H1): alias/label/package -> package,
     * null when unresolvable. Same resolution openApp will use, so policy
     * adjudicates the real target.
     */
    String resolveAppPackage(String appQuery) {
        if (appQuery == null || appQuery.trim().isEmpty()) return null;
        try {
            String alias = virtualAppAlias(appQuery);
            if (alias != null
                    && ctx.getPackageManager().getLaunchIntentForPackage(alias) != null) {
                return alias;
            }
            return resolveApp(appQuery);
        } catch (Exception e) {
            return null;
        }
    }

    /** Resolves a package name or display name to one launchable package, never guessing between several. */
    private String resolveApp(String appQuery) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        String query = appQuery.trim();
        if (pm.getLaunchIntentForPackage(query) != null) return query;

        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        String q = query.toLowerCase();
        Map<String, String> exact = new LinkedHashMap<>();
        Map<String, String> partial = new LinkedHashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(mainIntent, 0)) {
            String label = ri.loadLabel(pm).toString();
            String pkg = ri.activityInfo.packageName;
            String l = label.toLowerCase();
            String k = pkg.toLowerCase();
            if (l.equals(q) || k.equals(q)) exact.put(pkg, label);
            else if (l.contains(q) || k.contains(q)) partial.put(pkg, label);
        }
        Map<String, String> pool = !exact.isEmpty() ? exact : partial;
        if (pool.isEmpty()) {
            throw BridgeException.notSent("app_not_found", "No launchable app matches \"" + appQuery + "\".");
        }
        if (pool.size() > 1) {
            JSONArray candidates = new JSONArray();
            for (Map.Entry<String, String> e : pool.entrySet()) {
                if (candidates.length() >= 8) break;
                candidates.put(new JSONObject().put("name", e.getValue()).put("package", e.getKey()));
            }
            throw BridgeException.notSent("ambiguous_app", pool.size() + " apps match \"" + appQuery + "\".")
                    .put("candidates", candidates);
        }
        return pool.keySet().iterator().next();
    }

    private JSONObject openApp(JSONObject p) throws Exception {
        String appQuery = p.optString("app", "");
        if (appQuery.trim().isEmpty()) throw BridgeException.notSent("invalid_args", "app is required.");
        boolean guard = Prefs.sensitiveGuardEnabled(ctx);
        // Checked on the request as well, so a protected package is refused
        // the same way whether or not it is installed.
        if (guard && SensitiveApps.isSensitive(appQuery.trim())) {
            throw BridgeException.blockedApp(appQuery.trim());
        }
        String aliasPkg = virtualAppAlias(appQuery);
        String targetPkg = aliasPkg != null
                && ctx.getPackageManager().getLaunchIntentForPackage(aliasPkg) != null
                ? aliasPkg : resolveApp(appQuery);
        // Never open Dost itself on the main screen (audit S-C1/H1: the
        // alias "Dost" used to walk straight in, then snapshot read the
        // pairing code). Policy blocks the resolved package too; this is
        // defence in depth for any path around policy.
        if (ctx.getPackageName().equals(targetPkg)) {
            throw BridgeException.guarded("protected_ui",
                    "Dost's own screen cannot be opened remotely.");
        }
        if (Prefs.SENSITIVE_FORBIDDEN.equals(Prefs.sensitiveModes(ctx).get(targetPkg))) {
            throw BridgeException.blockedApp(targetPkg);
        }
        if (guard && SensitiveApps.isSensitive(targetPkg)) {
            throw BridgeException.blockedApp(targetPkg);
        }
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(targetPkg);
        if (launch == null) {
            throw BridgeException.notSent("app_not_found", "No launchable app matches \"" + appQuery + "\".");
        }
        requireUsableScreen();

        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
        PhoneAccessibilityService.Snapshot before = ax != null ? ax.snapshot() : null;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(launch);
        } catch (RuntimeException e) {
            throw BridgeException.notSent("launch_failed", String.valueOf(e.getMessage()));
        }

        JSONObject out = new JSONObject();
        out.put("outcome", BridgeException.SENT);
        out.put("package", targetPkg);
        if (ax != null) {
            // startActivity only queues the launch; say whether the app really came up.
            out.put("launched", ax.waitForForeground(targetPkg, 4000));
            ax.finishAction(out, before, SystemClock.uptimeMillis(), p);
        }
        return out;
    }

    private JSONObject openUrl(JSONObject p) throws Exception {
        String url = p.optString("url", "").trim();
        if (url.isEmpty()) throw BridgeException.notSent("invalid_args", "url is required.");
        // Uri.parse, never Intent.parseUri: an intent: URL could name any
        // component and carry arbitrary extras.
        Uri uri = Uri.parse(url).normalizeScheme();
        String scheme = uri.getScheme();
        if (scheme == null || scheme.isEmpty()) {
            throw BridgeException.notSent("invalid_url", "The URL needs a scheme, such as https://.");
        }
        if (BLOCKED_SCHEMES.contains(scheme)) {
            throw BridgeException.notSent("blocked_scheme", "The " + scheme + ": scheme is never opened.");
        }
        boolean web = "http".equals(scheme) || "https".equals(scheme);
        if (web && (uri.getHost() == null || uri.getHost().isEmpty())) {
            throw BridgeException.notSent("invalid_url", "The URL has no host.");
        }
        if (!web && !p.optBoolean("allow_deep_link", false)) {
            throw BridgeException.notSent("deep_link_not_allowed",
                    "Only http and https open by default; " + scheme + ": needs allow_deep_link.");
        }
        Intent view = new Intent(Intent.ACTION_VIEW, uri);
        view.addCategory(Intent.CATEGORY_BROWSABLE);
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Prefs.sensitiveGuardEnabled(ctx)) {
            // A link can be a side door into a protected app.
            ResolveInfo handler = ctx.getPackageManager().resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY);
            if (handler != null && handler.activityInfo != null
                    && SensitiveApps.isSensitive(handler.activityInfo.packageName)) {
                throw BridgeException.blockedApp(handler.activityInfo.packageName);
            }
        }
        requireUsableScreen();

        PhoneAccessibilityService ax = PhoneAccessibilityService.instance;
        PhoneAccessibilityService.Snapshot before = ax != null ? ax.snapshot() : null;
        try {
            ctx.startActivity(view);
        } catch (ActivityNotFoundException e) {
            throw BridgeException.notSent("no_handler", "No app on the phone opens " + scheme + ": links.");
        } catch (RuntimeException e) {
            throw BridgeException.notSent("launch_failed", String.valueOf(e.getMessage()));
        }

        JSONObject out = new JSONObject();
        out.put("outcome", BridgeException.SENT);
        if (ax != null) {
            ax.waitForChange(before, 2500);
            ax.finishAction(out, before, SystemClock.uptimeMillis(), p);
        }
        return out;
    }

    private boolean postNotificationsGranted() {
        if (Build.VERSION.SDK_INT >= 33
                && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm == null || nm.areNotificationsEnabled();
    }

    private static JSONArray collectStatusIssues(
            boolean accessibilityEnabled,
            boolean notifListenerEnabled,
            boolean batteryOptIgnored,
            boolean postNotifsGranted) throws Exception {
        JSONArray issues = new JSONArray();
        for (StatusIssues.Issue issue : StatusIssues.collect(BridgeState.get(), accessibilityEnabled,
                notifListenerEnabled, batteryOptIgnored, postNotifsGranted, System.currentTimeMillis() / 1000L)) {
            issues.put(new JSONObject().put("code", issue.code).put("user_action", issue.userAction));
        }
        return issues;
    }
}
