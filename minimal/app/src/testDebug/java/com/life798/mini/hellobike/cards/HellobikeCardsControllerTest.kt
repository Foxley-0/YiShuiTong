package com.life798.mini.hellobike.cards

import com.life798.mini.hellobike.core.HellobikeAccountStore
import com.life798.mini.hellobike.core.HellobikeAuthResolution
import com.life798.mini.hellobike.core.HellobikeHmacOwnerTag
import com.life798.mini.hellobike.core.HellobikeRecords
import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.FakeHellobikeApi
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HellobikeCardsControllerTest {
    private class Records : HellobikeRecords {
        private var value: JSONObject? = null
        override fun read(): JSONObject? = value
        override fun write(value: JSONObject) { this.value = value }
    }

    private class CountingApi(private val delegate: FakeHellobikeApi) : HellobikeService by delegate, HellobikeLocationService {
        val userCardCalls = mutableListOf<Pair<Int, Int>>()
        var campusCalls = 0
        var ordinaryCalls = 0
        var regionValid = true
        var failCards = false
        var locationFailure: Exception? = null
        var available = true
        var cardPaymentCalls = 0
        var cardPaymentResult = false
        var cardPaymentFailure: Exception? = null
        var preOrderFailure: Exception? = null

        override suspend fun availability(): Boolean = available
        override suspend fun current(): HellobikePosition = locationFailure?.let { throw it } ?: delegate.current()
        override suspend fun cardPaymentPaid(account: HellobikeAccount, order: HellobikePayOrder, extension: JsonObject): Boolean {
            cardPaymentCalls++
            cardPaymentFailure?.let { throw it }
            return cardPaymentResult
        }
        override suspend fun preOrderCard(account: HellobikeAccount, product: HellobikeCampusProduct, region: HellobikeRegion?,
            position: HellobikePosition?): HellobikeCardPurchase {
            preOrderFailure?.let { throw it }
            return delegate.preOrderCard(account, product, region, position)
        }
        override suspend fun region(position: HellobikePosition): HellobikeRegion =
            if (regionValid) delegate.region(position) else HellobikeRegion("", "", "")
        override suspend fun userCards(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?,
            businessType: Int, page: Int): HellobikeUserCardPage {
            userCardCalls += businessType to page
            if (failCards) throw HellobikeException("网络异常")
            return delegate.userCards(account, region, position, businessType, page)
        }
        override suspend fun campusProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?): HellobikeCampusProducts {
            campusCalls++
            return delegate.campusProducts(account, region, position)
        }
        override suspend fun ordinaryProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?): List<HellobikeCampusProduct> {
            ordinaryCalls++
            return delegate.ordinaryProducts(account, region, position)
        }
    }

    private fun controller(api: CountingApi, account: () -> HellobikeAccount?, region: () -> HellobikeRegion?,
        store: HellobikeAccountStore = HellobikeAccountStore(Records(), HellobikeHmacOwnerTag("cards-test".toByteArray())),
        authBlocked: () -> Boolean = { false },
        resolveAuth: suspend (Exception, HellobikeAccount, String) -> HellobikeAuthResolution =
            { _, _, _ -> HellobikeAuthResolution.NotAuth },
    ): HellobikeCardsController =
        HellobikeCardsController(CoroutineScope(Dispatchers.Unconfined), api, store,
            Dispatchers.Unconfined, account, region, api, { true }, { _, _ -> }, { 20L }, {},
            authBlocked, resolveAuth)

    @Test fun missingRegionSkipsProductRequestsAndShowsLocationRetry() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        api.regionValid = false
        val cards = controller(api, { owner }, { null })
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        assertFalse(cards.state.value.loading)
        assertFalse(cards.state.value.locationReady)
        assertEquals(0, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        assertTrue(cards.state.value.ordinaryLocationError?.contains("无法查询骑行卡") == true)
        assertTrue(cards.state.value.productsError == null)
        assertTrue(cards.state.value.products.isEmpty())
        // 地区无效但不属于权限/系统定位开关问题，不弹定位弹窗。
        assertNull(cards.state.value.locationPrompt)
        assertNull(cards.state.value.locationIssue)

        cards.expandOrdinary(true)
        delay(30)
        assertEquals(0, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        assertFalse(cards.state.value.ordinaryLoading)
        assertFalse(cards.state.value.ordinaryLoaded)
    }

    @Test fun validRegionLoadsProductsOnlyWhenExpanded() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val cards = controller(api, { owner }, { region })
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        assertTrue(cards.state.value.locationReady)
        assertNull(cards.state.value.ordinaryLocationError)
        assertEquals(1, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        assertEquals(1, cards.state.value.products.size)

        cards.expandOrdinary(true)
        delay(30)
        assertEquals(1, api.ordinaryCalls)
        assertEquals(1, cards.state.value.ordinaryProducts.size)
    }

    @Test fun locationPromptShowsOnceAndAgainOnlyWhenReasonChanges() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        api.locationFailure = HellobikeLocationDisabled()
        api.available = false
        // 没有已保存地区：无有效 cityCode/adCode 时不得发商品请求。
        val cards = controller(api, { owner }, { null })
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)

        // 进入页面：系统定位关闭 → 自动弹一次，且不发任何商品请求（无有效地区）。
        assertEquals(HellobikeLocationIssue.Disabled, cards.state.value.locationIssue)
        assertEquals(HellobikeLocationIssue.Disabled, cards.state.value.locationPrompt)
        assertTrue(cards.state.value.ordinaryLocationError?.contains("手机定位") == true)
        assertFalse(cards.state.value.locationReady)
        assertEquals(0, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        assertTrue(cards.state.value.products.isEmpty())

        // 关闭弹窗：内联错误提示保留，可由页面内联按钮重试。
        cards.dismissLocationPrompt()
        assertNull(cards.state.value.locationPrompt)
        assertNotNull(cards.state.value.ordinaryLocationError)

        // 同一原因再次刷新：不再自动弹。
        cards.refresh()
        delay(40)
        assertNull(cards.state.value.locationPrompt)
        assertEquals(HellobikeLocationIssue.Disabled, cards.state.value.locationIssue)

        // 失败原因变化（获得权限但系统定位仍关闭 → 权限缺失）：再弹一次。
        api.locationFailure = HellobikeLocationPermissionRequired()
        api.available = true
        cards.refresh()
        delay(40)
        assertEquals(HellobikeLocationIssue.Permission, cards.state.value.locationIssue)
        assertEquals(HellobikeLocationIssue.Permission, cards.state.value.locationPrompt)
        assertTrue(cards.state.value.ordinaryLocationPermissionRequired)
        assertFalse(cards.state.value.locationReady)
        assertEquals(0, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        cards.dismissLocationPrompt()

        // 再次切换回系统定位关闭：原因变化，再次自动弹。
        api.locationFailure = HellobikeLocationDisabled()
        api.available = false
        cards.refresh()
        delay(40)
        assertEquals(HellobikeLocationIssue.Disabled, cards.state.value.locationPrompt)
        cards.dismissLocationPrompt()
        assertNull(cards.state.value.locationPrompt)
    }

    private fun newStore(owner: HellobikeAccount): HellobikeAccountStore {
        val store = HellobikeAccountStore(Records(), HellobikeHmacOwnerTag("cards-test".toByteArray()))
        store.saveAccount(owner)
        return store
    }
    private val cardOrder = HellobikePayOrder("card-order", "6.90", "card-bill")
    private val cardAttempt = HellobikePaymentAttempt(listOf(cardOrder), "001", 100L)
    private fun cardPurchase(attempt: HellobikePaymentAttempt = cardAttempt) = HellobikeCardPurchase(
        "校园骑行月卡", listOf(cardOrder), "6.90", "1", "demo", HellobikeRegion("0371", "410100"), attempt = attempt)

    @Test fun staleCardAttemptIsNeverAutoQueriedButManualQueriesOnce() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        val purchase = cardPurchase()
        store.saveCardPurchase(owner.userGuid, purchase)
        val cards = controller(api, { owner }, { region }, store)
        cards.bind(purchase)
        cards.environment(true)
        cards.pageVisible(true)
        cards.resumePendingPayment()
        delay(80)
        assertEquals("启动/回前台/登录后不得自动查询陈旧购卡 attempt", 0, api.cardPaymentCalls)

        cards.checkPayment()
        delay(80)
        assertEquals(1, api.cardPaymentCalls)
        val saved = store.load().cardPurchases[owner.userGuid]!!
        assertEquals(1, saved.attempt?.queryFailures)
        assertNotNull(saved.attempt?.lastQueryAtMillis)
        assertFalse(saved.paid)
    }

    @Test fun queryBlockedAttemptShowsPendingNoticeAndOnlyManualBypassesBlock() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        val blocked = cardAttempt.copy(queryBlocked = true, queryFailures = 1, lastQueryAtMillis = 5L)
        val purchase = cardPurchase(blocked)
        store.saveCardPurchase(owner.userGuid, purchase)
        val cards = controller(api, { owner }, { region }, store)
        cards.bind(purchase)
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        assertEquals(0, api.cardPaymentCalls)

        cards.showPurchase()
        delay(40)
        assertEquals("queryBlocked 下打开收银台不得自动查询", 0, api.cardPaymentCalls)
        assertTrue(cards.state.value.feedback?.detail?.contains("支付结果暂未确认") == true)
        cards.checkPaymentAfterReturn()
        delay(40)
        assertEquals(0, api.cardPaymentCalls)

        cards.checkPayment()
        delay(80)
        assertEquals("手动查询可绕过 queryBlocked 且只查一次", 1, api.cardPaymentCalls)
        val saved = store.load()
        assertEquals(owner, saved.account)
        assertTrue(saved.cardPurchases[owner.userGuid]!!.attempt!!.queryBlocked)
    }

    @Test fun orderSingleQuery103WithValidBikeCheckKeepsAccountAndBlocksAutoPolling() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        val purchase = cardPurchase()
        store.saveCardPurchase(owner.userGuid, purchase)
        api.cardPaymentFailure = HellobikeException("登录失效", loginExpired = true, rejected = true,
            authSignal = HellobikeAuthSignal.Biz103, action = "com.alphapay.facade.orderSingleQuery", businessCode = 103)
        var resolved = 0
        val cards = controller(api, { owner }, { region }, store, resolveAuth = { _, _, trigger ->
            assertEquals("card_orderSingleQuery", trigger); resolved++; HellobikeAuthResolution.Recovered
        })
        cards.bind(purchase)
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        cards.checkPayment()
        delay(80)
        assertEquals(1, api.cardPaymentCalls)
        assertEquals(1, resolved)
        val saved = store.load()
        assertEquals("Valid bikeCheck 后仍保留账号", owner, saved.account)
        val savedAttempt = saved.cardPurchases[owner.userGuid]!!.attempt!!
        assertTrue(savedAttempt.queryBlocked)
        assertEquals(1, savedAttempt.queryFailures)
        assertEquals("支付结果暂未确认，请稍后点击查询", cards.state.value.feedback?.detail)
        cards.checkPaymentAfterReturn()
        delay(40)
        assertEquals("queryBlocked 后支付返回也不得自动查询", 1, api.cardPaymentCalls)
    }

    @Test fun orderSingleQuery103WithInvalidBikeCheckDoesNotClearStoredAccount() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        val purchase = cardPurchase()
        store.saveCardPurchase(owner.userGuid, purchase)
        api.cardPaymentFailure = HellobikeException("登录失效", loginExpired = true, rejected = true,
            authSignal = HellobikeAuthSignal.Biz103, action = "com.alphapay.facade.orderSingleQuery", businessCode = 103)
        var resolved = 0
        val cards = controller(api, { owner }, { region }, store, resolveAuth = { _, _, _ ->
            resolved++; HellobikeAuthResolution.Expired
        })
        cards.bind(purchase)
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        cards.checkPayment()
        delay(80)
        assertEquals(1, resolved)
        assertEquals("Invalid bikeCheck 只标失效，不清账号", owner, store.load().account)
        assertNotNull(store.load().cardPurchases[owner.userGuid]?.attempt)
        assertEquals("哈啰登录已失效，请重新登录", cards.state.value.feedback?.detail)
    }

    @Test fun authExpiredGatesCardOperationsAndReloginClearsGate() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        var expired = true
        val purchase = cardPurchase()
        store.saveCardPurchase(owner.userGuid, purchase)
        val cards = controller(api, { owner }, { region }, store, authBlocked = { expired })
        cards.environment(true)
        cards.pageVisible(true)
        cards.showPurchase()
        cards.checkPayment()
        delay(60)
        assertTrue(cards.state.value.authExpired)
        assertEquals(0, api.userCardCalls.size)
        assertEquals(0, api.cardPaymentCalls)
        assertNotNull(store.load().cardPurchases[owner.userGuid])

        expired = false
        cards.clearAuthExpired()
        delay(60)
        assertFalse(cards.state.value.authExpired)
        assertTrue(api.userCardCalls.isNotEmpty())
    }

    @Test fun preOrder608KeepsOriginalMessageAndDoesNotTriggerAuthReverify() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        val region = api.region(api.current())
        val store = newStore(owner)
        api.preOrderFailure = HellobikeException("骑行卡暂时无法购买", rejected = true,
            action = "tw.standard.preOrder", httpStatus = 200, businessCode = 608)
        var resolved = 0
        val cards = controller(api, { owner }, { region }, store, resolveAuth = { _, _, _ ->
            resolved++; HellobikeAuthResolution.Expired
        })
        cards.environment(true)
        cards.pageVisible(true)
        delay(80)
        assertTrue(cards.state.value.products.isNotEmpty())
        cards.choose("campus")
        delay(80)
        assertEquals(0, resolved)
        assertEquals("骑行卡暂时无法购买", cards.state.value.paymentError)
        assertEquals(owner, store.load().account)
    }

    @Test fun returningFromSystemSettingsRelocatesAndRefreshesOnce() = runBlocking {
        val api = CountingApi(FakeHellobikeApi(elapsed = { 10L }))
        val owner = api.login("10000000000", "123456", null, "", "first")
        api.locationFailure = HellobikeLocationDisabled()
        api.available = false
        val cards = controller(api, { owner }, { null })
        cards.environment(true)
        cards.pageVisible(true)
        delay(60)
        assertEquals(HellobikeLocationIssue.Disabled, cards.state.value.locationPrompt)
        cards.dismissLocationPrompt()
        assertEquals(0, api.campusCalls)

        // 去系统定位设置：页面离开前台（与 HellobikeEffects 的 environment/pageVisible 路径一致）。
        cards.pageVisible(false)
        cards.environment(false)
        api.userCardCalls.clear()

        // 打开系统定位后返回：自动重新定位并刷新一次，不重复弹窗、不请求风暴。
        api.locationFailure = null
        api.available = true
        cards.environment(true)
        cards.pageVisible(true)
        delay(80)
        assertNull(cards.state.value.locationIssue)
        assertNull(cards.state.value.locationPrompt)
        assertTrue(cards.state.value.locationReady)
        assertEquals(1, api.campusCalls)
        assertEquals(0, api.ordinaryCalls)
        assertEquals(listOf(1 to 0, 2 to 0), api.userCardCalls)
    }
}
