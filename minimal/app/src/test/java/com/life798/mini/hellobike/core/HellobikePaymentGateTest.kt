package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.HellobikePayDetail
import com.life798.mini.hellobike.model.HellobikePayOrder
import com.life798.mini.hellobike.model.HellobikePaymentAttempt
import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeRegion
import com.life798.mini.hellobike.model.HellobikeSession
import com.life798.mini.hellobike.model.HellobikeSettlement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HellobikePaymentGateTest {
    private val region = HellobikeRegion("010", "110101")
    private val order = HellobikePayOrder("order-1", "1.50", "bill")
    private val attempt = HellobikePaymentAttempt(listOf(order), "003", 20L)
    private val ended = HellobikeSession("ride-1", "0123456789", region, HellobikePhase.Ended, 10L,
        sessionId = "s1", amount = "1.50", settlement = HellobikeSettlement.Pending)

    private fun state(session: HellobikeSession = ended, detail: HellobikePayDetail? = null,
        visible: Boolean = false, loadingDevice: Boolean = false, busy: Boolean = false) = HellobikeUiState(
        restoring = false, connectedPhone = "138****0000", sessions = listOf(session),
        selectedSessionId = session.sessionId, payDetail = detail, paymentVisible = visible,
        loadingDevice = loadingDevice, busy = busy)

    @Test fun paidCardZeroBillHasNoPaymentEntryOrCashier() {
        // 有卡还车后：WAIT_PAY / 0.00 / 空 unpaidPayList → payable=false、canShowPayment=false。
        val zero = ended.copy(amount = "0.00", settlement = HellobikeSettlement.Pending)
        val detail = HellobikePayDetail(zero.rideGuid, "trade", "0.00", HellobikeSettlement.Pending, emptyList())
        val s = state(zero, detail, visible = true)
        assertFalse(s.canShowPayment)
        assertFalse(endedPaymentAvailable(s))
        assertFalse(showPaymentSheet(active = true, state = s))
        // 0.00/WAIT_PAY 不得判成已支付，按不可支付复位收银台。
        assertFalse(detail.payable)
        assertEquals(PaymentDetailDecision.Reset, paymentDetailDecision(detail))
        assertEquals(PaymentDetailDecision.Reset, paymentDetailDecision(null))
    }

    @Test fun noCardPayableBillShowsPaymentAndLoadsOptions() {
        val detail = HellobikePayDetail(ended.rideGuid, "trade", "1.50", HellobikeSettlement.Pending, listOf(order))
        val s = state(ended, detail, visible = true)
        assertTrue(s.canShowPayment)
        assertTrue(endedPaymentAvailable(s))
        assertTrue(showPaymentSheet(active = true, state = s))
        assertFalse(showPaymentSheet(active = false, state = s))
        assertFalse(showPaymentSheet(active = true, state = s.copy(paymentVisible = false)))
        assertEquals(PaymentDetailDecision.Load, paymentDetailDecision(detail))
    }

    @Test fun endedActionOnlyWhenCheckingBillOrPayable() {
        // 账单仍在核对中：主操作保留进度，可用于「正在查询费用…」。
        val checking = state(ended, detail = null, busy = true)
        assertTrue(checkingBill(ended, false, true))
        assertTrue(endedPaymentAvailable(checking))
        val loading = state(ended, detail = null, loadingDevice = true)
        assertTrue(endedPaymentAvailable(loading))
        // 核对完成且不可支付：不再露出支付主操作或收银台。
        val done = state(ended, detail = null)
        assertFalse(checkingBill(ended, false, false))
        assertFalse(endedPaymentAvailable(done))
        assertFalse(showPaymentSheet(active = true, state = done))
    }

    @Test fun paymentAttemptRestoresCashierUntilClosed() {
        val pendingAttempt = ended.copy(paymentAttempt = attempt, settlement = HellobikeSettlement.Unknown)
        val s = state(pendingAttempt, detail = null, visible = true)
        assertFalse(s.canShowPayment)
        assertTrue(showPaymentSheet(active = true, state = s))
        assertTrue(showPaymentSheet(active = true, state = s.copy(paymentVisible = true)))
        assertFalse(showPaymentSheet(active = true, state = state(pendingAttempt.copy(settlement = HellobikeSettlement.Closed),
            detail = null, visible = true)))
        assertFalse(showPaymentSheet(active = false, state = s))
    }

    @Test fun unsupportedBillStillRoutesToOfficial() {
        val detail = HellobikePayDetail(ended.rideGuid, "trade", "1.50", HellobikeSettlement.Pending,
            listOf(order), unsupported = "需要实名认证")
        assertFalse(detail.payable)
        assertEquals(PaymentDetailDecision.Official, paymentDetailDecision(detail))
    }
}
