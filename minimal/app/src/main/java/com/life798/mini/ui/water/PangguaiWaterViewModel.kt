package com.life798.mini.ui.water

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.life798.mini.core.ApiResult
import com.life798.mini.core.AppLog
import com.life798.mini.core.DevicePrefs
import com.life798.mini.core.Platform
import com.life798.mini.core.PlatformSessionStore
import com.life798.mini.core.isAuthError
import com.life798.mini.core.water.PangguaiWaterStore
import com.life798.mini.core.water.PgWaterDevice
import com.life798.mini.core.water.PgWaterPhase
import com.life798.mini.core.water.PgWaterSession
import com.life798.mini.net.PangguaiWaterApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 胖乖用水独立状态。全部在 `pangguai-` 命名空间，不进 798 的 UiState.session。 */
data class PgWaterState(
    val device: PgWaterDevice? = null,
    val phase: PgWaterPhase = PgWaterPhase.IDLE,
    val orderNo: String = "",
    val startedAt: Long? = null,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val busy: Boolean = false,
    val stopping: Boolean = false,
) {
    val running: Boolean
        get() = phase == PgWaterPhase.STARTING ||
            phase == PgWaterPhase.RUNNING ||
            phase == PgWaterPhase.STOPPING

    /** 投影成与 798 共用的视图数据；两个页面组件因此无需知道平台。 */
    fun toWaterUi(): WaterUi = WaterUi(
        deviceName = device?.name ?: "正在识别设备…",
        deviceCode = device?.deviceId.orEmpty(),
        busy = busy,
        stopping = stopping,
        running = running,
        closed = phase == PgWaterPhase.ENDED,
        startedAt = startedAt,
        message = message,
        messageIsError = messageIsError,
    )
}

/**
 * 胖乖用水（饮水机 / 淋浴）独立 ViewModel。
 *
 * 直接读 `PlatformSessionStore` 的 `Platform.PANGGUAI` token，不依赖 AppViewModel；
 * 会话、常用设备、运行态都落在 `pangguai-water-*` key 里，与 798 物理隔离。
 *
 * 链路：选后付渠道(15) → unlock → 轮询 → 主动结束 → 等 status=5 → 零用量跳过后付同步。
 * **不引支付宝 SDK、不传 prepayParam、不创建 trade 订单** —— 扣款由服务端免密代扣完成。
 */
class PangguaiWaterViewModel(app: Application) : AndroidViewModel(app) {

    private val api = PangguaiWaterApi(app)
    private val store = PangguaiWaterStore(app)
    private val sessions = PlatformSessionStore(app)

    private val _state = MutableStateFlow(PgWaterState())
    val state: StateFlow<PgWaterState> = _state.asStateFlow()

    private var pollJob: Job? = null

    /** 扫码预检协程；新扫码 / 清状态时取消，防止旧结果回写覆盖新状态。 */
    private var scanJob: Job? = null

    /** 预检代次：每次扫码 / 清状态 +1，迟到的结果发现代次变了就丢弃。 */
    private var scanSeq = 0

    init {
        viewModelScope.launch { restore() }
    }

    private suspend fun token(): String =
        sessions.flow(Platform.PANGGUAI).first().token

    /**
     * 冷启动恢复未结束的会话。
     *
     * 不能无条件复活：先看过没过期（10 小时），再拿 sync 核对一次；
     * 只有设备还在出同一单（status=1 / workStatus=2 / identify 匹配）才恢复，
     * 服务端明确说已结束就清掉本地记录。网络失败时既不恢复也不清，下次再试。
     */
    private suspend fun restore() {
        val s = store.sessions().lastOrNull() ?: return
        val d = store.devices().firstOrNull { it.goodsId == s.goodsId } ?: return
        if (System.currentTimeMillis() - s.startedAt > STALE_SESSION_MS) {
            store.saveSessions(emptyList())
            AppLog.i("PangguaiWater", "丢弃超过 10 小时的旧会话 orderNo=${s.orderNo}")
            return
        }
        val token = token()
        if (token.isBlank()) return
        when (val r = api.sync(token, s.skuId)) {
            is ApiResult.Ok -> {
                val reading = r.data
                val alive = reading.status == 1 && reading.workStatus == 2 &&
                    reading.orderNo == s.orderNo
                if (!alive) {
                    store.saveSessions(emptyList())
                    AppLog.i(
                        "PangguaiWater",
                        "旧会话已结束，清理 orderNo=${s.orderNo} status=${reading.status} " +
                            "workStatus=${reading.workStatus}"
                    )
                    return
                }
            }
            is ApiResult.Err -> {
                AppLog.w("PangguaiWater", "恢复核对失败，保留记录: ${r.message}")
                return
            }
        }
        _state.value = PgWaterState(
            device = d,
            phase = PgWaterPhase.RUNNING,
            orderNo = s.orderNo,
            startedAt = s.startedAt,
        )
        startPolling()
    }

    /** 扫到 `SN` 后只读预检：识别设备 → 详情 → SKU。不发任何写请求。 */
    fun onScan(sn: String) {
        scanJob?.cancel()
        pollJob?.cancel()
        val seq = ++scanSeq
        _state.value = PgWaterState(
            phase = PgWaterPhase.LOADING,
            busy = true,
            message = "正在识别设备…",
        )
        scanJob = viewModelScope.launch {
            val token = token()
            if (token.isBlank()) return@launch fail("胖乖登录态已失效，请到设置页重新登录")
            val scan = when (val r = api.scan(token, sn)) {
                is ApiResult.Ok -> r.data
                is ApiResult.Err -> return@launch fail(r.message)
            }
            if (scan.categoryCode !in setOf("04", "08")) {
                return@launch fail("这不是饮水机 / 淋浴设备（${scan.categoryName}）")
            }
            val detail = when (val r = api.details(token, scan.goodsId)) {
                is ApiResult.Ok -> r.data
                is ApiResult.Err -> return@launch fail(r.message)
            }
            val sku = when (val r = api.skus(token, scan.goodsId)) {
                is ApiResult.Ok -> r.data
                is ApiResult.Err -> return@launch fail(r.message)
            }
            val device = PgWaterDevice(
                goodsId = scan.goodsId,
                sn = sn,
                deviceId = detail.deviceId,
                imei = detail.imei,
                name = detail.name,
                orgName = detail.orgName,
                categoryCode = scan.categoryCode,
                categoryName = scan.categoryName,
                routeShopId = scan.routeShopId,
                skuId = sku.skuId,
                skuName = sku.name,
                supportAppUserFinish = detail.supportAppUserFinish,
                orgId = detail.orgId,
            )
            store.saveDevice(device)
            // 扫码即记一笔，写进胖乖自己的 `pangguai-visits_<手机号>`。
            // 记录用 SN 而不是 deviceId：卡片点回来时要重放 onScan，那里认的是 SN。
            val owner = sessions.loadAll()[Platform.PANGGUAI]?.phone.orEmpty()
            DevicePrefs(getApplication(), owner, Platform.PANGGUAI).recordVisit(sn, detail.name)
            AppLog.i(
                "PangguaiWater",
                "预检完成 goodsId=${device.goodsId} name=${device.name} " +
                    "deviceId=${device.deviceId} category=${device.categoryCode} " +
                    "supportAppUserFinish=${device.supportAppUserFinish}"
            )
            // 预检期间用户可能已经离开或扫了别的码：代次变了就丢弃结果
            if (seq != scanSeq) {
                AppLog.i("PangguaiWater", "预检结果已过期，丢弃 goodsId=${device.goodsId}")
                return@launch
            }
            _state.value = _state.value.copy(
                device = device,
                phase = PgWaterPhase.READY,
                busy = false,
                message = null,
            )
        }
    }

    /** 点「启 动」：后付渠道 → 位置风控 → unlock → 等设备确认 → 落盘 → 开始轮询。 */
    fun start() {
        val cur = _state.value
        val device = cur.device ?: return
        if (cur.busy || cur.running || cur.phase == PgWaterPhase.ENDED) return
        _state.value = cur.copy(
            phase = PgWaterPhase.STARTING,
            busy = true,
            message = "正在启动设备…",
            messageIsError = false,
        )
        viewModelScope.launch {
            val token = token()
            if (token.isBlank()) return@launch fail("胖乖登录态已失效，请到设置页重新登录")
            // 抓包实测启动前必调的三步；前两步只读，失败只记日志不阻断
            when (val r = api.afterPay(
                token, device.imei, device.routeShopId.ifBlank { device.orgId }, device.categoryCode
            )) {
                is ApiResult.Err -> AppLog.w("PangguaiWater", "后付渠道查询失败: ${r.message}")
                is ApiResult.Ok -> Unit
            }
            when (val r = api.selectAfterPay(token)) {
                is ApiResult.Err -> AppLog.w("PangguaiWater", "选定后付渠道失败: ${r.message}")
                is ApiResult.Ok -> Unit
            }
            when (val r = api.isCheckLocation(token, device.categoryCode, device.imei, device.orgId)) {
                is ApiResult.Err -> AppLog.w("PangguaiWater", "位置校验失败: ${r.message}")
                is ApiResult.Ok -> Unit
            }
            val unlock = when (val r = api.unlock(token, device.skuId, device.categoryCode, device.imei)) {
                is ApiResult.Ok -> r.data
                is ApiResult.Err -> return@launch fail(r.message)
            }
            // unlock 返回成功不等于设备已启动：必须等 machine/msg/sync 报 state=OK
            if (unlock.msgId.isNotBlank() && !waitDeviceReady(token, unlock.msgId)) {
                return@launch fail("设备未响应，请稍后重试")
            }
            val session = PgWaterSession(
                goodsId = device.goodsId,
                skuId = device.skuId,
                name = device.name,
                deviceId = device.deviceId,
                categoryCode = device.categoryCode,
                orderNo = unlock.orderNo,
                msgId = unlock.msgId,
            )
            store.saveSessions(store.sessions().filterNot { it.goodsId == device.goodsId } + session)
            // 启动期间用户可能已返回并扫了别的设备：会话照常落盘，但不覆盖当前状态
            if (_state.value.phase != PgWaterPhase.STARTING ||
                _state.value.device?.goodsId != device.goodsId
            ) {
                AppLog.w("PangguaiWater", "启动完成但状态已切换，仅落盘会话 orderNo=${unlock.orderNo}")
                return@launch
            }
            AppLog.i("PangguaiWater", "启动成功 orderNo=${unlock.orderNo} msgId=${unlock.msgId}")
            _state.value = _state.value.copy(
                phase = PgWaterPhase.RUNNING,
                orderNo = unlock.orderNo,
                startedAt = session.startedAt,
                busy = false,
                message = null,
            )
            startPolling()
        }
    }

    /** 轮询 `machine/msg/sync` 直到 `state == "OK"`；最多 12 次（约 13 秒）。 */
    private suspend fun waitDeviceReady(token: String, msgId: String): Boolean {
        repeat(MSG_SYNC_ATTEMPTS) { i ->
            if (i > 0) delay(MSG_SYNC_INTERVAL_MS)
            when (val r = api.message(token, msgId)) {
                is ApiResult.Ok -> {
                    AppLog.i("PangguaiWater", "msg/sync 第 ${i + 1} 次 state=${r.data}")
                    if (r.data == "OK") return true
                }
                is ApiResult.Err -> {
                    AppLog.w("PangguaiWater", "msg/sync 失败: ${r.message}")
                    if (isAuthError(Platform.PANGGUAI, r.code)) return false
                }
            }
        }
        return false
    }

    /** 点「关闭设备」：不看 supportAppUserFinish，一律发结束指令，实测后端是否放行。 */
    fun stop() {
        val cur = _state.value
        val device = cur.device ?: return
        if (cur.stopping || cur.orderNo.isBlank() || cur.phase == PgWaterPhase.ENDED) return
        _state.value = cur.copy(stopping = true, message = "正在关闭设备…", messageIsError = false)
        viewModelScope.launch {
            val token = token()
            if (token.isBlank()) return@launch fail("胖乖登录态已失效，请到设置页重新登录")
            when (val r = api.end(token, device.goodsId, device.categoryCode)) {
                is ApiResult.Ok -> {
                    AppLog.i("PangguaiWater", "结束指令返回 data=${r.data}（不等于设备已结束）")
                    // 抓包里 endWater 要 1 秒多，轮询可能先拿到 status=5 并已 finalize；
                    // 只有状态还在 RUNNING 时才切 STOPPING，否则会把已结束的状态又改回“关闭中”
                    val now = _state.value
                    if (now.phase == PgWaterPhase.RUNNING) {
                        _state.value = now.copy(
                            phase = PgWaterPhase.STOPPING,
                            message = "已发送结束指令，等待设备确认…",
                        )
                    } else {
                        AppLog.i("PangguaiWater", "结束指令返回时状态已是 ${now.phase}，不再切 STOPPING")
                    }
                    // 不在这里判完成，等轮询拿到 status=5 / workStatus=1
                }
                is ApiResult.Err -> {
                    AppLog.w("PangguaiWater", "结束指令被拒: ${r.message}")
                    val now = _state.value
                    if (now.phase != PgWaterPhase.ENDED) {
                        _state.value = now.copy(
                            stopping = false,
                            phase = PgWaterPhase.RUNNING,
                            message = r.message,
                            messageIsError = true,
                        )
                    }
                }
            }
        }
    }

    /** 1.5s 轮询；只有 identify 匹配本次订单且 status=5 / workStatus=1 才算结束。 */
    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            val token = token()
            var failures = 0
            var stopPolls = 0
            while (isActive && _state.value.running) {
                delay(POLL_INTERVAL_MS)
                val cur = _state.value
                val device = cur.device ?: break
                when (val r = api.sync(token, device.skuId)) {
                    is ApiResult.Ok -> {
                        failures = 0
                        val reading = r.data
                        val ended = reading.status == 5 && reading.workStatus == 1 &&
                            reading.orderNo == cur.orderNo
                        if (ended) {
                            finalize(token, cur.orderNo, reading.amount)
                            break
                        }
                        // 关闭指令发出后最多等 30 秒；设备一直不确认就放弃，避免卡在 STOPPING
                        if (cur.phase == PgWaterPhase.STOPPING) {
                            stopPolls++
                            if (stopPolls >= MAX_STOP_POLLS) {
                                store.saveSessions(emptyList())
                                _state.value = cur.copy(
                                    phase = PgWaterPhase.ENDED,
                                    stopping = false,
                                    busy = false,
                                    message = "已发送关闭指令，但设备未确认，请到设备旁确认",
                                    messageIsError = false,
                                )
                                AppLog.w("PangguaiWater", "关闭超时未确认 orderNo=${cur.orderNo}")
                                break
                            }
                        } else {
                            stopPolls = 0
                        }
                    }
                    is ApiResult.Err -> {
                        // 登录失效（登出 / 过期）：会话已无法核对，清掉并结束，避免卡片滞留
                        if (isAuthError(Platform.PANGGUAI, r.code)) {
                            store.saveSessions(emptyList())
                            _state.value = cur.copy(
                                phase = PgWaterPhase.ENDED,
                                stopping = false,
                                busy = false,
                                message = "登录态已失效，请重新登录",
                                messageIsError = true,
                            )
                            AppLog.w("PangguaiWater", "轮询命中登录失效，结束会话")
                            break
                        }
                        failures++
                        if (failures >= MAX_POLL_FAILURES) {
                            _state.value = _state.value.copy(
                                message = "设备状态查询失败：${r.message}",
                                messageIsError = true,
                            )
                            failures = 0
                        }
                    }
                }
            }
        }
    }

    /** 设备确认结束后：零用量跳过后付同步，非零用量发两个订单同步 POST（不是支付）。 */
    private suspend fun finalize(token: String, orderNo: String, amount: String?) {
        val zero = amount?.toDoubleOrNull() == 0.0
        if (!zero) {
            when (val r = api.createAfterPay(token, orderNo)) {
                is ApiResult.Err -> AppLog.w("PangguaiWater", "后付创建失败: ${r.message}")
                is ApiResult.Ok -> when (val s = api.syncOrder(token, orderNo)) {
                    is ApiResult.Err -> AppLog.w("PangguaiWater", "订单同步失败: ${s.message}")
                    is ApiResult.Ok -> Unit
                }
            }
        }
        store.saveSessions(emptyList())
        _state.value = _state.value.copy(
            phase = PgWaterPhase.ENDED,
            stopping = false,
            busy = false,
            message = "本次用水已结束",
            messageIsError = false,
        )
        AppLog.i("PangguaiWater", "已结束 orderNo=$orderNo 零用量=$zero")
    }

    /** 离开启动页 / 已结束时清掉本地状态；运行中不清，保留会话。 */
    fun dismiss() {
        val cur = _state.value
        if (cur.running) return
        scanSeq++
        scanJob?.cancel()
        pollJob?.cancel()
        _state.value = PgWaterState()
    }

    private fun fail(message: String) {
        AppLog.w("PangguaiWater", "失败: $message")
        _state.value = _state.value.copy(
            busy = false,
            stopping = false,
            phase = PgWaterPhase.READY,
            message = message,
            messageIsError = true,
        )
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
        pollJob?.cancel()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1500L
        const val MAX_POLL_FAILURES = 5

        /** msg/sync 最多轮询 12 次、间隔 1.2 秒（官方约 1.1~1.4 秒一次）。 */
        const val MSG_SYNC_ATTEMPTS = 12
        const val MSG_SYNC_INTERVAL_MS = 1200L

        /** 关闭指令发出后最多等 20 次轮询（30 秒）。 */
        const val MAX_STOP_POLLS = 20

        /** 超过 10 小时的会话直接作废，避免卡片永久滞留。 */
        const val STALE_SESSION_MS = 10L * 60 * 60 * 1000
    }
}
