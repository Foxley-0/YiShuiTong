package com.life798.mini.ui.devicecard

import com.life798.mini.core.Platform
import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeSession
import com.life798.mini.hellobike.model.HellobikeSettlement
import com.life798.mini.hellobike.model.HellobikeTemporaryAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeDeviceCardTest {
    private val ride = HellobikeSession(
        rideGuid = "order", bikeNo = "0123456789", region = null, phase = HellobikePhase.Riding,
        attemptedAtMillis = 300L, sessionId = "session", startedAtMillis = 400L,
    )
    private val washing = DeviceCardItem(Platform.PANGGUAI, "washer", DeviceKind.WASHER, "洗衣机", at = 100L)
    private val water = DeviceCardItem(Platform.HUI798, "session", DeviceKind.SHOWER, "淋浴", at = 200L)

    @Test fun threeCardsUseIndependentKeysAndKeepSessionOrder() {
        val bike = requireNotNull(ride.toBikeCard())
        val three = listOf(washing, water, bike)
        assertEquals(three, three.homeCards())
        assertEquals("hellobike:session", bike.key)
        assertNotEquals(water.key, bike.key)
        assertNotEquals(ride.copy(sessionId = "other").toBikeCard()?.key, bike.key)
        assertEquals(ride.sessionId, bike.deviceId)
        assertEquals(ride.startedAtMillis, bike.startedAt)
    }

    @Test fun duplicateTypesDoNotCrowdOutAnotherActiveService() {
        val bike = requireNotNull(ride.toBikeCard())
        val second = washing.copy(deviceId = "second", at = 150L)
        val all = listOf(washing, second, water, bike)
        assertEquals(listOf(washing, water, bike), all.homeCards())
        assertEquals(4, all.size)
        val drink = water.copy(deviceId = "drink", kind = DeviceKind.DRINK, at = 240L)
        assertEquals(listOf(washing, second, water), listOf(washing, second, water, drink).homeCards())
    }

    @Test fun fourOrMoreSessionsKeepOneWaterWasherAndBikeCard() {
        val firstShower = water.copy(deviceId = "shower-1", at = 100L)
        val secondShower = water.copy(deviceId = "shower-2", at = 150L)
        val washer = washing.copy(at = 200L)
        val bike = requireNotNull(ride.toBikeCard())

        val visible = listOf(firstShower, secondShower, washer, bike).homeCards()

        assertEquals(3, visible.size)
        assertEquals(listOf(firstShower, washer, bike), visible)
    }

    @Test fun scanEntrySharesThreeSlotsWithActiveCards() {
        assertEquals(3, HOME_CARD_SLOTS)
        assertTrue(heroActionsVisible(0))
        assertTrue(heroActionsVisible(1))
        assertTrue(heroActionsVisible(2))
        assertFalse(heroActionsVisible(3))
        assertFalse(heroActionsVisible(4))
    }

    @Test fun twoOrdersForSameBikeKeepTheirOwnSessionIds() {
        val otherOrder = ride.copy(
            rideGuid = "second-order",
            sessionId = "second-session",
            startedAtMillis = 500L,
        )

        val cards = listOf(ride, otherOrder).mapNotNull { it.toBikeCard() }

        assertEquals(listOf("session", "second-session"), cards.map { it.deviceId })
        assertEquals(listOf("hellobike:session", "hellobike:second-session"), cards.map { it.key })
        assertEquals(listOf(400L, 500L), cards.map { it.startedAt })
    }

    @Test fun nonRidingStatesShowStatusWithoutRunningClock() {
        val states = listOf(
            ride.copy(phase = HellobikePhase.Opening),
            ride.copy(temporaryAction = HellobikeTemporaryAction.Lock),
            ride.copy(temporarilyLocked = true),
            ride.copy(phase = HellobikePhase.Closing),
            ride.copy(phase = HellobikePhase.Ended, settlement = HellobikeSettlement.Paying),
        )
        for (session in states) {
            val card = requireNotNull(session.toBikeCard())
            assertEquals(session.title, card.subtitle)
            assertNull(card.startedAt)
            assertEquals(ride.toBikeCard()?.key, card.key)
        }
    }

    @Test fun pendingAmountPersistsUntilOrderIsSettledOrClosed() {
        val pending = ride.copy(phase = HellobikePhase.Ended, settlement = HellobikeSettlement.Pending, amount = "1.50")
        assertEquals("待支付 · ¥1.50", pending.toBikeCard()?.subtitle)
        assertEquals("待支付", pending.copy(amount = null).toBikeCard()?.subtitle)
        assertNull(pending.copy(settlement = HellobikeSettlement.Paid).toBikeCard())
        assertNull(pending.copy(settlement = HellobikeSettlement.Closed).toBikeCard())
    }
}
