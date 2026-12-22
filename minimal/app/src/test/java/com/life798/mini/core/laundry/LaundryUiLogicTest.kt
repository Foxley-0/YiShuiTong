package com.life798.mini.core.laundry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaundryUiLogicTest {

    private fun session(
        id: String,
        phase: LaundryPhase,
        startedAt: Long = 1_000L,
        expectedEnd: Long? = null,
        pickedUpAt: Long? = null,
    ) = LaundrySession(
        sessionId = id,
        orderNo = "V$id",
        deviceId = "D$id",
        deviceName = "测试洗衣机",
        phase = phase,
        startedAtMillis = startedAt,
        expectedEndMillis = expectedEnd,
        pickedUpAtMillis = pickedUpAt,
    )

    @Test
    fun historyOnlyTerminalStates_sortedDesc() {
        val list = listOf(
            session("run", LaundryPhase.Running, 5_000),
            session("start", LaundryPhase.Starting, 6_000),
            session("endedPicked", LaundryPhase.Ended, 1_000, pickedUpAt = 2_000),
            session("endedWait", LaundryPhase.Ended, 3_000),
            session("closed", LaundryPhase.Closed, 2_000),
        )
        val records = LaundryUiLogic.historyRecords(list)
        assertEquals(listOf("endedWait", "closed", "endedPicked"), records.map { it.sessionId })
        assertTrue(records.none { it.phase == LaundryPhase.Running || it.phase == LaundryPhase.Starting })
    }

    @Test
    fun recordStatusLabels() {
        assertEquals(
            "待取衣",
            LaundryUiLogic.recordStatusLabel(session("a", LaundryPhase.Ended)),
        )
        assertEquals(
            "已完成",
            LaundryUiLogic.recordStatusLabel(session("b", LaundryPhase.Ended, pickedUpAt = 10)),
        )
        assertEquals(
            "已关闭",
            LaundryUiLogic.recordStatusLabel(session("c", LaundryPhase.Closed)),
        )
    }

    @Test
    fun progress_runningValid_math() {
        val s = session("r", LaundryPhase.Running, startedAt = 1_000, expectedEnd = 11_000)
        assertEquals(0f, LaundryUiLogic.progress(s, now = 1_000)!!, 0.0001f)
        assertEquals(0.5f, LaundryUiLogic.progress(s, now = 6_000)!!, 0.0001f)
        assertEquals(1f, LaundryUiLogic.progress(s, now = 20_000)!!, 0.0001f)
    }

    @Test
    fun progress_runningMissingExpected_isIndeterminate() {
        val s = session("r", LaundryPhase.Running, startedAt = 1_000, expectedEnd = null)
        assertNull(LaundryUiLogic.progress(s, now = 5_000))
    }

    @Test
    fun progress_runningInvalidDuration_isIndeterminate() {
        assertNull(
            LaundryUiLogic.progress(
                session("r1", LaundryPhase.Running, startedAt = 10_000, expectedEnd = 10_000),
                now = 12_000,
            )
        )
        assertNull(
            LaundryUiLogic.progress(
                session("r2", LaundryPhase.Running, startedAt = 10_000, expectedEnd = 9_000),
                now = 12_000,
            )
        )
        assertNull(
            LaundryUiLogic.progress(
                session("r3", LaundryPhase.Running, startedAt = 0L, expectedEnd = 9_000),
                now = 12_000,
            )
        )
    }

    @Test
    fun progress_endedIsFull_closedIsNotFull() {
        assertEquals(
            1f,
            LaundryUiLogic.progress(session("e", LaundryPhase.Ended), now = 5_000)!!,
            0.0001f,
        )
        val closed = LaundryUiLogic.progress(
            session("c", LaundryPhase.Closed, startedAt = 1_000, expectedEnd = 11_000),
            now = 20_000,
        )!!
        assertEquals(0f, closed, 0.0001f)
        assertTrue(closed < 1f)
    }
}
