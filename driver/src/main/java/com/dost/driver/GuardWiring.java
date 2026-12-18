package com.dost.driver;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import com.dost.contract.ApprovalPolicy;
import com.dost.contract.ApprovalPresenter;
import com.dost.contract.ApprovalRequest;
import com.dost.contract.AuditSink;
import com.dost.contract.Driver;
import com.dost.contract.RiskLevel;
import com.dost.contract.SensitiveMode;
import com.dost.contract.Tier;
import com.dost.contract.ToolCall;
import com.dost.contract.ToolResult;
import com.dost.policy.PolicyEngine;
import com.dost.protocol.McpProtocol;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * M2 adapter layer (plan §4): the only place tool-name mapping lives.
 * Protocol -> PolicyEngine -> DriverAdapter -> legacy RpcDispatcher actions.
 * Driver internals are frozen; this file only translates names/params and
 * presents approval cards through the existing FloatingUi.
 */
final class GuardWiring {
    private static final String TAG = "Dost";

    /** New tool name -> legacy RpcDispatcher action. */
    static final Map<String, String> NEW_TO_LEGACY = new LinkedHashMap<>();
    /** Legacy action -> new tool name (reverse, for the tsfunnel RPC entry). */
    static final Map<String, String> LEGACY_TO_NEW = new LinkedHashMap<>();
    static {
        map("mobile_snapshot", "get_tree");
        map("mobile_screenshot", "screenshot");
        map("mobile_click", "click");
        map("mobile_type", "type");
        map("mobile_swipe", "scroll");
        map("mobile_press_button", "global_action");
        map("mobile_pinch", "pinch");
        map("dost_clipboard", "clipboard");
        map("mobile_open_app", "open_app");
        map("mobile_list_apps", "list_apps");
        map("wait_for_node", "wait");
        map("start_intent", "start_intent");
        map("dost_open_url", "open_url");
        map("vdisplay_create", "virtual_start");
        map("vdisplay_stop", "virtual_stop");
        map("vdisplay_open_app", "virtual_open_app");
        map("vdisplay_click", "virtual_click");
        map("vdisplay_swipe", "virtual_swipe");
        map("vdisplay_key", "virtual_key");
        map("vdisplay_type", "virtual_type");
        map("vdisplay_screenshot", "virtual_screenshot");
        map("vdisplay_tree", "virtual_tree");
        map("vdisplay_status", "virtual_status");
        map("vdisplay_wait", "virtual_wait_for_change");
        map("dost_get_device_state", "status");
        map("dost_get_notifications", "get_notifications");
        map("dost_reply_notification", "reply_notification");
        map("dost_shell", "shell");
        map("dost_ui_dump", "ui_dump");
        map("dost_input_text", "input_text");
        map("dost_set_floating_icon", "set_floating_icon");
        map("dost_release_control", "release_control");
        map("dost_downgrade_policy", "downgrade_policy");
        // Policy-internal tools (audit A-C3): handled in PolicyEngine,
        // never reach the driver, but need legacy names so tsfunnel
        // actions route through policy instead of bypassing it.
        map("dost_get_policy", "get_policy");
        map("dost_ask", "ask");
    }
    private static void map(String newName, String legacy) {
        NEW_TO_LEGACY.put(newName, legacy);
        LEGACY_TO_NEW.putIfAbsent(legacy, newName);
    }

    private static volatile GuardWiring instance;
    final PolicyEngine policy;
    final McpProtocol protocol;
    private final Context ctx;
    private final RpcDispatcher rpc;
    volatile FloatingUi floatingUi;

    private GuardWiring(Context ctx, RpcDispatcher rpc) {
        this.ctx = ctx.getApplicationContext();
        this.rpc = rpc;
        AuditSink audit = new AuditSink() {
            @Override public void record(String event, Map<String, ?> fields) {
                Log.i(TAG, "audit " + event + " " + fields);
            }
        };
        ApprovalPolicy initial = policyFromPrefs();
        this.policy = new PolicyEngine(new DriverAdapter(), initial,
                new FloatingPresenter(), com.dost.contract.SystemClock.INSTANCE, audit);
        this.protocol = new McpProtocol(policy);
        // The accessibility service may have attached its floating UI
        // before this wiring existed (first RPC after an overlay
        // install); pick it up now rather than presenting as
        // unavailable until the user toggles accessibility off/on.
        this.floatingUi = ApprovalGate.get().currentUi();
    }

    static GuardWiring get(Context ctx, RpcDispatcher rpc) {
        GuardWiring local = instance;
        if (local == null) {
            synchronized (GuardWiring.class) {
                if (instance == null) instance = new GuardWiring(ctx, rpc);
                local = instance;
            }
        }
        return local;
    }
    static GuardWiring peek() { return instance; }

    /** Last real agent tool call (wall clock ms), 0 while none this process. */
    private static volatile long lastAgentCallAtMs;
    private static volatile String lastAgentName = "";

    static long lastAgentCallAtMs() { return lastAgentCallAtMs; }

    static String lastAgentName() { return lastAgentName; }

    void attachUi(FloatingUi ui) { floatingUi = ui; }
    void detachUi(FloatingUi ui) { if (floatingUi == ui) floatingUi = null; }
    boolean hasPendingApproval() { return policy.hasPendingApproval(); }
    boolean estopLocked() {
        return policy.guardState() == com.dost.contract.GuardState.ESTOP_LOCKED;
    }
    int rejectAllApprovals() { return policy.rejectAllApprovals(); }

    /**
     * Prefs approval mode -> policy tier, all three branches. The old
     * two-branch form (full ? AUTONOMOUS : BALANCED) made STRICT
     * unreachable: "ask" silently ran as BALANCED while the UI promised
     * every write would card (audit A-C1).
     */
    private ApprovalPolicy policyFromPrefs() {
        String mode = Prefs.approvalMode(ctx);
        if (Prefs.APPROVAL_FULL.equals(mode)) return ApprovalPolicy.AUTONOMOUS;
        if (Prefs.APPROVAL_ASK.equals(mode)) return ApprovalPolicy.STRICT;
        return ApprovalPolicy.BALANCED;
    }

    private static String prefsModeFor(ApprovalPolicy p) {
        switch (p) {
            case AUTONOMOUS: return Prefs.APPROVAL_FULL;
            case STRICT: return Prefs.APPROVAL_ASK;
            default: return Prefs.APPROVAL_DELEGATE;
        }
    }

    /** Sync the policy tier with the legacy approval-mode preference. */
    void syncPolicyFromPrefs() {
        policy.setPolicy(policyFromPrefs());
    }

    /**
     * Legacy RPC entry (tsfunnel action names): route through policy.
     * Unmapped actions (pairing_code) keep the direct path; they are not tools.
     */
    JSONObject dispatchLegacy(String action, JSONObject params, long deadline,
                              String callerName, long leaseTtlMs) {
        String tool = LEGACY_TO_NEW.get(action);
        if (tool == null) return rpc.dispatch(action, params, deadline, callerName, leaseTtlMs);
        lastAgentCallAtMs = System.currentTimeMillis();
        if (callerName != null && !callerName.isEmpty()) lastAgentName = callerName;
        syncPolicyFromPrefs();
        Map<String, Object> args = jsonToMap(params);
        args.put("_caller_name", callerName);
        args.put("_lease_ttl_ms", leaseTtlMs);
        args.put("_deadline_uptime_ms", deadline);
        ToolResult result = policy.execute(new ToolCall(
                "rpc-" + SystemClock.uptimeMillis(), tool, args, null));
        if ("dost_downgrade_policy".equals(tool) && result instanceof ToolResult.Ok) {
            // Policy tightened itself; persist to prefs or the next
            // syncPolicyFromPrefs() would silently restore the looser
            // tier, and the UI would keep showing the old mode. Only
            // ever writes a stricter-or-equal mode (policy refuses
            // loosening), so this cannot raise the tier.
            Prefs.setApprovalMode(ctx, prefsModeFor(policy.policy()));
        }
        if ("dost_release_control".equals(tool) && result instanceof ToolResult.Ok) {
            // Policy cleared its marquee lease; the visual marquee runs on
            // its own timers (AgentOverlay lease, FloatingUi last-action),
            // so clear those too — release means off now, not at timeout.
            PhoneAccessibilityService.releaseControlVisuals();
        }
        if (result instanceof ToolResult.Ok) {
            JSONObject out = mapToJson(((ToolResult.Ok) result).getPayload());
            try {
                out.put("_meta", mapToJson(new HashMap<String, Object>() {{
                    put("active_signals", ((ToolResult.Ok) result).getActiveSignals());
                }}));
            } catch (Exception ignored) {}
            return out;
        }
        ToolResult.Err err = (ToolResult.Err) result;
        return BridgeException.notSent(err.getError().getCode(), err.getMessage()).toJson(true);
    }

    // ------------------------------------------------------------ presenter
    private final class FloatingPresenter implements ApprovalPresenter {
        private final Map<String, ApprovalGate.Request> live = new HashMap<>();
        @Override
        public boolean present(ApprovalRequest request, Function0<Unit> onTouched,
                               Function1<? super Boolean, Unit> onDecision) {
            FloatingUi ui = floatingUi;
            if (ui == null) {
                // Self-heal any attach-order race the same way.
                ui = ApprovalGate.get().currentUi();
                if (ui != null) floatingUi = ui;
            }
            if (ui == null) return false;
            ApprovalGate.Request req = new ApprovalGate.Request(
                    request.getTitle(), request.getDetail(), request.getConsequence(),
                    request.getSourceLabel(),
                    request.getRisk() == RiskLevel.SENSITIVE
                            ? ApprovalGate.Risk.HIGH : ApprovalGate.Risk.LOW);
            req.command = request.getCommand();
            req.toolName = request.getTool();
            req.targetPackage = request.getTargetPackage();
            // Agent-stated purpose wins; otherwise derive a plain-language
            // one from the command so the card never headlines raw shell.
            req.purpose = request.getPurpose() != null && !request.getPurpose().isEmpty()
                    ? request.getPurpose()
                    : request.getCommand() != null
                            ? ShellPurpose.describe(ctx, request.getCommand()) : null;
            req.onTouch = () -> onTouched.invoke();
            req.queueTotal = request.getQueueTotal();
            req.onRejectAll = () -> rejectAllApprovals();
            synchronized (live) { live.put(request.getId(), req); }
            try {
                ui.showApprovalCard(req, outcome -> {
                    synchronized (live) { live.remove(request.getId()); }
                    onDecision.invoke("approved".equals(outcome));
                });
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "approval card failed to show", t);
                synchronized (live) { live.remove(request.getId()); }
                return false;
            }
        }
        @Override
        public void dismiss(String requestId, String reason) {
            ApprovalGate.Request req;
            synchronized (live) { req = live.remove(requestId); }
            if (req != null && req.dismissUi != null) {
                try { req.dismissUi.run(); } catch (Throwable ignored) {}
            }
        }
    }

    // --------------------------------------------------------------- driver
    private final class DriverAdapter implements Driver {
        @Override
        public ToolResult execute(ToolCall call) {
            if ("dost_ask".equals(call.getTool())) {
                // Approval card was the question; decision already collected.
                Map<String, Object> payload = new HashMap<>();
                payload.put("outcome", "sent");
                payload.put("answer", "approved");
                return new ToolResult.Ok(payload, new HashMap<>());
            }
            String legacy = NEW_TO_LEGACY.get(call.getTool());
            if (legacy == null) {
                return new ToolResult.Err(com.dost.contract.DostError.GUARD_UNAVAILABLE,
                        "No driver action for " + call.getTool());
            }
            // Defence in depth: policy already refuses dost_shell while
            // the generic-shell opt-in is off (via shellEnabled), but the
            // driver re-checks so no path around policy reaches the shell.
            if ("dost_shell".equals(call.getTool()) && !Prefs.genericShell(ctx)) {
                return new ToolResult.Err(com.dost.contract.DostError.GUARD_UNAVAILABLE,
                        "Generic shell is off. Enable it in Dost Settings "
                                + "(通用 shell) before running shell commands.");
            }
            Map<String, Object> args = new LinkedHashMap<>(call.getArgs());
            // Purpose is card copy for the user, not a shell parameter.
            args.remove("purpose");
            String callerName = String.valueOf(args.remove("_caller_name"));
            Object lease = args.remove("_lease_ttl_ms");
            Object deadline = args.remove("_deadline_uptime_ms");
            JSONObject params = mapToJson(args);
            long budgetDeadline = deadline instanceof Number
                    ? ((Number) deadline).longValue()
                    : SystemClock.uptimeMillis() + 15_000;
            long leaseMs = lease instanceof Number ? ((Number) lease).longValue() : 0L;
            // Inner ApprovalGate must not re-card only when policy really
            // showed a card for this call (audit S-H2). An auto-approved
            // call leaves inner triggers (e.g. sensitive virtual open with
            // the guard off) free to card on their own.
            if (Boolean.TRUE.equals(args.remove("_policy_carded"))) {
                ApprovalGate.POLICY_APPROVED.set(Boolean.TRUE);
            }
            try {
                JSONObject out = rpc.dispatch(legacy, params, budgetDeadline,
                        "null".equals(callerName) ? "" : callerName, leaseMs);
                return new ToolResult.Ok(jsonToMap(out), new HashMap<>());
            } finally {
                ApprovalGate.POLICY_APPROVED.remove();
            }
        }
        @Override
        public boolean isScreenInteractive() {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        }
        @Override
        public void destroyVirtualDisplay(int displayId) {
            try {
                rpc.dispatch("virtual_stop", new JSONObject(),
                        SystemClock.uptimeMillis() + 10_000, "", 0L);
            } catch (Throwable t) {
                Log.w(TAG, "destroyVirtualDisplay failed: " + t.getClass().getSimpleName());
            }
        }
        @Override
        public Set<Tier> availableTiers() {
            Set<Tier> tiers = new HashSet<>();
            if (PhoneAccessibilityService.instance != null) tiers.add(Tier.ACCESSIBILITY);
            if (Prefs.shizukuEnabled(ctx) && ShizukuShell.binderAlive()
                    && ShizukuShell.permissionGranted()) {
                tiers.add(Tier.SHIZUKU);
                // ROOT only when Shizuku actually runs as uid 0 and the
                // user selected tier 3 (audit S-M5: pref alone lied).
                if (Prefs.permissionTier(ctx) >= 3 && ShizukuShell.uid() == 0) {
                    tiers.add(Tier.ROOT);
                }
            }
            return tiers;
        }
        @Override public String ownPackage() { return ctx.getPackageName(); }
        @Override public String foregroundPackage() {
            // Live window query, not the accessibility-event cache: the cache
            // goes stale on app switches (last event can still name Dost
            // after the user has left it), which false-blocked shell calls.
            PhoneAccessibilityService svc = PhoneAccessibilityService.instance;
            if (svc != null) {
                String live = svc.foregroundPackage();
                if (live != null && !live.isEmpty()) return live;
            }
            String pkg = PhoneAccessibilityService.lastPackage;
            return pkg == null || pkg.isEmpty() ? null : pkg;
        }
        @Override public List<String> visiblePackages() {
            PhoneAccessibilityService svc = PhoneAccessibilityService.instance;
            if (svc == null) return null;
            List<String> out = svc.visiblePackageList();
            if (out.isEmpty()) {
                String fg = foregroundPackage();
                if (fg != null) out.add(fg);
            }
            return out;
        }
        @Override public String resolvePackage(String query) {
            try {
                return rpc.resolveAppPackage(query);
            } catch (Throwable t) {
                return null;
            }
        }
        @Override public boolean pairingPending() {
            return PairingApproval.isPending();
        }
        @Override public boolean isSensitivePackage(String pkg) {
            return pkg != null && Prefs.sensitiveGuardEnabled(ctx) && SensitiveApps.isSensitive(pkg);
        }
        /**
         * User-set sensitive list (Settings, persisted via DostHost).
         * FOLLOW keeps the built-in sensitive-app guard in charge;
         * ALWAYS_ASK cards every action on the package in any policy,
         * FORBIDDEN blocks it outright.
         */
        @Override public SensitiveMode sensitiveMode(String pkg) {
            if (pkg == null || pkg.isEmpty()) return SensitiveMode.FOLLOW;
            String mode = Prefs.sensitiveModes(ctx).get(pkg);
            if (Prefs.SENSITIVE_ALWAYS_ASK.equals(mode)) return SensitiveMode.ALWAYS_ASK;
            if (Prefs.SENSITIVE_FORBIDDEN.equals(mode)) return SensitiveMode.FORBIDDEN;
            return SensitiveMode.FOLLOW;
        }
        /**
         * Policy gate for dost_shell (and dost_ui_dump, which rides the
         * same shell backend): needs both the Shizuku backend and the
         * user's generic-shell opt-in. See Prefs.genericShell for the
         * grandfathering of existing Shizuku installs.
         */
        @Override public boolean shellEnabled() {
            return Prefs.shizukuEnabled(ctx) && Prefs.genericShell(ctx);
        }
    }

    // ------------------------------------------------------------ json glue
    static Map<String, Object> jsonToMap(JSONObject obj) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (obj == null) return out;
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            out.put(k, jsonValue(obj.opt(k)));
        }
        return out;
    }
    private static Object jsonValue(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof JSONObject) return jsonToMap((JSONObject) v);
        if (v instanceof JSONArray) {
            List<Object> list = new ArrayList<>();
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++) list.add(jsonValue(arr.opt(i)));
            return list;
        }
        return v;
    }
    static JSONObject mapToJson(Map<String, ?> map) {
        JSONObject out = new JSONObject();
        if (map == null) return out;
        for (Map.Entry<String, ?> e : map.entrySet()) {
            try { out.put(e.getKey(), jsonOut(e.getValue())); } catch (Exception ignored) {}
        }
        return out;
    }
    private static Object jsonOut(Object v) {
        if (v == null) return JSONObject.NULL;
        if (v instanceof Map) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet())
                m.put(String.valueOf(e.getKey()), e.getValue());
            return mapToJson(m);
        }
        if (v instanceof Iterable) {
            JSONArray arr = new JSONArray();
            for (Object e : (Iterable<?>) v) arr.put(jsonOut(e));
            return arr;
        }
        return v;
    }
}
