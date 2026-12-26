package com.life798.mini.hellobike.cards

import com.life798.mini.hellobike.model.HellobikeRideCardState
import org.junit.Assert.assertEquals
import org.junit.Test

class RideCardBannerTest {
    private val now = 1_800_000_000L

    private fun kind(access: HellobikeRideCardState?, expire: Long? = null, connected: Boolean = true,
        authExpired: Boolean = false, restoring: Boolean = false) =
        rideCardBannerKind(connected, authExpired, restoring, access, expire, now)

    @Test fun sevenDayBoundaryIsYellowOnlyWithinInclusiveWindow() {
        assertEquals(RideCardBannerKind.Expiring, kind(HellobikeRideCardState.Active, now + 604_800L))
        assertEquals(RideCardBannerKind.Expiring, kind(HellobikeRideCardState.Active, now + 1L))
        assertEquals(RideCardBannerKind.NeutralActive, kind(HellobikeRideCardState.Active, now + 604_801L))
        assertEquals(RideCardBannerKind.NeutralActive, kind(HellobikeRideCardState.Active, now + 30L * 86_400L))
    }

    @Test fun expiredAndInvalidAreRedNoCard() {
        assertEquals(RideCardBannerKind.NoCard, kind(HellobikeRideCardState.Active, now))
        assertEquals(RideCardBannerKind.NoCard, kind(HellobikeRideCardState.Active, now - 10L))
        assertEquals(RideCardBannerKind.NoCard, kind(HellobikeRideCardState.Invalid))
    }

    @Test fun unknownOrMissingExpiryIsRedUncertain() {
        assertEquals(RideCardBannerKind.Uncertain, kind(HellobikeRideCardState.UnKnown))
        assertEquals(RideCardBannerKind.Uncertain, kind(HellobikeRideCardState.Active, null))
    }

    @Test fun hiddenWhenLoggedOutAuthExpiredRestoringOrChecking() {
        assertEquals(RideCardBannerKind.Hidden, kind(HellobikeRideCardState.Active, now + 100L, connected = false))
        assertEquals(RideCardBannerKind.Hidden, kind(HellobikeRideCardState.Active, now + 100L, authExpired = true))
        assertEquals(RideCardBannerKind.Hidden, kind(HellobikeRideCardState.Active, now + 100L, restoring = true))
        assertEquals(RideCardBannerKind.Hidden, kind(null))
    }
}
