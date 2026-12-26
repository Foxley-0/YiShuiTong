package com.life798.mini.hellobike.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.life798.mini.hellobike.model.HellobikeException
import com.life798.mini.hellobike.model.HellobikeLocationDisabled
import com.life798.mini.hellobike.model.HellobikeLocationPermissionRequired
import com.life798.mini.hellobike.model.HellobikeLocationService
import com.life798.mini.hellobike.model.HellobikePosition
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal class HellobikeLocation(private val context: Context) : HellobikeLocationService {
    private val manager get() = context.getSystemService(LocationManager::class.java)

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) ==
        PackageManager.PERMISSION_GRANTED

    override suspend fun availability(): Boolean = manager?.let { LocationManagerCompat.isLocationEnabled(it) } ?: true

    override suspend fun current(): HellobikePosition {
        val precise = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        // 先区分「权限缺失」：没有权限时不能直接判成系统定位关闭。
        if (!precise && !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) throw HellobikeLocationPermissionRequired()
        val service = manager ?: throw HellobikeException("手机不支持定位")
        if (!LocationManagerCompat.isLocationEnabled(service)) throw HellobikeLocationDisabled()
        val providers = service.getProviders(true).filter {
            it == LocationManager.NETWORK_PROVIDER || it == "fused" || precise && it == LocationManager.GPS_PROVIDER
        }
        if (providers.isEmpty() && !precise) throw HellobikeLocationPermissionRequired()
        if (providers.isEmpty()) throw HellobikeException("没有可用的定位来源")
        val position = withTimeoutOrNull(20_000) {
            coroutineScope {
                val requests = providers.map { provider -> async { read(service, provider)?.validPosition() } }.toMutableSet()
                try {
                    while (requests.isNotEmpty()) {
                        val result = select<HellobikePosition?> {
                            requests.forEach { request ->
                                request.onAwait { value ->
                                    requests.remove(request)
                                    value
                                }
                            }
                        }
                        if (result != null) return@coroutineScope result
                    }
                    null
                } finally {
                    requests.forEach { it.cancel() }
                }
            }
        }
        if (position == null && !precise) throw HellobikeLocationPermissionRequired()
        return position ?: throw HellobikeException("未获取到有效位置，请移到开阔处重试")
    }

    @SuppressLint("MissingPermission")
    private suspend fun read(service: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(service, provider, signal, ContextCompat.getMainExecutor(context)) {
                    if (continuation.isActive) continuation.resume(it)
                }
            } catch (_: SecurityException) {
                continuation.resume(null)
            } catch (_: IllegalArgumentException) {
                continuation.resume(null)
            }
        }

    private fun Location.validPosition(): HellobikePosition? {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        if (!hasAccuracy() || !accuracy.isFinite() || accuracy <= 0f) return null
        val age = SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos
        if (age !in 0L..30_000_000_000L) return null
        val (lat, lng) = HellobikeCoordinates.toGcj02(latitude, longitude)
        return HellobikePosition(lat, lng, accuracy, elapsedRealtimeNanos / 1_000_000, latitude, longitude)
    }
}

// Adapted from CaiXiaoTong, shared/src/commonMain/.../data/life/HellobikeLocation.kt.
internal object HellobikeCoordinates {
    /** Convert WGS84 coordinates to the GCJ-02 coordinate system. */
    fun toGcj02(lat: Double, lng: Double): Pair<Double, Double> {
        if (lng !in 72.004..137.8347 || lat !in .8293..55.8271) return lat to lng
        val x = lng - 105
        val y = lat - 35
        var dLat = -100 + 2 * x + 3 * y + .2 * y * y + .1 * x * y + .2 * sqrt(abs(x))
        dLat += (20 * sin(6 * x * PI) + 20 * sin(2 * x * PI)) * 2 / 3
        dLat += (20 * sin(y * PI) + 40 * sin(y / 3 * PI)) * 2 / 3
        dLat += (160 * sin(y / 12 * PI) + 320 * sin(y * PI / 30)) * 2 / 3
        var dLng = 300 + x + 2 * y + .1 * x * x + .1 * x * y + .1 * sqrt(abs(x))
        dLng += (20 * sin(6 * x * PI) + 20 * sin(2 * x * PI)) * 2 / 3
        dLng += (20 * sin(x * PI) + 40 * sin(x / 3 * PI)) * 2 / 3
        dLng += (150 * sin(x / 12 * PI) + 300 * sin(x / 30 * PI)) * 2 / 3
        val rad = lat / 180 * PI
        val ee = .00669342162296594323
        val a = 6378245.0
        val magic = 1 - ee * sin(rad).pow(2)
        val root = sqrt(magic)
        return lat + dLat * 180 / (a * (1 - ee) / (magic * root) * PI) to
            lng + dLng * 180 / (a / root * cos(rad) * PI)
    }
}
