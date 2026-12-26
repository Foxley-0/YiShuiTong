package com.life798.mini.hellobike.core

import kotlinx.serialization.Serializable

@Serializable
data class LifePayChannel(
    val method: String,
    val name: String,
    val available: Boolean = true,
    val needsOpen: Boolean = false,
    val remark: String? = null,
)

data class LifePaymentLaunch(val id: Long, val orderNo: String, val payload: String, val method: String = "13") {
    override fun toString() = "LifePaymentLaunch([redacted])"
}

enum class RechargePhase { Creating, AwaitingPayment, Checking, Paid, Failed, TimedOut }

data class LifePaymentFeedback(
    val sessionId: String,
    val phase: RechargePhase,
    val loading: Boolean = false,
    val detail: String? = null,
    val cancelled: Boolean = false,
)

fun unionPayResult(status: String?): String? = status?.lowercase()?.takeIf { it in setOf("success", "cancel", "fail") }
