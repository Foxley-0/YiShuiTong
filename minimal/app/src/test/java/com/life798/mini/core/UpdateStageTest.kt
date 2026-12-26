package com.life798.mini.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateStageTest {

    @Test
    fun progressFraction_andFormatting() {
        assertNull(updateProgressFraction(1024L, -1L))
        assertNull(updateProgressFraction(0L, 0L))
        assertEquals(0.5f, updateProgressFraction(50L, 100L)!!, 0.0001f)
        assertEquals(1f, updateProgressFraction(150L, 100L)!!, 0.0001f)
        assertEquals(0f, updateProgressFraction(0L, 100L)!!, 0.0001f)

        assertEquals("0 B", formatByteCount(0L))
        assertEquals("1.0 KB", formatByteCount(1024L))
        assertEquals("7.6 MB", formatByteCount((7.56 * 1024 * 1024).toLong()))
        assertEquals("0 B / 7.6 MB", formatDownloadProgress(0L, (7.56 * 1024 * 1024).toLong()))
        assertEquals("已下载 1.0 KB", formatDownloadProgress(1024L, -1L))
    }

    @Test
    fun dialogDismissRules_matchBusyStates() {
        assertTrue(UpdateStage.Idle.canDismissDialog)
        assertFalse(UpdateStage.Idle.isBusy)
        assertTrue(UpdateStage.WaitingInstallPermission.canDismissDialog)
        assertTrue(UpdateStage.Failed("x").canDismissDialog)
        assertTrue(UpdateStage.PendingInstall.canDismissDialog)

        assertTrue(UpdateStage.Resolving.isBusy)
        assertTrue(UpdateStage.Downloading(1L, 10L).isBusy)
        assertTrue(UpdateStage.Verifying.isBusy)
        assertFalse(UpdateStage.Resolving.canDismissDialog)
        assertFalse(UpdateStage.Downloading(1L, 10L).canDismissDialog)
        assertFalse(UpdateStage.Verifying.canDismissDialog)
    }

    @Test
    fun userMessages_matchSpecWording() {
        assertEquals("当前渠道未提供可下载的正式 APK", UpdateMessages.NO_RELEASE_APK)
        assertEquals("安装包校验失败/下载内容异常，请重试", UpdateMessages.VERIFY_FAILED)
    }

    @Test
    fun hostEvent_carriesIdTypeAndPath() {
        val e = UpdateHostEvent(3L, UpdateHostEvent.Type.LAUNCH_INSTALLER, "/data/user/0/x.apk")
        assertEquals(3L, e.id)
        assertEquals(UpdateHostEvent.Type.LAUNCH_INSTALLER, e.type)
        assertEquals("/data/user/0/x.apk", e.apkPath)
    }
}
