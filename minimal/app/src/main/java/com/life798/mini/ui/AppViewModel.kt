package com.life798.mini.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.life798.mini.BuildConfig
import com.life798.mini.core.AccountInfo
import com.life798.mini.core.ApiResult
import com.life798.mini.core.AppLog
import com.life798.mini.core.PangguaiLaundryStore
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.BillImportCount
import com.life798.mini.core.BillRecord
import com.life798.mini.core.BillStore
import com.life798.mini.core.BillSync
import com.life798.mini.core.BillBook
import com.life798.mini.core.DevicePrefs
import com.life798.mini.core.DeviceSession
import com.life798.mini.core.DeviceSessionStore
import com.life798.mini.core.LoginForm
import com.life798.mini.core.Platform
import com.life798.mini.core.PlatformAuth
import com.life798.mini.core.PlatformSession
import com.life798.mini.core.PlatformSessionStore
import com.life798.mini.core.PgBillSync
import com.life798.mini.core.RawSession
import com.life798.mini.core.SessionState
import com.life798.mini.core.SessionWatchService
import com.life798.mini.core.settlementOwner
import com.life798.mini.core.StartupGate
import com.life798.mini.core.StartupDestination
import com.life798.mini.core.UpdateChannel
import com.life798.mini.core.UpdateHostEvent
import com.life798.mini.core.UpdateInfo
import com.life798.mini.core.UpdateMessages
import com.life798.mini.core.UpdateStage
import com.life798.mini.core.isBusy
import com.life798.mini.core.UiPrefs
import com.life798.mini.core.auth.Hui798Auth
import com.life798.mini.core.auth.PangguaiAuth
import com.life798.mini.core.isAuthError
import com.life798.mini.core.isNewerVersion
import com.life798.mini.net.GithubMirror
import com.life798.mini.net.PangguaiApi
import com.life798.mini.net.PangguaiOrderApi
import com.life798.mini.net.PangguaiWasherApi
import com.life798.mini.net.PgWasherLaunch
import com.life798.mini.net.PgAlipayLaunch
import com.life798.mini.net.PgSku
import com.life798.mini.net.PgWasherReady
import com.life798.mini.net.ApkDownloadException
import com.life798.mini.net.ApkDownloader
import com.life798.mini.net.ApkVerifyResult
import com.life798.mini.net.ApkVerifier
import com.life798.mini.net.UpdateApi
import com.life798.mini.net.UpdateEndpoints
import com.life798.mini.net.updateApkFileName
import com.life798.mini.net.WaterApi
import com.life798.mini.scan.QrParser
import com.life798.mini.scan.QrResult
import com.life798.mini.scan.WxQrEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.random.Random

/**
 * 关闭设备后等服务端结算的时间。
 *
 * 抓包实测：关闭后 3 秒 `out` 还是旧值，6 秒才跳。等到 8 秒再拉账单，
 * 这样用户关完水切到「用量」页就能看到这一笔，不用手动下拉。
 */
private const val BILL_SETTLE_DELAY_MS = 8000L

/**
 * 启动成功后补 `gene.time`（会话身份证）的节奏。
 *
 * `dev/start` 只是把指令下发下去，设备转成 `status=1` 有延迟，`time` 字段要等它出现。
 * 实测 3 秒时还查不到、8 秒时才有，所以不能只试一两次：
 * 每 1 秒查一次、最多 20 次（约 20 秒），拿到就停。
 * 记录本身在启动成功那一刻就已经落盘，这里只是补一个更精确的判定依据。
 */
private const val SESSION_FINGERPRINT_INTERVAL_MS = 1000L
private const val SESSION_FINGERPRINT_ATTEMPTS = 20

/** 支付结果确认：立即查一次，之后最多再查 2 次，间隔 5 秒。 */
private const val PAY_CONFIRM_ATTEMPTS = 3
private const val PAY_CONFIRM_INTERVAL_MS = 5000L

/** 超过 10 小时的旧会话直接作废，避免卡片永久滞留。 */
private const val SESSION_MAX_AGE_MS = 10L * 60 * 60 * 1000

/**
 * 扫码页上「胖乖洗衣机」卡片的状态。
 *
 * 只有扫到胖乖码才非 null；798 的扫码流程完全不碰它。
 * 预检（只读）完成后 [ready] 才有值，用户点按钮才走 [PangguaiWasherApi.launch]。
 */
data class PgWasherUi(
    val nqt: String,
    val ready: PgWasherReady? = null,
    /** 当前阶段文案，启动时逐步更新。 */
    val stage: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val launched: PgWasherLaunch? = null,
    /** 用户选中的程序；null = 未选择，界面不默认选中任何一项。 */
    val selectedSkuId: String? = null,
    /** `trade/preview/v4.realPrice`，底部应付金额以此为准。 */
    val payable: String? = null,
    val quoteLoading: Boolean = false,
    /** 一次性支付宝唤起事件。 */
    val alipayLaunch: PgAlipayLaunch? = null,
    /** 已创建的订单号；响应丢失时复用，绝不重复 create。 */
    val orderNo: String = "",
    val paymentSent: Boolean = false,
)

data class UiState(
    val ready: Boolean = false,
    /**
     * 两个平台各自的登录态。**门禁只看这里**：
     * `accounts.values.any { it.isActive }`，任一平台在线就不回登录页。
     */
    val accounts: Map<Platform, PlatformSession> = Platform.entries.associateWith {
        PlatformSession(it)
    },
    /** 两个平台各自的登录表单。切 Tab 不互相冲掉，倒计时也各走各的。 */
    val forms: Map<Platform, LoginForm> = Platform.entries.associateWith { LoginForm(it) },
    /** 登录页当前选中的平台；从设置页「添加账号」进来时是目标平台。 */
    val loginTarget: Platform = Platform.HUI798,
    val deviceId: String = "",
    /** 设备名，来自 `/ui/app/dev/home`。拿不到时为空，界面退化成显示编号。 */
    val deviceName: String = "",
    /** 正在启动设备。 */
    val busy: Boolean = false,
    /** 正在关闭设备。和 [busy] 分开，两个按钮各自有自己的转圈。 */
    val stopping: Boolean = false,
    /**
     * 当前用水会话。null 表示没有在用水。
     *
     * 它只回答「我现在是不是还在用水」，不参与记账 ——
     * 账全部来自服务端账单（见 [BillStore]）。
     */
    val session: DeviceSession? = null,
    /** 刚关闭成功，用水页显示「已关闭」。 */
    val closed: Boolean = false,
    /**
     * 冷启动对账成功、从磁盘恢复出一条活会话时 +1。
     *
     * 界面拿它当一次性信号：变了就直接跳到用水页。用版本号而不是布尔量，
     * 是因为用户可能中途返回过、又被恢复到同一条会话，布尔量不会再次触发。
     */
    val sessionRestoreTick: Int = 0,
    /** 正在同步服务端账单（拉列表 + 补详情）。 */
    val billsSyncing: Boolean = false,
    /** 账单版本号：同步一次 +1，账本页拿它当刷新键。 */
    val billsRevision: Int = 0,
    /** 账单同步失败的原因。本地数据照常显示，只在页面顶部提一句。 */
    val billsError: String? = null,
    /** 正在同步胖乖历史订单。与 798 的 [billsSyncing] 各管各的，互不影响。 */
    val pgBillsSyncing: Boolean = false,
    /** 胖乖账本版本号：同步一次 +1。 */
    val pgBillsRevision: Int = 0,
    /** 胖乖订单同步失败的原因。 */
    val pgBillsError: String? = null,
    val message: String? = null,
    /** 配合 [message]：true 表示这是错误提示，界面上用错误色。 */
    val messageIsError: Boolean = false,
    val configured: Boolean = true,
    /** 胖乖接口地址是否配置。两个平台各自判断，不互相禁用登录按钮。 */
    val pangguaiConfigured: Boolean = true,
    /** 正在检查更新，关于页那一行显示「检查中…」。 */
    val updateChecking: Boolean = false,
    /** 检查到的新版本；null 表示没有可提示的更新。 */
    val updateInfo: UpdateInfo? = null,
    /** 手动检查失败的原因；自动检查失败不写这里（静默）。 */
    val updateError: String? = null,
    /** 手动检查完、确认已是最新。 */
    val updateUpToDate: Boolean = false,
    /** 用户点了「以后再说」，本次进程不再弹。 */
    val updateDismissed: Boolean = false,
    /** 当前选中的更新渠道：检查与下载都跟随它，默认 Gitee。 */
    val updateChannel: UpdateChannel = UpdateChannel.GITEE,
    /** 应用内下载 / 校验 / 授权 / 安装状态机。 */
    val updateStage: UpdateStage = UpdateStage.Idle,
    /** 一次性通知宿主 Activity 跳转授权设置页或拉起系统安装器的事件。 */
    val updateHostEvent: UpdateHostEvent? = null,
    /** 胖乖洗衣机扫码卡片；null 表示当前没有待启动的胖乖设备。 */
    val pangguaiWasher: PgWasherUi? = null,
    /** 胖乖洗衣运行态（可多台），与 798 的 [session] 完全独立。 */
    val laundrySessions: List<LaundrySession> = emptyList(),
    /**
     * 正在查看的洗衣状态页对应的会话 id；null 表示没打开。
     *
     * 只存 id 不存对象：状态页渲染时从 [laundrySessions] 里取，轮询把数据刷新后
     * 页面能直接跟着变，不会定格在打开那一刻的快照。
     */
    val washingSessionId: String? = null,
    /** 状态页正在拉取最新状态，按钮显示「刷新中…」。 */
    val washingRefreshing: Boolean = false,
    /**
     * 洗衣机启动成功 +1。
     *
     * 一次性信号：界面拿它把「洗衣启动页」原地换成洗衣状态页，避免用户
     * 停在一个「已启动、按钮全灰」的死页面上。用版本号而不是布尔量，
     * 是因为同一次进程里可能连着洗好几单。
     */
    val washerLaunchTick: Int = 0,
) {
    fun account(platform: Platform): PlatformSession =
        accounts[platform] ?: PlatformSession(platform)

    fun form(platform: Platform): LoginForm =
        forms[platform] ?: LoginForm(platform)

    /**
     * 主业务（扫码 / 账单 / 设备）的 token，**只指向 798**。
     *
     * 绝不能 fallback 到胖乖：798 的接口拿着胖乖的 token 去请求，
     * 结果是 401，且账单会写进错误的账本。
     */
    val token: String get() = account(Platform.HUI798).token
    val phone: String get() = account(Platform.HUI798).phone

    /** 数据仓库的隔离键，带平台前缀。本期恒为 798，为将来留口子。 */
    val activeOwnerKey: String get() = account(Platform.HUI798).ownerKey

    /** 门禁：任一平台在线，就不回登录页。 */
    val loggedIn: Boolean get() = accounts.values.any { it.isActive }

    val hui798Active: Boolean get() = account(Platform.HUI798).isActive
    val pangguaiActive: Boolean get() = account(Platform.PANGGUAI).isActive
}

class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    private val api = WaterApi()
    private val pangguaiApi = PangguaiApi(app)

    /** 胖乖洗衣机启动链路，复用 pangguaiApi 的请求头与信封解析。 */
    private val washerApi = PangguaiWasherApi(pangguaiApi)

    /** 胖乖历史订单（账本页数据源）。列表给时间/金额/设备名，详情补升数与时长。 */
    private val pgOrderApi = PangguaiOrderApi(app)

    /**
     * 两个平台的登录实现。登录页按当前平台取对应实现，
     * 两条链路互不调用、互不影响。
     */
    private val auths: Map<Platform, PlatformAuth> = mapOf(
        Platform.HUI798 to Hui798Auth(api),
        Platform.PANGGUAI to PangguaiAuth(pangguaiApi),
    )

    /** 两个平台的登录态落盘。key 由 `Platform.prefix` 统一生成。 */
    private val sessionPrefs = PlatformSessionStore(app)

    /**
     * 账单仓库。**按当前 798 登录手机号取**，所以是个 getter 而不是字段 ——
     * 换账号后拿到的自然是另一个 key 的账本。构造成本只有一个 SP 引用，可以随便建。
     *
     * 本期主业务仍然只属于 798；胖乖只维护登录态，不产生账单。
     */
    private val billStore: BillStore
        get() = BillStore(app, _ui.value.phone, Platform.HUI798)

    /**
     * 胖乖账本。与 798 那本**物理隔离**（key 前缀 `pangguai-`），
     * 同一个手机号在两边各有一份，互不覆盖。
     */
    private val pgBillStore: BillStore
        get() = BillStore(app, _ui.value.account(Platform.PANGGUAI).phone, Platform.PANGGUAI)

    /** 常用设备 + 最近 7 天流水。同样按手机号隔离，跟账单各管各的。 */
    private val devicePrefs: DevicePrefs
        get() = DevicePrefs(app, _ui.value.phone, Platform.HUI798)

    /**
     * 胖乖的设备记录。key 是 `pangguai-visits_<胖乖手机号>`，和 798 那本物理隔离。
     *
     * 扫码页显示时会把两个仓库的记录合并成一个列表，但**写的时候各写各的** ——
     * 合并存的话，登出 798 会把胖乖的设备记录一起带走。
     */
    private val pgDevicePrefs: DevicePrefs
        get() = DevicePrefs(app, _ui.value.account(Platform.PANGGUAI).phone, Platform.PANGGUAI)

    /** 当前会话的落盘记录，用来在进程被杀后重新认领「还在流水」的设备。 */
    private val sessionStore = DeviceSessionStore(app, Platform.HUI798)

    private val uiPrefs = UiPrefs(app)

    private val _ui = MutableStateFlow(
        UiState(
            configured = api.isConfigured,
            pangguaiConfigured = pangguaiApi.isConfigured,
            updateChannel = uiPrefs.updateChannel,
        )
    )

    private val laundryStore = PangguaiLaundryStore(app)

    /** 运行态轮询与落盘，独立于 798 的会话链路。 */
    private val laundryController = LaundryController(
        scope = viewModelScope,
        api = washerApi,
        store = laundryStore,
        tokenProvider = { _ui.value.account(Platform.PANGGUAI).token },
        emit = { list ->
            _ui.update { it.copy(laundrySessions = list) }
            // 有洗衣在跑，或刚结束但还没发「衣服可以取了」：把看护服务叫起来；
            // 它自己会在全部结束后退出，这里不需要配对地「停」
            if (list.any { it.running } ||
                list.any {
                    it.phase == com.life798.mini.core.laundry.LaundryPhase.Ended &&
                        it.endNotifiedAtMillis == null
                }
            ) {
                SessionWatchService.start(app)
            }
        },
        // 轮询自己发现登录失效时，也走业务请求那条统一出口：
        // 置 EXPIRED 之后，扫描页提示条、设置页「已失效 / 重新登录」都会跟着出现。
        onAuthExpired = { code ->
            viewModelScope.launch { handleAuthError(Platform.PANGGUAI, code) }
        },
    )

    /**
     * 后台核对到设备已关闭。
     *
     * 只认「当前这一条」：服务会带上 deviceId，号码不符说明是上一轮的迟到广播，不能误清。
     */
    private val sessionEndReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != SessionWatchService.ACTION_SESSION_ENDED) return
            val deviceId = intent.getStringExtra(SessionWatchService.EXTRA_DEVICE_ID).orEmpty()
            val cur = _ui.value
            val session = cur.session ?: return
            val startedAt = intent.getLongExtra(SessionWatchService.EXTRA_STARTED_AT, 0L)
            if (session.deviceId != deviceId || session.startedAt != startedAt) return
            AppLog.i("Device", "后台检测到设备已关闭 did=${session.deviceId}")
            _ui.value = cur.copy(session = null, closed = true)
        }
    }

    init {
        // 冷启动先恢复未结束的洗衣记录，卡片与倒计时不会被重启清掉
        laundryController.restore()
        // 「按账号隔离」之前的单份数据已经分不清是谁的了，启动时清一次。
        // 新 key（bills_<owner> / favorites_<owner>）一个都不碰。
        BillStore.clearLegacy(app)
        DevicePrefs.clearLegacy(app)
        // 加分类字段之前的 798 存量账单补上「淋浴」码（那批全是淋浴/热水龙头）。
        // 带落戳，只跑一次；没有账本时也只是一次 getLong + 一次 key 过滤。
        BillStore.backfillCategory(app)
        // 看护服务在后台发现设备已关时，把「正在使用」从界面上收掉
        ContextCompat.registerReceiver(
            app,
            sessionEndReceiver,
            IntentFilter(SessionWatchService.ACTION_SESSION_ENDED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** 同一个码 3 秒内只提示一次，否则每帧识别都会触发一次 */
    private var lastRejectKey: String? = null
    private var lastRejectAt = 0L
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    /** 两个平台的短信倒计时各走各的，退出一个平台不影响另一个的计时。 */
    private val smsTimers = mutableMapOf<Platform, Job>()

    /**
     * 正在跑的账单同步。
     *
     * 用它做互斥，而不是 [UiState.billsSyncing] 那个布尔标志：标志只能防重入，
     * 拦不住「登出后旧同步还在跑」，也没法在换号时把它掐掉。
     * 协程一旦 cancel，会在下一个挂起点（下一次网络请求）直接抛
     * CancellationException 退出，不需要在循环里手工查账号。
     */
    private var billSyncJob: Job? = null

    /** 胖乖订单同步。与 798 那条独立，登出胖乖只掐这一条。 */
    private var pgBillSyncJob: Job? = null

    private val updateApi = UpdateApi()
    private var updateJob: Job? = null
    private var updateDownloadJob: Job? = null
    private val apkDownloader = ApkDownloader()
    private var updateEventSeq: Long = 0L
    private var isHostForeground: Boolean = false
    private var verifiedApkPath: String? = null
    private var pendingAutoLaunchOnForeground: Boolean = false
    private var autoSettingsOnForeground: Boolean = false

    /** 冷启动 token 校验放在独立守护线程池里执行：网络阻塞时门禁也能按 5 秒硬超时返回。 */
    private val verifyExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "startup-verify").apply { isDaemon = true }
    }

    /** 胖乖洗衣机扫码预检；新扫码 / 清卡片时取消，防止旧结果覆盖新设备。 */
    private var washerPrepareJob: Job? = null

    init {
        // 启动自动检查更新：单独一条协程，失败完全静默，不影响任何主流程。
        // 延迟 1.5 秒是为了等首屏渲染完，别跟登录校验、账单同步抢带宽。
        viewModelScope.launch {
            delay(1500)
            checkUpdate(silent = true)
        }

        // 首帧绘制时就能读本地账号、判断联网并并行校验 token；与开屏动画并行，不等更新/账单/引擎。
        viewModelScope.launch(Dispatchers.IO) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val stored = sessionPrefs.loadAll()
            val online = isNetworkOnline()
            val tokenCount = stored.values.count { it.token.isNotBlank() }
            AppLog.i("Startup", "启动门禁开始 token=$tokenCount online=$online")
            val result = StartupGate.evaluate(
                stored = stored,
                online = online,
                verifyTimeoutMs = StartupGate.DEFAULT_VERIFY_TIMEOUT_MS,
            ) { platform, token -> verifyBounded(platform, token) }
            val elapsed = android.os.SystemClock.elapsedRealtime() - t0
            AppLog.i(
                "Startup",
                "启动门禁完成 ${elapsed}ms destination=${result.destination} " +
                    "verify=${result.verifyAttempted}"
            )

            // 只把变化落盘：明确失效的平台清凭证，校验通过带回的新手机号/uid 回写
            for (platform in Platform.entries) {
                val next = result.accounts.getValue(platform)
                val before = stored[platform] ?: PlatformSession(platform)
                when {
                    next.state == SessionState.EXPIRED -> sessionPrefs.clear(platform)
                    next.isActive && (next.uid != before.uid || next.phone != before.phone) ->
                        sessionPrefs.save(platform, next.token, next.uid, next.phone)
                }
            }

            withContext(Dispatchers.Main.immediate) {
                _ui.update { state ->
                    val forms = state.forms.toMutableMap()
                    for (platform in Platform.entries) {
                        val next = result.accounts.getValue(platform)
                        if (next.state == SessionState.EXPIRED && next.phone.isNotBlank()) {
                            val form = state.form(platform)
                            if (form.phone.isBlank()) {
                                forms[platform] = form.copy(phone = next.phone)
                            }
                        }
                    }
                    state.copy(accounts = result.accounts, ready = true, forms = forms)
                }
                val hui = result.accounts.getValue(Platform.HUI798)
                val pg = result.accounts.getValue(Platform.PANGGUAI)
                // 老洗衣记录可能没有下单手机号：用当前胖乖账号回填
                laundryController.backfillOrderPhone(pg.phone)
                // 仅预热识别模型（独立协程，不参与门禁等待）
                if (tokenCount > 0) launch(Dispatchers.IO) { WxQrEngine.init(app) }
                if (pg.isActive) laundryController.resume() else laundryController.stop()
                if (hui.isActive) {
                    restoreSession(hui.token)
                } else {
                    refreshCaptcha(Platform.HUI798)
                }
            }
        }
    }

    /** 用 ConnectivityManager 判断当前是否有可用网络；查询异常按在线处理。 */
    private fun isNetworkOnline(): Boolean = runCatching {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching true
        val network = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /**
     * 在线校验 token：放到独立线程池执行，配合门禁 5 秒超时。
     * 超时后门禁立刻放行，迟到的结果被丢弃，不会把账号误判成失效。
     */
    private suspend fun verifyBounded(
        platform: Platform,
        token: String,
    ): ApiResult<AccountInfo> = suspendCancellableCoroutine { cont ->
        val future = verifyExecutor.submit {
            val result = try {
                val auth = auths[platform]
                if (auth == null) ApiResult.Err("不支持的平台") else runBlocking { auth.verify(token) }
            } catch (e: Throwable) {
                ApiResult.Err(e.message ?: "校验失败")
            }
            if (cont.isActive) cont.resume(result)
        }
        cont.invokeOnCancellation { future.cancel(true) }
    }

    // ---------------- 登录 ----------------

    /**
     * 刷新图形验证码。只有 798 需要，胖乖直接返回。
     *
     * 每个平台各存一份，互不覆盖。
     */
    fun refreshCaptcha(platform: Platform) {
        if (!platform.needsGraphCaptcha) return
        val auth = auths[platform] ?: return

        if (platform == Platform.HUI798 && !api.isConfigured) {
            updateForm(platform) {
                it.copy(captchaLoading = false, captchaImage = null, captchaError = "未配置 API 网关")
            }
            return
        }

        viewModelScope.launch {
            updateForm(platform) { it.copy(captchaLoading = true, captchaError = null) }
            val key = randomKey()
            when (val r = auth.captcha(key)) {
                is ApiResult.Ok -> {
                    AppLog.i("Login", "${platform.label} 验证码已加载 ${r.data.size}B")
                    updateForm(platform) {
                        it.copy(
                            captchaLoading = false,
                            captchaKey = key,
                            captchaImage = r.data,
                            captchaError = null,
                        )
                    }
                }

                is ApiResult.Err -> {
                    AppLog.w("Login", "${platform.label} 验证码加载失败: ${r.message}")
                    updateForm(platform) {
                        it.copy(
                            captchaLoading = false,
                            captchaImage = null,
                            captchaError = r.message,
                        )
                    }
                }
            }
        }
    }

    fun sendSms(platform: Platform, phone: String, graphCode: String) {
        if (phone.isBlank()) return note(platform, "请输入手机号")
        if (platform.needsGraphCaptcha && graphCode.isBlank()) {
            return note(platform, "请输入图形验证码")
        }
        val form = _ui.value.form(platform)
        if (form.countdown > 0) return
        val auth = auths[platform] ?: return

        viewModelScope.launch {
            updateForm(platform) { it.copy(busy = true, message = null) }
            val r = auth.sendSms(phone.trim(), graphCode.trim(), form.captchaKey)
            when (r) {
                is ApiResult.Ok -> {
                    AppLog.i("Login", "${platform.label} 短信已发送 → ${AppLog.maskPhone(phone)}")
                    updateForm(platform) {
                        it.copy(busy = false, message = "验证码已发送", messageIsError = false)
                    }
                    startSmsCountdown(platform)
                }

                is ApiResult.Err -> {
                    AppLog.w("Login", "${platform.label} 发送短信失败: ${r.message}")
                    updateForm(platform) {
                        it.copy(busy = false, message = r.message, messageIsError = true)
                    }
                    // 图形码是一次性的，发码失败要换一张
                    if (platform.needsGraphCaptcha) refreshCaptcha(platform)
                }
            }
        }
    }

    /**
     * 登录。
     *
     * 只写当前平台的三个 key，另一平台的会话与数据一个字节都不碰 ——
     * 这是「两套登录互不冲突、可共存」的落点。
     */
    fun login(platform: Platform, phone: String, smsCode: String) {
        if (phone.isBlank()) return note(platform, "请输入手机号")
        if (smsCode.isBlank()) return note(platform, "请输入短信验证码")
        val auth = auths[platform] ?: return

        viewModelScope.launch {
            updateForm(platform) { it.copy(busy = true, message = null) }
            when (val r = auth.login(phone.trim(), smsCode.trim())) {
                is ApiResult.Ok -> {
                    val session = r.data
                    sessionPrefs.save(platform, session.token, session.uid, session.phone)
                    AppLog.i(
                        "Login",
                        "${platform.label} 登录成功 uid=${session.uid} token=${AppLog.mask(session.token)}"
                    )
                    _ui.update { state ->
                        state.copy(
                            accounts = state.accounts + (
                                platform to PlatformSession(
                                    platform = platform,
                                    token = session.token,
                                    uid = session.uid,
                                    phone = session.phone,
                                    state = SessionState.ACTIVE,
                                )
                                ),
                            forms = state.forms + (platform to LoginForm(platform)),
                            loginTarget = platform,
                        )
                    }
                    if (platform == Platform.HUI798) restoreSession(session.token)
                    else {
                        laundryController.backfillOrderPhone(session.phone)
                        laundryController.resume()
                    }
                }

                is ApiResult.Err -> {
                    AppLog.w("Login", "${platform.label} 登录失败: ${r.message} (code=${r.code})")
                    updateForm(platform) {
                        it.copy(busy = false, message = r.message, messageIsError = true)
                    }
                }
            }
        }
    }

    /**
     * 登录表单输入。只改当前平台，另一个平台的内容原样保留。
     *
     * 传 null 表示这一项不动；传空串表示清空。
     */
    fun updateLoginForm(
        platform: Platform,
        phone: String? = null,
        graphCode: String? = null,
        smsCode: String? = null,
    ) {
        updateForm(platform) {
            it.copy(
                phone = phone ?: it.phone,
                graphCode = graphCode ?: it.graphCode,
                smsCode = smsCode ?: it.smsCode,
            )
        }
    }

    /** 从设置页进入「添加账号」时，指定登录页默认选中哪个平台。 */
    fun beginAddAccount(platform: Platform) {
        _ui.update { it.copy(loginTarget = platform) }
    }

    /** 登录页切换平台。首登时两个 Tab 都可以点。 */
    fun selectLoginPlatform(platform: Platform) {
        _ui.update { it.copy(loginTarget = platform) }
        if (platform.needsGraphCaptcha && _ui.value.form(platform).captchaImage == null) {
            refreshCaptcha(platform)
        }
    }

    /**
     * 统一的鉴权失败出口。
     *
     * **只清出问题的那个平台**：另一个平台仍在线时，不跳页、不切换、不弹登录页。
     * 两个平台功能不同，拿一个平台的会话去顶另一个平台的业务没有意义。
     */
    private suspend fun handleAuthError(platform: Platform, code: Int): Boolean {
        if (!isAuthError(platform, code)) return false
        AppLog.w("Auth", "${platform.label} 登录态失效 code=$code，只清除该平台")
        markExpired(platform)
        return true
    }

    /**
     * 退出登录。**只退出指定的平台。**
     *
     * 退出胖乖时，798 的 token、账单、常用设备、用水会话全部原样保留；
     * 退出 798 时，胖乖的登录态也不受影响。
     */
    fun logout(platform: Platform) {
        // 798 才有的后台任务：账单同步握着旧 token，必须先掐掉
        if (platform == Platform.HUI798) {
            billSyncJob?.cancel()
            billSyncJob = null
        } else {
            // 胖乖订单同步同理：不掐的话登出后仍会往旧账本里补详情
            pgBillSyncJob?.cancel()
            pgBillSyncJob = null
        }

        viewModelScope.launch {
            sessionPrefs.clear(platform)
            if (platform == Platform.HUI798) {
                sessionStore.clear(includePending = true)
            } else {
                // 胖乖同理：停轮询并清掉洗衣记录，否则首页会留一张点不动的洗衣卡
                laundryController.clear()
            }

            _ui.update { state ->
                val is798 = platform == Platform.HUI798
                state.copy(
                    // 冷启动校验失败时是从 ready=false 进来的，这里必须置回 true，
                    // 否则会一直卡在加载页
                    ready = true,
                    accounts = state.accounts + (platform to PlatformSession(platform)),
                    forms = state.forms + (platform to LoginForm(platform)),
                    // phone 是账单和设备仓库的存储 key，必须和账号一起清；
                    // 只清磁盘不清内存的话，getter 仍会造出 enabled 的仓库
                    deviceId = if (is798) "" else state.deviceId,
                    deviceName = if (is798) "" else state.deviceName,
                    session = if (is798) null else state.session,
                    closed = if (is798) false else state.closed,
                    // 同步可能正跑到一半，残留的 true 会让下一个账号永远拉不了账单
                    billsSyncing = if (is798) false else state.billsSyncing,
                    pgBillsSyncing = if (is798) state.pgBillsSyncing else false,
                    message = null,
                    messageIsError = false,
                )
            }

            if (platform == Platform.HUI798) refreshCaptcha(Platform.HUI798)
        }
    }

    // ---------------- 账单 ----------------

    /**
     * 从服务端同步账单。
     *
     * 具体流程全在 [BillSync] 里：列表一次拉全（服务端不截断，没有翻页），
     * 详情 4 路并发补齐，攒批落盘。这里只负责三件事 ——
     * 防重入、把结果翻译成 UI 状态、鉴权失效时清凭证。
     *
     * **只在整轮结束后 `billsRevision + 1`**：账本页拿它当重算键，
     * 中途改会让汇总卡的升数一路跳变。失败不清本地数据，只把原因放进
     * [UiState.billsError]。
     *
     * @param silent 进页面时的自动同步传 true：不亮下拉转圈，账本照常显示，
     *   数据回来了再悄悄换一遍。手动下拉传 false。
     */
    fun syncBills(silent: Boolean = false) {
        // 互斥看 Job 而不是 billsSyncing：标志只能防重入，
        // 判断不了「上一条是不是已经被登出掐掉了」。
        if (billSyncJob?.isActive == true) return
        val token = _ui.value.token
        if (token.isBlank()) return

        // 仓库实例在入口钉死。billStore 是 getter，每访问一次就重读
        // _ui.value.phone 并 new 一个仓库；补详情是逐条发请求的长循环，
        // 要是每轮都重新解引用，换号之后后半程就会写到新账号的账本上。
        //
        // 光钉死实例还不够保险（cancel 只在挂起点生效），所以登出时
        // 还会把整条协程 cancel 掉 —— 见 logout()。
        val store = billStore
        // 老版本把 uid 当手机号用过，账本可能落在 `bills_<uid>` 上。
        // 每次同步前合并一次，幂等；没有遗留时只是一次内存里的 key 遍历。
        store.migrateLegacyOwners()

        billSyncJob = viewModelScope.launch {
            // 静默同步不转圈：账本先用本地的，跑完直接换数
            _ui.value = if (silent) {
                _ui.value.copy(billsError = null)
            } else {
                _ui.value.copy(billsSyncing = true, billsError = null)
            }

            val result = BillSync(api).run(
                token = token,
                store = store,
                // 列表一落库就先让界面拿到数据：金额和时间本来就不依赖详情接口，
                // 没必要为了补升数把整页按在转圈里（详情在后台继续跑）
                onListed = {
                    _ui.update { it.copy(billsSyncing = false, billsRevision = it.billsRevision + 1) }
                },
            ) { filled, remaining ->
                AppLog.i("Bill", "补水进度：已补 $filled 条，仍缺 $remaining 条")
            }

            AppLog.i(
                "Bill",
                "同步结束：列表 ${result.listed} 条，新增 ${result.added} 条，" +
                    "补详情 ${result.filled} 条，无明细 ${result.dead} 条，仍缺 ${result.pending} 条"
            )

            // 鉴权失效：清这个平台的凭证回登录页。本地账本一条都不动
            if (result.failed && handleAuthError(Platform.HUI798, result.errorCode)) return@launch

            // 只有真正跑通才记「今天已同步」。失败不记，不然一次网络抖动
            // 会让用量页今天剩下的时间都不再刷新；同时落一个失败戳，
            // 接下来半小时内切进用量页不再自动重试（手动下拉不受限）。
            if (result.error == null) store.markSyncedToday() else store.markSyncFailed()

            _ui.value = _ui.value.copy(
                billsSyncing = false,
                billsRevision = _ui.value.billsRevision + 1,
                billsError = result.error
            )
        }
    }

    // ---------------- 胖乖账本 ----------------

    /**
     * 把胖乖历史订单同步进本地账本。
     *
     * 流程全在 [PgBillSync] 里（增量翻页早停 → 首屏落地 → 详情并发补齐），
     * 与 798 的 [syncBills] 完全同构，只换数据源：`/order/list` + `/order/detail`。
     * 这里只负责防重入、把结果翻译成 UI 状态、鉴权失效时清凭证。
     *
     * 账本 key 带 `pangguai-` 前缀，与 798 那本物理隔离，不会串号。
     */
    fun syncPangguaiBills(silent: Boolean = false) {
        if (pgBillSyncJob?.isActive == true) return
        val session = _ui.value.account(Platform.PANGGUAI)
        if (!session.isActive) return
        val token = session.token
        // 实例在入口钉死：补详情是长循环，中途换号不能写到新账号的账本上
        val store = pgBillStore

        pgBillSyncJob = viewModelScope.launch {
            // 静默同步不转圈：账本先用本地的，跑完直接换数
            _ui.value = if (silent) {
                _ui.value.copy(pgBillsError = null)
            } else {
                _ui.value.copy(pgBillsSyncing = true, pgBillsError = null)
            }

            val result = PgBillSync(pgOrderApi).run(
                token = token,
                store = store,
                // 列表落库即放行：日常增量只打 1~2 次请求，界面不必陪详情等
                onListed = {
                    _ui.update {
                        it.copy(pgBillsSyncing = false, pgBillsRevision = it.pgBillsRevision + 1)
                    }
                },
            ) { filled, remaining ->
                AppLog.i("PgBill", "补水进度：已补 $filled 条，仍缺 $remaining 条")
            }

            AppLog.i(
                "PgBill",
                "同步结束：列表 ${result.listed} 条，${result.pages} 次请求，新增 ${result.added} 条，" +
                    "补水量 ${result.filled} 条，无明细 ${result.dead} 条，仍缺 ${result.pending} 条"
            )

            // 鉴权失效：清这个平台的凭证回登录页。本地账本一条都不动
            if (result.failed && handleAuthError(Platform.PANGGUAI, result.errorCode)) return@launch

            if (result.error == null) store.markSyncedToday() else store.markSyncFailed()

            _ui.value = _ui.value.copy(
                pgBillsSyncing = false,
                pgBillsRevision = _ui.value.pgBillsRevision + 1,
                pgBillsError = result.error
            )
        }
    }

    // ---------------- 设备 ----------------

    /**
     * 扫码结果处理。
     * @return true 表示已解析出慧生活798 的设备编号（调用方可以离开扫码页）
     */
    fun onQrDecoded(raw: String, record: Boolean = true): Boolean {
        AppLog.i("Scan", "二维码原文: ${raw.take(120)}")

        return when (val r = QrParser.parse(raw)) {
            is QrResult.Ok -> {
                AppLog.i("Scan", "设备编号=${r.deviceId} host=${r.host.ifBlank { "(纯编号)" }}")
                // 设备编号平时只活在本次会话。名字要再请求一次，界面先显示编号。
                // 扫的还是正在用水的那台设备时，名字和「已关闭」状态都保留，别抖一下。
                val cur = _ui.value
                val sameDevice = cur.session?.deviceId == r.deviceId
                _ui.value = cur.copy(
                    deviceId = r.deviceId,
                    deviceName = if (sameDevice) cur.deviceName else "",
                    closed = if (sameDevice) cur.closed else false,
                    message = null,
                    // 扫到 798 设备就把上一张胖乖卡片收起来，两个平台不同屏
                    pangguaiWasher = null
                )
                if (!sameDevice || cur.deviceName.isBlank()) loadDeviceName(r.deviceId)
                // 记一笔使用流水（不去重，同一台扫几次就记几条）。
                // 名字这会儿多半还没有，等 loadDeviceName 回来再补。
                // 从设备列表点进来不算「用过」，不能记账 —— 否则点一次多一条。
                if (record) {
                    devicePrefs.recordVisit(
                        id = r.deviceId,
                        name = if (sameDevice) cur.deviceName else ""
                    )
                }
                true
            }

            is QrResult.Pangguai -> {
                AppLog.i("Scan", "胖乖设备码 nqt=${r.nqt} host=${r.host.ifBlank { "(裸NQT)" }}")
                if (!_ui.value.pangguaiActive) {
                    rejectOnce(r.nqt, "请先在设置页登录胖乖生活")
                    false
                } else {
                    // 先落一张「识别中」的卡片，再异步跑只读预检。
                    // 返回 true 让扫码页停相机；MainActivity 看到 pangguaiWasher 就不会
                    // 往栈上 push 798 的启动页，用户留在扫码页点「启动桶自洁」。
                    _ui.update {
                        it.copy(
                            pangguaiWasher = PgWasherUi(
                                nqt = r.nqt,
                                stage = "正在识别设备…",
                                busy = true,
                            ),
                            message = null,
                        )
                    }
                    preparePangguaiWasher(r.nqt)
                    // 扫码即记一笔：设备名这会儿还没有，等预检回来再补。
                    // 和 798 一样写进「最近 7 天」，卡片才有数据可显示。
                    if (record) pgDevicePrefs.recordVisit(r.nqt, "")
                    true
                }
            }

            is QrResult.PangguaiWater -> {
                // MainActivity 已在扫码回调里把用水设备分流给 PangguaiWaterViewModel，
                // 这里只作 when 穷尽兜底，正常不会走到。
                AppLog.w("Scan", "胖乖用水设备码误入 798 处理 sn=${r.sn}")
                rejectOnce(r.sn, "请重新扫描用水设备")
                false
            }

            is QrResult.Hellobike -> {
                AppLog.i("Scan", "哈啰车辆码由独立骑行页面接管 host=${r.host}")
                false
            }

            is QrResult.WrongPlatform -> {
                AppLog.w("Scan", "非本应用支持的设备 host=${r.host}")
                rejectOnce(r.host, "非慧生活798 / 胖乖生活设备，请使用对应 App 扫码")
                false
            }

            is QrResult.Unrecognized -> {
                AppLog.w("Scan", "无法识别，原文长度=${r.raw.length}")
                rejectOnce(r.raw, "无法识别的二维码：${r.raw.take(30)}")
                false
            }
        }
    }

    // ---------------- 胖乖洗衣机（本期只做 0 元桶自洁） ----------------

    /** 扫码后的只读预检：识别设备 → 读详情 → 找 0 元桶自洁 SKU。不创建订单。 */
    private fun preparePangguaiWasher(nqt: String) {
        washerPrepareJob?.cancel()
        val token = _ui.value.account(Platform.PANGGUAI).token
        if (token.isBlank()) {
            _ui.update {
                it.copy(
                    pangguaiWasher = it.pangguaiWasher?.copy(
                        busy = false,
                        stage = "",
                        error = "胖乖登录态已失效，请到设置页重新登录",
                    )
                )
            }
            return
        }

        washerPrepareJob = viewModelScope.launch {
            when (
                val r = washerApi.prepare(token, nqt) { stage ->
                    updateWasherIfCurrent(nqt) { it.copy(stage = stage) }
                }
            ) {
                is ApiResult.Ok -> updateWasherIfCurrent(nqt) {
                    it.copy(ready = r.data, busy = false, stage = "", error = null)
                }

                is ApiResult.Err -> {
                    // 登录失效不是「预检失败」，是账号不能用：先走统一出口，
                    // 页面会切到「去重新登录」，不要显示成普通错误
                    if (handleAuthError(Platform.PANGGUAI, r.code)) return@launch
                    AppLog.w("Pangguai", "扫码预检失败: ${r.message}")
                    updateWasherIfCurrent(nqt) {
                        it.copy(busy = false, stage = "", error = r.message)
                    }
                }
            }
        }
    }

    /** 只在卡片还是本次扫到的 nqt 时更新，旧预检的迟到结果直接丢弃。 */
    private fun updateWasherIfCurrent(nqt: String, block: (PgWasherUi) -> PgWasherUi) {
        _ui.update { s ->
            val w = s.pangguaiWasher
            if (w == null || w.nqt != nqt) s else s.copy(pangguaiWasher = block(w))
        }
    }

    /** 用户点「启动桶自洁」：整个工程里唯一会创建胖乖订单并启动设备的入口。 */
    /** 选中洗衣程序：不默认选，选中后才拉服务端应付价。 */
    fun selectPangguaiSku(skuId: String) {
        val cur = _ui.value.pangguaiWasher ?: return
        val ready = cur.ready ?: return
        if (cur.busy || ready.skus.none { it.skuId == skuId }) return
        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    selectedSkuId = skuId, payable = null, quoteLoading = true, error = null,
                )
            )
        }
        val token = _ui.value.account(Platform.PANGGUAI).token
        if (token.isBlank()) return note("胖乖登录态已失效，请到设置页重新登录")
        viewModelScope.launch {
            when (val r = washerApi.preview(token, ready.goods.goodsId, skuId)) {
                is ApiResult.Ok -> _ui.update {
                    it.copy(
                        pangguaiWasher = it.pangguaiWasher?.copy(
                            payable = r.data.price, quoteLoading = false,
                        )
                    )
                }

                is ApiResult.Err -> {
                    if (handleAuthError(Platform.PANGGUAI, r.code)) return@launch
                    _ui.update {
                        it.copy(
                            pangguaiWasher = it.pangguaiWasher?.copy(
                                quoteLoading = false, error = r.message,
                            )
                        )
                    }
                }
            }
        }
    }

    /** 「选好了」：0 元走原有启动链路，付费走支付宝。 */
    fun startPangguaiSelfClean() {
        val cur = _ui.value.pangguaiWasher ?: return
        val ready = cur.ready ?: return
        val skuId = cur.selectedSkuId ?: return note("请先选择洗衣程序")
        val sku = ready.skus.firstOrNull { it.skuId == skuId }
            ?: return note("洗衣程序已变化，请重新选择")
        if (cur.busy || cur.paymentSent) return

        val token = _ui.value.account(Platform.PANGGUAI).token
        if (token.isBlank()) return note("胖乖登录态已失效，请到设置页重新登录")

        val price = cur.payable ?: sku.price
        if (isZeroPrice(price)) startZeroAmount(token, ready.copy(sku = sku))
        else startAlipay(token, ready, sku, price)
    }

    /** 0 元（桶自洁）：沿用抓包验证过的完整链路。 */
    private fun startZeroAmount(token: String, ready: PgWasherReady) {
        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    busy = true, stage = "准备启动…", error = null, launched = null,
                )
            )
        }
        viewModelScope.launch {
            when (
                val r = washerApi.launch(token, ready) { stage ->
                    _ui.update {
                        it.copy(pangguaiWasher = it.pangguaiWasher?.copy(stage = stage))
                    }
                }
            ) {
                is ApiResult.Ok -> {
                    AppLog.i("Pangguai", "桶自洁启动成功 orderNo=${r.data.orderNo}")
                    recordLaundry(ready, ready.sku, r.data.orderNo, r.data.price)
                }

                is ApiResult.Err -> {
                    if (handleAuthError(Platform.PANGGUAI, r.code)) return@launch
                    AppLog.w("Pangguai", "桶自洁启动失败: ${r.message}")
                    failPangguai(r.message)
                }
            }
        }
    }

    /**
     * 付费段：渠道校验 → 设备检查 → 创建订单 → 取支付宝签名串。
     * 已创建的 orderNo 会复用，绝不重复 create；**不在这里判付款成功**。
     */
    private fun startAlipay(token: String, ready: PgWasherReady, sku: PgSku, price: String) {
        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    busy = true, paymentSent = true, stage = "正在创建订单…", error = null,
                )
            )
        }
        viewModelScope.launch {
            val existing = _ui.value.pangguaiWasher?.orderNo.orEmpty()
            val orderNo = if (existing.isNotBlank()) existing else when (
                val r = washerApi.createPaidOrder(
                    token = token,
                    goodsId = ready.goods.goodsId,
                    skuId = sku.skuId,
                    price = price,
                    imei = ready.goods.imei,
                    shopId = ready.goods.shopId,
                )
            ) {
                is ApiResult.Ok -> r.data
                is ApiResult.Err -> {
                    if (handleAuthError(Platform.PANGGUAI, r.code)) return@launch
                    failPangguai(r.message)
                    return@launch
                }
            }
            _ui.update {
                it.copy(
                    pangguaiWasher = it.pangguaiWasher?.copy(
                        orderNo = orderNo, stage = "正在准备支付宝…",
                    )
                )
            }
            when (val r = washerApi.prepareAlipay(token, orderNo)) {
                is ApiResult.Ok -> {
                    val event = PgAlipayLaunch(System.currentTimeMillis(), orderNo, r.data)
                    _ui.update {
                        it.copy(
                            pangguaiWasher = it.pangguaiWasher?.copy(
                                alipayLaunch = event, busy = false,
                                stage = "请在支付宝中完成支付",
                            )
                        )
                    }
                }

                is ApiResult.Err -> {
                    if (handleAuthError(Platform.PANGGUAI, r.code)) return@launch
                    failPangguai(r.message)
                }
            }
        }
    }

    /**
     * 支付宝 SDK 返回后调用。**SDK 结果不算付款成功**，只以服务端
     * `order/pay_status` + `machine/device_is_start` 为准。
     */
    fun onAlipayReturned(id: Long) {
        val cur = _ui.value.pangguaiWasher ?: return
        val event = cur.alipayLaunch ?: return
        if (event.id != id) return
        val ready = cur.ready ?: return
        val skuId = cur.selectedSkuId ?: return
        val sku = ready.skus.firstOrNull { it.skuId == skuId } ?: return
        val token = _ui.value.account(Platform.PANGGUAI).token
        if (token.isBlank()) return note("胖乖登录态已失效，请到设置页重新登录")

        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    alipayLaunch = null, busy = true, stage = "正在确认支付…",
                )
            )
        }
        viewModelScope.launch {
            var paid = false
            for (i in 1..PAY_CONFIRM_ATTEMPTS) {
                when (val r = washerApi.orderPaid(token, event.orderNo)) {
                    is ApiResult.Ok -> if (r.data) {
                        paid = true
                        break
                    }

                    is ApiResult.Err -> {
                        failPangguai(r.message)
                        return@launch
                    }
                }
                if (i < PAY_CONFIRM_ATTEMPTS) delay(PAY_CONFIRM_INTERVAL_MS)
            }
            if (!paid) {
                failPangguai("支付尚未完成，可重试或到胖乖生活查看订单 ${event.orderNo.takeLast(8)}")
                return@launch
            }
            val started = washerApi.waitStarted(token, event.orderNo) { stage ->
                _ui.update {
                    it.copy(pangguaiWasher = it.pangguaiWasher?.copy(stage = stage))
                }
            }
            if (!started) {
                failPangguai("已支付但未检测到设备启动，订单号 ${event.orderNo}")
                return@launch
            }
            AppLog.i("Pangguai", "支付宝洗衣启动成功 orderNo=${event.orderNo}")
            recordLaundry(ready, sku, event.orderNo, cur.payable ?: sku.price)
        }
    }

    /** 启动成功后落运行态会话（数据层，界面后续再接）。 */
    private fun recordLaundry(
        ready: PgWasherReady,
        sku: PgSku,
        orderNo: String,
        price: String,
    ) {
        val nqt = _ui.value.pangguaiWasher?.nqt.orEmpty()
        val session = LaundrySession(
            orderNo = orderNo,
            orderPhone = _ui.value.account(Platform.PANGGUAI).phone,
            deviceId = ready.goods.goodsId,
            nqt = nqt,
            deviceName = ready.goods.name,
            skuId = sku.skuId,
            skuName = sku.name,
            shopName = ready.goods.orgName,
            price = price,
            minutes = sku.unitMinutes,
        )
        laundryController.add(session)
        // 设备名这时才拿到，补回最近 7 天那条记录（扫码时只记了编号）
        if (nqt.isNotBlank()) pgDevicePrefs.updateName(nqt, ready.goods.name)
        val launch = PgWasherLaunch(
            orderNo = orderNo,
            deviceName = ready.goods.name,
            goodsId = ready.goods.goodsId,
            skuId = sku.skuId,
            skuName = sku.name,
            shopName = ready.goods.orgName,
            minutes = sku.unitMinutes,
            price = price,
        )
        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    launched = launch, busy = false, stage = "", error = null,
                    paymentSent = false, orderNo = "",
                ),
                // 同一次更新里带上「打开哪一页」，界面跳转时不会读到半截状态
                washingSessionId = session.sessionId,
                washerLaunchTick = it.washerLaunchTick + 1,
            )
        }
        // 进状态页顺手拉一次详情，拿服务端最新的结束时间
        refreshWashing()
    }

    /** 失败时保留 orderNo 供复用，避免重复下单。 */
    private fun failPangguai(message: String) {
        AppLog.w("Pangguai", "启动失败: $message")
        _ui.update {
            it.copy(
                pangguaiWasher = it.pangguaiWasher?.copy(
                    busy = false, stage = "", error = message,
                    paymentSent = false, alipayLaunch = null,
                )
            )
        }
    }

    private fun isZeroPrice(price: String): Boolean =
        (price.trim().toDoubleOrNull() ?: Double.NaN) == 0.0

    /** 关掉胖乖卡片，回到普通扫码。运行态在 laundrySessions 里，不受影响。 */
    fun clearPangguaiWasher() {
        washerPrepareJob?.cancel()
        _ui.update { it.copy(pangguaiWasher = null) }
    }

    /**
     * 打开洗衣状态页。
     *
     * 由 MainActivity 在「这台洗衣机有本地进行中的会话」时调用，只切页面、
     * 不动卡片与扫码数据；进页面顺手拉一次详情，拿服务端最新的结束时间。
     */
    fun openWashing(sessionId: String, refresh: Boolean = true) {
        _ui.update { it.copy(washingSessionId = sessionId) }
        if (refresh) refreshWashing()
    }

    /** 离开状态页。会话本身留在 laundrySessions 里，由轮询继续核对结束。 */
    fun closeWashing() {
        _ui.update { it.copy(washingSessionId = null, washingRefreshing = false) }
    }

    /**
     * 标记一条终态洗衣记录为「已取衣 / 已处理」—— 首页那张「洗衣已完成，请取衣」卡随之消失。
     *
     * 只清提醒，**不删除本地记录、不取消服务端订单**：记录继续留在「洗衣记录」里，
     * 之后还能查订单号、联系商家。标记后立刻关掉状态页，回到上一页。
     */
    fun dismissLaundry(sessionId: String) {
        laundryController.markPickedUp(sessionId)
        if (_ui.value.washingSessionId == sessionId) closeWashing()
    }

    /**
     * 「全部标记已取衣」：首页那条横幅上的按钮。
     *
     * 只标记完成态，正在洗的一条都不动，记录全部保留供之后查看。
     */
    fun dismissAllLaundryPickup() {
        laundryController.markAllEndedPickedUp()
    }

    // ---------------- 账单导出 / 导入 ----------------

    /**
     * 当前两个平台的账本快照，导出用。
     *
     * 只带已登录的平台：未登录时 owner 是空串，`BillStore` 整个短路，
     * 导出一本该平台空账没有意义。
     */
    fun currentBillBooks(): List<BillBook> = buildList {
        val hui = _ui.value.phone
        if (hui.isNotBlank()) {
            add(BillBook(Platform.HUI798, hui, billStore.snapshot()))
        }
        val pg = _ui.value.account(Platform.PANGGUAI).phone
        if (pg.isNotBlank()) {
            add(BillBook(Platform.PANGGUAI, pg, pgBillStore.snapshot()))
        }
    }

    /**
     * 导入已经通过手机号校验的账本。
     *
     * 比对在 `BillTransfer.check` 里做完了，这里只负责写进对应账本并刷新界面：
     * 新增账单或补全旧账单后通知账本页重算汇总。
     */
    fun importBillBooks(books: List<BillBook>): BillImportCount {
        var added = 0
        var existed = 0
        var updated = 0
        books.forEach { book ->
            val result = when (book.platform) {
                Platform.HUI798 -> billStore.importRecords(book.bills)
                Platform.PANGGUAI -> pgBillStore.importRecords(book.bills)
            }
            added += result.added
            existed += result.existed
            updated += result.updated
            if (result.added > 0 || result.updated > 0) {
                _ui.update {
                    if (book.platform == Platform.HUI798) {
                        it.copy(billsRevision = it.billsRevision + 1)
                    } else {
                        it.copy(pgBillsRevision = it.pgBillsRevision + 1)
                    }
                }
            }
        }
        return BillImportCount(added, existed, updated)
    }

    /**
     * 拉一次当前状态页对应的订单。
     *
     * 失败只提示，不清空已有数据 —— 断网时页面仍然能按本地时间走完倒计时。
     */
    fun refreshWashing() {
        val id = _ui.value.washingSessionId ?: return
        if (_ui.value.washingRefreshing) return
        _ui.update { it.copy(washingRefreshing = true) }
        viewModelScope.launch {
            val r = laundryController.refreshNow(id)
            _ui.update { it.copy(washingRefreshing = false) }
            when (r) {
                is LaundryRefresh.Ok -> Unit
                // 失效已经在统一出口处理（停轮询 + 置 EXPIRED），
                // 状态页会切成「去重新登录」，这里只需要一句提示
                is LaundryRefresh.AuthExpired -> note("胖乖登录已失效，请重新登录")
                is LaundryRefresh.Failed -> note(r.message)
            }
        }
    }

    /**
     * 清除设备编号。
     *
     * 按业务要求：离开启动页后编号即作废，必须重新扫码，避免误用上一台设备。
     *
     * 注意只清「这次扫码选中的设备」，正在用水的那条会话记录不动 ——
     * 水还在流，记录一清，杀进程回来就再也找不到了。
     */
    fun clearDevice() {
        AppLog.i("Device", "清除设备编号 did=${_ui.value.deviceId}")
        _ui.value = _ui.value.copy(
            deviceId = "",
            deviceName = "",
            closed = false,
            message = null,
            messageIsError = false
        )
    }

    fun startDevice() {
        val s = _ui.value
        // 主业务只属于 798。只有胖乖在线时，扫码能扫但没有可用身份去启动设备。
        if (!s.hui798Active) return note("请先登录惠生活798")
        if (s.deviceId.isBlank()) return note("请先扫码添加设备")
        if (s.busy || s.stopping) return
        // 同时只允许一条会话：水还在流的时候再去开另一台，只会让两边都对不上账
        if (s.session != null) return note("有设备正在出水，请先在用水页关闭")

        viewModelScope.launch {
            _ui.value = _ui.value.copy(busy = true, message = null, closed = false)
            when (val r = api.devStart(s.token, s.deviceId)) {
                is ApiResult.Ok -> {
                    var session = DeviceSession(
                        deviceId = s.deviceId,
                        deviceName = s.deviceName.takeIf { it.isNotBlank() },
                        startedAt = System.currentTimeMillis(),
                        sessionTime = null
                    )
                    // 先落盘再补身份证：用户可能启动完立刻杀进程，这条记录不能等
                    sessionStore.save(session)
                    AppLog.i("Device", "启动成功 did=${s.deviceId}")
                    _ui.value = _ui.value.copy(
                        busy = false,
                        session = session,
                        closed = false,
                        message = null,
                        messageIsError = false
                    )
                    // 开始看护：挂常驻通知，每分钟核对设备还在不在出水
                    SessionWatchService.start(app)

                    // 补 gene.time：拿到就更新记录，拿不到就维持「只看是否出水」的弱判定
                    for (attempt in 1..SESSION_FINGERPRINT_ATTEMPTS) {
                        delay(SESSION_FINGERPRINT_INTERVAL_MS)
                        val status = api.devStatus(s.token, s.deviceId)
                        val time = if (status is ApiResult.Ok) status.data.sessionTime else null
                        if (time != null) {
                            session = sessionStore.updateActive(session) { it.copy(sessionTime = time) }
                                ?: break
                            AppLog.i("Device", "会话身份证 #$attempt time=$time")
                            // 期间用户可能已经关水，那就别再往回写
                            val cur = _ui.value
                            if (cur.session?.sameUse(session) == true) {
                                _ui.value = cur.copy(session = session)
                            }
                            break
                        }
                    }
                }

                is ApiResult.Err -> {
                    AppLog.w("Device", "启动失败 did=${s.deviceId}: ${r.message} code=${r.code}")
                    _ui.value = _ui.value.copy(
                        busy = false,
                        message = r.message,
                        messageIsError = true
                    )
                    handleAuthError(Platform.HUI798, r.code)
                }
            }
        }
    }

    /**
     * 关闭设备。
     *
     * 服务端确认停水后先落盘待结算记录，再唤起服务查账。
     */
    fun stopDevice() {
        val s = _ui.value
        val session = s.session ?: return note("没有正在运行的设备")
        if (s.stopping) return

        viewModelScope.launch {
            _ui.value = _ui.value.copy(stopping = true, message = null)
            when (val r = api.devEnd(s.token, session.deviceId)) {
                is ApiResult.Ok -> {
                    val queued = sessionStore.moveToPending(
                        session, s.account(Platform.HUI798).settlementOwner, System.currentTimeMillis()
                    )
                    AppLog.i("Device", "关闭成功 did=${session.deviceId} pending=$queued")
                    _ui.value = _ui.value.copy(
                        stopping = false,
                        session = null,
                        closed = true,
                        message = null,
                        messageIsError = false
                    )
                    SessionWatchService.start(app)
                    // 服务端结算实测要 6 秒左右，账本由服务刷；
                    // 用户切到「用量」页时再拉一次，保证看到的是最新一笔。
                    delay(BILL_SETTLE_DELAY_MS)
                    syncBills()
                }

                is ApiResult.Err -> {
                    AppLog.w(
                        "Device",
                        "关闭失败 did=${session.deviceId}: ${r.message} code=${r.code}"
                    )
                    _ui.value = _ui.value.copy(
                        stopping = false,
                        message = r.message,
                        messageIsError = true
                    )
                    handleAuthError(Platform.HUI798, r.code)
                }
            }
        }
    }

    /**
     * 补设备名。
     *
     * `/ui/app/dev/home` 响应里塞满了广告位，这里只取 `device.name`。
     * 名字只是显示用，失败就不显示，不打扰用户。
     */
    private fun loadDeviceName(deviceId: String) {
        val token = _ui.value.token
        if (deviceId.isBlank() || token.isBlank()) return

        viewModelScope.launch {
            when (val r = api.devHome(token, deviceId)) {
                is ApiResult.Ok -> {
                    val name = r.data.trim()
                    if (name.isBlank()) return@launch
                    AppLog.i("Device", "设备名 did=$deviceId → $name")
                    // 名字补进流水和常用列表，浮层下次渲染就能显示名字
                    devicePrefs.updateName(deviceId, name)
                    val cur = _ui.value
                    if (cur.deviceId != deviceId) return@launch
                    _ui.value = cur.copy(deviceName = name)
                    // 会话里也补上，下次冷启动才有名字可显示
                    cur.session?.takeIf { it.deviceId == deviceId && it.deviceName != name }?.let {
                        sessionStore.updateActive(it) { active -> active.copy(deviceName = name) }
                    }
                }

                is ApiResult.Err -> {
                    AppLog.w("Device", "设备名获取失败: ${r.message}")
                    handleAuthError(Platform.HUI798, r.code)
                }
            }
        }
    }

    /**
     * 冷启动对账。
     *
     * 进程可能在上一次用水途中被杀，磁盘里留了一条会话记录。这里向服务端核对：
     * - 设备还在出水，且 `gene.time` 和记录里一致 → 还是同一次用水，认领回来
     * - 已停水或设备开始了下一次用水 → 保存待结算记录
     *
     * 服务端没有「列出我的设备」接口（`/ui/app/master` 只有账号、`/acc/stat` 只有登录态），
     * 所有设备接口都必须带 did，所以设备号只能从这个本地记录里取。
     */
    private fun restoreSession(token: String) {
        SessionWatchService.resumeSettlement(app)
        val saved = sessionStore.load() ?: return
        if (System.currentTimeMillis() - saved.startedAt > SESSION_MAX_AGE_MS) {
            AppLog.i("Device", "会话超过 10 小时，清除记录 did=${saved.deviceId}")
            sessionStore.clear(saved)
            return
        }
        AppLog.i(
            "Device",
            "发现未结算会话 did=${saved.deviceId} time=${saved.sessionTime ?: "(无)"}"
        )

        viewModelScope.launch {
            val r = api.devStatus(token, saved.deviceId)
            val cur = _ui.value
            if (cur.token != token || cur.session != null || sessionStore.load()?.sameUse(saved) != true) return@launch
            when (r) {
                is ApiResult.Ok -> {
                    val status = r.data
                    // 任一方没有时间就只看出水状态，不硬判
                    val sameSession = saved.sessionTime == null ||
                        status.sessionTime == null ||
                        saved.sessionTime == status.sessionTime
                    AppLog.i(
                        "Device",
                        "对账 running=${status.running} status=${status.rawStatus} " +
                            "time=${status.sessionTime ?: "(无)"} same=$sameSession"
                    )
                    if (status.running && sameSession) {
                        val keepScan = cur.deviceId.isNotBlank() && cur.deviceId != saved.deviceId
                        _ui.value = cur.copy(
                            deviceId = if (keepScan) cur.deviceId else saved.deviceId,
                            deviceName = if (keepScan) cur.deviceName else saved.deviceName.orEmpty(),
                            session = saved,
                            closed = false,
                            sessionRestoreTick = _ui.value.sessionRestoreTick + 1
                        )
                        // 认领回来的会话同样要看护，否则杀进程期间关水就没人知道
                        SessionWatchService.start(app)
                        // 记录里没名字（启动那次请求失败）就补一次
                        if (!keepScan && saved.deviceName.isNullOrBlank()) loadDeviceName(saved.deviceId)
                    } else {
                        sessionStore.moveToPending(
                            saved, cur.account(Platform.HUI798).settlementOwner, System.currentTimeMillis()
                        )
                        SessionWatchService.start(app)
                    }
                }

                is ApiResult.Err -> {
                    // 网络失败不销毁记录：下次启动还有机会认领，误清就等于把这笔水丢了
                    AppLog.w("Device", "对账失败，保留记录: ${r.message}")
                    handleAuthError(Platform.HUI798, r.code)
                }
            }
        }
    }

    fun clearMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    // ---------------- 内部 ----------------

    private fun startSmsCountdown(platform: Platform) {
        smsTimers[platform]?.cancel()
        smsTimers[platform] = viewModelScope.launch {
            for (i in 60 downTo 1) {
                updateForm(platform) { it.copy(countdown = i) }
                delay(1000)
            }
            updateForm(platform) { it.copy(countdown = 0) }
        }
    }

    /** 只改一个平台的表单，另一个平台原样保留。 */
    private inline fun updateForm(
        platform: Platform,
        crossinline block: (LoginForm) -> LoginForm,
    ) {
        _ui.update { state ->
            state.copy(forms = state.forms + (platform to block(state.form(platform))))
        }
    }

    /** 登录相关的提示写进表单，避免切换平台时看到另一个平台的报错。 */
    private fun note(platform: Platform, msg: String) {
        updateForm(platform) { it.copy(message = msg, messageIsError = true) }
        // 系统 Toast：样式和位置由 ROM 决定（vivo 上是白卡+图标，悬浮在底栏上方）
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
    }

    /** 非登录场景（扫码、设备）的提示，仍然走全局 message。 */
    private fun note(msg: String) {
        _ui.update { it.copy(message = msg, messageIsError = true) }
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
    }

    /** 校验通过：标记 ACTIVE，必要时把服务端返回的号码/uid 回写磁盘。 */
    private suspend fun markActive(
        platform: Platform,
        token: String,
        uid: String,
        phone: String,
    ) {
        val current = _ui.value.account(platform)
        val next = current.copy(
            token = token,
            uid = uid.ifBlank { current.uid },
            phone = phone.ifBlank { current.phone },
            state = SessionState.ACTIVE,
        )
        _ui.update { it.copy(accounts = it.accounts + (platform to next), ready = true) }
        if (next.phone != current.phone || next.uid != current.uid) {
            sessionPrefs.save(platform, next.token, next.uid, next.phone)
        }
        // 重新登录成功：把上次失效时停掉的洗衣轮询接回来，
        // 否则得杀进程重开才会再查订单
        if (platform == Platform.PANGGUAI) {
            laundryController.backfillOrderPhone(next.phone)
            laundryController.resume()
        }
    }

    /**
     * 凭证失效：只清这个平台。
     *
     * 保留 phone（设置页要显示「138****8888 已失效」，用户才知道该重登哪个号），
     * 但 token 清空、state 置 EXPIRED —— 所有业务请求都会因为 token 为空而停手。
     */
    private suspend fun markExpired(platform: Platform) {
        val current = _ui.value.account(platform)
        sessionPrefs.clear(platform)

        if (platform == Platform.HUI798) {
            billSyncJob?.cancel()
            billSyncJob = null
            sessionStore.clear()
        } else {
            // 失效后 token 已清空，轮询只会挂在 awaitToken 上空转 30 秒再重试
            laundryController.stop()
        }

        _ui.update { state ->
            val is798 = platform == Platform.HUI798
            state.copy(
                accounts = state.accounts + (
                    platform to current.copy(token = "", state = SessionState.EXPIRED)
                    ),
                // 重登时预填失效的那个号码，省得用户再输一遍
                forms = state.forms + (
                    platform to state.form(platform).copy(
                        phone = current.phone,
                        countdown = 0,
                        busy = false,
                    )
                    ),
                deviceId = if (is798) "" else state.deviceId,
                deviceName = if (is798) "" else state.deviceName,
                session = if (is798) null else state.session,
                closed = if (is798) false else state.closed,
                billsSyncing = if (is798) false else state.billsSyncing,
            )
        }
    }

    /**
     * 扫码被拒绝时的提示，带 3 秒冷却。
     *
     * 不加冷却的话：码一直对着镜头，每秒 30 帧都会识别到同一个码，
     * 就会每秒推 30 条提示。
     */
    private fun rejectOnce(key: String, msg: String) {
        val now = System.currentTimeMillis()
        if (key == lastRejectKey && now - lastRejectAt < 3000L) return
        lastRejectKey = key
        lastRejectAt = now
        note(msg)
    }

    private fun randomKey(): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return buildString(10) {
            repeat(10) { append(chars[Random.nextInt(chars.length)]) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { app.unregisterReceiver(sessionEndReceiver) }
        smsTimers.values.forEach { it.cancel() }
        updateJob?.cancel()
        updateDownloadJob?.cancel()
        verifyExecutor.shutdownNow()
    }

    // ---------------- 检查更新 ----------------

    /**
     * 检查 GitHub 有没有新版本。
     *
     * @param silent true  = 启动时自动检查：失败不提示，只是不弹窗；
     *               false = 用户主动点「检查更新」：失败要明确告诉他为什么。
     */
    fun checkUpdate(silent: Boolean) {
        val channel = _ui.value.updateChannel
        updateJob?.cancel()
        AppLog.i("Update", "检查更新 channel=${channel.id} silent=$silent")
        updateJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    updateChecking = true,
                    updateError = null,
                    updateUpToDate = false,
                )
            }
            val result = updateApi.latest(channel)
            // 渠道已切换 / 任务已被取消：旧渠道的结果直接丢弃，不跨渠道复用
            if (!isActive || _ui.value.updateChannel != channel) return@launch
            _ui.update { state ->
                if (state.updateChannel != channel) return@update state
                when {
                    // 有新版本 → 交给弹窗（仍在同一渠道内）
                    result is ApiResult.Ok &&
                        isNewerVersion(result.data.version, BuildConfig.VERSION_NAME) -> {
                        AppLog.i(
                            "Update",
                            "发现新版本 ${result.data.version}（当前 ${BuildConfig.VERSION_NAME}）" +
                                " channel=${channel.id}"
                        )
                        state.copy(
                            updateChecking = false,
                            updateInfo = result.data,
                            // 重新检查到新版本时把「以后再说」的开关复位
                            updateDismissed = false,
                            updateError = null,
                            updateUpToDate = false,
                            updateStage = if (state.updateStage.isBusy) {
                                state.updateStage
                            } else {
                                UpdateStage.Idle
                            },
                        )
                    }

                    // 已是最新（只有成功响应 + 版本不新才成立）
                    result is ApiResult.Ok -> {
                        AppLog.i(
                            "Update",
                            "已是最新 ${BuildConfig.VERSION_NAME} channel=${channel.id}"
                        )
                        state.copy(
                            updateChecking = false,
                            updateInfo = null,
                            updateUpToDate = !silent,
                            updateError = null,
                            updateStage = if (state.updateStage.isBusy) {
                                state.updateStage
                            } else {
                                UpdateStage.Idle
                            },
                        )
                    }

                    // 失败：绝不显示「已是最新」；手动检查给出失败原因，静默检查不打扰
                    else -> {
                        val msg = (result as ApiResult.Err).message
                        if (silent) {
                            AppLog.i("Update", "静默检查失败 channel=${channel.id}: $msg")
                            state.copy(
                                updateChecking = false,
                                updateInfo = null,
                                updateUpToDate = false,
                            )
                        } else {
                            AppLog.w("Update", "检查失败 channel=${channel.id}: $msg")
                            state.copy(
                                updateChecking = false,
                                updateInfo = null,
                                updateUpToDate = false,
                                updateError = msg,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 切换更新渠道：持久化到 UiPrefs，取消旧检查与旧下载，清理未完成 .part，
     * 清掉旧结果 / 错误 / 弹窗 / 一次性事件，随即按新渠道重新检查（不静默换渠道）。
     */
    fun setUpdateChannel(channel: UpdateChannel) {
        val current = _ui.value.updateChannel
        if (current == channel) return
        uiPrefs.updateChannel = channel
        updateJob?.cancel()
        updateJob = null
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        clearUpdateInstallMemory()
        viewModelScope.launch(Dispatchers.IO) {
            ApkDownloader.cleanStalePartFiles(ApkDownloader.updateDir(app.filesDir))
        }
        AppLog.i("Update", "切换更新渠道 ${current.id} -> ${channel.id}")
        _ui.update {
            it.copy(
                updateChannel = channel,
                updateChecking = false,
                updateInfo = null,
                updateError = null,
                updateUpToDate = false,
                updateDismissed = false,
                updateStage = UpdateStage.Idle,
                updateHostEvent = null,
            )
        }
        checkUpdate(silent = false)
    }

    /** 「以后再说」：只关这一次；下载/校验期间由弹窗禁用，防御性再拦一次。 */
    fun dismissUpdate() {
        if (_ui.value.updateStage.isBusy) return
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        clearUpdateInstallMemory()
        _ui.value = _ui.value.copy(
            updateDismissed = true,
            updateStage = UpdateStage.Idle,
            updateHostEvent = null,
        )
    }

    /**
     * 「立即更新 / 重试」：严格在当前渠道内解析正式 APK 地址并应用内下载，校验通过后进入安装流程。
     *
     * - Gitee：只用 info.apkUrl，不探测镜像；
     * - GitHub：当前渠道内探测镜像，全失败留在当前渠道报错，绝不退回 release 页面；
     * - 重复点击在 Resolving / Downloading / Verifying 期间直接忽略。
     */
    fun downloadUpdate() {
        val state = _ui.value
        val info = state.updateInfo ?: return
        val channel = info.channel
        if (state.updateChannel != channel || state.updateStage.isBusy) return

        updateDownloadJob?.cancel()
        clearUpdateInstallMemory()
        updateDownloadJob = viewModelScope.launch {
            val coroCtx = currentCoroutineContext()
            fun stillCurrent(): Boolean = coroCtx.isActive &&
                _ui.value.updateChannel == channel &&
                _ui.value.updateInfo?.version == info.version

            _ui.update { it.copy(updateDismissed = false, updateError = null) }

            if (info.apkUrl.isNullOrBlank()) {
                AppLog.w("Update", "当前渠道无正式 APK 附件 channel=${channel.id}")
                _ui.update { it.copy(updateStage = UpdateStage.Failed(UpdateMessages.NO_RELEASE_APK)) }
                return@launch
            }

            _ui.update { if (stillCurrent()) it.copy(updateStage = UpdateStage.Resolving) else it }
            val target = try {
                UpdateEndpoints.downloadTarget(
                    channel = channel,
                    apkUrl = info.apkUrl,
                    githubResolve = { GithubMirror.resolve(it) },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                AppLog.w("Update", "解析下载地址异常 channel=${channel.id}: ${e.javaClass.simpleName}")
                null
            }
            if (!stillCurrent()) return@launch
            if (target.isNullOrBlank()) {
                val msg = if (info.apkUrl.isNullOrBlank()) {
                    UpdateMessages.NO_RELEASE_APK
                } else {
                    UpdateMessages.RESOLVE_FAILED
                }
                _ui.update { it.copy(updateStage = UpdateStage.Failed(msg)) }
                return@launch
            }

            val updatesDir = ApkDownloader.updateDir(app.filesDir)
            val targetFile = File(updatesDir, updateApkFileName(info.version))
            val partFile = File(updatesDir, targetFile.name + ".part")
            AppLog.i("Update", "开始应用内下载 channel=${channel.id} target=${targetFile.name}")

            try {
                _ui.update { if (stillCurrent()) it.copy(updateStage = UpdateStage.Downloading()) else it }
                apkDownloader.download(target, targetFile) { downloaded, total ->
                    if (stillCurrent()) {
                        _ui.update { st ->
                            if (st.updateChannel == channel &&
                                st.updateInfo?.version == info.version &&
                                st.updateStage is UpdateStage.Downloading
                            ) {
                                st.copy(updateStage = UpdateStage.Downloading(downloaded, total))
                            } else {
                                st
                            }
                        }
                    }
                }
                if (!stillCurrent()) return@launch

                _ui.update { if (stillCurrent()) it.copy(updateStage = UpdateStage.Verifying) else it }
                when (val vr = ApkVerifier.verify(app, targetFile, info.version, BuildConfig.VERSION_CODE.toLong())) {
                    is ApkVerifyResult.Reject -> {
                        runCatching { if (targetFile.exists()) targetFile.delete() }
                        if (stillCurrent()) {
                            AppLog.w("Update", "APK 校验未通过: ${vr.logReason}")
                            _ui.update { it.copy(updateStage = UpdateStage.Failed(UpdateMessages.VERIFY_FAILED)) }
                        }
                    }

                    is ApkVerifyResult.Ok -> {
                        if (!stillCurrent()) return@launch
                        verifiedApkPath = targetFile.absolutePath
                        startInstallAfterVerification(info, channel)
                    }
                }
            } catch (ce: CancellationException) {
                runCatching { if (partFile.exists()) partFile.delete() }
                throw ce
            } catch (e: ApkDownloadException) {
                runCatching { if (partFile.exists()) partFile.delete() }
                if (stillCurrent()) {
                    AppLog.w("Update", "下载失败 channel=${channel.id}: ${e.userMessage}")
                    _ui.update { it.copy(updateStage = UpdateStage.Failed(e.userMessage)) }
                }
            } catch (e: Exception) {
                runCatching { if (partFile.exists()) partFile.delete() }
                if (stillCurrent()) {
                    AppLog.w("Update", "更新流程异常: ${e.javaClass.simpleName}", e)
                    _ui.update { it.copy(updateStage = UpdateStage.Failed(UpdateMessages.NETWORK_FAILED)) }
                }
            }
        }
    }

    /** 用户点击「取消下载」：真正取消 OkHttp Call、删除 .part，并回到可重新下载的空闲态。 */
    fun cancelUpdateDownload() {
        if (_ui.value.updateStage !is UpdateStage.Resolving &&
            _ui.value.updateStage !is UpdateStage.Downloading
        ) {
            return
        }
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        clearUpdateInstallMemory()
        viewModelScope.launch(Dispatchers.IO) {
            ApkDownloader.cleanStalePartFiles(ApkDownloader.updateDir(app.filesDir))
        }
        _ui.update { it.copy(updateStage = UpdateStage.Idle, updateHostEvent = null) }
    }

    /** 「去授权」按钮：明确由用户触发跳系统授权页（或已授权时直接继续拉起安装器）。 */
    fun requestInstallPermissionSettings() {
        val state = _ui.value
        val info = state.updateInfo ?: return
        if (state.updateChannel != info.channel) return
        if (app.packageManager.canRequestPackageInstalls()) {
            val path = verifiedApkPath
            if (path != null && File(path).isFile) {
                _ui.update { it.copy(updateStage = UpdateStage.PendingInstall) }
                emitLaunchInstallerEvent(path)
            } else {
                downloadUpdate()
            }
            return
        }
        autoSettingsOnForeground = false
        emitOpenSettingsEvent()
    }

    /** 宿主 Activity 前后台状态同步（ON_RESUME / ON_PAUSE），外部 Intent 只在前台拉起。 */
    fun onUpdateHostForeground(foreground: Boolean) {
        isHostForeground = foreground
        if (!foreground) return

        when (_ui.value.updateStage) {
            is UpdateStage.WaitingInstallPermission -> {
                if (app.packageManager.canRequestPackageInstalls()) {
                    autoSettingsOnForeground = false
                    val path = verifiedApkPath
                    if (path != null && File(path).isFile) {
                        _ui.update { it.copy(updateStage = UpdateStage.PendingInstall) }
                        emitLaunchInstallerEvent(path)
                    } else {
                        _ui.update {
                            it.copy(updateStage = UpdateStage.Failed(UpdateMessages.VERIFY_FAILED))
                        }
                    }
                } else if (autoSettingsOnForeground) {
                    // 仅在下载完成时应用处于后台、回到前台首次自动跳一次授权页；
                    // 从授权页返回且未授权时 autoSettingsOnForeground 已清空，不会循环跳。
                    emitOpenSettingsEvent()
                }
            }

            is UpdateStage.PendingInstall -> {
                if (pendingAutoLaunchOnForeground) {
                    pendingAutoLaunchOnForeground = false
                    val path = verifiedApkPath
                    if (path != null && File(path).isFile) {
                        emitLaunchInstallerEvent(path)
                    } else {
                        _ui.update {
                            it.copy(updateStage = UpdateStage.Failed(UpdateMessages.VERIFY_FAILED))
                        }
                    }
                }
            }

            else -> Unit
        }
    }

    /** 宿主消费一次性事件（按 id 匹配，避免误清新产生的事件）。 */
    fun consumeUpdateHostEvent(eventId: Long) {
        _ui.update { st ->
            if (st.updateHostEvent?.id == eventId) st.copy(updateHostEvent = null) else st
        }
    }

    fun onUpdateInstallSettingsFailed() {
        _ui.update {
            it.copy(
                updateStage = UpdateStage.Failed(UpdateMessages.SETTINGS_LAUNCH_FAILED),
                updateDismissed = false,
            )
        }
    }

    fun onUpdateInstallPermissionMissing() {
        autoSettingsOnForeground = false
        pendingAutoLaunchOnForeground = false
        _ui.update {
            it.copy(
                updateStage = UpdateStage.WaitingInstallPermission,
                updateDismissed = false,
            )
        }
    }

    /** 系统安装器已成功拉起：消费完事件并关闭更新弹窗；APK 文件保留供安装器异步读取。 */
    fun onUpdateInstallerLaunched() {
        clearUpdateInstallMemory()
        _ui.update {
            it.copy(
                updateStage = UpdateStage.Idle,
                updateHostEvent = null,
                updateDismissed = true,
            )
        }
    }

    /** 拉起安装器失败：保留弹窗与 APK 文件，显示原因和重试入口。 */
    fun onUpdateInstallerLaunchFailed() {
        pendingAutoLaunchOnForeground = false
        _ui.update {
            it.copy(
                updateStage = UpdateStage.Failed(UpdateMessages.INSTALL_LAUNCH_FAILED),
                updateDismissed = false,
            )
        }
    }

    private fun startInstallAfterVerification(info: UpdateInfo, channel: UpdateChannel) {
        if (_ui.value.updateChannel != channel || _ui.value.updateInfo?.version != info.version) return
        val path = verifiedApkPath ?: return
        if (app.packageManager.canRequestPackageInstalls()) {
            _ui.update { it.copy(updateStage = UpdateStage.PendingInstall) }
            if (isHostForeground) {
                emitLaunchInstallerEvent(path)
            } else {
                // 应用在后台：标记为待安装，等回到前台再拉起，不在后台启动 Activity
                pendingAutoLaunchOnForeground = true
            }
        } else {
            _ui.update { it.copy(updateStage = UpdateStage.WaitingInstallPermission) }
            autoSettingsOnForeground = true
            if (isHostForeground) emitOpenSettingsEvent()
        }
    }

    private fun emitOpenSettingsEvent() {
        if (!isHostForeground) return
        autoSettingsOnForeground = false
        val event = UpdateHostEvent(
            id = ++updateEventSeq,
            type = UpdateHostEvent.Type.OPEN_INSTALL_SETTINGS,
        )
        _ui.update { it.copy(updateHostEvent = event) }
    }

    private fun emitLaunchInstallerEvent(path: String) {
        if (!isHostForeground) {
            pendingAutoLaunchOnForeground = true
            return
        }
        pendingAutoLaunchOnForeground = false
        val event = UpdateHostEvent(
            id = ++updateEventSeq,
            type = UpdateHostEvent.Type.LAUNCH_INSTALLER,
            apkPath = path,
        )
        _ui.update { it.copy(updateHostEvent = event) }
    }

    /** 只清内存引用与自动拉起标志；绝不动已下载好的 .apk 文件。 */
    private fun clearUpdateInstallMemory() {
        verifiedApkPath = null
        pendingAutoLaunchOnForeground = false
        autoSettingsOnForeground = false
    }
}
