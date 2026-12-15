package com.dost.protocol

import com.dost.contract.PolicyExecutor

/** M1 skeleton: MCP transport lands in M2 (Step 4). Only PolicyExecutor is reachable. */
class McpProtocol(private val executor: PolicyExecutor)
