package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HellobikeAuthAndQueryPolicyTest {
    private class MutableRecords : HellobikeRecords {
        var store: JSONObject? = null
        override fun read(): JSONObject? = store
        override fun write(value: JSONObject) { store = value }
    }

    private val account = HellobikeAccount("13000000000", "token", "guid-owner", "client")
    private val region = HellobikeRegion("010", "110101")
    private val order = HellobikePayOrder("order-1", "1.00", "bill-1")
    private val attempt = HellobikePaymentAttempt(listOf(order), "001", 10L)

    private fun authError(action: String = "com.alphapay.facade.orderSingleQuery", code: Int = 103) =
        HellobikeException("登录已失效", loginExpired = true, rejected = true,
            authSignal = if (code == 103) HellobikeAuthSignal.Biz103 else HellobikeAuthSignal.BizMinus10003,
            action = action, httpStatus = 200, businessCode = code)

    @Test fun failureBackoffIs15s30sThen60sAndBlockedStaysStopped() {
        assertEquals(0L, queryBackoffMillis(0))
        assertEquals(15_000L, queryBackoffMillis(1))
        assertEquals(30_000L, queryBackoffMillis(2))
        assertEquals(60_000L, queryBackoffMillis(3))
        assertEquals(60_000L, queryBackoffMillis(9))
        assertTrue(attempt.autoQueryAllowed(1_000L))
        val first = attempt.markQueryFailure(1_000L)
        assertEquals(1, first.queryFailures)
        assertFalse(first.autoQueryAllowed(1_000L + 14_999L))
        assertTrue(first.autoQueryAllowed(1_000L + 15_000L))
        val second = first.markQueryFailure(16_000L)
        assertEquals(2, second.queryFailures)
        assertFalse(second.autoQueryAllowed(16_000L + 29_999L))
        assertTrue(second.autoQueryAllowed(16_000L + 30_000L))
        val third = second.markQueryFailure(46_001L)
        assertEquals(3, third.queryFailures)
        assertFalse(third.autoQueryAllowed(46_001L + 59_999L))
        assertTrue(third.autoQueryAllowed(46_001L + 60_000L))
        val blocked = third.markQueryBlocked(100_000L)
        assertTrue(blocked.queryBlocked)
        assertFalse("queryBlocked 后即使超过退避也不得自动轮询", blocked.autoQueryAllowed(10_000_000L))
        assertTrue(blocked.markQueryFailure(200_000L).queryBlocked)
    }

    @Test fun networkAnd5xxErrorsAreNotAuthSignals() {
        val offline = HellobikeException("连接哈啰失败", action = "user.ride.bikeCheck")
        val server = HellobikeException("服务错误", rejected = true, action = "user.ride.bikeCheck", httpStatus = 502, businessCode = 500)
        val preOrder = HellobikeException("预下单失败", rejected = true, action = "tw.standard.preOrder", httpStatus = 200, businessCode = 608)
        val pay = HellobikeException("金额变动", rejected = true, paymentQuoteChanged = true,
            action = "com.alphapay.paymentOrder.pay", httpStatus = 200, businessCode = 201)
        listOf(offline, server, preOrder, pay).forEach { assertEquals(HellobikeAuthSignal.None, it.authSignal) }
    }

    @Test fun reconcilerIsSingleFlightAndOnlyInvalidCallsExpired() = runBlocking {
        val scope = CoroutineScope(coroutineContext)
        var checks = 0
        var expiredCalls = 0
        var outcome = HellobikeAuthCheck.Valid
        val reconciler = HellobikeAuthReconciler(scope, {
            checks++; delay(20); outcome
        }, { _, _ -> expiredCalls++ })

        val first = async { reconciler.resolve(authError(), account, "orderSingleQuery") }
        val second = async { reconciler.resolve(authError(), account, "orderSingleQuery") }
        assertEquals(HellobikeAuthResolution.Recovered, first.await())
        assertEquals(HellobikeAuthResolution.Recovered, second.await())
        assertEquals("并发 103 复核应单飞一次 bikeCheck", 1, checks)
        assertEquals(0, expiredCalls)

        outcome = HellobikeAuthCheck.Indeterminate
        assertEquals(HellobikeAuthResolution.Indeterminate, reconciler.resolve(authError(), account, "resume"))
        assertEquals(0, expiredCalls)

        assertEquals(HellobikeAuthResolution.NotAuth, reconciler.resolve(
            HellobikeException("连接失败", action = "user.ride.bikeCheck"), account, "resume"))
        assertEquals(HellobikeAuthResolution.NotAuth, reconciler.resolve(RuntimeException("x"), account, "resume"))
        assertEquals(0, expiredCalls)

        outcome = HellobikeAuthCheck.Invalid
        assertEquals(HellobikeAuthResolution.Expired, reconciler.resolve(authError(), account, "orderSingleQuery"))
        assertEquals(1, expiredCalls)
    }

    @Test fun validBikeCheckKeepsAccountAndBlocksOnlyTheAttemptWhileInvalidNeverClearsAccount() = runBlocking {
        val records = MutableRecords()
        val store = HellobikeAccountStore(records, HellobikeHmacOwnerTag("test-secret".toByteArray()))
        val session = HellobikeSession("ride-1", "0000000001", region, HellobikePhase.Ended, 1_000L,
            sessionId = "s1", settlement = HellobikeSettlement.Paying, paymentAttempt = attempt)
        store.saveAccount(account)
        store.saveSessions(account.userGuid, listOf(session))

        val scope = CoroutineScope(coroutineContext)
        var authExpired = false
        val valid = HellobikeAuthReconciler(scope, { HellobikeAuthCheck.Valid }, { _, _ -> authExpired = true })
        val resolution = valid.resolve(authError(), account, "orderSingleQuery")
        assertEquals(HellobikeAuthResolution.Recovered, resolution)
        assertFalse(authExpired)
        // 103 + bikeCheck Valid：保留账号和 attempt，只置 queryBlocked 停止自动轮询。
        val savedSession = store.load().sessions.single()
        val blocked = savedSession.paymentAttempt!!.markQueryBlocked(2_000L)
        store.saveSessions(account.userGuid, listOf(savedSession.copy(paymentAttempt = blocked)))
        assertNotNull(store.load().account)
        assertTrue(store.load().sessions.single().paymentAttempt!!.queryBlocked)
        assertFalse(store.load().sessions.single().paymentAttempt!!.autoQueryAllowed(99_000_000L))

        // 103 + bikeCheck Invalid：只标 authExpired，不清账号、不清 sessions/paymentAttempt。
        val invalid = HellobikeAuthReconciler(scope, { HellobikeAuthCheck.Invalid }, { _, _ -> authExpired = true })
        assertEquals(HellobikeAuthResolution.Expired, invalid.resolve(authError(), account, "orderSingleQuery"))
        assertTrue(authExpired)
        val retained = store.load()
        assertEquals(account, retained.account)
        assertEquals(listOf(savedSession.sessionId), retained.sessions.map { it.sessionId })
        assertNotNull(retained.sessions.single().paymentAttempt)
    }

    @Test fun verifierExpiredStateIsNotOverwrittenByCatchAndNetworkIsNotExpired() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        lateinit var verifier: LifeAccountVerifier<HellobikeAccount>
        verifier = LifeAccountVerifier(scope, { 1_000L }, { account }, { throw authError() },
            { _, _ -> verifier.expired() }, { "暂时无法校验" })
        verifier.restored(account.maskedPhone)
        verifier.check(force = true)
        assertEquals(LifeAccountStatus.Expired, verifier.state.value.status)

        lateinit var networked: LifeAccountVerifier<HellobikeAccount>
        networked = LifeAccountVerifier(scope, { 1_000L }, { account }, {
            throw HellobikeException("连接失败", action = "user.ride.bikeCheck")
        }, { _, _ -> networked.expired() }, { "暂时无法校验" })
        networked.restored(account.maskedPhone)
        networked.check(force = true)
        assertNotEquals(LifeAccountStatus.Expired, networked.state.value.status)
        assertEquals(LifeAccountStatus.Unverified, networked.state.value.status)
    }
}
