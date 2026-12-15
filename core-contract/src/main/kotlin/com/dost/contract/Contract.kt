package com.dost.contract

/** Frozen M1 contract. Pure Kotlin, zero Android dependencies. */

enum class ApprovalPolicy { STRICT, BALANCED, AUTONOMOUS }

enum class RiskLevel { READ, WRITE, SENSITIVE }

enum class Tier { ACCESSIBILITY, SHIZUKU, ROOT }

enum class DostError(val code: String) {
    PENDING_APPROVAL("ERR_PENDING_APPROVAL"),
    USER_ABORTED("ERR_USER_ABORTED"),
    APPROVAL_TIMEOUT("ERR_APPROVAL_TIMEOUT"),
    APPROVAL_TIMEOUT_SCREEN_OFF("ERR_APPROVAL_TIMEOUT_SCREEN_OFF"),
    VDISPLAY_TERMINATED_BY_USER("ERR_VDISPLAY_TERMINATED_BY_USER"),
    SELF_TARGET_BLOCKED("ERR_SELF_TARGET_BLOCKED"),
    GUARD_UNAVAILABLE("ERR_GUARD_UNAVAILABLE"),
    ESTOP_LOCKED("ERR_ESTOP_LOCKED"),
}

data class ToolSpec(
    val name: String,
    val risk: RiskLevel,
    val tiers: Set<Tier>,
    val sensitive: Boolean = risk == RiskLevel.SENSITIVE,
)

data class ToolCall(val id: String, val tool: String, val args: Map<String, Any?> = emptyMap(), val goal: String? = null)

sealed interface ToolResult {
    data class Ok(val payload: Map<String, Any?> = emptyMap(), val activeSignals: Map<String, Any?> = emptyMap()) : ToolResult
    data class Err(val error: DostError, val message: String) : ToolResult
}

/** Capability driver: implemented by :driver adapters, consumed only via policy. */
interface Driver {
    fun execute(call: ToolCall): ToolResult
    fun isScreenInteractive(): Boolean
    fun destroyVirtualDisplay(displayId: Int)
    fun availableTiers(): Set<Tier>
}

/** Single interception point: :protocol may only talk to this, never to Driver. */
interface PolicyExecutor {
    fun execute(call: ToolCall): ToolResult
    fun policy(): ApprovalPolicy
    fun emergencyStop()
    fun releaseControl(reason: String)
}

enum class GuardState { IDLE, ACTIVE_EXECUTION, AWAITING_APPROVAL, ESTOP_LOCKED }

data class LeaseState(val marqueeActive: Boolean, val virtualDisplayId: Int?, val ttlRemainingSec: Long?)
