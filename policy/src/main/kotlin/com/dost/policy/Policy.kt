package com.dost.policy

import com.dost.contract.*

/** M1 skeleton. Full guard state machine lands in M2 (Step 3). */
class PolicyEngine(private val driver: Driver, @Volatile private var current: ApprovalPolicy = ApprovalPolicy.BALANCED) : PolicyExecutor {
    @Volatile var state: GuardState = GuardState.IDLE; private set
    override fun execute(call: ToolCall): ToolResult {
        if (state == GuardState.ESTOP_LOCKED) return ToolResult.Err(DostError.ESTOP_LOCKED, "Emergency stop locked")
        state = GuardState.ACTIVE_EXECUTION
        return try { driver.execute(call) } finally { if (state != GuardState.ESTOP_LOCKED) state = GuardState.IDLE }
    }
    override fun policy() = current
    fun setPolicy(p: ApprovalPolicy) { current = p }
    override fun emergencyStop() { state = GuardState.ESTOP_LOCKED }
    fun resume() { if (state == GuardState.ESTOP_LOCKED) state = GuardState.IDLE }
    override fun releaseControl(reason: String) {}
}
