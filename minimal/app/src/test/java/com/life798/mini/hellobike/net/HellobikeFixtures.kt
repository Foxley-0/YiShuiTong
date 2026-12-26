package com.life798.mini.hellobike.net

import com.life798.mini.hellobike.model.*
import java.net.URL
import kotlinx.serialization.json.JsonObject

internal val fixtureBikeAccount = HellobikeAccount("13000000000", "fixture-token-00000001", "fixture-user-00000001", "fixture-client")
internal val fixtureBikeRegion = HellobikeRegion("0371", "410100", "示例地区")
internal val fixtureBikePosition = HellobikePosition(34.7, 113.6, 12f, 50_000)
internal val fixtureBikeSession = HellobikeSession("fixture-ride-000001", "1234567890", fixtureBikeRegion,
    HellobikePhase.Riding, 1_000_000, sessionId = "fixture-session", startedAtMillis = 1_000_000)
internal val fixtureBikeOrder = HellobikePayOrder("fixture-payment-000001", "2.00")
internal val fixtureBikeDetail = HellobikePayDetail(fixtureBikeSession.rideGuid, "fixture-trade", "2.00",
    HellobikeSettlement.Pending, listOf(fixtureBikeOrder))

internal class BikeCall(
    url: String,
    val action: String,
    val body: String,
    val contentType: String,
    val status: Int,
) {
    val url: URL = URL(url)
    val json: JsonObject get() = parseObject(body)
}
