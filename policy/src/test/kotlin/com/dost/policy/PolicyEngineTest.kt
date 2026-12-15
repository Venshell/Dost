package com.dost.policy

import com.dost.contract.*
import org.junit.Assert.*
import org.junit.Test

class PolicyEngineTest {
    private val fake = object : Driver {
        override fun execute(call: ToolCall) = ToolResult.Ok(mapOf("tool" to call.tool))
        override fun isScreenInteractive() = true
        override fun destroyVirtualDisplay(displayId: Int) {}
        override fun availableTiers() = setOf(Tier.ACCESSIBILITY, Tier.SHIZUKU)
    }
    @Test fun passesThrough() { assertTrue(PolicyEngine(fake).execute(ToolCall("1", "mobile_snapshot")) is ToolResult.Ok) }
    @Test fun estopBlocks() { val e = PolicyEngine(fake); e.emergencyStop(); val r = e.execute(ToolCall("1", "mobile_click")); assertTrue(r is ToolResult.Err && r.error == DostError.ESTOP_LOCKED) }
    @Test fun tierResolution() { assertEquals(Tier.ACCESSIBILITY, ToolRegistry.resolveTier("mobile_click", setOf(Tier.SHIZUKU, Tier.ACCESSIBILITY))); assertEquals(Tier.SHIZUKU, ToolRegistry.resolveTier("vdisplay_create", setOf(Tier.ACCESSIBILITY, Tier.SHIZUKU))); assertNull(ToolRegistry.resolveTier("vdisplay_create", setOf(Tier.ACCESSIBILITY))) }
}
