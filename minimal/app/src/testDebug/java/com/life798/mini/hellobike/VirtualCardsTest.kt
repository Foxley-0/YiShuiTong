package com.life798.mini.hellobike

import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.FakeHellobikeApi
import com.life798.mini.hellobike.net.MemoryFakeBikeRecords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VirtualCardsTest {
    @Test fun virtualCardPurchaseSurvivesServiceRecreationAndGrantsTheSelectedCardOnce() = runBlocking {
        val records = MemoryFakeBikeRecords()
        val api = FakeHellobikeApi({ 10L }, records)
        val owner = HellobikeAccount("1" + "0".repeat(10), "virtual", "demo")
        val point = api.current()
        val region = api.region(point)
        val product = api.campusProducts(owner, region, point).products.single()
        assertTrue(product.purchasable)
        assertTrue(api.studentAudit(owner).studentApproved)
        assertEquals("6.90", product.price)
        assertTrue(runCatching { api.preOrderCard(owner, product.copy(key = "absent"), region, point) }.isFailure)
        val order = api.preOrderCard(owner, product, region, point)
        val method = api.cardPayChannels(owner, order).single()
        assertFalse(api.cardPaymentPaid(owner, order.orders.single(), method.extension))

        val restored = FakeHellobikeApi({ 11L }, records)
        assertFalse(restored.cardPaymentPaid(owner, order.orders.single(), method.extension))
        assertTrue(runCatching {
            restored.payCard(owner, order.copy(amount = "0.01"), order.orders, method)
        }.isFailure)
        repeat(2) { restored.payCard(owner, order, order.orders, method) }

        val afterRestart = FakeHellobikeApi({ 12L }, records)
        assertTrue(afterRestart.cardPaymentPaid(owner, order.orders.single(), method.extension))
        val card = afterRestart.userCards(owner, region, point, 1, 0).cards.single()
        assertEquals(product.name, card.name)
        assertTrue(card.renewable)
        assertTrue(afterRestart.userCards(owner, region, point, 1, 1).cards.isEmpty())
    }
}
