package com.life798.mini.core

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 冷启动门禁纯逻辑单测：覆盖无 token / 离线 / 双过期 / 一有效 / 超时与网络错。 */
class StartupGateTest {

    private fun active(platform: Platform, token: String, phone: String = "13800000000") =
        PlatformSession(
            platform = platform,
            token = token,
            uid = "uid-$token",
            phone = phone,
            state = SessionState.ACTIVE,
        )

    private fun empty(platform: Platform) = PlatformSession(platform)

    @Test
    fun noToken_goesLogin_withoutVerify() = runBlocking {
        var called = 0
        val result = StartupGate.evaluate(
            stored = mapOf(Platform.HUI798 to empty(Platform.HUI798), Platform.PANGGUAI to empty(Platform.PANGGUAI)),
            online = true,
            verifyTimeoutMs = 200,
        ) { _, _ ->
            called++
            ApiResult.Ok(AccountInfo())
        }
        assertEquals(StartupDestination.LOGIN, result.destination)
        assertFalse(result.verifyAttempted)
        assertEquals(0, called)
    }

    @Test
    fun offlineWithToken_goesMain_withoutVerify() = runBlocking {
        var called = 0
        val stored = mapOf(
            Platform.HUI798 to active(Platform.HUI798, "t798"),
            Platform.PANGGUAI to empty(Platform.PANGGUAI),
        )
        val result = StartupGate.evaluate(
            stored = stored,
            online = false,
            verifyTimeoutMs = 200,
        ) { _, _ ->
            called++
            ApiResult.Err("should not call", -99)
        }
        assertEquals(StartupDestination.MAIN, result.destination)
        assertFalse(result.verifyAttempted)
        assertEquals(0, called)
        assertTrue(result.accounts.getValue(Platform.HUI798).isActive)
    }

    @Test
    fun bothExpired_goesLogin_andOnlyExpiredCleared() = runBlocking {
        val stored = mapOf(
            Platform.HUI798 to active(Platform.HUI798, "t798", "13100000001"),
            Platform.PANGGUAI to active(Platform.PANGGUAI, "tpg", "13100000002"),
        )
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 200) { p, _ ->
            when (p) {
                Platform.HUI798 -> ApiResult.Err("失效", -99)
                Platform.PANGGUAI -> ApiResult.Err("未登录", 2)
            }
        }
        assertEquals(StartupDestination.LOGIN, result.destination)
        assertTrue(result.verifyAttempted)
        assertEquals(SessionState.EXPIRED, result.accounts.getValue(Platform.HUI798).state)
        assertEquals(SessionState.EXPIRED, result.accounts.getValue(Platform.PANGGUAI).state)
        assertEquals("", result.accounts.getValue(Platform.HUI798).token)
        assertEquals("", result.accounts.getValue(Platform.PANGGUAI).token)
        // 保留手机号用于登录页预填
        assertEquals("13100000001", result.accounts.getValue(Platform.HUI798).phone)
    }

    @Test
    fun oneValidOneExpired_goesMain_onlyExpiredInvalidated() = runBlocking {
        val stored = mapOf(
            Platform.HUI798 to active(Platform.HUI798, "t798", "13100000001"),
            Platform.PANGGUAI to active(Platform.PANGGUAI, "tpg", "13100000002"),
        )
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 200) { p, _ ->
            when (p) {
                Platform.HUI798 -> ApiResult.Err("设备控制失效", -21)
                Platform.PANGGUAI -> ApiResult.Ok(AccountInfo(uid = "u2", phone = "13100000002"))
            }
        }
        assertEquals(StartupDestination.MAIN, result.destination)
        val hui = result.accounts.getValue(Platform.HUI798)
        val pg = result.accounts.getValue(Platform.PANGGUAI)
        assertEquals(SessionState.EXPIRED, hui.state)
        assertEquals("", hui.token)
        assertTrue(pg.isActive)
        assertEquals("tpg", pg.token)
    }

    @Test
    fun timeout_doesNotExpire_goesMain() = runBlocking {
        val stored = mapOf(Platform.HUI798 to active(Platform.HUI798, "t798"))
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 40) { _, _ ->
            delay(5_000)
            ApiResult.Ok(AccountInfo())
        }
        assertEquals(StartupDestination.MAIN, result.destination)
        assertTrue(result.verifyAttempted)
        assertTrue(result.accounts.getValue(Platform.HUI798).isActive)
    }

    @Test
    fun hangingVerify_cancelledByTimeout() = runBlocking {
        val stored = mapOf(Platform.PANGGUAI to active(Platform.PANGGUAI, "tpg"))
        val t0 = System.currentTimeMillis()
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 60) { _, _ ->
            awaitCancellation()
        }
        val elapsed = System.currentTimeMillis() - t0
        assertEquals(StartupDestination.MAIN, result.destination)
        assertTrue("超时应在短时间内返回，实际 ${elapsed}ms", elapsed < 1_000)
        assertTrue(result.accounts.getValue(Platform.PANGGUAI).isActive)
    }

    @Test
    fun networkError_doesNotExpire_goesMain() = runBlocking {
        val stored = mapOf(Platform.HUI798 to active(Platform.HUI798, "t798"))
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 200) { _, _ ->
            ApiResult.Err("网络异常", 0)
        }
        assertEquals(StartupDestination.MAIN, result.destination)
        assertEquals(SessionState.ACTIVE, result.accounts.getValue(Platform.HUI798).state)
        assertEquals("t798", result.accounts.getValue(Platform.HUI798).token)
    }

    @Test
    fun nonAuthBusinessError_doesNotExpire_goesMain() = runBlocking {
        val stored = mapOf(Platform.PANGGUAI to active(Platform.PANGGUAI, "tpg"))
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 200) { _, _ ->
            ApiResult.Err("服务繁忙", 500)
        }
        assertEquals(StartupDestination.MAIN, result.destination)
        assertTrue(result.accounts.getValue(Platform.PANGGUAI).isActive)
    }

    @Test
    fun verifyRunsInParallel() = runBlocking {
        val stored = mapOf(
            Platform.HUI798 to active(Platform.HUI798, "t798"),
            Platform.PANGGUAI to active(Platform.PANGGUAI, "tpg"),
        )
        val t0 = System.currentTimeMillis()
        val result = StartupGate.evaluate(stored, online = true, verifyTimeoutMs = 1_000) { _, _ ->
            delay(250)
            ApiResult.Ok(AccountInfo())
        }
        val elapsed = System.currentTimeMillis() - t0
        assertEquals(StartupDestination.MAIN, result.destination)
        // 串行至少 500ms；并行应明显小于 450ms
        assertTrue("校验应并行，实际 ${elapsed}ms", elapsed < 450)
    }
}
