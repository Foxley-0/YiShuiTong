package com.life798.mini.hellobike.model

import com.life798.mini.hellobike.net.FakeHellobikeApi
import org.junit.Assert.*
import org.junit.Test

class HellobikeCardAccessTest {
    private val now = 1_800_000_000L
    private fun card(guid: String, type: Int = 1, status: Int? = 0, expire: Long? = now + 3600) =
        HellobikeUserCard(guid, type, "骑行卡", 10, status, expire, "单笔最多抵扣120分钟")

    @Test fun threeStateClassificationUsesTypeStatusAndExpireSecond() {
        assertEquals(HellobikeRideCardState.Active, card("a").rideCardState(now))
        assertEquals(HellobikeRideCardState.Invalid, card("expired", expire = now - 1).rideCardState(now))
        assertEquals(HellobikeRideCardState.Invalid, card("edge", expire = now).rideCardState(now))
        assertEquals(HellobikeRideCardState.Invalid, card("frozen", status = 10).rideCardState(now))
        assertEquals(HellobikeRideCardState.Invalid, card("ebike", type = 2, expire = now + 3600).rideCardState(now))
        assertEquals(HellobikeRideCardState.UnKnown, card("missing", expire = null).rideCardState(now))
        assertEquals(HellobikeRideCardState.UnKnown, card("zero", expire = 0).rideCardState(now))
        assertEquals(HellobikeRideCardState.UnKnown, card("negative", expire = -5).rideCardState(now))
        assertEquals(HellobikeRideCardState.UnKnown, card("overflow", expire = Long.MAX_VALUE).rideCardState(now))

        assertEquals(HellobikeRideCardState.Active,
            ordinaryCardAccess(listOf(card("expired", expire = now - 10), card("live")), now))
        assertEquals(HellobikeRideCardState.UnKnown,
            ordinaryCardAccess(listOf(card("expired", expire = now - 10), card("unknown", expire = null)), now))
        assertEquals(HellobikeRideCardState.Invalid,
            ordinaryCardAccess(listOf(card("expired", expire = now - 10), card("frozen", status = 50)), now))
        assertEquals(HellobikeRideCardState.Invalid, ordinaryCardAccess(emptyList(), now))
    }

    private class PagedApi(private val pages: List<HellobikeUserCardPage>) : HellobikeService by FakeHellobikeApi() {
        val queries = mutableListOf<Pair<Int, Int>>()
        override suspend fun userCards(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?,
            businessType: Int, page: Int): HellobikeUserCardPage {
            queries += businessType to page
            return pages.getOrElse(page) { HellobikeUserCardPage(emptyList(), false) }
        }
    }

    @Test fun noCardIsOnlyDecidedAfterAllPagesAreReadWithActiveOnLaterPageKept() = runBlockingTest {
        val noCardPages = PagedApi(listOf(
            HellobikeUserCardPage(listOf(card("p0-expired", expire = now - 100)), true),
            HellobikeUserCardPage(listOf(card("p1-frozen", status = 10)), true),
            HellobikeUserCardPage(listOf(card("p2-ebike", type = 2)), false),
        ))
        assertEquals(HellobikeRideCardState.Invalid,
            noCardPages.ordinaryCardAccess(account(), null, null, now))
        assertEquals(listOf(1 to 0, 1 to 1, 1 to 2), noCardPages.queries)

        val laterActive = PagedApi(listOf(
            HellobikeUserCardPage(listOf(card("p0-expired", expire = now - 100)), true),
            HellobikeUserCardPage(listOf(card("p1-live")), false),
        ))
        assertEquals(HellobikeRideCardState.Active, laterActive.ordinaryCardAccess(account(), null, null, now))
        assertEquals(listOf(1 to 0, 1 to 1), laterActive.queries)

        val unknownOnly = PagedApi(listOf(
            HellobikeUserCardPage(listOf(card("p0-unknown", expire = null)), false),
        ))
        assertEquals(HellobikeRideCardState.UnKnown, unknownOnly.ordinaryCardAccess(account(), null, null, now))
    }


    @Test fun multiCardsChooseNearestActiveExpireAndIgnoreInvalidForExpiry() {
        val info = ordinaryCardAccessInfo(listOf(
            card("expired", expire = now - 10),
            card("later", expire = now + 30 * 86_400L),
            card("nearest", expire = now + 604_800L),
            card("frozen", status = 10, expire = now + 100L),
            card("ebike", type = 2, expire = now + 50L),
        ), now)
        assertEquals(HellobikeRideCardState.Active, info.state)
        assertEquals(now + 604_800L, info.nearestActiveExpireSecond)

        val onlyExpired = ordinaryCardAccessInfo(listOf(card("expired", expire = now)), now)
        assertEquals(HellobikeRideCardState.Invalid, onlyExpired.state)
        assertNull(onlyExpired.nearestActiveExpireSecond)

        val unknown = ordinaryCardAccessInfo(listOf(card("expired", expire = now - 1), card("missing", expire = null)), now)
        assertEquals(HellobikeRideCardState.UnKnown, unknown.state)
        assertNull(unknown.nearestActiveExpireSecond)
    }

    @Test fun fullPaginationFindsNearestActiveAcrossPages() = runBlockingTest {
        val api = PagedApi(listOf(
            HellobikeUserCardPage(listOf(card("p0-expired", expire = now - 100)), true),
            HellobikeUserCardPage(listOf(card("p1-later", expire = now + 86_400L)), true),
            HellobikeUserCardPage(listOf(card("p2-nearest", expire = now + 3_600L)), false),
        ))
        val cards = api.allOrdinaryCards(account(), null, null)
        val info = ordinaryCardAccessInfo(cards, now)
        assertEquals(HellobikeRideCardState.Active, info.state)
        assertEquals(now + 3_600L, info.nearestActiveExpireSecond)
        assertEquals(listOf(1 to 0, 1 to 1, 1 to 2), api.queries)
    }

    private fun account() = HellobikeAccount("13000000000", "token", "guid")

    // kotlinx-coroutines-test 不在依赖内，这里用 runBlocking。
    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
