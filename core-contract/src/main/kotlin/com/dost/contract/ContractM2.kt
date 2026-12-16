package com.dost.contract

/** M2 additive contract (plan §2.7). Pure Kotlin, zero Android dependencies. */

fun interface Clock { fun nowMs(): Long }

object SystemClock : Clock { override fun nowMs(): Long = System.currentTimeMillis() }

enum class SensitiveMode { FOLLOW, ALWAYS_ASK, FORBIDDEN }

data class ApprovalRequest(
    val id: String,
    val tool: String,
    val title: String,
    val detail: String,
    val consequence: String,
    val sourceLabel: String,
    val goal: String? = null,
    val targetPackage: String? = null,
    val risk: RiskLevel = RiskLevel.SENSITIVE,
    /** Plain-language final purpose (shell cards); null = presenter derives one. */
    val purpose: String? = null,
    /** Raw shell statement for shell cards; shown only at detailed level. */
    val command: String? = null,
    val queuePosition: Int = 1,
    val queueTotal: Int = 1,
    val deadlineMs: Long = 0,
)

/** Presentation only: policy owns adjudication and every clock. */
interface ApprovalPresenter {
    /** Return false when no card can be shown (fail-closed upstream). */
    fun present(request: ApprovalRequest, onTouched: () -> Unit, onDecision: (Boolean) -> Unit): Boolean
    fun dismiss(requestId: String, reason: String)
}

interface AuditSink { fun record(event: String, fields: Map<String, Any?> = emptyMap()) }

object NoopAuditSink : AuditSink { override fun record(event: String, fields: Map<String, Any?>) {} }
