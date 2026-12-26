package com.life798.mini.core

import com.life798.mini.net.SettleBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShowerBillMatcherTest {
    private val startedAt = 1_800_000_000_000L
    private val pending = PendingShowerSettlement(
        DeviceSession("shower-1", "一楼-淋浴 1", startedAt, null), "owner", startedAt + 60_000L
    )

    @Test fun findsZeroChargeBillAlreadyPresentOnRestart() {
        val bill = bill()
        val result = matchShowerBill(pending.copy(endedAt = startedAt + 300_000L), listOf(bill))
        assertEquals(bill, result.bill)
        assertEquals("编号", result.matchedBy)
    }

    @Test fun rejectsBillsOutsideTheSessionWindow() {
        val nextUse = pending.endedAt + 30_000L
        assertNull(matchShowerBill(pending, listOf(bill(startedAt - 60_000L))).bill)
        assertNull(matchShowerBill(pending, listOf(bill(nextUse)), nextUse).bill)
        assertNull(matchShowerBill(pending, listOf(bill(pending.expiresAt))).bill)
    }

    @Test fun rejectsConflictingDeviceIdAndNonWaterBill() {
        val other = bill().copy(deviceId = "other", deviceName = pending.session.deviceName)
        assertNull(matchShowerBill(pending, listOf(other, bill().copy(type = 1))).bill)
    }

    @Test fun usesNormalizedNameOrUnambiguousTimestamp() {
        val named = bill().copy(deviceId = null, deviceName = "一楼 淋浴1")
        val anonymous = bill().copy(deviceId = null)
        assertEquals("名称", matchShowerBill(pending, listOf(named)).matchedBy)
        assertEquals("时间窗口", matchShowerBill(pending, listOf(anonymous)).matchedBy)
        assertNull(matchShowerBill(pending, listOf(anonymous, anonymous.copy(id = "another"))).bill)
    }

    private fun bill(at: Long = pending.endedAt) = SettleBill(
        id = "bill", at = at, yuan = 0.0, deviceId = pending.session.deviceId,
        deviceName = null, type = 91, cata = 6,
    )
}
