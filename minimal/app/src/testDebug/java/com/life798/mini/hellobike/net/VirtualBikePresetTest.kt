package com.life798.mini.hellobike.net

import com.life798.mini.hellobike.VirtualBikeSupport
import com.life798.mini.hellobike.cards.RideCardBannerKind
import com.life798.mini.hellobike.cards.rideCardBannerKind
import com.life798.mini.hellobike.model.HellobikeAccount
import com.life798.mini.hellobike.model.HellobikeException
import com.life798.mini.hellobike.model.HellobikeRideCardState
import com.life798.mini.hellobike.model.allOrdinaryCards
import com.life798.mini.hellobike.model.ordinaryCardAccessInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualBikePresetTest {
    private val now = 1_800_000_000L
    private val owner = HellobikeAccount("1" + "0".repeat(10), "virtual", "demo-10000000000")
    private val logs = mutableListOf<String>()

    private fun api(preset: String, mode: String = VirtualBikeSupport.PREPARE_CONFIRM,
        records: FakeBikeRecords = MemoryFakeBikeRecords()) = FakeHellobikeApi(
        elapsed = { 100L },
        records = records,
        wallSeconds = { now },
        presetProvider = { preset },
        prepareModeProvider = { mode },
        log = { logs += it },
    )

    @Test fun presetsProduceExpectedCardStatesAndBannerKinds() = runBlocking {
        val active = api(VirtualBikeSupport.PRESET_ACTIVE)
        val point = active.current(); val region = active.region(point)
        val activeInfo = ordinaryCardAccessInfo(active.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.Active, activeInfo.state)
        assertEquals(RideCardBannerKind.NeutralActive,
            rideCardBannerKind(true, false, false, activeInfo.state, activeInfo.nearestActiveExpireSecond, now))

        val seven = api(VirtualBikeSupport.PRESET_EXPIRING_7D)
        val sevenInfo = ordinaryCardAccessInfo(seven.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.Active, sevenInfo.state)
        assertEquals(now + 604_800L, sevenInfo.nearestActiveExpireSecond)
        assertEquals(RideCardBannerKind.Expiring,
            rideCardBannerKind(true, false, false, sevenInfo.state, sevenInfo.nearestActiveExpireSecond, now))

        val short = api(VirtualBikeSupport.PRESET_EXPIRING_SHORT)
        val shortInfo = ordinaryCardAccessInfo(short.allOrdinaryCards(owner, region, point), now)
        assertEquals(RideCardBannerKind.Expiring,
            rideCardBannerKind(true, false, false, shortInfo.state, shortInfo.nearestActiveExpireSecond, now))

        val expired = api(VirtualBikeSupport.PRESET_EXPIRED)
        val expiredInfo = ordinaryCardAccessInfo(expired.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.Invalid, expiredInfo.state)
        assertEquals(RideCardBannerKind.NoCard,
            rideCardBannerKind(true, false, false, expiredInfo.state, expiredInfo.nearestActiveExpireSecond, now))

        val none = api(VirtualBikeSupport.PRESET_NONE)
        val noneInfo = ordinaryCardAccessInfo(none.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.Invalid, noneInfo.state)
        assertEquals(RideCardBannerKind.NoCard,
            rideCardBannerKind(true, false, false, noneInfo.state, noneInfo.nearestActiveExpireSecond, now))

        val unknown = api(VirtualBikeSupport.PRESET_UNKNOWN_MISSING_EXPIRE)
        val unknownInfo = ordinaryCardAccessInfo(unknown.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.UnKnown, unknownInfo.state)
        assertEquals(RideCardBannerKind.Uncertain,
            rideCardBannerKind(true, false, false, unknownInfo.state, unknownInfo.nearestActiveExpireSecond, now))

        val fail = api(VirtualBikeSupport.PRESET_QUERY_FAIL)
        val failure = runCatching { fail.allOrdinaryCards(owner, region, point) }.exceptionOrNull()
        assertTrue(failure is HellobikeException)
    }

    @Test fun prepareModesAndCallCountsAreRecorded() = runBlocking {
        val confirm = api(VirtualBikeSupport.PRESET_ACTIVE, VirtualBikeSupport.PREPARE_CONFIRM)
        val point = confirm.current(); val region = confirm.region(point)
        val activeInfo = ordinaryCardAccessInfo(confirm.allOrdinaryCards(owner, region, point), now)
        assertEquals(HellobikeRideCardState.Active, activeInfo.state)
        confirm.inspectBike(owner, "1234567890", region, point)
        val confirmPrepared = confirm.prepare(owner, "1234567890", region, point)
        assertFalse(confirmPrepared.skipConfirmation)
        assertFalse(confirmPrepared.serverUnlockStarted)
        assertEquals(1, confirm.userCardsCalls.get())
        assertEquals(1, confirm.inspectBikeCalls.get())
        assertEquals(1, confirm.prepareCalls.get())

        val skip = api(VirtualBikeSupport.PRESET_ACTIVE, VirtualBikeSupport.PREPARE_CAN_SKIP_CLIENT)
        val skipped = skip.prepare(owner, "1234567890", region, point)
        assertTrue(skipped.skipConfirmation)
        assertFalse(skipped.serverUnlockStarted)
        val rideId = skip.create(owner, skipped, point)
        assertTrue(rideId.isNotBlank())
        assertEquals(rideId, skip.create(owner, skipped, point))
        assertEquals(2, skip.createCalls.get())
        assertEquals(1, skip.prepareCalls.get())

        val server = api(VirtualBikeSupport.PRESET_ACTIVE, VirtualBikeSupport.PREPARE_SERVER_UNLOCK)
        val serverPrepared = server.prepare(owner, "1234567890", region, point)
        assertTrue(serverPrepared.skipConfirmation)
        assertTrue(serverPrepared.serverUnlockStarted)
        assertNotEquals("", serverPrepared.orderGuid)
        val state = server.orderState(owner, serverPrepared.orderGuid)
        assertTrue(state.unlocked)
        assertEquals(1, server.orderStateCalls.get())
        assertEquals(1, server.prepareCalls.get())

        // Active 下单测日志有记录 userCards/inspectBike/prepare/create/orderState 次数。
        assertTrue(confirm.counts().userCards == 1 && confirm.counts().inspectBike == 1 && confirm.counts().prepare == 1)
        assertEquals(2, skip.counts().create)
        assertEquals(1, server.counts().orderState)
    }
}
