package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.*
import org.junit.Assert.*
import org.junit.Test

class HellobikeRideRecoveryTest {
    private val ride = HellobikeSession("current", "bike", null, HellobikePhase.Riding, 100,
        sessionId = "local", startedAtMillis = 100)
    private val reading = HellobikeRideReading.Ride("current", "bike", status = 0, seconds = 10L)

    @Test fun sameBikeCanBelongToDifferentOrders() {
        assertFalse(ride.matchesRide(reading.copy(rideGuid = "different")))
        val pending = ride.copy(rideGuid = "", phase = HellobikePhase.Opening)
        assertEquals(pending, listOf(pending).matchRide(reading))
        assertEquals(ride, listOf(pending, ride).matchRide(reading))
        assertNull(listOf(pending).matchRide(reading.copy(bikeNo = "another")))
        assertNull(listOf(pending.copy(phase = HellobikePhase.Ended)).matchRide(reading))
    }

    @Test fun temporaryLockRecoveryWaitsForTheConfirmedState() {
        val pending = ride.copy(temporaryAction = HellobikeTemporaryAction.Lock, uncertain = true)
        val unresolved = pending.withRideStatus(reading, 200)
        assertEquals(HellobikeTemporaryAction.Lock, unresolved.temporaryAction)
        assertTrue(unresolved.uncertain)
        val locked = unresolved.withRideStatus(reading.copy(status = 1), 300)
        assertTrue(locked.temporarilyLocked)
        assertNull(locked.temporaryAction)
        assertFalse(locked.uncertain)
        val resumed = locked.copy(temporaryAction = HellobikeTemporaryAction.Unlock).withRideStatus(reading, 400)
        assertFalse(resumed.temporarilyLocked)
        assertNull(resumed.temporaryAction)
    }

    @Test fun elapsedTimeAloneDoesNotChangeStoredRideOrRestartClock() {
        val restored = ride.withRideStatus(reading, 1000)
        assertEquals(ride.startedAtMillis, restored.startedAtMillis)
        assertEquals(restored, restored.withRideStatus(reading.copy(seconds = 16), 7000))
        assertEquals(restored, restored.withRideStatus(reading.copy(bikeNo = "", rideGuid = ""), 8000))
    }
}
