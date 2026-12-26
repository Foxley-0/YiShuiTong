package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.AppJson
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HellobikeAccountStoreTest {
    private class Records : HellobikeRecords {
        var value: JSONObject? = null
        var readFailure = false
        var writeFailure = false
        var writes = 0

        override fun read(): JSONObject? {
            if (readFailure) throw IOException()
            return value
        }

        override fun write(value: JSONObject) {
            if (writeFailure) throw IOException()
            writes++
            this.value = value
        }
    }

    private val secret = "device-secret-fixture-1".toByteArray()
    private val tagger = HellobikeHmacOwnerTag(secret)
    private val records = Records()
    private val store = HellobikeAccountStore(records, tagger)
    private val first = HellobikeAccount("1" + "0".repeat(10), "offline", "first", "demo-client", "demo-ticket")
    private val other = HellobikeAccount("1" + "1".repeat(10), "offline", "other")
    private val region = HellobikeRegion("010", "110101")
    private val ride = HellobikeSession("ride-a", "0000000001", region, HellobikePhase.Riding, 100,
        sessionId = "session-a", startedAtMillis = 110, temporarilyLocked = true)
    private val order = HellobikePayOrder("order", "0.00", "bill")
    private val payment = HellobikePaymentAttempt(listOf(order), "003", 120)
    private val bill = ride.copy(phase = HellobikePhase.Ended, settlement = HellobikeSettlement.Paying,
        temporarilyLocked = false, paymentAttempt = payment)
    private val purchase = HellobikeCardPurchase("虚拟卡", listOf(order), "0.00", "1", "demo", region,
        attempt = payment)

    private fun decode(records: Records): HellobikeStoredState =
        AppJson.decodeFromString(records.value!!.getString("state"))

    @Test fun ownerTagIsHmacOfGuidAndPhoneAndNeverPlainHash() {
        val tag = tagger.tag(first.userGuid, first.phone)
        assertEquals(64, tag.length)
        assertTrue(tag.matches(Regex("[0-9a-f]{64}")))
        assertEquals(hmacSha256Hex(secret, "hellobike-owner-v1:${first.userGuid}:${first.phone}"), tag)
        assertNotEquals(tag, tagger.tag(first.userGuid, other.phone))
        assertNotEquals(tag, tagger.tag(other.userGuid, first.phone))
        assertNotEquals(tag, HellobikeHmacOwnerTag("different-secret".toByteArray()).tag(first.userGuid, first.phone))
        assertNotEquals(tag, java.security.MessageDigest.getInstance("SHA-256")
            .digest((first.userGuid + first.phone).toByteArray()).joinToString("") { "%02x".format(it) })
    }

    @Test fun coldStartAndExplicitLogoutDoNotRecreateVirtualAccount() {
        assertEquals(first, store.loadVirtual(first).account)
        store.saveSessions(first.userGuid, listOf(ride))
        val writes = records.writes
        val restored = HellobikeAccountStore(records, tagger).loadVirtual(other)
        assertEquals(first, restored.account)
        assertEquals(ride, restored.sessions.single())
        assertEquals(writes, records.writes)
        store.removeAccount()
        assertNull(HellobikeAccountStore(records, tagger).loadVirtual(first).account)
        val cleared = store.saveAccount(first)
        assertTrue(cleared.sessions.isEmpty())
    }

    @Test fun reconnectSameAccountRestoresOrdersButDifferentOwnerTagDoesNot() {
        store.saveAccount(first)
        store.saveRegion(region)
        store.saveSessions(first.userGuid, listOf(bill))
        store.saveCardPurchase(first.userGuid, purchase)
        val restored = HellobikeAccountStore(records, tagger).load()
        assertEquals(listOf(bill), restored.sessions)
        assertEquals(purchase, restored.cardPurchases[first.userGuid])
        assertEquals(tagger.tag(first.userGuid, first.phone), restored.ownerTag)
        assertTrue(restored.retainedSessions.isEmpty())

        // 设备密钥变化/特征不匹配：不能恢复旧订单与购卡。
        val foreign = HellobikeAccountStore(records, HellobikeHmacOwnerTag("other-device".toByteArray())).load()
        assertEquals(first, foreign.account)
        assertTrue(foreign.sessions.isEmpty())
        assertTrue(foreign.cardPurchases.isEmpty())

        store.saveAccount(first)
        store.saveSessions(first.userGuid, listOf(bill))
        store.saveCardPurchase(first.userGuid, purchase)
        // 同 userGuid 但手机号不同 => ownerTag 不同，不继承旧订单。
        val sameGuidOtherPhone = first.copy(phone = other.phone)
        val switched = store.saveAccount(sameGuidOtherPhone)
        assertTrue(switched.sessions.isEmpty())
        assertTrue(switched.cardPurchases.isEmpty())
    }

    @Test fun legacyRecordUpgradesOwnerTagAndDropsRetainedSessions() {
        val legacy = HellobikeStoredState(account = first, ownerGuid = first.userGuid, maskedPhone = first.maskedPhone,
            region = region, sessions = listOf(bill), retainedSessions = mapOf(first.userGuid to listOf(ride)),
            recoveryRequired = true, cardPurchases = mapOf(first.userGuid to purchase))
        records.value = JSONObject().put("state", AppJson.encodeToString(legacy))
        val loaded = HellobikeAccountStore(records, tagger).load()
        assertEquals(tagger.tag(first.userGuid, first.phone), loaded.ownerTag)
        assertEquals(listOf(bill), loaded.sessions)
        assertEquals(purchase, loaded.cardPurchases[first.userGuid])
        assertTrue(loaded.retainedSessions.isEmpty())
        // 升级后的记录已持久化 ownerTag，重新读取不再丢数据。
        val reloaded = HellobikeAccountStore(records, tagger).load()
        assertEquals(loaded.ownerTag, reloaded.ownerTag)
        assertEquals(listOf(bill), reloaded.sessions)
        assertTrue(decode(records).retainedSessions.isEmpty())
    }

    @Test fun removeAccountClearsEverything() {
        store.saveAccount(first)
        store.saveRegion(region)
        store.saveSessions(first.userGuid, listOf(bill))
        store.saveCardPurchase(first.userGuid, purchase)
        store.removeAccount()
        val cleared = HellobikeAccountStore(records, tagger).load()
        assertNull(cleared.account)
        assertEquals("", cleared.ownerGuid)
        assertEquals("", cleared.ownerTag)
        assertEquals("", cleared.maskedPhone)
        assertTrue(cleared.sessions.isEmpty())
        assertTrue(cleared.retainedSessions.isEmpty())
        assertTrue(cleared.cardPurchases.isEmpty())
        assertFalse(cleared.recoveryRequired)
        val raw = decode(records)
        assertNull(raw.account); assertEquals("", raw.ownerGuid); assertEquals("", raw.ownerTag)
        assertTrue(raw.sessions.isEmpty()); assertTrue(raw.retainedSessions.isEmpty()); assertTrue(raw.cardPurchases.isEmpty())
    }

    @Test fun readOrCommitFailureNeverReplacesExistingRecord() {
        val saved = store.saveAccount(first)
        records.readFailure = true
        assertThrows(HellobikeException::class.java) { store.loadVirtual(other) }
        assertThrows(HellobikeException::class.java) { store.saveAccount(other) }
        assertThrows(HellobikeException::class.java) { store.removeAccount() }
        records.readFailure = false
        records.writeFailure = true
        assertThrows(HellobikeException::class.java) { store.saveAccount(other) }
        assertEquals(1, records.writes)
        assertEquals(saved, HellobikeAccountStore(records, tagger).load())
    }

    @Test fun unreadableContentCanBeRetriedWithoutClearingIt() {
        store.saveAccount(first)
        val original = records.value
        records.value = JSONObject().put("state", "invalid")
        assertTrue(assertThrows(HellobikeException::class.java) { store.load() }.storageFailure)
        assertThrows(HellobikeException::class.java) { store.loadVirtual(first) }
        assertEquals(1, records.writes)
        records.value = original
        assertEquals(first, store.load().account)
    }

    @Test fun switchingUsersSeparatesPendingRidesAndCardPayments() {
        store.saveAccount(first)
        store.saveRegion(region)
        val paid = bill.copy(sessionId = "done", rideGuid = "done", settlement = HellobikeSettlement.Paid)
        store.saveSessions(first.userGuid, listOf(bill, paid))
        store.saveCardPurchase(first.userGuid, purchase)
        val next = store.saveAccount(other)
        assertTrue(next.sessions.isEmpty())
        assertNull(next.region)
        assertNull(next.cardPurchases[next.ownerGuid])
        assertThrows(HellobikeException::class.java) { store.saveSessions(first.userGuid, emptyList()) }
        assertThrows(HellobikeException::class.java) { store.saveCardPurchase(first.userGuid, null) }
        store.removeAccount()
        val restored = HellobikeAccountStore(records, tagger).saveAccount(first)
        assertTrue(restored.sessions.isEmpty())
        assertTrue(restored.cardPurchases.isEmpty())
        assertFalse(first.userGuid in restored.retainedSessions)
    }

    @Test fun pendingCardPaymentSurvivesRecreationAndConfirmedPaymentCanBeRemoved() {
        store.saveAccount(first)
        val pending = purchase.copy(attempt = payment)
        store.saveCardPurchase(first.userGuid, pending)

        val restored = HellobikeAccountStore(records, tagger).load()
        assertEquals(pending, restored.cardPurchases[first.userGuid])

        store.saveCardPurchase(first.userGuid, null)
        assertTrue(HellobikeAccountStore(records, tagger).load().cardPurchases.isEmpty())
    }

    @Test fun onlyCurrentCredentialsCanBeClearedAndExpiredOrdersSurviveReauthentication() {
        store.saveAccount(first)
        store.saveSessions(first.userGuid, listOf(bill))
        val renewed = first.copy(token = "renewed-demo")
        store.saveAccount(renewed)
        store.clearAccount(first)
        assertEquals(renewed, store.load().account)
        store.clearAccount(renewed)
        val expired = HellobikeAccountStore(records, tagger).load()
        assertNull(expired.account)
        assertTrue(expired.sessions.isEmpty())
        val again = store.saveAccount(first)
        assertTrue(again.sessions.isEmpty())
    }
}
