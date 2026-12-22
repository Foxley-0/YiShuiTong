package com.life798.mini.core.laundry

import org.junit.Assert.assertEquals
import org.junit.Test

class WasherDisplayNameTest {

    @Test
    fun normalName_getsWasherPrefix() {
        assertEquals("胖乖洗衣-1号楼洗衣机", washerDisplayName("1号楼洗衣机"))
    }

    @Test
    fun alreadyPrefixed_notDuplicated() {
        assertEquals("胖乖洗衣-3号楼", washerDisplayName("胖乖洗衣-3号楼"))
    }

    @Test
    fun blankOrSpaces_fallback() {
        assertEquals("胖乖洗衣", washerDisplayName(""))
        assertEquals("胖乖洗衣", washerDisplayName("   "))
        assertEquals("胖乖洗衣", washerDisplayName("\t\n"))
    }

    @Test
    fun nameWithSpacesOrDigitsInMiddle_kept() {
        assertEquals("胖乖洗衣-3号楼 1号机 02", washerDisplayName("3号楼 1号机 02"))
        assertEquals("胖乖洗衣-A区12", washerDisplayName("A区12"))
    }

    @Test
    fun surroundingWhitespace_isTrimmed() {
        assertEquals("胖乖洗衣-2号机", washerDisplayName("  2号机  "))
    }
}
