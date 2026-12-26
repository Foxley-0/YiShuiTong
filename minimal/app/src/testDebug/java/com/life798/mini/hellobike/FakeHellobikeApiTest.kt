package com.life798.mini.hellobike

import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.FakeHellobikeApi
import com.life798.mini.hellobike.net.MemoryFakeBikeRecords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FakeHellobikeApiTest {
    @Test fun virtualRideAndPaymentSurviveServiceRecreationAndStayIsolatedByAccount() = runBlocking {
        val records = MemoryFakeBikeRecords()
        val api = FakeHellobikeApi(elapsed = { 20L }, records = records)
        val owner = api.login("10000000000", "123456", null, "", "first")
        val point = api.current()
        val region = api.region(point)
        val precheck = api.prepare(owner, "1234567890", region, point)
        val rideId = api.create(owner, precheck, point)
        val ride = HellobikeSession(rideId, precheck.bikeNo, region, HellobikePhase.Riding, System.currentTimeMillis())
        api.temporaryLock(owner, ride, point, region, false)

        val restored = FakeHellobikeApi(elapsed = { 25L }, records = records)
        assertEquals(rideId, (restored.checkRide(owner) as HellobikeRideReading.Ride).rideGuid)
        assertEquals(1, restored.temporaryLockState(owner, ride, point, region))
        val otherOwner = restored.login("10000000001", "123456", null, "", "second")
        assertSame(HellobikeRideReading.NoRide, restored.checkRide(otherOwner))

        restored.preClose(owner, ride, point, region, poll = false, commit = true)
        val ended = ride.copy(phase = HellobikePhase.Ended)
        val detail = restored.payDetail(owner, ended)
        restored.pay(owner, ended, detail.orders, restored.payChannels(owner, ended, detail).single())
        val afterPaymentRestart = FakeHellobikeApi(elapsed = { 30L }, records = records)
        assertTrue(afterPaymentRestart.paymentPaid(owner, detail.orders.single(), kotlinx.serialization.json.JsonObject(emptyMap())))
        val product = afterPaymentRestart.campusProducts(owner, region, point).products.single()
        val purchase = afterPaymentRestart.preOrderCard(owner, product, region, point)
        val cardOption = afterPaymentRestart.cardPayChannels(owner, purchase).single()
        afterPaymentRestart.payCard(owner, purchase, purchase.orders, cardOption)
        val afterCardRestart = FakeHellobikeApi(elapsed = { 35L }, records = records)
        assertEquals(product.name, afterCardRestart.userCards(owner, region, point, 1, 0).cards.single().name)
        assertTrue(afterCardRestart.userCards(otherOwner, region, point, 1, 0).cards.isEmpty())
        assertTrue(runCatching {
            afterCardRestart.cardPaymentPaid(otherOwner, purchase.orders.single(), kotlinx.serialization.json.JsonObject(emptyMap()))
        }.isFailure)
        assertTrue(runCatching { afterPaymentRestart.orderEnded(otherOwner, rideId) }.isFailure)
    }

    @Test fun virtualBikeCompletesLoginRideLockReturnAndPayment() = runBlocking {
        val api = FakeHellobikeApi(elapsed = { 20L })
        val phone = "1" + "0".repeat(10)
        api.sendCode(phone, null, "")
        val owner = api.login(phone, "123456", null, "", "test")
        val point = api.current()
        val region = api.region(point)
        val check = api.prepare(owner, "HB-DEMO-001", region, point)
        val id = api.create(owner, check, point)
        assertEquals(id, api.create(owner, check, point))
        val ride = HellobikeSession(id, check.bikeNo, region, HellobikePhase.Riding, 1L)
        assertTrue(api.orderState(owner, id).unlocked)
        assertFalse(runCatching { api.checkRide(owner.copy(userGuid = "wrong")) }.isSuccess)
        assertTrue(runCatching { api.create(owner, check.copy(scanReqId = "other"), point) }.isFailure)
        api.temporaryLock(owner, ride, point, region, false)
        assertEquals(1, api.temporaryLockState(owner, ride, point, region))
        api.temporaryLock(owner, ride, point, region, true)
        assertEquals(0, api.temporaryLockState(owner, ride, point, region))
        assertTrue(api.preClose(owner, ride, point, region, false, false).ready)
        assertFalse(api.orderEnded(owner, id))
        assertTrue(api.preClose(owner, ride, point, region, false, true).completed)
        assertTrue(api.orderEnded(owner, id))
        val bill = api.payDetail(owner, ride)
        val option = api.payChannels(owner, ride, bill).single()
        assertFalse(api.paymentPaid(owner, bill.orders.single(), option.extension))
        val payment = api.pay(owner, ride, bill.orders, option)
        assertNull(payment.payload)
        assertTrue(api.paymentPaid(owner, bill.orders.single(), option.extension))
        assertEquals(HellobikeSettlement.Paid, api.payDetail(owner, ride).settlement)
    }
}
