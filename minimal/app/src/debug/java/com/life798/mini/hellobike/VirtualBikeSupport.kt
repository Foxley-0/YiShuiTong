package com.life798.mini.hellobike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.life798.mini.hellobike.model.HellobikeService
import com.life798.mini.hellobike.net.FakeHellobikeApi
import com.life798.mini.hellobike.net.PreferencesFakeBikeRecords
import com.life798.mini.hellobike.cards.RideCardBannerKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug 虚拟测试支持：独立 `.virtual` 包注入本地 Fake 服务与 virtual-accounts 存储。
 * Release 构建的同名对象直接禁用，不包含任何虚拟注入逻辑。
 */
object VirtualBikeSupport {
    const val TAG = "798/VirtualBike"
    const val ACTION_SET = "com.life798.mini.virtual.SET"
    const val PRESET_ACTIVE = "active"
    const val PRESET_EXPIRING_7D = "expiring_7d"
    const val PRESET_EXPIRING_SHORT = "expiring_short"
    const val PRESET_EXPIRED = "expired"
    const val PRESET_NONE = "none"
    const val PRESET_UNKNOWN_MISSING_EXPIRE = "unknown_missing_expire"
    const val PRESET_QUERY_FAIL = "query_fail"
    const val PREPARE_CONFIRM = "confirm"
    const val PREPARE_CAN_SKIP_CLIENT = "can_skip_client"
    const val PREPARE_SERVER_UNLOCK = "server_unlock"

    private const val PREFS = "virtual_bike_config"
    private const val KEY_PRESET = "preset"
    private const val KEY_PREPARE = "prepare_mode"

    @Volatile var preset: String = PRESET_NONE
        private set
    @Volatile var prepareMode: String = PREPARE_CONFIRM
        private set

    data class CallCounts(
        val userCards: Int,
        val inspectBike: Int,
        val prepare: Int,
        val create: Int,
        val orderState: Int,
    )

    private val userCardsCount = AtomicInteger()
    private val inspectBikeCount = AtomicInteger()
    private val prepareCount = AtomicInteger()
    private val createCount = AtomicInteger()
    private val orderStateCount = AtomicInteger()
    private val extras = ConcurrentHashMap<String, String>()

    fun install(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        preset = prefs.getString(KEY_PRESET, preset) ?: preset
        prepareMode = prefs.getString(KEY_PREPARE, prepareMode) ?: prepareMode
        log("install preset=$preset prepare=$prepareMode")
    }

    fun createService(context: Context): HellobikeService? = FakeHellobikeApi(
        elapsed = { SystemClock.elapsedRealtime() },
        records = PreferencesFakeBikeRecords(context),
        presetProvider = { preset },
        prepareModeProvider = { prepareMode },
        log = ::log,
    )

    fun accountStoreName(): String = "virtual-accounts"

    internal fun noteUserCards(businessType: Int, page: Int) {
        val count = userCardsCount.incrementAndGet()
        log("userCards businessType=$businessType page=$page count=$count")
    }

    internal fun noteInspectBike(bikeNo: String) {
        val count = inspectBikeCount.incrementAndGet()
        log("inspectBike bikeNo=$bikeNo count=$count")
    }

    internal fun notePrepare(bikeNo: String, mode: String) {
        val count = prepareCount.incrementAndGet()
        log("prepare bikeNo=$bikeNo mode=$mode count=$count")
    }

    internal fun noteCreate(bikeNo: String) {
        val count = createCount.incrementAndGet()
        log("create bikeNo=$bikeNo count=$count")
    }

    internal fun noteOrderState(rideGuid: String) {
        val count = orderStateCount.incrementAndGet()
        log("orderState rideGuid=$rideGuid count=$count")
    }

    fun counts(): CallCounts = CallCounts(
        userCards = userCardsCount.get(), inspectBike = inspectBikeCount.get(),
        prepare = prepareCount.get(), create = createCount.get(), orderState = orderStateCount.get())

    fun resetCounts() {
        userCardsCount.set(0); inspectBikeCount.set(0); prepareCount.set(0)
        createCount.set(0); orderStateCount.set(0)
    }

    fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    internal fun applied(context: Context, nextPreset: String?, nextPrepare: String?, resetCounts: Boolean): CallCounts {
        nextPreset?.takeIf { it.isNotBlank() }?.let {
            preset = it
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PRESET, it).commit()
        }
        nextPrepare?.takeIf { it.isNotBlank() }?.let {
            prepareMode = it
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PREPARE, it).commit()
        }
        if (resetCounts) resetCounts()
        val counts = counts()
        log("apply preset=$preset prepare=$prepareMode counts=$counts")
        return counts
    }
}

/** adb 广播切换虚拟预设与准备模式：am broadcast -a com.life798.mini.virtual.SET --es preset ... */
class VirtualBikeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != VirtualBikeSupport.ACTION_SET) return
        val counts = VirtualBikeSupport.applied(context, intent.getStringExtra("preset"),
            intent.getStringExtra("prepare"), intent.getBooleanExtra("reset_counts", false))
        VirtualBikeSupport.log("broadcast preset=${VirtualBikeSupport.preset} prepare=${VirtualBikeSupport.prepareMode} counts=$counts")
    }
}
