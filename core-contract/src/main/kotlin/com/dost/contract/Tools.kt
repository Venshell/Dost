package com.dost.contract

/** Tool registry metadata: risk + tier matrix (capability resolution). */
object ToolRegistry {
    private val t1 = setOf(Tier.ACCESSIBILITY)
    private val t12 = setOf(Tier.ACCESSIBILITY, Tier.SHIZUKU)
    private val t2 = setOf(Tier.SHIZUKU)
    val specs: List<ToolSpec> = listOf(
        ToolSpec("mobile_snapshot", RiskLevel.READ, t12),
        ToolSpec("mobile_screenshot", RiskLevel.READ, t12),
        ToolSpec("mobile_click", RiskLevel.WRITE, t12),
        ToolSpec("mobile_type", RiskLevel.WRITE, t12),
        ToolSpec("mobile_swipe", RiskLevel.WRITE, t12),
        ToolSpec("mobile_press_button", RiskLevel.WRITE, t12),
        ToolSpec("mobile_pinch", RiskLevel.WRITE, t12),
        // Clipboard may hold passwords/codes: SENSITIVE so BALANCED cards too.
        ToolSpec("dost_clipboard", RiskLevel.SENSITIVE, t12),
        ToolSpec("mobile_open_app", RiskLevel.WRITE, t12),
        ToolSpec("mobile_list_apps", RiskLevel.READ, t12),
        ToolSpec("wait_for_node", RiskLevel.READ, t12),
        ToolSpec("start_intent", RiskLevel.SENSITIVE, t12),
        ToolSpec("vdisplay_create", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_stop", RiskLevel.WRITE, t2),
        ToolSpec("dost_get_policy", RiskLevel.READ, t1),
        ToolSpec("dost_get_device_state", RiskLevel.READ, t12),
        ToolSpec("dost_get_notifications", RiskLevel.SENSITIVE, t1),
        ToolSpec("dost_ask", RiskLevel.WRITE, t1),
        ToolSpec("dost_release_control", RiskLevel.WRITE, t1),
        ToolSpec("dost_downgrade_policy", RiskLevel.WRITE, t1),
        // M2: legacy fork actions get registry entries so every RPC is gated.
        ToolSpec("dost_shell", RiskLevel.SENSITIVE, t2),
        ToolSpec("dost_ui_dump", RiskLevel.SENSITIVE, t2),
        ToolSpec("dost_input_text", RiskLevel.WRITE, t2),
        ToolSpec("dost_reply_notification", RiskLevel.SENSITIVE, t1),
        ToolSpec("dost_open_url", RiskLevel.WRITE, t12),
        ToolSpec("dost_set_floating_icon", RiskLevel.WRITE, t1),
        ToolSpec("vdisplay_open_app", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_click", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_swipe", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_key", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_type", RiskLevel.WRITE, t2),
        ToolSpec("vdisplay_screenshot", RiskLevel.READ, t2),
        ToolSpec("vdisplay_tree", RiskLevel.READ, t2),
        ToolSpec("vdisplay_status", RiskLevel.READ, t2),
        ToolSpec("vdisplay_wait", RiskLevel.READ, t2),
    )
    private val byName = specs.associateBy { it.name }
    fun spec(name: String): ToolSpec? = byName[name]
    /** Lowest available tier that can run the tool, or null. */
    fun resolveTier(name: String, available: Set<Tier>): Tier? =
        byName[name]?.tiers?.filter { it in available }?.minByOrNull { it.ordinal }
}
