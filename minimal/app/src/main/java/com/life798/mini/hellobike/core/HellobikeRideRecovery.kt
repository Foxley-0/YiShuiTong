package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeRideReading
import com.life798.mini.hellobike.model.HellobikeSession
import com.life798.mini.hellobike.model.HellobikeTemporaryAction

/** An order ID takes priority over a reused bike number. An interrupted unlock may only have a bike number. */
internal fun HellobikeSession.matchesRide(ride: HellobikeRideReading.Ride): Boolean {
    if (rideGuid.isNotBlank() && ride.rideGuid.isNotBlank()) return rideGuid == ride.rideGuid
    if (!riding) return false
    if (bikeNo.isNotBlank() && ride.bikeNo.isNotBlank()) return bikeNo == ride.bikeNo
    return rideGuid.isBlank() && ride.rideGuid.isBlank() && bikeNo == ride.bikeNo
}

internal fun List<HellobikeSession>.matchRide(ride: HellobikeRideReading.Ride): HellobikeSession? {
    if (ride.rideGuid.isNotBlank()) firstOrNull { it.rideGuid == ride.rideGuid }?.let { return it }
    return singleOrNull { it.matchesRide(ride) }
}

internal fun HellobikeSession.withRideStatus(ride: HellobikeRideReading.Ride, now: Long): HellobikeSession {
    val pending = when (temporaryAction) {
        HellobikeTemporaryAction.Lock -> ride.status != 1
        HellobikeTemporaryAction.Unlock -> ride.status != 0
        null -> false
    }
    return copy(
        rideGuid = ride.rideGuid.ifBlank { rideGuid },
        bikeNo = ride.bikeNo.ifBlank { bikeNo },
        phase = if (phase == HellobikePhase.Closing) phase else HellobikePhase.Riding,
        startedAtMillis = startedAtMillis ?: ride.seconds?.let { now - it * 1000L } ?: now,
        seconds = seconds ?: ride.seconds,
        temporarilyLocked = ride.status?.let { it == 1 } ?: temporarilyLocked,
        temporaryLockSupported = ride.temporaryLockSupported,
        temporaryAction = temporaryAction.takeIf { pending },
        uncertain = (phase == HellobikePhase.Closing || pending) && uncertain,
    )
}
