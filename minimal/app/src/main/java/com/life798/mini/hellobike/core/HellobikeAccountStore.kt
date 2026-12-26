package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.HellobikeProtocol
import com.life798.mini.hellobike.net.AppJson
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.json.JSONObject

/** Adapted from CaiXiaoTong. All account changes and their pending orders share one encrypted record. */
internal class HellobikeAccountStore(
    private val records: HellobikeRecords,
    private val ownerTag: HellobikeOwnerTag,
) : HellobikeStore {
    // A recreated activity can overlap the previous ViewModel's last non-cancellable commit.
    private companion object {
        val lock = ReentrantLock()
    }

    override fun load(): HellobikeStoredState = lock.withLock {
        val raw = read() ?: return HellobikeStoredState()
        val normalized = normalize(raw)
        if (normalized.changed) write(normalized.state)
        normalized.state
    }

    fun loadVirtual(initial: HellobikeAccount): HellobikeStoredState = lock.withLock {
        // A signed-out record is intentional. Only a fresh installation gets a demo account.
        val raw = read() ?: return saveAccount(initial)
        val normalized = normalize(raw)
        if (normalized.changed) write(normalized.state)
        normalized.state
    }

    private data class Normalized(val state: HellobikeStoredState, val changed: Boolean)

    /**
     * 恢复订单前必须校验 userGuid 与 HMAC-SHA256 ownerTag 同时匹配当前账号。
     * 旧记录（ownerTag 为空）按当前账号补 tag，但旧 retainedSessions 一律丢弃。
     */
    private fun normalize(raw: HellobikeStoredState): Normalized {
        val account = raw.account
        if (account == null) {
            val cleared = raw.copy(ownerGuid = "", ownerTag = "", maskedPhone = "", region = null,
                sessions = emptyList(), retainedSessions = emptyMap(), cardPurchases = emptyMap(),
                recoveryRequired = false)
            return Normalized(cleared, cleared != raw)
        }
        val expected = ownerTag.tag(account.userGuid, account.phone)
        val legacy = raw.ownerTag.isBlank()
        val matched = raw.ownerGuid == account.userGuid && (legacy || raw.ownerTag == expected)
        val base = raw.copy(ownerGuid = account.userGuid, ownerTag = expected, maskedPhone = account.maskedPhone,
            retainedSessions = emptyMap())
        if (!matched) {
            val cleared = base.copy(sessions = emptyList(), cardPurchases = emptyMap(), recoveryRequired = false)
            return Normalized(cleared, cleared != raw)
        }
        val restored = base.copy(cardPurchases = base.cardPurchases.filterKeys { it == account.userGuid })
        return Normalized(restored, restored != raw)
    }

    private fun read(): HellobikeStoredState? {
        try {
            val record = records.read() ?: return null
            return AppJson.decodeFromString<HellobikeStoredState>(record.getString("state")).also { value ->
                require(value.account == null || value.account.userGuid == value.ownerGuid && value.account.token.isNotBlank())
                require(value.sessions.isEmpty() || value.ownerGuid.isNotBlank())
                require(value.retainedSessions.keys.none(String::isBlank))
                require(value.cardPurchases.keys.none(String::isBlank))
                value.cardPurchases.values.forEach { purchase ->
                    require(purchase.orders.isNotEmpty() && purchase.orders.all { it.guid.isNotBlank() && it.orderId.isNotBlank() &&
                        HellobikeProtocol.money(it.amount) != null })
                }
                (value.retainedSessions.values + listOf(value.sessions)).forEach { sessions ->
                    require(sessions.map { it.sessionId }.distinct().size == sessions.size)
                    val knownRides = sessions.map { it.rideGuid }.filter(String::isNotBlank)
                    require(knownRides.distinct().size == knownRides.size)
                    // Cloud fields may be absent even in a successful page response.
                    // The local session identity binds persistence independently.
                    require(sessions.all { it.sessionId.isNotBlank() && (it.region == null || it.region.valid) })
                }
            }
        } catch (_: Exception) {
            throw HellobikeException("暂时无法读取哈啰账号或订单，请重新读取本地记录", storageFailure = true)
        }
    }
    private fun write(value: HellobikeStoredState) {
        try {
            records.write(JSONObject().put("state", AppJson.encodeToString(value)))
        } catch (_: Exception) {
            throw HellobikeException("无法保存哈啰账号或订单，请检查设备存储", storageFailure = true)
        }
    }

    override fun saveClientId(clientId: String) = lock.withLock { require(clientId.isNotBlank()); write(load().copy(clientId = clientId)) }
    override fun saveRegion(region: HellobikeRegion) = lock.withLock { require(region.valid); write(load().copy(region = region)) }

    override fun saveAccount(account: HellobikeAccount): HellobikeStoredState = lock.withLock {
        require(account.userGuid.isNotBlank() && account.token.isNotBlank() && account.phone.matches(Regex("1[0-9]{10}")))
        val old = load()
        val tag = ownerTag.tag(account.userGuid, account.phone)
        val sameOwner = old.account?.userGuid == account.userGuid && old.ownerGuid == account.userGuid && old.ownerTag == tag
        val next = HellobikeStoredState(
            clientId = old.clientId,
            account = account,
            ownerGuid = account.userGuid,
            maskedPhone = account.maskedPhone,
            region = old.region.takeIf { sameOwner },
            sessions = if (sameOwner) old.sessions else emptyList(),
            retainedSessions = emptyMap(),
            recoveryRequired = if (sameOwner) old.recoveryRequired else false,
            cardPurchases = if (sameOwner) old.cardPurchases.filterKeys { it == account.userGuid } else emptyMap(),
            ownerTag = tag,
        )
        write(next)
        next
    }
    override fun saveSessions(ownerGuid: String, sessions: List<HellobikeSession>) = lock.withLock {
        val old = load()
        val account = old.account
        if (ownerGuid.isBlank() || account == null || old.ownerGuid != ownerGuid || account.userGuid != ownerGuid ||
            old.ownerTag != ownerTag.tag(account.userGuid, account.phone))
            throw HellobikeException("哈啰骑行记录与账户不一致，请重新登录", storageFailure = true)
        write(old.copy(sessions = sessions, retainedSessions = emptyMap()))
    }
    override fun clearAccount(expected: HellobikeAccount) = lock.withLock {
        val old = load()
        if (old.account == expected) write(HellobikeStoredState())
    }
    override fun saveCardPurchase(ownerGuid: String, purchase: HellobikeCardPurchase?) = lock.withLock {
        val old = load()
        val account = old.account
        if (ownerGuid.isBlank() || account == null || old.ownerGuid != ownerGuid || account.userGuid != ownerGuid ||
            old.ownerTag != ownerTag.tag(account.userGuid, account.phone))
            throw HellobikeException("购卡订单与账户不一致，请重新登录", storageFailure = true)
        write(old.copy(cardPurchases = if (purchase == null) old.cardPurchases - ownerGuid else old.cardPurchases + (ownerGuid to purchase),
            retainedSessions = emptyMap()))
    }
    override fun removeAccount() = lock.withLock {
        read()
        write(HellobikeStoredState())
    }
    override fun acknowledgeRecovery() = lock.withLock { write(load().copy(recoveryRequired = false)) }
}
