package com.dost.protocol

import com.dost.contract.*
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    private var lastCall: ToolCall? = null
    private val exec = object : PolicyExecutor {
        override fun execute(call: ToolCall): ToolResult {
            lastCall = call
            return if (call.tool == "mobile_click")
                ToolResult.Ok(mapOf("clicked" to true), mapOf("marquee_active" to true, "policy" to "BALANCED"))
            else ToolResult.Err(DostError.PENDING_APPROVAL, "frozen")
        }
        override fun policy() = ApprovalPolicy.BALANCED
        override fun emergencyStop() {}
        override fun releaseControl(reason: String) {}
        override fun leaseState() = LeaseState(true, 7, 120)
    }
    private val proto = McpProtocol(exec)

    @Test fun initializeAndToolsList() {
        val init = proto.handleJson("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")!!
        assertTrue(init.contains("\"dost\""))
        val list = proto.handleJson("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!
        for (spec in ToolRegistry.specs) assertTrue(spec.name, list.contains("\"${spec.name}\""))
        assertFalse(list.contains("phone_"))
    }
    @Test fun callWithMetaInjectsSignals() {
        val out = proto.handleJson("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"mobile_click","arguments":{"x":1,"y":2},"_meta":{"goal":"open app","lease_ttl_sec":9999,"client_id":"c1"}}}""")!!
        assertTrue(out.contains("active_signals")); assertTrue(out.contains("marquee_active"))
        assertEquals("open app", lastCall!!.goal)
        assertEquals(180L, (lastCall!!.args["lease_ttl_sec"] as Number).toLong()) // ttl clamped
    }
    @Test fun callWithoutMetaAndIllegalMeta() {
        val out = proto.handleJson("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"mobile_click","arguments":{}}}""")!!
        assertTrue(out.contains("\"isError\":false"))
        val out2 = proto.handleJson("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"mobile_click","arguments":{},"_meta":"junk"}}""")!!
        assertTrue(out2.contains("\"isError\":false"))
    }
    @Test fun errorMappingAndNotification() {
        val out = proto.handleJson("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"mobile_type","arguments":{}}}""")!!
        assertTrue(out.contains("ERR_PENDING_APPROVAL")); assertTrue(out.contains("\"isError\":true"))
        assertNull(proto.handleJson("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        assertTrue(proto.handleJson("not json")!!.contains("-32700"))
    }
}
