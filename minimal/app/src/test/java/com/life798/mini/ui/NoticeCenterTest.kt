package com.life798.mini.ui

import com.life798.mini.core.Platform
import com.life798.mini.core.PlatformSession
import com.life798.mini.core.SessionState
import org.junit.Assert.*
import org.junit.Test

class NoticeCenterTest {
    private fun state(hui: SessionState = SessionState.ACTIVE, pg: SessionState = SessionState.ACTIVE): UiState =
        UiState(accounts = mapOf(
            Platform.HUI798 to PlatformSession(Platform.HUI798, state = hui),
            Platform.PANGGUAI to PlatformSession(Platform.PANGGUAI, state = pg),
        ))

    @Test fun bikeNotLoggedInShowsWarnAndClickOpensBikeLogin() {
        var clicked = 0
        val notices = buildNotices(state(), onFix = {}, bikeConnected = false, onBikeLogin = { clicked++ })
        assertEquals(1, notices.size)
        assertEquals("auth.hellobike.empty", notices.single().id)
        assertEquals(NoticeLevel.WARN, notices.single().level)
        assertEquals("哈啰未登录，无法使用骑行服务", notices.single().text)
        notices.single().onAction()
        assertEquals(1, clicked)
    }

    @Test fun bikeExpiredShowsErrorAndDisappearsWhenConnected() {
        var clicked = 0
        val expired = buildNotices(state(), onFix = {}, bikeExpired = true, onBikeLogin = { clicked++ })
        assertEquals(1, expired.size)
        assertEquals("auth.hellobike.expired", expired.single().id)
        assertEquals(NoticeLevel.ERROR, expired.single().level)
        expired.single().onAction()
        assertEquals(1, clicked)
        assertTrue(buildNotices(state(), onFix = {}, bikeConnected = true, bikeExpired = false).isEmpty())
    }

    @Test fun existingHui798AndPangguaiNoticesAreUnchanged() {
        val notices = buildNotices(state(hui = SessionState.EXPIRED, pg = SessionState.EMPTY),
            onFix = {}, bikeConnected = false)
        assertEquals(listOf("auth.798.expired", "auth.hellobike.empty"), notices.map { it.id })
        assertEquals(NoticeLevel.ERROR, notices[0].level)
        assertEquals(NoticeLevel.WARN, notices[1].level)
    }
}
