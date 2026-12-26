package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.HellobikePayDetail
import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeSession
import com.life798.mini.hellobike.model.HellobikeSettlement

/**
 * 设备页收银台挂载门禁（母本 HellobikePages.kt）：
 * 只有设备页 active 且「有可支付账单」或「存在未关闭的原支付尝试」时才挂载收银台。
 */
internal fun showPaymentSheet(active: Boolean, state: HellobikeUiState): Boolean {
    val session = state.session
    return active && state.paymentVisible && (state.canShowPayment ||
        session?.paymentAttempt != null && session.settlement != HellobikeSettlement.Closed)
}

/** Ended 且仍在查询账单/结果时为「核对账单中」，此时保留主操作显示进度。 */
internal fun checkingBill(session: HellobikeSession?, loadingDevice: Boolean, busy: Boolean): Boolean =
    session?.phase == HellobikePhase.Ended && !session.dismissible && (loadingDevice || busy)

/** Ended 阶段主操作是否可显示：核对账单中，或有可支付账单。 */
internal fun endedPaymentAvailable(state: HellobikeUiState): Boolean =
    checkingBill(state.session, state.loadingDevice, state.busy) || state.canShowPayment

/** showPayment() 拿到 detail 后的处理：空/不可支付复位收银台，unsupported 走官方，其余加载通道。 */
internal enum class PaymentDetailDecision { Reset, Official, Load }

internal fun paymentDetailDecision(detail: HellobikePayDetail?, hasAttempt: Boolean = false): PaymentDetailDecision = when {
    detail == null -> PaymentDetailDecision.Reset
    !hasAttempt && detail.unsupported != null -> PaymentDetailDecision.Official
    !detail.payable -> PaymentDetailDecision.Reset
    else -> PaymentDetailDecision.Load
}
