package com.dost.protocol

import com.dost.contract.*

/**
 * M2 Step 4: MCP/JSON-RPC framing, tool routing and `_meta` lease injection.
 * Depends only on :core-contract; the only reachable execution surface is
 * [PolicyExecutor]. Transport (Funnel/relay sockets) stays with the host,
 * which hands request frames here. Minimal JSON codec included so the
 * module stays pure JVM with zero third-party dependencies.
 */
class McpProtocol(private val executor: PolicyExecutor) {

    /** Returns the response frame, or null for notifications. */
    fun handleJson(frame: String): String? {
        val req = runCatching { Json.parse(frame) as? Map<*, *> }.getOrNull()
            ?: return Json.stringify(error(null, -32700, "Parse error"))
        val id = req["id"]
        val method = req["method"] as? String
            ?: return if (id == null) null else Json.stringify(error(id, -32600, "Invalid Request"))
        val params = (req["params"] as? Map<*, *>) ?: emptyMap<Any, Any>()
        val result: Any? = when (method) {
            "initialize" -> mapOf(
                "protocolVersion" to (params["protocolVersion"] ?: "2025-03-26"),
                "capabilities" to mapOf("tools" to emptyMap<String, Any>()),
                "serverInfo" to mapOf("name" to "dost", "version" to "0.1.0-m2"),
            )
            "ping" -> emptyMap<String, Any>()
            "tools/list" -> mapOf("tools" to ToolRegistry.specs.map {
                mapOf("name" to it.name, "description" to "${it.name} (${it.risk})",
                    "inputSchema" to mapOf("type" to "object"))
            })
            "tools/call" -> callTool(params)
            else -> return if (id == null) null
                    else Json.stringify(error(id, -32601, "Method not found: $method"))
        }
        if (id == null) return null
        return Json.stringify(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))
    }

    private fun callTool(params: Map<*, *>): Map<String, Any?> {
        val name = params["name"] as? String ?: ""
        val rawArgs = (params["arguments"] as? Map<*, *>) ?: emptyMap<Any, Any>()
        val meta = (params["_meta"] as? Map<*, *>) ?: (rawArgs["_meta"] as? Map<*, *>) ?: emptyMap<Any, Any>()
        val args = LinkedHashMap<String, Any?>()
        for ((k, v) in rawArgs) if (k != "_meta") args[k.toString()] = v
        // _meta: goal (approval batching), lease_ttl_sec (clamped by policy),
        // client_id (connection lifecycle). Missing/illegal meta never rejects.
        val goal = meta["goal"] as? String
        (meta["lease_ttl_sec"] as? Number)?.let {
            args["lease_ttl_sec"] = it.toLong().coerceIn(1, 180)
        }
        (meta["client_id"] as? String)?.let { executor.onClientConnected(it) }
        val call = ToolCall(
            id = (params["id"]?.toString()) ?: "call-${System.nanoTime()}",
            tool = name, args = args, goal = goal,
        )
        return when (val r = executor.execute(call)) {
            is ToolResult.Ok -> mapOf(
                "content" to listOf(mapOf("type" to "text", "text" to Json.stringify(r.payload))),
                "structuredContent" to r.payload,
                "_meta" to mapOf("active_signals" to r.activeSignals),
                "isError" to false,
            )
            is ToolResult.Err -> mapOf(
                "content" to listOf(mapOf("type" to "text", "text" to "${r.error.code}: ${r.message}")),
                "_meta" to mapOf("active_signals" to executor.leaseState().let {
                    mapOf("marquee_active" to it.marqueeActive,
                        "virtual_display_id" to it.virtualDisplayId,
                        "virtual_display_ttl_sec" to it.ttlRemainingSec)
                }, "error_code" to r.error.code),
                "isError" to true,
            )
        }
    }

    private fun error(id: Any?, code: Int, message: String) = mapOf(
        "jsonrpc" to "2.0", "id" to id,
        "error" to mapOf("code" to code, "message" to message),
    )
}

/** Minimal JSON parser/serializer (objects, arrays, strings, numbers, bool, null). */
internal object Json {
    fun parse(s: String): Any? {
        val p = Parser(s); p.ws(); val v = p.value(); p.ws()
        require(p.i == s.length) { "trailing input" }
        return v
    }
    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? = when {
            i >= s.length -> error("eof")
            s[i] == '{' -> obj(); s[i] == '[' -> arr(); s[i] == '"' -> str()
            s.startsWith("true", i) -> { i += 4; true }
            s.startsWith("false", i) -> { i += 5; false }
            s.startsWith("null", i) -> { i += 4; null }
            else -> num()
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); require(s[i] == ':'); i++; ws()
                m[k] = value(); ws()
                if (s[i] == '}') { i++; return m }
                require(s[i] == ','); i++
            }
        }
        fun arr(): List<Any?> {
            val l = mutableListOf<Any?>(); i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                ws(); l += value(); ws()
                if (s[i] == ']') { i++; return l }
                require(s[i] == ','); i++
            }
        }
        fun str(): String {
            require(s[i] == '"'); i++; val sb = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> sb.append(s[i])
                    }
                    i++
                } else sb.append(s[i++])
            }
            i++; return sb.toString()
        }
        fun num(): Number {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            val text = s.substring(start, i)
            return text.toLongOrNull() ?: text.toDouble()
        }
    }
    fun stringify(v: Any?): String = buildString { write(v) }
    private fun StringBuilder.write(v: Any?) {
        when (v) {
            null -> append("null")
            is String -> { append('"')
                for (c in v) when (c) {
                    '"' -> append("\\\""); '\\' -> append("\\\\")
                    '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
                append('"') }
            is Number, is Boolean -> append(v.toString())
            is Map<*, *> -> { append('{')
                v.entries.forEachIndexed { idx, (k, value) ->
                    if (idx > 0) append(','); write(k.toString()); append(':'); write(value) }
                append('}') }
            is Iterable<*> -> { append('[')
                v.forEachIndexed { idx, e -> if (idx > 0) append(','); write(e) }
                append(']') }
            is Array<*> -> write(v.toList())
            else -> write(v.toString())
        }
    }
}
