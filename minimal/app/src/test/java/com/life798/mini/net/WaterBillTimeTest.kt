package com.life798.mini.net

import org.junit.Assert.assertEquals
import org.junit.Test

class WaterBillTimeTest {
    @Test fun updateTimeSupportsSecondsAndMilliseconds() {
        assertEquals(1_800_000_000_000L, waterBillTimeMillis(1_800_000_000L, 1_799_000_000_789L))
        assertEquals(1_800_000_000_123L, waterBillTimeMillis(1_800_000_000_123L, 1_799_000_000L))
    }

    @Test fun fallsBackToCreationTimeInEitherUnit() {
        assertEquals(1_800_000_000_000L, waterBillTimeMillis(0L, 1_800_000_000L))
        assertEquals(1_800_000_000_123L, waterBillTimeMillis(-1L, 1_800_000_000_123L))
        assertEquals(0L, waterBillTimeMillis(0L, -1L))
    }
}
