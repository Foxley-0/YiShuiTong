package com.life798.mini.hellobike.net

import android.content.Context
import android.os.SystemClock
import com.life798.mini.hellobike.VirtualBikeSupport
import com.life798.mini.hellobike.core.LifePayChannel
import com.life798.mini.hellobike.core.randomUuid
import com.life798.mini.hellobike.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/** Fully local debug service. No network or payment SDK is used in this mode. */
internal class FakeHellobikeApi(
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() },
    private val records: FakeBikeRecords = MemoryFakeBikeRecords(),
    private val wallSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val presetProvider: () -> String = { VirtualBikeSupport.preset },
    private val prepareModeProvider: () -> String = { VirtualBikeSupport.prepareMode },
    private val log: (String) -> Unit = { message -> runCatching { VirtualBikeSupport.log(message) } },
) : HellobikeService, HellobikeLocationService {
    private val lock = Any()
    private var snapshot = records.read()?.let { AppJson.decodeFromString<FakeBikeSnapshot>(it) } ?: FakeBikeSnapshot()
    private val region = HellobikeRegion("010", "110101", "虚拟测试区")
    private val campus = HellobikeCampusProduct("campus", "校园骑行月卡", "6.90", "虚拟月卡", JsonObject(emptyMap()))
    private val normal = HellobikeCampusProduct("ordinary", "普通骑行月卡", "9.90", "虚拟月卡", JsonObject(emptyMap()), campus = false)
    private val sliderPixel by lazy { Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/9ioAAAAASUVORK5CYII=") }

    val userCardsCalls = AtomicInteger()
    val inspectBikeCalls = AtomicInteger()
    val prepareCalls = AtomicInteger()
    val createCalls = AtomicInteger()
    val orderStateCalls = AtomicInteger()

    fun counts(): VirtualBikeSupport.CallCounts = VirtualBikeSupport.CallCounts(
        userCards = userCardsCalls.get(), inspectBike = inspectBikeCalls.get(),
        prepare = prepareCalls.get(), create = createCalls.get(), orderState = orderStateCalls.get())

    private fun user(account: HellobikeAccount): FakeBikeUser {
        require(account.token == "virtual" && account.userGuid.startsWith("demo")) { "虚拟账号不匹配" }
        return snapshot.users[account.userGuid] ?: FakeBikeUser(account.userGuid)
    }
    private fun save(value: FakeBikeUser) = synchronized(lock) {
        val updated = snapshot.copy(users = snapshot.users + (value.owner to value))
        records.write(AppJson.encodeToString(updated))
        snapshot = updated
    }
    private fun product(key: String) = listOf(campus, normal).firstOrNull { it.key == key }
        ?: throw HellobikeException("虚拟商品不存在")

    private fun virtualCard(guid: String, expireSecond: Long?): HellobikeUserCard =
        HellobikeUserCard(guid, 1, "虚拟普通单车卡", 30, 0, expireSecond, "单笔最多抵扣120分钟")

    private fun presetCards(): List<HellobikeUserCard> {
        val now = wallSeconds()
        return when (presetProvider()) {
            VirtualBikeSupport.PRESET_ACTIVE -> listOf(virtualCard("virtual-active", now + 30 * 86_400L))
            VirtualBikeSupport.PRESET_EXPIRING_7D -> listOf(virtualCard("virtual-expiring-7d", now + 604_800L))
            VirtualBikeSupport.PRESET_EXPIRING_SHORT -> listOf(virtualCard("virtual-expiring-short", now + 3_600L))
            VirtualBikeSupport.PRESET_EXPIRED -> listOf(virtualCard("virtual-expired", now - 3_600L))
            VirtualBikeSupport.PRESET_UNKNOWN_MISSING_EXPIRE -> listOf(virtualCard("virtual-unknown", null))
            VirtualBikeSupport.PRESET_QUERY_FAIL -> throw HellobikeException("虚拟骑行卡查询失败，请重试")
            VirtualBikeSupport.PRESET_NONE -> emptyList()
            else -> emptyList()
        }
    }

    override suspend fun current() = HellobikePosition(39.9, 116.4, 5f, elapsed())
    override suspend fun region(position: HellobikePosition) = region
    override suspend fun sendCode(phone: String, region: HellobikeRegion?, clientId: String, offset: Int?, challenge: String?): HellobikeSmsResult {
        if (!phone.matches(Regex("1[0-9]{10}"))) throw HellobikeException("请输入手机号")
        return HellobikeSmsResult(sliderRequired = phone.endsWith("9999") && offset == null)
    }
    override suspend fun slider(phone: String, region: HellobikeRegion?, clientId: String): HellobikeSlider {
        require(phone.matches(Regex("1[0-9]{10}")))
        return HellobikeSlider(sliderPixel, sliderPixel, 0, 300, 70, 60, 70)
    }
    override suspend fun login(phone: String, code: String, region: HellobikeRegion?, clientId: String, loginGuid: String): HellobikeAccount {
        sendCode(phone, region, clientId)
        if (!code.matches(Regex("[0-9]{4,8}"))) throw HellobikeException("请输入验证码")
        val owner = "demo-$phone"
        synchronized(lock) { if (owner !in snapshot.users) save(FakeBikeUser(owner)) }
        return HellobikeAccount(phone, "virtual", owner)
    }
    override suspend fun checkRide(account: HellobikeAccount): HellobikeRideReading {
        val ride = user(account).sessions.firstOrNull { it.riding } ?: return HellobikeRideReading.NoRide
        return HellobikeRideReading.Ride(ride.rideGuid, ride.bikeNo, if (ride.temporarilyLocked) 1 else 0,
            (System.currentTimeMillis() - ride.attemptedAtMillis) / 1000L, account.userGuid, true)
    }
    override suspend fun inspectBike(account: HellobikeAccount, bikeNo: String, region: HellobikeRegion, position: HellobikePosition): HellobikePrecheck {
        user(account); require(HellobikeDeviceCode.validIdentifier(bikeNo))
        inspectBikeCalls.incrementAndGet()
        VirtualBikeSupport.noteInspectBike(bikeNo)
        return HellobikePrecheck(bikeNo, "", "虚拟单车，费用为零", elapsed(), region, position)
    }
    override suspend fun prepare(account: HellobikeAccount, bikeNo: String, region: HellobikeRegion, position: HellobikePosition): HellobikePrecheck {
        val owner = user(account); require(HellobikeDeviceCode.validIdentifier(bikeNo))
        val mode = prepareModeProvider()
        prepareCalls.incrementAndGet()
        VirtualBikeSupport.notePrepare(bikeNo, mode)
        val base = HellobikePrecheck(bikeNo, "", "虚拟单车，费用为零", elapsed(), region, position, scanReqId = randomUuid())
        return when (mode) {
            VirtualBikeSupport.PREPARE_CAN_SKIP_CLIENT -> base.copy(skipConfirmation = true)
            VirtualBikeSupport.PREPARE_SERVER_UNLOCK -> synchronized(lock) {
                val rideId = randomUuid()
                val now = System.currentTimeMillis()
                val ride = HellobikeSession(rideId, bikeNo, region, HellobikePhase.Riding, now,
                    startedAtMillis = now, temporaryLockSupported = true)
                save(owner.copy(sessions = owner.sessions + ride))
                base.copy(orderGuid = rideId, skipConfirmation = true, serverUnlockStarted = true)
            }
            else -> base
        }
    }
    override suspend fun create(account: HellobikeAccount, precheck: HellobikePrecheck, position: HellobikePosition): String {
        createCalls.incrementAndGet()
        VirtualBikeSupport.noteCreate(precheck.bikeNo)
        return synchronized(lock) {
            val current = user(account)
            require(precheck.scanReqId.isNotBlank())
            current.rides[precheck.scanReqId]?.let { return it }
            if (current.sessions.any { it.riding }) throw HellobikeException("请先还车", rejected = true)
            val id = randomUuid()
            val ride = HellobikeSession(id, precheck.bikeNo, precheck.region, HellobikePhase.Riding, System.currentTimeMillis(),
                startedAtMillis = System.currentTimeMillis(), temporaryLockSupported = true)
            save(current.copy(sessions = current.sessions + ride, rides = current.rides + (precheck.scanReqId to id)))
            id
        }
    }
    override suspend fun orderState(account: HellobikeAccount, rideGuid: String): HellobikeOrderReading {
        orderStateCalls.incrementAndGet()
        VirtualBikeSupport.noteOrderState(rideGuid)
        val ride = user(account).sessions.firstOrNull { it.rideGuid == rideGuid } ?: throw HellobikeException("虚拟订单不存在")
        return HellobikeOrderReading(if (ride.riding) 20 else 30, 0)
    }
    override suspend fun orderEnded(account: HellobikeAccount, rideGuid: String) = orderState(account, rideGuid).ended
    override suspend fun verifyTemporaryLock(account: HellobikeAccount, session: HellobikeSession, position: HellobikePosition, region: HellobikeRegion) = 120
    override suspend fun temporaryLock(account: HellobikeAccount, session: HellobikeSession, position: HellobikePosition, region: HellobikeRegion, unlock: Boolean) {
        val current = user(account); val ride = current.sessions.firstOrNull { it.rideGuid == session.rideGuid && it.riding }
            ?: throw HellobikeException("虚拟骑行不存在")
        save(current.copy(sessions = current.sessions.map { if (it.rideGuid == ride.rideGuid) it.copy(temporarilyLocked = !unlock) else it }))
    }
    override suspend fun preClose(account: HellobikeAccount, session: HellobikeSession, position: HellobikePosition, region: HellobikeRegion, poll: Boolean, commit: Boolean): HellobikeCloseReading {
        val current = user(account); val ride = current.sessions.firstOrNull { it.rideGuid == session.rideGuid }
            ?: throw HellobikeException("虚拟骑行不存在")
        if (commit && ride.riding) save(current.copy(sessions = current.sessions.map { if (it.rideGuid == ride.rideGuid)
            it.copy(phase = HellobikePhase.Ended, endedAtMillis = System.currentTimeMillis(), settlement = HellobikeSettlement.Pending, amount = "0.00") else it }))
        return HellobikeCloseReading(false, !commit, completed = commit)
    }
    override suspend fun paymentTradeStatus(account: HellobikeAccount, session: HellobikeSession) = HellobikeTradeStatus.Ready
    override suspend fun payDetail(account: HellobikeAccount, session: HellobikeSession): HellobikePayDetail {
        val ride = user(account).sessions.firstOrNull { it.rideGuid == session.rideGuid && !it.riding }
            ?: throw HellobikeException("虚拟骑行尚未结束")
        val order = HellobikePayOrder(ride.rideGuid, "0.00", ride.rideGuid)
        return HellobikePayDetail(ride.rideGuid, ride.rideGuid, "0.00",
            if (ride.rideGuid in user(account).paid) HellobikeSettlement.Paid else HellobikeSettlement.Pending, listOf(order))
    }
    private fun options(amount: String) = listOf(HellobikePayOption(LifePayChannel("003", "模拟支付"), amount))
    override suspend fun payChannels(account: HellobikeAccount, session: HellobikeSession, detail: HellobikePayDetail) = options("0.00")
    override suspend fun pay(account: HellobikeAccount, session: HellobikeSession, orders: List<HellobikePayOrder>, option: HellobikePayOption): HellobikePayComponent = synchronized(lock) {
        val current = user(account)
        val ride = current.sessions.firstOrNull { it.rideGuid == session.rideGuid && !it.riding }
            ?: throw HellobikeException("虚拟骑行尚未结束")
        val expectedOrder = HellobikePayOrder(ride.rideGuid, "0.00", ride.rideGuid)
        require(orders == listOf(expectedOrder) && option == options("0.00").single())
        save(current.copy(paid = current.paid + session.rideGuid))
        HellobikePayComponent("003", "success", orders)
    }
    override suspend fun paymentPaid(account: HellobikeAccount, order: HellobikePayOrder, extension: JsonObject): Boolean = synchronized(lock) {
        val current = user(account)
        val knownRideOrder = current.sessions.any { ride ->
            !ride.riding && order == HellobikePayOrder(ride.rideGuid, "0.00", ride.rideGuid)
        }
        val knownCardOrder = current.purchases.values.any { purchase -> order in purchase.orders }
        require(knownRideOrder || knownCardOrder)
        order.guid in current.paid
    }
    override suspend fun studentAudit(account: HellobikeAccount) = HellobikeStudentAudit(2, 1)
    override suspend fun userCards(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?, businessType: Int, page: Int): HellobikeUserCardPage {
        userCardsCalls.incrementAndGet()
        VirtualBikeSupport.noteUserCards(businessType, page)
        val preset = if (businessType == 1 && page == 0) presetCards() else emptyList()
        val stored = user(account).cards.filter { it.businessType == businessType }.map(FakeBikeCard::model)
        val cards = if (page == 0) stored + preset else emptyList()
        return HellobikeUserCardPage(cards, false)
    }
    override suspend fun campusProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?) = HellobikeCampusProducts("校园骑行卡", listOf(campus))
    override suspend fun ordinaryProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?) = listOf(normal)
    override suspend fun preOrderCard(account: HellobikeAccount, product: HellobikeCampusProduct, region: HellobikeRegion?, position: HellobikePosition?): HellobikeCardPurchase = synchronized(lock) {
        val current = user(account)
        val selectedProduct = product(product.key)
        require(product == selectedProduct)
        val id = randomUuid()
        val purchase = HellobikeCardPurchase(selectedProduct.name,
            listOf(HellobikePayOrder(id, selectedProduct.price, id)), selectedProduct.price, "1", "demo", region)
        save(current.copy(purchases = current.purchases + (id to purchase)))
        purchase
    }
    override suspend fun cardPayChannels(account: HellobikeAccount, purchase: HellobikeCardPurchase): List<HellobikePayOption> = synchronized(lock) {
        val current = user(account)
        val id = purchase.orders.singleOrNull()?.guid
        require(id != null && current.purchases[id] == purchase)
        options(purchase.amount)
    }
    override suspend fun payCard(account: HellobikeAccount, purchase: HellobikeCardPurchase, orders: List<HellobikePayOrder>, option: HellobikePayOption): HellobikePayComponent = synchronized(lock) {
        val current = user(account)
        val id = orders.single().guid
        val persisted = current.purchases[id]
        require(persisted == purchase && orders == purchase.orders)
        val product = product(purchase.name.let { if (it == campus.name) campus.key else normal.key })
        require(option == options(product.price).single())
        val card = FakeBikeCard(id, 1, product.name, 30, 0, System.currentTimeMillis() / 1000 + 30 * 86400, product.description, true)
        save(current.copy(paid = current.paid + id, cards = if (current.cards.any { it.guid == id }) current.cards else current.cards + card))
        HellobikePayComponent("003", "success", orders)
    }
}

internal interface FakeBikeRecords { fun read(): String?; fun write(value: String) }
class MemoryFakeBikeRecords : FakeBikeRecords { private var value: String? = null; override fun read() = value; override fun write(value: String) { this.value = value } }
internal class PreferencesFakeBikeRecords(context: Context) : FakeBikeRecords {
    private val preferences = context.applicationContext.getSharedPreferences("hellobike_virtual_service", Context.MODE_PRIVATE)
    override fun read() = preferences.getString("snapshot", null)
    override fun write(value: String) { check(preferences.edit().putString("snapshot", value).commit()) { "无法保存虚拟骑行数据" } }
}
@Serializable private data class FakeBikeSnapshot(val users: Map<String, FakeBikeUser> = emptyMap())
@Serializable private data class FakeBikeUser(val owner: String, val sessions: List<HellobikeSession> = emptyList(),
    val rides: Map<String, String> = emptyMap(), val paid: Set<String> = emptySet(), val cards: List<FakeBikeCard> = emptyList(),
    val purchases: Map<String, HellobikeCardPurchase> = emptyMap())
@Serializable private data class FakeBikeCard(val guid: String, val businessType: Int, val name: String, val remainDay: Int?,
    val status: Int?, val expireSecond: Long?, val description: String, val renewable: Boolean) {
    fun model() = HellobikeUserCard(guid, businessType, name, remainDay, status, expireSecond, description, renewable)
}
