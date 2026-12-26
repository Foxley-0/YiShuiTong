package com.life798.mini.hellobike.core

import android.app.Application
import com.life798.mini.hellobike.cards.HellobikeCardsController
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.life798.mini.core.AppLog
import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.net.HellobikeApiFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class HellobikeUiState(
    val restoring: Boolean = true, val connectedPhone: String = "", val accountBusy: Boolean = false, val accountError: String? = null,
    val recoveryRequired: Boolean = false, val restoreFailed: Boolean = false,
    val loginVisible: Boolean = false, val changingAccount: Boolean = false, val phone: String = "", val code: String = "",
    val sendingCode: Boolean = false, val loggingIn: Boolean = false, val codeSeconds: Int = 0, val loginError: String? = null,
    val sliderVerification: Boolean = false, val loginOfficialRequired: Boolean = false,
    val slider: HellobikeSlider? = null, val sliderLoading: Boolean = false, val sliderOffset: Int = 0,
    val region: HellobikeRegion? = null, val locating: Boolean = false,
    val locationError: String? = null, val locationPermissionRequest: Long? = null,
    val locationPermissionRequired: Boolean = false, val locationPermissionBlocked: Boolean = false,
    val locationDisabled: Boolean = false, val locationDisabledDialog: Boolean = false,
    val scannedBikeNo: String? = null, val precheck: HellobikePrecheck? = null, val loadingDevice: Boolean = false,
    val sessions: List<HellobikeSession> = emptyList(), val selectedSessionId: String? = null, val confirmedSessions: Set<String> = emptySet(),
    val closeProof: HellobikeCloseProof? = null, val busy: Boolean = false, val error: String? = null, val officialRequired: Boolean = false,
    val temporaryLockProof: HellobikeTemporaryLockProof? = null, val checkingTemporaryLock: Boolean = false,
    val paymentVisible: Boolean = false, val paymentLoading: Boolean = false, val payDetail: HellobikePayDetail? = null,
    val payOptions: List<HellobikePayOption> = emptyList(), val paymentFeedback: LifePaymentFeedback? = null,
    val paymentNotice: String? = null,
    val paymentLaunch: LifePaymentLaunch? = null, val paymentInFlight: Boolean = false,
    val paymentMethod: String? = null,
    val paymentRestorePending: Boolean = false,
    val sessionErrors: Map<String, String> = emptyMap(),
    val authExpired: Boolean = false,
    val cardAccess: HellobikeRideCardState? = null,
    val cardExpireSecond: Long? = null,
    val checkingCard: Boolean = false,
    val inspected: HellobikePrecheck? = null,
    val cardAccessError: String? = null,
) {
    override fun toString() = "HellobikeUiState([redacted])"
    val connected: Boolean get() = connectedPhone.isNotBlank()
    val session: HellobikeSession? get() = sessions.firstOrNull { it.sessionId == selectedSessionId }
    val canShowPayment: Boolean get() = session?.let { ride ->
        ride.phase == HellobikePhase.Ended && ride.settlement == HellobikeSettlement.Pending && ride.paymentAttempt == null &&
            payDetail?.let { it.rideGuid == ride.rideGuid && it.payable } == true
    } == true
}

internal val HellobikePayDetail.payable: Boolean
    get() = settlement == HellobikeSettlement.Pending && unsupported == null && orders.isNotEmpty()

/** Platform state stays separate; accounts, transport, payment bridges and presentation use shared app facilities. */
class HellobikeViewModel(
    app: Application,
    savedState: SavedStateHandle,
    simulation: HellobikeService? = null,
) : ViewModel() {
    private val api = simulation ?: com.life798.mini.hellobike.VirtualBikeSupport.createService(app)
        ?: HellobikeApiFactory.create(app)
    private val store = HellobikeAccountStore(
        HellobikeSecureStore(app, com.life798.mini.hellobike.VirtualBikeSupport.accountStoreName()),
        HellobikeKeyStoreOwnerTag(app))
    private val location = simulation as? HellobikeLocationService ?: HellobikeLocation(app)
    private val io = Dispatchers.IO
    private val now = ::currentTimeMillis
    private val elapsed = ::monotonicMillis
    private var initialized = false
    private var freshScanPending = false
    private var lastCardCheckAuto = true
    private val dismissedRideGuids = mutableSetOf<String>()
    private val dismissedSessionIds = mutableSetOf<String>()
    private var preview = true
    private val mutable = MutableStateFlow(HellobikeUiState())
    val state = mutable.asStateFlow()
    private var pendingOverlay: LifeOverlaySavedState? = null
    private var restoreSlider = false
    private val overlays = LifeOverlayRestoration(savedState) {
        LifeOverlaySavedState(state.value.loginVisible, state.value.changingAccount, state.value.phone,
            state.value.sliderVerification, pendingOverlay?.payment == true || state.value.paymentVisible,
            pendingOverlay?.session ?: state.value.selectedSessionId, device = state.value.scannedBikeNo,
            method = state.value.paymentMethod)
    }
    internal fun bindPresentation(campus: String, preview: Boolean, generation: Long) {
        if (state.value.restoring || state.value.restoreFailed) return
        val restored = overlays.bind(campus, restorationOwner, preview, generation) {
            pendingOverlay = null; restoreSlider = false; dismissLogin(); dismissPayment(); mutable.update { it.copy(paymentMethod = null) }
        } ?: return
        loginGuid = randomUuid(); challenge = null
        mutable.update { it.copy(loginVisible = restored.login, changingAccount = restored.changing, phone = restored.phone,
            code = "", sliderVerification = restored.verification && restored.login, slider = null, sliderOffset = 0,
            paymentMethod = restored.method, paymentRestorePending = restored.payment) }
        if (state.value.scannedBikeNo == null && state.value.session == null) {
            val previous = restored.session?.takeIf { id -> state.value.sessions.any { it.sessionId == id } }
            if (previous != null) openSession(previous)
            else restored.device?.takeIf(HellobikeDeviceCode::validIdentifier)?.let { openDevice(it, freshScan = false) }
        }
        restoreSlider = restored.login && restored.verification
        pendingOverlay = restored.takeIf { it.payment }
    }
    internal fun resumePresentation(active: Boolean, online: Boolean, paymentPage: Boolean) {
        if (!active || !online || state.value.restoring) return
        if (restoreSlider && foreground) { restoreSlider = false; refreshSlider() }
        val restored = pendingOverlay ?: return
        if (paymentPage && restored.session != null && state.value.selectedSessionId == restored.session && foreground) {
            pendingOverlay = null; mutable.update { it.copy(paymentRestorePending = false) }; showPayment()
        }
    }
    internal fun selectPaymentMethod(method: String?) { mutable.update { it.copy(paymentMethod = method) } }
    private var account: HellobikeAccount? = null
    private var ownerGuid = ""
    internal val restorationOwner: String? get() = ownerGuid.takeIf(String::isNotBlank)
    // Client identifiers come from a successful login and belong to that account only.
    private fun loginClientId(phone: String): String = account?.takeIf { it.phone == phone }?.clientId.orEmpty()
    private var foreground = false
    private var visible = false
    internal val cards = HellobikeCardsController(viewModelScope, api, store, io, { account }, { state.value.region }, location,
        { !preview && !state.value.restoring && !state.value.accountBusy && !state.value.busy && !state.value.loggingIn && !state.value.paymentInFlight },
        { _, _ -> }, now, { requirePermission(LocationAction.Cards, openSettings = state.value.locationPermissionBlocked) },
        { state.value.authExpired }, { e, owner, trigger -> resolveAuthFailure(e, owner, trigger) })
    private var deviceGeneration = 0L
    private var deviceSelection = 0L
    private var authGeneration = 0L
    private var pendingBike: String? = null
    private var challenge: String? = null
    private var loginGuid = ""
    private var permissionCounter = 0L
    private var permissionClaimed: Long? = null
    private var locationSettingsPending = false
    private var locationSettingsRequested = false
    // 一次性标记：同一轮「系统定位关闭」只自动弹一次弹窗，定位恢复或重新扫码后复位。
    private var locationDisabledPrompted = false
    private var locationProbe: Job? = null
    private enum class LocationAction { Prepare, ConfirmUnlock, Close, Cards, TemporaryLock, Resume }
    private var deviceLocationAction: LocationAction? = null
    private var pendingLocationAction: LocationAction? = null
    private data class LocationPermissionOwner(val account: HellobikeAccount, val selection: Long, val bikeNo: String?, val sessionId: String?)
    private var locationPermissionOwner: LocationPermissionOwner? = null
    private val persistence = Mutex()
    private val paymentQueries = Mutex()
    private val pendingScanRecords = mutableMapOf<String, Pair<HellobikeAccount, HellobikeSession>>()
    private val errors = mutableMapOf<String, String>()
    private var restoreTask: Job? = null
    private var authTask: Job? = null
    private var timerTask: Job? = null
    private var deviceTask: Job? = null
    private var commandTask: Job? = null
    private var recoveryTask: Job? = null
    private var pollTask: Job? = null
    private var accountTask: Job? = null
    private var paymentCounter = 0L
    private data class PaymentOwner(val account: HellobikeAccount, val sessionId: String, val requestId: Long)
    private var launchedPayment: PaymentOwner? = null
    private val authReconciler = HellobikeAuthReconciler(viewModelScope, { owner -> api.accountCheck(owner) },
        { owner, trigger -> markAuthExpired(owner, trigger) },
        { event -> AppLog.w("hellobike-session-verify", event) })
    private val verifier = LifeAccountVerifier(viewModelScope, now, { account }, { owner: HellobikeAccount ->
        when (api.accountCheck(owner)) {
            HellobikeAuthCheck.Valid -> AppLog.w("hellobike-session-verify", "verified")
            HellobikeAuthCheck.Invalid -> throw HellobikeException("哈啰账号登录已失效，请重新登录",
                loginExpired = true, rejected = true, authSignal = HellobikeAuthSignal.Biz103,
                action = "user.ride.bikeCheck")
            HellobikeAuthCheck.Indeterminate -> throw HellobikeException("暂时无法校验哈啰登录状态，请稍后重试",
                action = "user.ride.bikeCheck")
        }
    }, { _, owner -> markAuthExpired(owner, "verifier") }, {
        AppLog.w("hellobike-session-verify", "pending")
        "暂时无法校验哈啰登录状态，请稍后重试"
    })
    val accountConnection = verifier.state

    // The activity's accepted preview mode is known before any account storage is read.
    fun initialize(preview: Boolean) {
        if (initialized) return
        initialized = true
        this.preview = preview
        if (preview) mutable.value = HellobikeUiState(restoring = false) else restoreAccount()
    }

    fun retryRestore() {
        if (!preview && state.value.restoreFailed && !state.value.accountBusy && restoreTask?.isActive != true) {
            restoreAccount()
        }
    }

    private fun restoreAccount() {
        mutable.update { it.copy(restoring = true, restoreFailed = false, accountError = null) }
        restoreTask = viewModelScope.launch {
            try {
                val saved = withContext(io) { store.load() }
                account = saved.account
                ownerGuid = saved.ownerGuid
                verifier.restored(saved.account?.maskedPhone ?: saved.maskedPhone)
                if (saved.account == null && saved.ownerGuid.isNotBlank()) verifier.expired()
                mutable.update { it.copy(connectedPhone = saved.account?.maskedPhone.orEmpty(), sessions = saved.sessions,
                    region = saved.region, recoveryRequired = saved.recoveryRequired, restoring = false) }
                cards.bind(saved.account?.let { saved.cardPurchases[it.userGuid] })
                AppLog.w("hellobike-session-restore", "connected=${saved.account != null}")
                if (saved.sessions.isNotEmpty()) {
                    AppLog.w("hellobike-order-restore", "pending=${saved.sessions.count { !it.dismissible }}")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // A locked keystore or temporarily unavailable file is not an empty account.
                AppLog.w("hellobike-session-restore", "read_failed")
                mutable.update { it.copy(restoring = false, restoreFailed = true, accountError = failure(e)) }
                return@launch
            }
            cards.resumePendingPayment()
            resume()
            if (visible && account != null && !mutable.value.authExpired) pendingBike?.let { prepareBike(it, autoVehicleCheck = false) }
        }
    }
    fun checkAccount(force: Boolean = false) {
        if (foreground && !mutable.value.restoring && !mutable.value.loggingIn && !mutable.value.accountBusy &&
            recoveryTask?.isActive != true) verifier.check(force)
    }
    fun environment(active: Boolean) {
        val allowed = active && !preview
        if (foreground == allowed) return
        foreground = allowed
        cards.environment(allowed)
        if (allowed) {
            // Permission may have changed to "ask every time" while outside the app.
            if (mutable.value.locationPermissionRequest == null) mutable.update { it.copy(locationPermissionBlocked = false) }
            if (state.value.restoreFailed) retryRestore()
            else if (!state.value.authExpired) resume()
            // 回到前台：只恢复会话/刷新卡状态，不自动发起陈旧支付查询或车辆预检；受位置门禁约束。
            if (visible && mutable.value.locationPermissionRequest == null && !state.value.authExpired) retryAfterForegroundReturn()
        }
        else {
            verifier.stop(); pollTask?.cancel(); recoveryTask?.cancel(); deviceTask?.cancel(); commandTask?.cancel()
            authTask?.cancel(); authGeneration++
            if (!locationSettingsPending && permissionClaimed == null) pendingLocationAction = null
            mutable.update { it.copy(confirmedSessions = emptySet(), closeProof = null, temporaryLockProof = null, precheck = null,
                inspected = null, loadingDevice = false, locating = false, loggingIn = false, sendingCode = false, sliderLoading = false,
                locationPermissionRequest = if (locationSettingsPending || permissionClaimed != null) it.locationPermissionRequest else null, paymentLoading = false) }
        }
    }
    /** 前台恢复：无会话时只刷新骑行卡状态（不自动检查车辆/开锁）；有会话时只探测定位是否恢复。 */
    private fun retryAfterForegroundReturn() {
        val value = mutable.value
        if (!visible || value.restoring || value.busy || value.loadingDevice || value.accountBusy || value.loggingIn) return
        if (value.session == null) {
            val bikeNo = pendingBike ?: value.scannedBikeNo ?: return
            if (freshScanPending) { freshScanPending = false; prepareBike(bikeNo, autoVehicleCheck = true) }
            else prepareBike(bikeNo, autoVehicleCheck = false)
            return
        }
        if (!value.locationDisabled || locationProbe?.isActive == true) return
        locationProbe = viewModelScope.launch {
            val available = try { location.availability() } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (available && account != null && foreground && visible && mutable.value.locationDisabled) {
                locationDisabledPrompted = false
                mutable.update { it.copy(locationDisabled = false, locationDisabledDialog = false, error = null) }
            }
        }
    }
    fun dismissLocationDisabledDialog() {
        if (mutable.value.locationDisabledDialog) mutable.update { it.copy(locationDisabledDialog = false) }
    }
    /** 系统定位关闭时的一次性提示：同一轮只弹一次，关闭后主操作仍保留「打开系统定位」。 */
    private fun promptLocationDisabledOnce() {
        val prompt = !locationDisabledPrompted
        if (prompt) locationDisabledPrompted = true
        mutable.update {
            it.copy(locationDisabled = true, locationPermissionRequired = false,
                locationDisabledDialog = it.locationDisabledDialog || prompt)
        }
    }
    fun pageVisible(active: Boolean) {
        if (visible == active) return
        visible = active
        if (!active) {
            deviceGeneration++
            deviceTask?.cancel()
            commandTask?.cancel()
            mutable.update { it.copy(precheck = null, inspected = null, temporaryLockProof = null, paymentVisible = false) }
            if (pendingLocationAction != LocationAction.Cards && !locationSettingsPending && permissionClaimed == null) pendingLocationAction = null
            mutable.update { it.copy(loadingDevice = false, closeProof = null,
                locating = false, locationPermissionRequest = if (pendingLocationAction == LocationAction.Cards || locationSettingsPending || permissionClaimed != null) it.locationPermissionRequest else null) }
        } else if (!mutable.value.restoring && account != null && foreground && mutable.value.locationPermissionRequest == null &&
            !mutable.value.authExpired) {
            if (mutable.value.session != null) refreshState()
            else pendingBike?.let { bikeNo ->
                if (freshScanPending) { freshScanPending = false; prepareBike(bikeNo, autoVehicleCheck = true) }
                else prepareBike(bikeNo, autoVehicleCheck = false)
            }
        }
    }
    fun connectAccount(clearPending: Boolean = true) {
        if (preview || mutable.value.restoring || mutable.value.restoreFailed || mutable.value.accountBusy || mutable.value.busy || mutable.value.loggingIn) return
        if (clearPending) pendingBike = null
        loginGuid = randomUuid(); challenge = null
        mutable.update { it.copy(loginVisible = true, changingAccount = false, phone = "", code = "", slider = null,
            sliderVerification = false, loginOfficialRequired = false, sliderOffset = 0, loginError = null, locationError = null) }
    }
    fun manageLogin(change: Boolean = false): Boolean {
        if (preview || mutable.value.restoring || mutable.value.restoreFailed || mutable.value.accountBusy || mutable.value.busy || mutable.value.loggingIn || mutable.value.paymentInFlight || cards.occupied) return false
        connectAccount(clearPending = false)
        mutable.update { it.copy(changingAccount = change) }
        return true
    }
    fun dismissLogin() {
        restoreSlider = false
        authGeneration++; authTask?.cancel(); challenge = null; pendingLocationAction = null
        permissionClaimed = null; locationSettingsPending = false; locationSettingsRequested = false; locationPermissionOwner = null
        mutable.update { it.copy(loginVisible = false, loggingIn = false, sendingCode = false, sliderLoading = false,
            sliderVerification = false, loginOfficialRequired = false, slider = null, sliderOffset = 0, code = "", loginError = null, locating = false, locationPermissionRequest = null) }
    }
    fun phoneChanged(value: String) {
        if (mutable.value.loggingIn || mutable.value.sendingCode || mutable.value.sliderLoading) return
        val digits = value.filter { it in '0'..'9' }.take(11)
        if (mutable.value.phone == digits) return
        challenge = null
        mutable.update { it.copy(phone = digits, code = "", sliderVerification = false, loginOfficialRequired = false, slider = null, sliderOffset = 0, loginError = null) }
    }
    fun codeChanged(value: String) {
        if (!mutable.value.loggingIn) mutable.update { it.copy(code = value.filter { c -> c in '0'..'9' }.take(8), loginError = null) }
    }
    private suspend fun persistRegion(region: HellobikeRegion) {
        if (!region.valid) throw HellobikeException("所在地区无效，请重新获取位置")
        persistence.withLock {
            currentCoroutineContext().ensureActive()
            if (region != state.value.region) withContext(io) { store.saveRegion(region) }
            mutable.update { it.copy(region = region, locationError = null) }
        }
    }
    private fun requirePermission(action: LocationAction, openSettings: Boolean = false) {
        val owner = account ?: return
        if (mutable.value.locationPermissionRequest != null || !foreground ||
            (if (action == LocationAction.Cards) !cards.canRequestOrdinaryLocation else !visible)) return
        pendingLocationAction = action; permissionClaimed = null
        if (action != LocationAction.Cards) deviceLocationAction = action
        locationSettingsRequested = openSettings
        locationPermissionOwner = LocationPermissionOwner(owner, deviceSelection, mutable.value.scannedBikeNo, mutable.value.selectedSessionId)
        mutable.update { it.copy(locationPermissionRequest = ++permissionCounter) }
    }
    fun locationSettingsOpening(id: Long): Boolean {
        if (mutable.value.locationPermissionRequest != id || !locationSettingsRequested) return false
        locationSettingsPending = true
        return true
    }
    fun claimLocationPermission(id: Long): Boolean {
        if (!foreground || mutable.value.locationPermissionRequest != id || permissionClaimed == id) return false
        permissionClaimed = id; return true
    }
    fun locationPermissionReturned(id: Long, granted: Boolean, permanentlyDenied: Boolean = false) {
        if (mutable.value.locationPermissionRequest != id) return
        val owner = locationPermissionOwner; locationPermissionOwner = null
        val action = pendingLocationAction; pendingLocationAction = null; permissionClaimed = null
        locationSettingsPending = false; locationSettingsRequested = false
        mutable.update { it.copy(locationPermissionRequest = null) }
        if (action == null || owner == null || owner.account != account || when (action) {
            LocationAction.Prepare, LocationAction.ConfirmUnlock ->
                owner.selection != deviceSelection || owner.bikeNo != mutable.value.scannedBikeNo || mutable.value.session != null
            LocationAction.Close, LocationAction.TemporaryLock, LocationAction.Resume -> owner.selection != deviceSelection ||
                owner.sessionId != mutable.value.selectedSessionId || mutable.value.session?.phase != HellobikePhase.Riding
            LocationAction.Cards -> !cards.canRequestOrdinaryLocation
        }) return
        mutable.update { it.copy(locationPermissionRequest = null,
            locationPermissionRequired = if (action == LocationAction.Cards && !granted) it.locationPermissionRequired else !granted,
            locationPermissionBlocked = !granted && permanentlyDenied) }
        if (!granted) {
            if (action != LocationAction.Cards) mutable.update { it.copy(locationError =
                if (permanentlyDenied) "定位未授权，请在系统设置中允许位置访问" else "定位未授权，请允许位置访问后重试",
                error = "定位未授权，暂时无法操作车辆") }
            return
        }
        if (!foreground) return
        mutable.update { it.copy(locationError = null, error = if (action == LocationAction.Cards) it.error else null) }
        when (action) {
            LocationAction.Prepare -> if (visible) mutable.value.scannedBikeNo?.let { prepareBike(it, autoVehicleCheck = lastCardCheckAuto) }
            LocationAction.ConfirmUnlock -> if (visible) confirmUnlock()
            LocationAction.Close -> if (visible) checkClose()
            LocationAction.TemporaryLock -> if (visible) checkTemporaryLock()
            LocationAction.Resume -> if (visible) resumeRide()
            LocationAction.Cards -> cards.refresh()
        }
    }
    fun retryDeviceCheck() {
        if (mutable.value.authExpired) return
        if (mutable.value.loadingDevice || mutable.value.busy || mutable.value.accountBusy || mutable.value.locationPermissionRequest != null) return
        lastCardCheckAuto = false
        if (mutable.value.locationPermissionRequired) {
            requirePermission(deviceLocationAction ?: if (mutable.value.session?.phase == HellobikePhase.Riding) LocationAction.Close else LocationAction.Prepare,
                openSettings = mutable.value.locationPermissionBlocked)
        } else if (mutable.value.session != null) refreshState()
        else mutable.value.scannedBikeNo?.let { prepareBike(it, autoVehicleCheck = false) }
    }
    /** 条幅里的重试：只刷新骑行卡与车辆信息，不自动开锁。 */
    fun retryCardCheck() {
        if (mutable.value.authExpired || preview) return
        if (mutable.value.loadingDevice || mutable.value.busy || mutable.value.accountBusy || mutable.value.locationPermissionRequest != null) return
        val bikeNo = mutable.value.scannedBikeNo ?: pendingBike ?: return
        lastCardCheckAuto = false
        if (mutable.value.locationPermissionRequired) requirePermission(LocationAction.Prepare, openSettings = mutable.value.locationPermissionBlocked)
        else prepareBike(bikeNo, autoVehicleCheck = false)
    }
    fun sliderOffsetChanged(value: Int) {
        if (!mutable.value.sendingCode && !mutable.value.sliderLoading) mutable.update { it.copy(sliderOffset = value.coerceIn(0, it.slider?.maximum ?: 0)) }
    }
    fun cancelSlider() {
        if (mutable.value.sendingCode || mutable.value.loggingIn) return
        authGeneration++; authTask?.cancel(); challenge = null
        mutable.update { it.copy(sliderVerification = false, sliderLoading = false, slider = null,
            sliderOffset = 0, loginError = null, loginOfficialRequired = false) }
    }
    fun refreshSlider() {
        val value = mutable.value; val region = value.region
        if (!foreground || !value.loginVisible || !value.sliderVerification || value.sendingCode || value.loggingIn || value.sliderLoading) return
        val request = ++authGeneration
        mutable.update { it.copy(sliderVerification = true, sliderLoading = true, slider = null, sliderOffset = 0, loginError = null) }
        authTask = viewModelScope.launch {
            try {
                val slider = api.slider(value.phone, region, loginClientId(value.phone))
                ensureActive(); if (request != authGeneration) return@launch
                mutable.update { it.copy(slider = slider) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (request == authGeneration) mutable.update { it.copy(loginError = failure(e)) } }
            finally { if (request == authGeneration) mutable.update { it.copy(sliderLoading = false) } }
        }
    }
    fun sendCode(submitSlider: Boolean = false) {
        val value = mutable.value; val region = value.region
        if (!foreground || !value.loginVisible || value.loggingIn || value.sendingCode || value.sliderLoading || value.codeSeconds > 0) return
        if (!value.phone.matches(Regex("1[0-9]{10}"))) {
            mutable.update { it.copy(loginError = "请输入正确的手机号") }; return
        }
        if (submitSlider != value.sliderVerification || submitSlider && value.slider == null) return
        val request = ++authGeneration
        mutable.update { it.copy(sendingCode = true, loginError = null, loginOfficialRequired = false) }
        authTask = viewModelScope.launch {
            try {
                val result = api.sendCode(value.phone, region, loginClientId(value.phone), value.sliderOffset.takeIf { submitSlider }, challenge)
                ensureActive(); if (request != authGeneration) return@launch
                if (result.sliderRequired) {
                    challenge = result.challenge
                    mutable.update { it.copy(sliderVerification = true, sliderLoading = true, slider = null, sliderOffset = 0,
                        loginError = "请拖动滑块完成验证".takeIf { submitSlider }) }
                    val slider = api.slider(value.phone, region, loginClientId(value.phone))
                    ensureActive(); if (request != authGeneration) return@launch
                    mutable.update { it.copy(slider = slider) }
                } else {
                    challenge = null
                    mutable.update { it.copy(sliderVerification = false, slider = null, sliderOffset = 0, codeSeconds = 60) }
                    timerTask?.cancel()
                    timerTask = viewModelScope.launch { while (mutable.value.codeSeconds > 0) {
                        delay(1000); mutable.update { it.copy(codeSeconds = (it.codeSeconds - 1).coerceAtLeast(0)) }
                    } }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request == authGeneration) mutable.update { it.copy(loginError = failure(e), loginOfficialRequired = (e as? HellobikeException)?.officialRequired == true, sliderOffset = 0) }
            } finally { if (request == authGeneration) mutable.update { it.copy(sendingCode = false, sliderLoading = false) } }
        }
    }
    fun login() {
        val value = mutable.value; val region = value.region
        val wasExpired = value.authExpired
        if (!foreground || !value.loginVisible || value.sliderVerification || value.loggingIn || value.sendingCode || value.accountBusy || value.busy || cards.occupied) return
        if (!value.phone.matches(Regex("1[0-9]{10}")) || !value.code.matches(Regex("[0-9]{4,8}"))) {
            mutable.update { it.copy(loginError = "请输入手机号和短信验证码") }; return
        }
        val request = ++authGeneration
        mutable.update { it.copy(loggingIn = true, loginError = null, loginOfficialRequired = false) }
        authTask = viewModelScope.launch {
            try {
                val next = api.login(value.phone, value.code, region, loginClientId(value.phone), loginGuid.ifBlank { randomUuid() })
                ensureActive(); if (request != authGeneration) return@launch
                if (next.phone != value.phone || next.userGuid.isBlank() || next.token.isBlank()) {
                    throw HellobikeException("登录账户信息不一致，请重试")
                }
                // A successful response can coincide with the Activity leaving the foreground.
                // Finish this commit before accepting another credential or publishing a login.
                withContext(NonCancellable) {
                    mutable.update { it.copy(accountBusy = true) }
                    try {
                        val tasks = listOfNotNull(deviceTask, recoveryTask, pollTask)
                        tasks.forEach { it.cancel() }
                        tasks.joinAll()
                        verifier.stop()
                        cards.stopAndJoin()
                        persistence.withLock {
                            val saved = withContext(io) { store.saveAccount(next) }
                            val keepSelection = ownerGuid == next.userGuid
                            val selected = mutable.value.selectedSessionId?.takeIf { id ->
                                keepSelection && saved.sessions.any { it.sessionId == id }
                            }
                            if (value.changingAccount && !keepSelection) { pendingBike = null; freshScanPending = false }
                            resetAccountActions()
                            account = next
                            ownerGuid = next.userGuid
                            mutable.value = HellobikeUiState(
                                restoring = false, connectedPhone = next.maskedPhone, accountBusy = true,
                                sessions = saved.sessions, region = saved.region, selectedSessionId = selected,
                                scannedBikeNo = pendingBike, recoveryRequired = saved.recoveryRequired,
                                authExpired = wasExpired,
                            )
                            cards.bind(saved.cardPurchases[next.userGuid])
                            if (!wasExpired) verifier.verified(next.maskedPhone)
                            AppLog.w("hellobike-session-save", "committed")
                        }
                    } finally { mutable.update { it.copy(accountBusy = false) } }
                }
                ensureActive()
                if (wasExpired) verifyLoginSession(next)
                cards.resumePendingPayment()
                resume()
                if (visible && account == next && mutable.value.selectedSessionId == null && !mutable.value.authExpired) {
                    pendingBike?.let { bikeNo ->
                        val auto = freshScanPending
                        freshScanPending = false
                        prepareBike(bikeNo, autoVehicleCheck = auto)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is HellobikeException && e.storageFailure) {
                    AppLog.w("hellobike-session-save", "commit_failed")
                }
                if (request == authGeneration) {
                    mutable.update { it.copy(loggingIn = false, loginError = failure(e), loginOfficialRequired = (e as? HellobikeException)?.officialRequired == true) }
                    if (account != null && pollTask?.isActive != true && !mutable.value.authExpired) resume()
                }
            }
        }
    }
    /** 重登同账号后必须 bikeCheck 业务码 0 通过才清 authExpired；不自动批量查询旧支付单。 */
    private suspend fun verifyLoginSession(owner: HellobikeAccount) {
        if (account !== owner) return
        val result = authReconciler.reverify(owner, "login")
        if (account !== owner) return
        when (result) {
            HellobikeAuthCheck.Valid -> {
                mutable.update { it.copy(authExpired = false, error = null) }
                cards.clearAuthExpired()
                verifier.verified(owner.maskedPhone)
                AppLog.w("hellobike-session-verify", "login_verified")
            }
            HellobikeAuthCheck.Invalid -> markAuthExpired(owner, "login")
            HellobikeAuthCheck.Indeterminate -> AppLog.w("hellobike-session-verify", "login_pending")
        }
    }

    private fun resetAccountActions() {
        deviceGeneration++
        deviceSelection++
        timerTask?.cancel()
        loginGuid = ""
        challenge = null
        pendingOverlay = null
        restoreSlider = false
        launchedPayment = null
        errors.clear()
        dismissedSessionIds.clear()
        dismissedRideGuids.clear()
        pendingScanRecords.clear()
        resetLocationState()
        deviceLocationAction = null
        pendingLocationAction = null
        permissionClaimed = null
        locationSettingsPending = false
        locationSettingsRequested = false
        locationPermissionOwner = null
    }
    private fun resetLocationState() {
        locationDisabledPrompted = false
        locationProbe?.cancel()
        locationProbe = null
    }

    fun removeAccount(): Boolean {
        val state = mutable.value
        if (preview || state.restoring || state.restoreFailed || state.accountBusy || state.busy || state.loggingIn ||
            state.paymentInFlight || cards.occupied || state.connected && state.sessions.any { it.riding }) return false
        mutable.update { it.copy(accountBusy = true, accountError = null, loginVisible = false, paymentLaunch = null) }
        deviceGeneration++; authGeneration++; verifier.stop(); launchedPayment = null; pendingLocationAction = null
        permissionClaimed = null; locationSettingsPending = false; locationSettingsRequested = false; locationPermissionOwner = null
        val tasks = listOfNotNull(restoreTask, authTask, timerTask, deviceTask, commandTask, recoveryTask, pollTask)
        tasks.forEach { it.cancel() }
        accountTask = viewModelScope.launch {
            try {
                tasks.joinAll()
                cards.stopAndJoin()
                persistence.withLock { withContext(io) { store.removeAccount() }; account = null; ownerGuid = "" }
                pendingBike = null
                freshScanPending = false
                resetAccountActions()
                verifier.cleared()
                mutable.value = HellobikeUiState(restoring = false)
                cards.bind(null)
                AppLog.w("hellobike-session-clear", "logout")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                AppLog.w("hellobike-session-clear", "logout_failed")
                mutable.update { it.copy(accountError = failure(e)) }
            } finally {
                mutable.update { it.copy(accountBusy = false) }
                if (account != null) resume()
            }
        }
        return true
    }
    fun clearSelection() {
        if (mutable.value.busy || mutable.value.paymentInFlight) return
        deviceGeneration++
        deviceSelection++
        deviceTask?.cancel()
        pendingBike = null
        freshScanPending = false
        resetLocationState()
        mutable.update { it.copy(scannedBikeNo = null, selectedSessionId = null, precheck = null,
            closeProof = null, temporaryLockProof = null, error = null, locationError = null,
            cardAccess = null, cardExpireSecond = null, checkingCard = false, cardAccessError = null, inspected = null,
            locationPermissionRequired = false, locationDisabled = false, locationDisabledDialog = false,
            loadingDevice = false, payDetail = null, paymentFeedback = null,
            paymentVisible = false, paymentNotice = null, payOptions = emptyList()) }
    }

    fun openDevice(bikeNo: String, freshScan: Boolean = true): Boolean {
        if (!HellobikeDeviceCode.validIdentifier(bikeNo) || mutable.value.busy || mutable.value.accountBusy ||
            mutable.value.paymentInFlight || cards.occupied || mutable.value.loggingIn) return false
        pendingBike = bikeNo; freshScanPending = freshScan
        deviceSelection++; deviceGeneration++; deviceTask?.cancel()
        resetLocationState()
        deviceLocationAction = null
        mutable.update { it.copy(scannedBikeNo = bikeNo, selectedSessionId = null, precheck = null, closeProof = null,
            temporaryLockProof = null, checkingTemporaryLock = false,
            loadingDevice = false, checkingCard = false, cardAccess = null, cardExpireSecond = null,
            cardAccessError = null, inspected = null,
            locationPermissionRequired = false, locationPermissionBlocked = false,
            locationDisabled = false, locationDisabledDialog = false,
            error = null, officialRequired = false, paymentVisible = false, paymentFeedback = null, payDetail = null, payOptions = emptyList()) }
        if (!mutable.value.restoring && account != null && foreground && visible && !mutable.value.authExpired) {
            freshScanPending = false
            prepareBike(bikeNo, autoVehicleCheck = freshScan)
        }
        return true
    }
    fun openSession(id: String): Boolean {
        if (mutable.value.busy || mutable.value.accountBusy || mutable.value.paymentInFlight ||
            mutable.value.sessions.none { it.sessionId == id }) return false
        pendingBike = null; deviceSelection++; deviceGeneration++; deviceTask?.cancel()
        deviceLocationAction = null
        mutable.update { it.copy(selectedSessionId = id, scannedBikeNo = null, precheck = null, inspected = null, closeProof = null,
            temporaryLockProof = null, checkingTemporaryLock = false,
            loadingDevice = false, locationPermissionRequired = false, error = errors[id], paymentVisible = false, paymentFeedback = null,
            paymentNotice = null, payDetail = null, payOptions = emptyList()) }
        if (visible && foreground) refreshState()
        return true
    }
    private fun prepareBike(bikeNo: String, autoVehicleCheck: Boolean) {
        val owner = account ?: return
        if (!foreground || !visible || mutable.value.restoring || mutable.value.busy || mutable.value.loadingDevice ||
            mutable.value.accountBusy || mutable.value.loggingIn || mutable.value.authExpired) return
        lastCardCheckAuto = autoVehicleCheck
        val request = ++deviceGeneration
        mutable.update { it.copy(loadingDevice = true, checkingCard = true, precheck = null, inspected = null,
            closeProof = null, error = null, officialRequired = false, cardAccess = null, cardExpireSecond = null,
            cardAccessError = null) }
        deviceTask = viewModelScope.launch {
            var scanStarted = false
            var scanRecord: HellobikeSession? = null
            try {
                val point = freshPosition(); val region = operationRegion(point)
                ensureOwner(owner); if (request != deviceGeneration || !visible) return@launch
                mutable.update { it.copy(locationPermissionRequired = false, locationPermissionBlocked = false) }
                // 骑行卡只决定是否自动开锁：全分页查完普通单车卡并取最近 Active 到期秒数。
                var access: HellobikeRideCardState? = null
                var nearestExpire: Long? = null
                var cardError: String? = null
                try {
                    val nowSeconds = now() / 1000L
                    val cards = api.allOrdinaryCards(owner, region, point)
                    val info = ordinaryCardAccessInfo(cards, nowSeconds)
                    access = info.state
                    nearestExpire = info.nearestActiveExpireSecond
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    ensureOwner(owner)
                    if (request != deviceGeneration || !visible) return@launch
                    val resolution = resolveAuthFailure(e, owner, "card_access")
                    ensureOwner(owner)
                    if (request != deviceGeneration || !visible) return@launch
                    if (resolution == HellobikeAuthResolution.Expired) {
                        mutable.update { it.copy(checkingCard = false, loadingDevice = false) }
                        return@launch
                    }
                    access = HellobikeRideCardState.UnKnown
                    cardError = failure(e)
                }
                ensureOwner(owner)
                if (request != deviceGeneration || !visible) return@launch
                mutable.update { it.copy(cardAccess = access,
                    cardExpireSecond = if (access == HellobikeRideCardState.Active) nearestExpire else null,
                    checkingCard = false, cardAccessError = cardError) }
                if (access != HellobikeRideCardState.Active || !autoVehicleCheck) {
                    // 非 Active 或刷新/返回：只读 inspectBike 展示车辆计费，绝不 reserveScan/prepare/create/orderState。
                    val page = api.inspectBike(owner, bikeNo, region, point)
                    ensureOwner(owner)
                    if (request != deviceGeneration || !visible) return@launch
                    mutable.update { it.copy(inspected = page, precheck = null, loadingDevice = false) }
                    return@launch
                }
                // Active 且首次扫码：保持原 inspectBike + prepare 自动路径。
                val reserved = HellobikeSession("", bikeNo, region, HellobikePhase.Opening, now(), uncertain = true)
                scanRecord = reserved
                reserveScan(owner, reserved)
                supervisorScope {
                    val info = async { api.inspectBike(owner, bikeNo, region, point) }
                    currentCoroutineContext().ensureActive()
                    scanStarted = true
                    val prepared = api.prepare(owner, bikeNo, region, point)
                    if (prepared.serverUnlockStarted) {
                        saveSession(owner, reserved.copy(rideGuid = prepared.orderGuid, bikeNo = prepared.bikeNo,
                            priceRule = prepared.priceRule, uncertain = prepared.orderGuid.isBlank()), select = request == deviceGeneration && visible)
                    } else releaseScan(owner, reserved.sessionId)
                    ensureOwner(owner)
                    if (request != deviceGeneration || !visible) return@supervisorScope
                    mutable.update { it.copy(precheck = prepared, region = region, loadingDevice = false) }
                    if (prepared.skipConfirmation) {
                        info.cancel()
                        // Only the official canSkip response enters automatic confirmation.
                        startRide(prepared)
                        return@supervisorScope
                    }
                    try {
                        val page = info.await()
                        ensureOwner(owner)
                        if (request == deviceGeneration && visible) mutable.update { state ->
                            val merged = prepared.copy(priceRule = page.priceRule.ifBlank { prepared.priceRule },
                                notice = prepared.notice ?: page.notice)
                            state.copy(precheck = merged, inspected = page)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (request == deviceGeneration && account == owner) {
                            val resolution = resolveAuthFailure(e, owner, "inspect_page")
                            if (resolution != HellobikeAuthResolution.Expired) report(e)
                        }
                    }
                }
            } catch (e: HellobikeLocationPermissionRequired) {
                mutable.update { it.copy(locationPermissionRequired = true, error = "需要定位权限才能检查车辆", checkingCard = false) }
                requirePermission(LocationAction.Prepare)
            }
            catch (e: HellobikeLocationDisabled) {
                // freshPosition 已置 locationDisabled 与一次性弹窗；这里只补错误文案，不进入开锁流程。
                if (request == deviceGeneration && account == owner) mutable.update { it.copy(error = failure(e), checkingCard = false) }
            }
            catch (e: CancellationException) {
                scanRecord?.let { retainScanAfterFailure(owner, it.sessionId, scanStarted, select = false) }
                throw e
            }
            catch (e: Exception) {
                val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                    resolveAuthFailure(e, owner, "prepare") else HellobikeAuthResolution.NotAuth
                val uncertain = scanStarted && resolution != HellobikeAuthResolution.Expired && (e !is HellobikeException || e.rideMayHaveStarted ||
                    !e.rejected && !e.officialRequired && !e.loginExpired)
                scanRecord?.let { retainScanAfterFailure(owner, it.sessionId, uncertain, select = request == deviceGeneration && visible) }
                if (request == deviceGeneration && account == owner && resolution != HellobikeAuthResolution.Expired) report(e)
            }
            finally { if (request == deviceGeneration) mutable.update { it.copy(loadingDevice = false, checkingCard = false) } }
        }
    }

    /** 无卡/过期/未知或刷新后用户点击「确认计费并开锁」：fresh 位置 → reserveScan → prepare。 */
    fun confirmUnlock() {
        if (mutable.value.authExpired || preview) return
        val owner = account ?: return
        val value = mutable.value
        if (value.session != null) return
        if (value.restoring || value.busy || value.loadingDevice || value.accountBusy || value.loggingIn ||
            value.locating || value.paymentInFlight || value.locationPermissionRequest != null) return
        val bikeNo = value.scannedBikeNo ?: return
        val inspected = value.inspected ?: return
        if (value.precheck != null) { startRide(value.precheck); return }
        if (value.locationPermissionRequired) {
            requirePermission(LocationAction.ConfirmUnlock, openSettings = value.locationPermissionBlocked)
            return
        }
        val request = ++deviceGeneration
        mutable.update { it.copy(loadingDevice = true, precheck = null, error = null, officialRequired = false) }
        deviceTask = viewModelScope.launch {
            var scanStarted = false
            var scanRecord: HellobikeSession? = null
            try {
                val point = freshPosition(); val region = operationRegion(point)
                ensureOwner(owner); if (request != deviceGeneration || !visible) return@launch
                mutable.update { it.copy(locationPermissionRequired = false, locationPermissionBlocked = false) }
                val reserved = HellobikeSession("", bikeNo, region, HellobikePhase.Opening, now(), uncertain = true)
                scanRecord = reserved
                reserveScan(owner, reserved)
                scanStarted = true
                val prepared = api.prepare(owner, bikeNo, region, point)
                ensureOwner(owner)
                val base = mutable.value.inspected ?: inspected
                val merged = prepared.copy(priceRule = base.priceRule.ifBlank { prepared.priceRule },
                    notice = prepared.notice ?: base.notice)
                if (prepared.serverUnlockStarted) {
                    saveSession(owner, reserved.copy(rideGuid = prepared.orderGuid, bikeNo = prepared.bikeNo,
                        priceRule = merged.priceRule, uncertain = prepared.orderGuid.isBlank()),
                        select = request == deviceGeneration && visible)
                } else releaseScan(owner, reserved.sessionId)
                ensureOwner(owner)
                if (request != deviceGeneration || !visible) return@launch
                mutable.update { it.copy(precheck = merged, inspected = merged, region = region, loadingDevice = false) }
                if (prepared.serverUnlockStarted || merged.skipConfirmation) {
                    startRide(merged)
                    return@launch
                }
                // 非 skip：回填 precheck 与计费信息，等待用户再次确认后 startRide/create。
            } catch (e: HellobikeLocationPermissionRequired) {
                mutable.update { it.copy(locationPermissionRequired = true, loadingDevice = false,
                    error = "需要定位权限才能检查车辆") }
                requirePermission(LocationAction.ConfirmUnlock)
            }
            catch (e: HellobikeLocationDisabled) {
                if (request == deviceGeneration && account == owner) mutable.update { it.copy(error = failure(e), loadingDevice = false) }
            }
            catch (e: CancellationException) {
                scanRecord?.let { retainScanAfterFailure(owner, it.sessionId, scanStarted, select = false) }
                throw e
            }
            catch (e: Exception) {
                val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                    resolveAuthFailure(e, owner, "confirm_unlock") else HellobikeAuthResolution.NotAuth
                val uncertain = scanStarted && resolution != HellobikeAuthResolution.Expired && (e !is HellobikeException || e.rideMayHaveStarted ||
                    !e.rejected && !e.officialRequired && !e.loginExpired)
                scanRecord?.let { retainScanAfterFailure(owner, it.sessionId, uncertain, select = request == deviceGeneration && visible) }
                if (request == deviceGeneration && account == owner && resolution != HellobikeAuthResolution.Expired) report(e)
            }
            finally { if (request == deviceGeneration) mutable.update { it.copy(loadingDevice = false) } }
        }
    }

    fun startRide(confirmedPrecheck: HellobikePrecheck? = mutable.value.precheck) {
        val owner = account ?: return; val value = mutable.value; val precheck = value.precheck ?: return
        if (confirmedPrecheck != precheck) return
        if (!canCommand() || !precheck.fresh(elapsed())) {
            if (!precheck.fresh(elapsed())) { mutable.update { it.copy(precheck = null, error = "车辆检查数据不完整，请重新检查") } }
            return
        }
        runCommand(owner) {
            // Consume the explicit confirmation, or the official canSkip response,
            // before starting any command. A retry must not replay a create request.
            mutable.update { it.copy(precheck = null) }
            val point = if (precheck.serverUnlockStarted) precheck.position else freshPosition()
            val region = if (precheck.serverUnlockStarted) precheck.region else operationRegion(point)
            ensureOwner(owner); ensureCommandVisible()
            val prepared = precheck.copy(region = region, position = point)
            // The create operation obtains rideId in its response; a pre-ride ID is
            // not a created order. Persist a local attempt with no invented cloud ID.
            // SERVER pre-ride already published its durable scan record. Reuse its
            // local identity even when the cloud ID has not arrived yet.
            val serverRecord = mutable.value.session?.takeIf { prepared.serverUnlockStarted &&
                it.phase == HellobikePhase.Opening && it.bikeNo == prepared.bikeNo && it.rideGuid == prepared.orderGuid }
            var pending = saveSession(owner, serverRecord?.copy(region = region, priceRule = prepared.priceRule) ?: HellobikeSession(
                if (prepared.serverUnlockStarted) prepared.orderGuid else "", prepared.bikeNo, region,
                HellobikePhase.Opening, now(), priceRule = prepared.priceRule), select = true)
            ensureOwner(owner); ensureCommandVisible()
            try {
                if (!prepared.serverUnlockStarted) {
                    val rideGuid = api.create(owner, prepared, point)
                    ensureOwner(owner)
                    pending = saveSession(owner, pending.copy(rideGuid = rideGuid), select = true)
                }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { throw e }
            ensureOwner(owner)
            mutable.update { it.copy(precheck = null) }
            pollCommand(owner, pending.sessionId)
        }
    }

    fun checkClose() {
        val owner = account ?: return; val session = mutable.value.session ?: return
        if (!canCommand() || session.phase != HellobikePhase.Riding || session.temporaryAction != null || mutable.value.loadingDevice) return
        val request = ++deviceGeneration
        mutable.update { it.copy(loadingDevice = true, closeProof = null, error = null, officialRequired = false) }
        deviceTask?.cancel()
        deviceTask = viewModelScope.launch {
            try {
                if (request != deviceGeneration || mutable.value.session?.phase != HellobikePhase.Riding) return@launch
                val deadline = elapsed() + 40_000
                var continuation = false
                var automaticProof: HellobikeCloseProof? = null
                while (true) {
                    val point = freshPosition(); val region = operationRegion(point)
                    val current = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId } ?: return@launch
                    val reading = api.preClose(owner, current, point, region, poll = continuation, commit = false)
                    ensureOwner(owner); if (request != deviceGeneration || !visible) return@launch
                    if (reading.completed) { finishRide(owner, current); break }
                    if (reading.ready) {
                        saveSession(owner, current.copy(region = region))
                        val proof = HellobikeCloseProof(session.sessionId, elapsed(), region, point, reading.detail)
                        if (reading.skipConfirmation) automaticProof = proof
                        else mutable.update { it.copy(closeProof = proof) }
                        break
                    }
                    if (!reading.processing || elapsed() >= deadline) throw HellobikeException(reading.detail ?: "还车位置校验较慢，请稍后重新校验")
                    continuation = true; delay(1000)
                }
                automaticProof?.let { proof ->
                    mutable.update { it.copy(loadingDevice = false) }
                    submitClose(proof)
                }
            } catch (e: HellobikeLocationPermissionRequired) {
                mutable.update { it.copy(locationPermissionRequired = true, error = "需要定位权限才能检查还车位置") }
                requirePermission(LocationAction.Close)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request == deviceGeneration && account == owner) {
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, "check_close") else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) report(e)
                }
            }
            finally { if (request == deviceGeneration) mutable.update { it.copy(loadingDevice = false) } }
        }
    }
    fun checkTemporaryLock() {
        val owner = account ?: return; val session = mutable.value.session ?: return
        if (!canCommand() || session.phase != HellobikePhase.Riding || session.temporarilyLocked || session.temporaryAction != null) return
        val request = ++deviceGeneration
        mutable.update { it.copy(loadingDevice = true, checkingTemporaryLock = true, temporaryLockProof = null,
            closeProof = null, error = null, officialRequired = false) }
        deviceTask?.cancel()
        deviceTask = viewModelScope.launch {
            try {
                val current = mutable.value.session ?: return@launch
                if (request != deviceGeneration || current.sessionId != session.sessionId || current.phase != HellobikePhase.Riding ||
                    current.temporarilyLocked || current.temporaryAction != null) return@launch
                val point = freshPosition(); val region = operationRegion(point)
                val seconds = api.verifyTemporaryLock(owner, current, point, region)
                ensureOwner(owner)
                if (request == deviceGeneration && visible) mutable.update { it.copy(
                    temporaryLockProof = HellobikeTemporaryLockProof(current.sessionId, elapsed(), region, point, seconds)) }
            } catch (e: HellobikeLocationPermissionRequired) {
                mutable.update { it.copy(locationPermissionRequired = true, error = "需要定位权限才能临时锁车") }
                requirePermission(LocationAction.TemporaryLock)
            }             catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request == deviceGeneration && account == owner) {
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, "check_temporary_lock") else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) report(e, session.sessionId)
                }
            }
            finally { if (request == deviceGeneration) mutable.update { it.copy(loadingDevice = false, checkingTemporaryLock = false) } }
        }
    }
    fun dismissTemporaryLock() { mutable.update { it.copy(temporaryLockProof = null) } }
    fun commitTemporaryLock() {
        val proof = mutable.value.temporaryLockProof ?: return
        val session = mutable.value.session ?: return
        if (proof.sessionId != session.sessionId || session.temporarilyLocked || session.temporaryAction != null) return
        performTemporaryAction(HellobikeTemporaryAction.Lock, proof)
    }
    fun resumeRide() {
        val session = mutable.value.session ?: return
        if (!session.temporarilyLocked || session.temporaryAction != null) return
        performTemporaryAction(HellobikeTemporaryAction.Unlock)
    }
    private fun performTemporaryAction(action: HellobikeTemporaryAction, proof: HellobikeTemporaryLockProof? = null) {
        val owner = account ?: return; val session = mutable.value.session ?: return
        if (!canCommand() || session.phase != HellobikePhase.Riding || session.temporaryAction != null) return
        runCommand(owner) {
            mutable.update { it.copy(temporaryLockProof = null, closeProof = null) }
            try {
                // useTempLock submits the confirmed operation without an additional
                // riding-page request or a second eligibility decision.
                val current = mutable.value.session ?: return@runCommand
                if (current.sessionId != session.sessionId || current.phase != HellobikePhase.Riding || current.temporaryAction != null ||
                    current.temporarilyLocked != (action == HellobikeTemporaryAction.Unlock)) return@runCommand
                val point = proof?.position ?: freshPosition()
                val region = proof?.region ?: operationRegion(point)
                if (action == HellobikeTemporaryAction.Lock) {
                    if (proof?.sessionId != current.sessionId) return@runCommand
                }
                ensureOwner(owner); ensureCommandVisible()
                val pending = saveSession(owner, current.copy(region = region, temporaryAction = action, uncertain = false))
                ensureOwner(owner); ensureCommandVisible()
                // Persist before sending; interruption/retry only queries this order.
                api.temporaryLock(owner, pending, point, region, unlock = action == HellobikeTemporaryAction.Unlock)
                val deadline = elapsed() + 35_000
                while (foreground && elapsed() < deadline) {
                    delay(minOf(3000, deadline - elapsed()))
                    ensureOwner(owner)
                    if (elapsed() >= deadline) break
                    val status = try { api.temporaryLockState(owner, pending, point, region) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (e is HellobikeException && (e.loginExpired || e.officialRequired)) throw e else continue }
                    if (status == 2) { finishRide(owner, pending); return@runCommand }
                    if (status == if (action == HellobikeTemporaryAction.Lock) 1 else 0) {
                        saveSession(owner, pending.copy(temporarilyLocked = status == 1, temporaryAction = null, uncertain = false))
                        mutable.update { it.copy(confirmedSessions = it.confirmedSessions + pending.sessionId) }
                        return@runCommand
                    }
                }
                throw HellobikeException("车辆响应较慢，请查询本次${if (action == HellobikeTemporaryAction.Lock) "临时锁车" else "继续骑行"}结果")
            } catch (e: HellobikeLocationPermissionRequired) {
                mutable.update { it.copy(locationPermissionRequired = true, error = "需要定位权限才能${if (action == HellobikeTemporaryAction.Lock) "临时锁车" else "继续骑行"}") }
                requirePermission(if (action == HellobikeTemporaryAction.Lock) LocationAction.TemporaryLock else LocationAction.Resume)
            }
        }
    }
    fun dismissClose() { mutable.update { it.copy(closeProof = null) } }
    fun commitClose() {
        val proof = mutable.value.closeProof ?: return
        submitClose(proof)
    }
    private fun submitClose(proof: HellobikeCloseProof) {
        val owner = account ?: return; val session = mutable.value.session ?: return
        if (!canCommand() || session.phase != HellobikePhase.Riding || session.temporaryAction != null || proof.sessionId != session.sessionId) return
        if (!proof.fresh(elapsed())) { mutable.update { it.copy(closeProof = null, error = "还车校验数据不完整，请重新校验") }; return }
        runCommand(owner) {
            val point = freshPosition()
            val current = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId } ?: return@runCommand
            if (current.phase != HellobikePhase.Riding || current.temporaryAction != null) return@runCommand
            val region = operationRegion(point)
            val pending = saveSession(owner, current.copy(region = region, phase = HellobikePhase.Closing, uncertain = false, attemptedAtMillis = now()))
            mutable.update { it.copy(closeProof = null) }; ensureOwner(owner); ensureCommandVisible()
            // P10 explicitly continues the same operateType with poll=1 for 1101/1108.
            // A lost response is kept unknown; it does not invent a continuation.
            var result = api.preClose(owner, pending, point, region, poll = true, commit = true)
            val deadline = elapsed() + 40_000
            while (true) {
                ensureOwner(owner)
                if (result.completed) { finishRide(owner, pending); break }
                if (result.ready && !result.skipConfirmation) {
                    saveSession(owner, pending.copy(phase = HellobikePhase.Riding))
                    mutable.update { it.copy(closeProof = HellobikeCloseProof(pending.sessionId, elapsed(), region, point, result.detail)) }
                    break
                }
                if (!result.processing && !result.skipConfirmation || elapsed() >= deadline)
                    throw HellobikeException(result.detail ?: "车辆响应较慢，还车结果尚未确认，请刷新原订单")
                if (result.processing) delay(minOf(1000, deadline - elapsed()))
                if (elapsed() >= deadline) throw HellobikeException("车辆响应较慢，还车结果尚未确认，请刷新原订单")
                val nextPoint = freshPosition(); val nextRegion = operationRegion(nextPoint)
                result = api.preClose(owner, pending, nextPoint, nextRegion, poll = true, commit = true)
            }
        }
    }
    fun paymentLinkReturned() {
        if (cards.state.value.purchase?.attempt != null) cards.checkPaymentAfterReturn()
        if (mutable.value.session?.paymentAttempt != null && !mutable.value.paymentInFlight && !mutable.value.authExpired) {
            checkPayment(mutable.value.session?.sessionId ?: return, polling = false, manual = false, reason = "payment_link_return")
        }
    }

    fun refreshState() {
        val owner = account ?: return
        if (mutable.value.authExpired) return
        if (!foreground || mutable.value.restoring || mutable.value.busy || mutable.value.accountBusy || mutable.value.loadingDevice || mutable.value.paymentInFlight) return
        val session = mutable.value.session
        if (session == null) {
            if (pendingBike == null) resume() else pendingBike?.let { prepareBike(it, autoVehicleCheck = false) }
            return
        }
        val request = ++deviceGeneration
        mutable.update { it.copy(loadingDevice = true, error = null, officialRequired = false) }
        deviceTask?.cancel()
        deviceTask = viewModelScope.launch {
            try { readSession(owner, session.sessionId) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (request == deviceGeneration && account == owner) {
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, "refresh_state") else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) report(e, session.sessionId)
                }
            }
            finally { if (request == deviceGeneration) mutable.update { it.copy(loadingDevice = false) } }
        }
    }
    private fun canCommand(): Boolean = foreground && visible && !mutable.value.restoring && !mutable.value.accountBusy &&
        !mutable.value.busy && !mutable.value.loadingDevice && !mutable.value.locating && !mutable.value.loggingIn && !mutable.value.paymentInFlight && !cards.occupied && account != null && !mutable.value.authExpired
    private fun runCommand(owner: HellobikeAccount, requirePage: Boolean = true, paymentSessionId: String? = null, block: suspend () -> Unit) {
        val value = mutable.value
        if ((!canCommand() && requirePage) || !foreground || value.restoring || value.busy || value.accountBusy ||
            value.loggingIn || value.paymentInFlight || cards.occupied || commandTask?.isActive == true) return
        val previousReads = listOfNotNull(pollTask, deviceTask, recoveryTask)
        previousReads.forEach { it.cancel() }
        mutable.update { it.copy(busy = true, error = null, officialRequired = false) }
        commandTask = viewModelScope.launch {
            try { previousReads.joinAll(); ensureOwner(owner); if (requirePage) ensureCommandVisible(); block() }
            catch (e: CancellationException) {
                if (account == owner && !mutable.value.accountBusy) {
                    paymentSessionId?.let { paymentQueryIncomplete(it, "付款结果尚未确认") }
                    markUncertain(owner)
                }
                throw e
            }
            catch (e: Exception) {
                if (account == owner) {
                    markUncertain(owner)
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, if (paymentSessionId != null) "payment_command" else "command")
                    else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) {
                        paymentSessionId?.let { paymentQueryIncomplete(it, failure(e)) }
                        report(e, paymentSessionId ?: mutable.value.selectedSessionId)
                    }
                }
            } finally {
                commandTask = null
                if (account == owner) mutable.update { it.copy(busy = false, loadingDevice = false, paymentLoading = false) }
                resume(wait = true)
            }
        }
    }
    private suspend fun markUncertain(owner: HellobikeAccount) {
        val session = mutable.value.session ?: return
        if (session.phase in setOf(HellobikePhase.Opening, HellobikePhase.Closing) || session.temporaryAction != null) {
            try { saveSession(owner, session.copy(uncertain = true)) } catch (_: Exception) { /* The pre-command record remains recoverable. */ }
        }
    }
    private fun ensureCommandVisible() {
        if (!foreground || !visible) throw CancellationException("Device page left before command submission")
    }
    private suspend fun freshPosition(): HellobikePosition {
        val point = try { location.current() }
        catch (e: HellobikeLocationPermissionRequired) {
            mutable.update { it.copy(locationPermissionRequired = true, locationDisabled = false, locationDisabledDialog = false) }
            throw e
        } catch (e: HellobikeLocationDisabled) {
            promptLocationDisabledOnce()
            throw e
        }
        currentCoroutineContext().ensureActive()
        if (!point.fresh(elapsed())) throw HellobikeException("定位数据不完整，请重新获取位置")
        locationDisabledPrompted = false
        mutable.update { it.copy(locationPermissionRequired = false, locationPermissionBlocked = false,
            locationDisabled = false, locationDisabledDialog = false) }
        return point
    }
    private suspend fun operationRegion(point: HellobikePosition): HellobikeRegion {
        val region = api.region(point)
        persistRegion(region); return region
    }
    private suspend fun ensureOwner(owner: HellobikeAccount) {
        currentCoroutineContext().ensureActive()
        if (account != owner || mutable.value.accountBusy) throw CancellationException("Account changed")
    }
    private suspend fun reserveScan(owner: HellobikeAccount, session: HellobikeSession) = withContext(NonCancellable) {
        persistence.withLock {
            if (account != owner || mutable.value.accountBusy) throw CancellationException("Account changed")
            val list = sessionsWithPending(owner.userGuid, mutable.value.sessions + session)
            withContext(io) { store.saveSessions(owner.userGuid, list) }
            pendingScanRecords[session.sessionId] = owner to session
        }
    }
    private fun sessionsWithPending(ownerGuid: String, sessions: List<HellobikeSession>, exclude: String? = null): List<HellobikeSession> {
        val ids = sessions.mapTo(mutableSetOf()) { it.sessionId }
        return sessions + pendingScanRecords.values.filter { it.first.userGuid == ownerGuid && it.second.sessionId != exclude &&
            it.second.sessionId !in ids }.map { it.second }
    }
    private suspend fun releaseScan(owner: HellobikeAccount, id: String) = withContext(NonCancellable) {
        persistence.withLock {
            if (pendingScanRecords[id]?.first != owner) return@withLock
            val list = sessionsWithPending(owner.userGuid, mutable.value.sessions, exclude = id)
            if (account == owner) withContext(io) { store.saveSessions(owner.userGuid, list) }
            pendingScanRecords.remove(id)
        }
    }
    private suspend fun retainScanAfterFailure(owner: HellobikeAccount, id: String, uncertain: Boolean, select: Boolean) = withContext(NonCancellable) {
        val pending = pendingScanRecords[id]?.takeIf { it.first == owner }?.second ?: return@withContext
        try {
            if (!uncertain) releaseScan(owner, id)
            else persistence.withLock {
                if (account == owner && !mutable.value.accountBusy) {
                    // This exact record was already committed by reserveScan and kept
                    // in every intervening write. Publishing it needs no second write.
                    mutable.update { it.copy(sessions = if (it.sessions.any { s -> s.sessionId == id }) it.sessions else it.sessions + pending,
                        selectedSessionId = if (select) id else it.selectedSessionId) }
                }
                pendingScanRecords.remove(id)
            }
            // During an account switch, the already committed record remains on disk
            // for the old owner; switchAccount reloads those records after joining us.
        } catch (e: Exception) { if (account == owner && !mutable.value.accountBusy) report(e) }
    }
    /** Publish only after a successful disk commit. Non-cancellable writes keep the pending record visible on cancellation. */
    private suspend fun saveSession(owner: HellobikeAccount, session: HellobikeSession, select: Boolean = false): HellobikeSession = withContext(NonCancellable) {
        persistence.withLock {
            if (account != owner || mutable.value.accountBusy) throw CancellationException("Account changed")
            if (session.sessionId in dismissedSessionIds || session.rideGuid.isNotBlank() && session.rideGuid in dismissedRideGuids)
                return@withLock session
            val sameRide = session.rideGuid.takeIf(String::isNotBlank)?.let { guid ->
                mutable.value.sessions.firstOrNull { it.rideGuid == guid && it.sessionId != session.sessionId }
            }
            val existing = sameRide ?: mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId }
            // Do not re-encrypt an unchanged order every time the foreground poll runs.
            if (existing == session && !select && session.sessionId !in pendingScanRecords) return@withLock session
            val committed = when {
                existing?.dismissible == true && !session.dismissible -> existing
                existing?.phase == HellobikePhase.Ended && session.phase != HellobikePhase.Ended -> existing
                sameRide == null -> session
                sameRide.phase != HellobikePhase.Opening -> sameRide
                else -> session.copy(sessionId = sameRide.sessionId, startedAtMillis = sameRide.startedAtMillis,
                    attemptedAtMillis = sameRide.attemptedAtMillis, priceRule = session.priceRule.ifBlank { sameRide.priceRule })
            }
            val list = mutable.value.sessions.let { old ->
                val remaining = old.filterNot { it.sessionId == session.sessionId && it.sessionId != committed.sessionId }
                if (remaining.none { it.sessionId == committed.sessionId }) remaining + committed
                else remaining.map { if (it.sessionId == committed.sessionId) committed else it }
            }
            val stored = sessionsWithPending(owner.userGuid, list, exclude = session.sessionId)
            withContext(io) { store.saveSessions(owner.userGuid, stored) }
            pendingScanRecords.remove(session.sessionId)
            mutable.update { it.copy(sessions = list,
                selectedSessionId = if (select || it.selectedSessionId == session.sessionId) committed.sessionId else it.selectedSessionId) }
            committed
        }
    }
    fun dismissSession(id: String) {
        val owner = account ?: return
        val session = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        if (!session.canDismissRecord(errors[id]) || mutable.value.busy || mutable.value.accountBusy || mutable.value.loggingIn) return
        dismissedSessionIds.add(id)
        if (session.rideGuid.isNotBlank()) dismissedRideGuids.add(session.rideGuid)
        viewModelScope.launch {
            try { persistence.withLock {
                ensureOwner(owner)
                val list = mutable.value.sessions.filterNot { it.sessionId == id }
                val stored = sessionsWithPending(owner.userGuid, list)
                withContext(io) { store.saveSessions(owner.userGuid, stored) }
                errors.remove(id)
                if (launchedPayment?.sessionId == id) launchedPayment = null
                mutable.update { it.copy(sessions = list, selectedSessionId = it.selectedSessionId?.takeUnless { selected -> selected == id },
                    confirmedSessions = it.confirmedSessions - id, sessionErrors = errors.toMap(),
                    error = if (it.selectedSessionId == id) null else it.error,
                    closeProof = if (it.selectedSessionId == id) null else it.closeProof,
                    paymentVisible = it.paymentVisible && it.selectedSessionId != id,
                    paymentFeedback = it.paymentFeedback?.takeUnless { feedback -> feedback.sessionId == id },
                    paymentLaunch = if (it.selectedSessionId == id) null else it.paymentLaunch,
                    paymentInFlight = it.paymentInFlight && it.selectedSessionId != id) }
            } } catch (e: Exception) {
                if (account === owner) {
                    dismissedSessionIds.remove(id)
                    dismissedRideGuids.remove(session.rideGuid)
                    if (e !is CancellationException) report(e, id)
                }
                if (e is CancellationException) throw e
            }
        }
    }
    fun acknowledgeRecovery() {
        if (mutable.value.accountBusy || mutable.value.busy || !mutable.value.recoveryRequired) return
        viewModelScope.launch {
            try { persistence.withLock {
                withContext(io) { store.acknowledgeRecovery() }
                mutable.update { it.copy(recoveryRequired = false) }
            } } catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e) }
        }
    }
    private suspend fun discover(owner: HellobikeAccount, ride: HellobikeRideReading.Ride): HellobikeSession {
        if (ride.userGuid != null && ride.userGuid != owner.userGuid) throw HellobikeException("骑行记录与当前账号不匹配")
        val old = mutable.value.sessions.matchRide(ride)
        // OVER/P10 success is final for this order. Cached bikeCheck responses on resume
        // cannot resurrect a ride or discard its already persisted payment state.
        if (old?.phase == HellobikePhase.Ended) return old
        // A server-discovered ride can be recovered before this installation has a location.
        val region = old?.region ?: mutable.value.region
        val session = old?.copy(rideGuid = ride.rideGuid.ifBlank { old.rideGuid }) ?: HellobikeSession(ride.rideGuid, ride.bikeNo, region, HellobikePhase.Riding, now(),
            startedAtMillis = ride.seconds?.let { now() - it * 1000 })
        if (session.phase == HellobikePhase.Opening) {
            if (old?.rideGuid.isNullOrBlank()) saveSession(owner, session)
            return readOpening(owner, session)
        }
        val updated = saveSession(owner, session.withRideStatus(ride, now()))
        mutable.update { it.copy(confirmedSessions = it.confirmedSessions + updated.sessionId) }
        return updated
    }
    private suspend fun readSession(owner: HellobikeAccount, id: String) {
        val before = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        if (before.phase == HellobikePhase.Opening) { readOpening(owner, before); return }
        if (before.phase == HellobikePhase.Ended) {
            if (before.paymentAttempt != null && !before.dismissible) {
                // 陈旧支付单不自动轮询：启动/回前台/登录后不批量 queryPayment，
                // 仅支付 App 返回、打开收银台或手动查询才触发一次。
                if (before.paymentAttempt.queryBlocked && mutable.value.selectedSessionId == id)
                    feedback(id, RechargePhase.TimedOut, detail = "支付结果暂未确认，请稍后点击查询")
            } else {
                val detail = readSettlement(owner, id)
                val selected = mutable.value
                if (detail?.payable == true && visible && selected.paymentVisible &&
                    selected.selectedSessionId == id && selected.payOptions.isEmpty()) loadPaymentOptions(owner, before, detail)
            }
            return
        }
        // Query the submitted order even while ride discovery still returns a cached active ride.
        if (before.phase == HellobikePhase.Closing && before.rideGuid.isNotBlank()) {
            val ended = try { api.orderEnded(owner, before.rideGuid) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is HellobikeException && (e.loginExpired || e.officialRequired)) throw e
                false
            }
            ensureOwner(owner)
            if (ended) { finishRide(owner, before); return }
        }
        val reading = api.ridingInfo(owner); ensureOwner(owner)
        val current = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        when (reading) {
            HellobikeRideReading.NoRide -> {
                if (current.rideGuid.isNotBlank() && api.orderEnded(owner, current.rideGuid)) { finishRide(owner, current); return }
                mutable.update { it.copy(confirmedSessions = it.confirmedSessions - id) }
                throw HellobikeException("本笔骑行结果尚未确认，请刷新原订单并在哈啰核对")
            }
            is HellobikeRideReading.Ride -> {
                if (reading.status == 2) {
                    if (current.rideGuid.isNotBlank() && reading.rideGuid == current.rideGuid) finishRide(owner, current)
                    return
                }
                if (!current.matchesRide(reading)) {
                    // Another ride may have started elsewhere. Reconcile the original
                    // by its own ID, preserving any pending settlement and timestamps.
                    discover(owner, reading)
                    mutable.update { it.copy(confirmedSessions = it.confirmedSessions - id) }
                    if (current.rideGuid.isNotBlank() && api.orderEnded(owner, current.rideGuid)) {
                        ensureOwner(owner)
                        finishRide(owner, current)
                    }
                    return
                }
                saveSession(owner, current.withRideStatus(reading, now()))
                mutable.update { it.copy(confirmedSessions = it.confirmedSessions + id) }
            }
        }
        ensureOwner(owner); errors.remove(id)
        mutable.update { it.copy(sessionErrors = errors.toMap(), error = if (it.selectedSessionId == id) null else it.error) }
    }
    private suspend fun readOpening(owner: HellobikeAccount, before: HellobikeSession,
        supplied: HellobikeOrderReading? = null): HellobikeSession {
        val identified = before
        if (identified.phase == HellobikePhase.Ended) return identified
        if (identified.unlockConfirmed && identified.rideGuid.isBlank()) return readConfirmedRiding(owner, identified)
        val reading = supplied ?: api.orderState(owner, identified.rideGuid)
        ensureOwner(owner)
        val current = mutable.value.sessions.firstOrNull { it.sessionId == identified.sessionId } ?: return identified
        if (current.phase == HellobikePhase.Ended) return current
        if (reading.ended && current.rideGuid.isNotBlank()) {
            finishRide(owner, current)
            return mutable.value.sessions.firstOrNull { it.sessionId == current.sessionId } ?: current
        }
        // The official success callback opens the riding page; that page then reads
        // user.tw.ride.check. This is reached only after a confirmed unlock result,
        // never as a substitute for a missing pre-ride/create ID or a failed command.
        val updated = if (reading.unlocked && current.rideGuid.isBlank()) {
            val confirmed = saveSession(owner, current.copy(unlockConfirmed = true, uncertain = false))
            return readConfirmedRiding(owner, confirmed)
        } else if (reading.unlocked) current.copy(phase = HellobikePhase.Riding,
            uncertain = false, startedAtMillis = current.startedAtMillis ?: now(), unlockConfirmed = true)
        else current.copy(phase = HellobikePhase.Opening, uncertain = !reading.opening)
        saveSession(owner, updated)
        val detail = reading.detail.takeUnless { reading.unlocked || reading.ended }
        if (detail == null) errors.remove(updated.sessionId) else errors[updated.sessionId] = detail
        mutable.update { it.copy(
            sessionErrors = errors.toMap(),
            confirmedSessions = if (reading.unlocked) it.confirmedSessions + updated.sessionId else it.confirmedSessions - updated.sessionId,
            error = if (it.selectedSessionId == updated.sessionId) detail else it.error,
            officialRequired = if (it.selectedSessionId == updated.sessionId) false else it.officialRequired) }
        return updated
    }
    private suspend fun readConfirmedRiding(owner: HellobikeAccount, confirmed: HellobikeSession): HellobikeSession {
        val ride = api.ridingInfo(owner); ensureOwner(owner)
        if (ride !is HellobikeRideReading.Ride || ride.status == 2 || !confirmed.matchesRide(ride)) return confirmed
        val updated = saveSession(owner, confirmed.withRideStatus(ride, now()))
        errors.remove(updated.sessionId)
        mutable.update { it.copy(confirmedSessions = it.confirmedSessions + updated.sessionId, sessionErrors = errors.toMap(),
            error = if (it.selectedSessionId == updated.sessionId) null else it.error) }
        return updated
    }
    private suspend fun finishRide(owner: HellobikeAccount, session: HellobikeSession) {
        // Persist P10 success / the original order's OVER status before querying billing.
        // A missing or late bill must never keep a confirmed return in Closing.
        saveSession(owner, session.copy(phase = HellobikePhase.Ended, endedAtMillis = session.endedAtMillis ?: now(), uncertain = false,
            temporarilyLocked = false, temporaryAction = null))
        errors.remove(session.sessionId)
        mutable.update { it.copy(confirmedSessions = it.confirmedSessions - session.sessionId, closeProof = null,
            temporaryLockProof = null,
            locationPermissionRequired = if (it.selectedSessionId == session.sessionId) false else it.locationPermissionRequired,
            sessionErrors = errors.toMap(), error = if (it.selectedSessionId == session.sessionId) null else it.error, officialRequired = false) }
        readSettlement(owner, session.sessionId)
    }
    private suspend fun readSettlement(owner: HellobikeAccount, id: String, checkTrade: Boolean = true,
        waitForBill: Boolean = false): HellobikePayDetail? {
        val session = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return null
        if (session.phase != HellobikePhase.Ended || session.dismissible) return null
        val knownBill = session.tradeId.isNotBlank() && session.settlement == HellobikeSettlement.Pending
        if (checkTrade && !knownBill && !awaitPaymentBill(owner, session, waitForBill)) return null
        val detail = api.payDetail(owner, session); ensureOwner(owner)
        if (detail.rideGuid != session.rideGuid) throw HellobikeException("费用记录与本笔骑行不一致")
        val current = mutable.value.sessions.firstOrNull { it.sessionId == id && !it.dismissible } ?: return null
        if (current.paymentAttempt != session.paymentAttempt || current.tradeId != session.tradeId) return null
        val attempt = current.paymentAttempt
        val settlement = when {
            detail.settlement in setOf(HellobikeSettlement.Paid, HellobikeSettlement.Closed) -> detail.settlement
            attempt?.confirmedGuids?.isNotEmpty() == true -> HellobikeSettlement.Unknown
            attempt != null -> HellobikeSettlement.Paying
            else -> detail.settlement
        }
        val saved = saveSession(owner, current.copy(settlement = settlement, amount = detail.amount ?: current.amount,
            tradeId = detail.tradeId.ifBlank { current.tradeId }))
        if (saved.settlement != settlement) return null
        if (detail.unsupported != null) errors[id] = detail.unsupported
        else if (detail.settlement != HellobikeSettlement.Unknown) errors.remove(id)
        mutable.update { it.copy(sessionErrors = errors.toMap(), error = if (it.selectedSessionId == id) errors[id] else it.error) }
        if (detail.settlement == HellobikeSettlement.Paid) feedback(id, RechargePhase.Paid)
        if (detail.settlement == HellobikeSettlement.Closed) feedback(id, RechargePhase.Failed, detail = "订单已关闭，请在哈啰查看费用记录")
        if (mutable.value.selectedSessionId == id) mutable.update { it.copy(payDetail = detail,
            payOptions = if (it.payDetail == detail) it.payOptions else emptyList(),
            paymentVisible = it.paymentVisible && (!saved.dismissible || saved.settled && attempt != null),
            paymentNotice = it.paymentNotice.takeUnless { saved.dismissible },
            officialRequired = detail.unsupported != null || detail.settlement == HellobikeSettlement.Closed) }
        return detail
    }
    private suspend fun awaitPaymentBill(owner: HellobikeAccount, session: HellobikeSession, waitForBill: Boolean): Boolean {
        val reads = if (waitForBill) 20 else 1
        repeat(reads) { index ->
            if (index > 0) {
                delay(2000)
                if (!visible || !mutable.value.paymentVisible || mutable.value.selectedSessionId != session.sessionId) return false
            }
            ensureOwner(owner)
            val status = api.paymentTradeStatus(owner, session); ensureOwner(owner)
            if (status == HellobikeTradeStatus.Ready) return true
            if (index == 0) {
                val current = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId && !it.dismissible }
                if (current == null || current.tradeId != session.tradeId || current.paymentAttempt != session.paymentAttempt) return false
                if (current.paymentAttempt == null && current.settlement != HellobikeSettlement.Unknown)
                    saveSession(owner, current.copy(settlement = HellobikeSettlement.Unknown))
                if (mutable.value.selectedSessionId == session.sessionId) mutable.update { it.copy(payDetail = null, payOptions = emptyList()) }
            }
            if (status != HellobikeTradeStatus.Preparing) throw HellobikeException("暂未取得骑行费用状态")
        }
        return false
    }
    private suspend fun pollCommand(owner: HellobikeAccount, id: String) {
        val opening = mutable.value.sessions.firstOrNull { it.sessionId == id }?.phase == HellobikePhase.Opening
        val deadline = elapsed() + if (opening) 35_000 else 20_000
        while (foreground && elapsed() < deadline) {
            ensureOwner(owner)
            val before = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
            if (before.phase == HellobikePhase.Ended) return
            var interval = if (opening) 1000L else 1800L
            if (opening) {
                val reading = try { api.orderState(owner, before.rideGuid) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is HellobikeException && e.loginExpired) throw e
                    // checkOrderStatus's catch does not schedule another request;
                    // the existing 35-second progress timer then expires.
                    delay((deadline - elapsed()).coerceAtLeast(0))
                    throw HellobikeException("车辆响应较慢，结果尚未确认，请刷新原订单")
                }
                readOpening(owner, before, reading)
                if (reading.lockStuck) interval = 2000L
                if (reading.unlocked) return
            } else readSession(owner, id)
            val current = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
            if (current.phase == HellobikePhase.Riding || current.phase == HellobikePhase.Ended) return
            delay(minOf(interval, (deadline - elapsed()).coerceAtLeast(0)))
        }
        throw HellobikeException("车辆响应较慢，结果尚未确认，请刷新原订单")
    }
    private fun resume(wait: Boolean = false) {
        val owner = account ?: return
        if (!foreground || mutable.value.restoring || mutable.value.accountBusy || mutable.value.busy || mutable.value.loggingIn ||
            mutable.value.authExpired) return
        if (recoveryTask?.isActive == true) return
        if (wait) {
            startPolling(owner)
            return
        }
        pollTask?.cancel()
        recoveryTask = viewModelScope.launch {
            try {
                // bikeCheck verifies the credentials and discovers the current ride in one call.
                val order = try {
                    val result = api.checkRide(owner)
                    ensureOwner(owner)
                    if (!mutable.value.authExpired) {
                        verifier.verified(owner.maskedPhone)
                        AppLog.w("hellobike-session-verify", "verified")
                    }
                    result
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    ensureOwner(owner)
                    if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) throw e
                    verifier.failed("暂时无法校验哈啰登录状态，请稍后重试")
                    AppLog.w("hellobike-session-verify", "pending")
                    null
                }
                // Check persisted orders independently. A discovery failure cannot discard
                // the only chance to reconcile an interrupted return or payment on resume.
                val local = mutable.value.sessions
                if (order is HellobikeRideReading.Ride && local.matchRide(order) == null &&
                    order.rideGuid !in dismissedRideGuids) {
                    try {
                        val reading = api.ridingInfo(owner)
                        ensureOwner(owner)
                        if (reading is HellobikeRideReading.Ride && reading.status != 2 && reading.rideGuid !in dismissedRideGuids) {
                            discover(owner, reading)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ensureOwner(owner)
                        if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) throw e
                        report(e)
                    }
                }
                refreshPendingOrders(owner, local)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (account === owner) {
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, "resume") else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) report(e)
                }
            } finally {
                if (isActive && !mutable.value.authExpired) startPolling(owner)
            }
        }
    }

    private suspend fun refreshPendingOrders(owner: HellobikeAccount, sessions: List<HellobikeSession>) {
        for (session in sessions) {
            if (session.dismissible) continue
            if (mutable.value.authExpired) return
            ensureOwner(owner)
            try { readSession(owner, session.sessionId) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureOwner(owner)
                val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                    resolveAuthFailure(e, owner, "pending_orders") else HellobikeAuthResolution.NotAuth
                if (resolution != HellobikeAuthResolution.Expired) report(e, session.sessionId)
            }
        }
    }

    private fun startPolling(owner: HellobikeAccount) {
        if (!foreground || account != owner || mutable.value.authExpired || mutable.value.accountBusy || mutable.value.busy || pollTask?.isActive == true ||
            mutable.value.sessions.none { !it.dismissible }) return
        pollTask = viewModelScope.launch {
            delay(6000)
            while (isActive && foreground && account == owner && !mutable.value.authExpired && mutable.value.sessions.any { !it.dismissible }) {
                if (!mutable.value.busy && !mutable.value.loadingDevice && !mutable.value.paymentInFlight) {
                    refreshPendingOrders(owner, mutable.value.sessions)
                }
                delay(if (mutable.value.sessions.any { it.riding }) 6000 else 15_000)
            }
        }
    }
    fun showPayment() {
        val owner = account ?: return; val session = mutable.value.session ?: return
        if (mutable.value.authExpired) return
        if (!canCommand() || session.phase != HellobikePhase.Ended || session.dismissible) return
        if (session.paymentAttempt != null) {
            mutable.update { it.copy(paymentVisible = true, paymentLoading = false, payOptions = emptyList(), error = null) }
            checkPayment(session.sessionId, polling = false, manual = false, reason = "cashier_open")
            return
        }
        mutable.update { it.copy(paymentVisible = true, paymentLoading = true, payOptions = emptyList(), error = null,
            paymentFeedback = null) }
        runCommand(owner, paymentSessionId = session.sessionId) {
            if (mutable.value.session?.paymentAttempt != null) {
                queryPayment(owner, session.sessionId, polling = false, manual = false, reason = "cashier_open"); return@runCommand
            }
            mutable.update { it.copy(paymentFeedback = null) }
            val checkout = mutable.value
            val detail = if (checkout.canShowPayment) checkout.payDetail
                else readSettlement(owner, session.sessionId, waitForBill = true)
            when (paymentDetailDecision(detail)) {
                PaymentDetailDecision.Reset -> {
                    // 无可核对账单（如有卡 0 元 / WAIT_PAY）时复位，避免空收银台停在加载中。
                    resetEmptyPayment(session.sessionId)
                    return@runCommand
                }
                PaymentDetailDecision.Official -> throw HellobikeException(
                    detail?.unsupported ?: "需要在哈啰处理", officialRequired = true)
                PaymentDetailDecision.Load -> Unit
            }
            val current = mutable.value.session ?: return@runCommand
            loadPaymentOptions(owner, current, detail!!)
        }
    }
    /** 支付结果页/设备页手动「查询支付结果」：绕过 queryBlocked 与失败退避，一次点击最多查询一轮。 */
    fun queryPaymentManually() {
        val session = mutable.value.session ?: return
        if (session.phase != HellobikePhase.Ended || session.paymentAttempt == null) return
        checkPayment(session.sessionId, polling = false, manual = true, reason = "manual")
    }
    /** 没有 paymentAttempt 且无账单/不可支付时只复位收银台状态，不改变 payable/canShowPayment 语义。 */
    private fun resetEmptyPayment(sessionId: String) {
        if (mutable.value.selectedSessionId != sessionId) return
        mutable.update { it.copy(paymentVisible = false, paymentLoading = false, paymentFeedback = null) }
    }
    private suspend fun loadPaymentOptions(owner: HellobikeAccount, session: HellobikeSession, detail: HellobikePayDetail) {
        val options = api.payChannels(owner, session, detail); ensureOwner(owner)
        val payable = options.filter { it.channel.available == true && it.channel.needsOpen != true }
        if (mutable.value.selectedSessionId == session.sessionId && mutable.value.paymentVisible && mutable.value.payDetail == detail &&
            mutable.value.session?.settlement == HellobikeSettlement.Pending) mutable.update { it.copy(payDetail = detail,
            payOptions = options, paymentLoading = false,
            paymentMethod = it.paymentMethod?.takeIf { method -> payable.any { option -> option.selectionId == method } }
                ?: (payable.firstOrNull { option -> option.defaultSelected } ?: payable.firstOrNull())?.selectionId) }
    }
    fun dismissPayment() { pendingOverlay = null; mutable.update { it.copy(paymentVisible = false, paymentRestorePending = false) } }
    fun continueCancelledPayment() {
        val checkout = mutable.value
        if (!canCommand() || !checkout.paymentVisible || !checkout.canShowPayment || checkout.paymentFeedback?.cancelled != true) return
        mutable.update { it.copy(paymentFeedback = null) }
    }
    fun pay(channel: String) {
        val owner = account ?: return; val session = mutable.value.session ?: return; val detail = mutable.value.payDetail ?: return
        val option = mutable.value.payOptions.singleOrNull { it.selectionId == channel } ?: return
        if (!canCommand() || !mutable.value.paymentVisible || mutable.value.paymentFeedback != null ||
            session.phase != HellobikePhase.Ended || session.dismissible ||
            session.settlement != HellobikeSettlement.Pending || session.paymentAttempt != null ||
            detail.settlement != HellobikeSettlement.Pending || detail.orders.isEmpty() ||
            option.channel.available != true || option.channel.needsOpen == true) return
        runCommand(owner, paymentSessionId = session.sessionId) {
            val latestBill = readSettlement(owner, session.sessionId, checkTrade = false) ?: return@runCommand
            val current = mutable.value.session ?: return@runCommand
            if (current.sessionId != session.sessionId || current.settlement != HellobikeSettlement.Pending || current.paymentAttempt != null ||
                !mutable.value.paymentVisible || latestBill.unsupported != null) return@runCommand
            if (latestBill != detail) {
                mutable.update { it.copy(paymentNotice = "费用已更新，请确认后付款", paymentLoading = true) }
                loadPaymentOptions(owner, current, latestBill)
                return@runCommand
            }
            val orders = latestBill.orders
            val attempt = HellobikePaymentAttempt(orders, option.channel.method, now(), option.extension,
                displayAmount = option.amount, billedOrders = orders)
            saveSession(owner, current.copy(settlement = HellobikeSettlement.Paying, paymentAttempt = attempt))
            mutable.update { it.copy(payOptions = emptyList(), paymentNotice = null) }
            feedback(session.sessionId, RechargePhase.Creating, loading = true); ensureOwner(owner); ensureCommandVisible()
            val component = try { api.pay(owner, current, orders, option) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e !is HellobikeException || !e.paymentQuoteChanged) throw e
                val rejected = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId && it.paymentAttempt == attempt && !it.dismissible }
                    ?: return@runCommand
                saveSession(owner, rejected.copy(settlement = HellobikeSettlement.Unknown, paymentAttempt = null))
                if (mutable.value.selectedSessionId == session.sessionId) mutable.update { it.copy(paymentFeedback = null,
                    paymentNotice = "付款金额或优惠已变化，请核对后再付款", paymentLoading = it.paymentVisible) }
                val refreshed = readSettlement(owner, session.sessionId, checkTrade = false) ?: return@runCommand
                if (refreshed.settlement == HellobikeSettlement.Pending && mutable.value.paymentVisible) {
                    val bill = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId } ?: return@runCommand
                    loadPaymentOptions(owner, bill, refreshed)
                }
                return@runCommand
            }
            ensureOwner(owner)
            val pending = mutable.value.session ?: return@runCommand
            saveSession(owner, pending.copy(paymentAttempt = attempt.copy(orders = component.orders, channel = component.channel, extension = component.extension)))
            if (component.channel !in HellobikeSupportedChannels) throw HellobikeException("服务端返回的支付方式需要在哈啰处理", officialRequired = true)
            if (component.channel == "003") { feedback(session.sessionId, RechargePhase.Checking, loading = true); queryPayment(owner, session.sessionId, polling = true, reason = "post_pay") }
            else {
                val payload = component.payload?.takeIf(String::isNotBlank) ?: throw HellobikeException("支付凭据尚未取得")
                val id = ++paymentCounter
                launchedPayment = PaymentOwner(owner, session.sessionId, id)

                feedback(session.sessionId, RechargePhase.AwaitingPayment)
                mutable.update { it.copy(paymentInFlight = true, paymentLoading = false,
                    paymentLaunch = LifePaymentLaunch(id, session.rideGuid, payload, component.channel.hellobikeBridgeMethod()!!)) }
            }
        }
    }
    fun claimPayment(id: Long): Boolean {
        val binding = launchedPayment ?: return false
        if (!foreground || account != binding.account || binding.requestId != id || mutable.value.paymentLaunch?.id != id || mutable.value.accountBusy) return false
        mutable.update { it.copy(paymentLaunch = null) }; return true
    }
    fun paymentReturned(id: Long, status: String?) {
        val binding = launchedPayment ?: return
        if (binding.requestId != id || account != binding.account || mutable.value.accountBusy) return
        launchedPayment = null
        mutable.update { it.copy(paymentLaunch = null) }
        feedback(binding.sessionId, RechargePhase.Checking, loading = true)
        viewModelScope.launch {
            commandTask?.join()
            val session = mutable.value.sessions.firstOrNull { it.sessionId == binding.sessionId && !it.dismissible }
            val attempt = session?.paymentAttempt
            val exit = when (status) {
                "launch_failed" -> HellobikePaymentExit.LaunchFailed
                "cancel", "6001" -> HellobikePaymentExit.Cancelled
                "4000" -> HellobikePaymentExit.Failed.takeIf { attempt?.channel == "001" }
                "fail" -> HellobikePaymentExit.Failed.takeIf { attempt?.channel == "1201" }
                else -> null
            }
            try {
                if (session != null && attempt != null && exit != null && attempt.confirmedGuids.isEmpty())
                    saveSession(binding.account, session.copy(paymentAttempt = attempt.copy(retryableExit = exit)))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (account == binding.account) report(e, binding.sessionId) }
            finally { if (account == binding.account) mutable.update { it.copy(paymentInFlight = false) } }
            if (account == binding.account && foreground) checkPayment(binding.sessionId, polling = false, manual = false, reason = "payment_return")
        }
    }
    private fun checkPayment(id: String, polling: Boolean, manual: Boolean = false, reason: String = "manual") {
        val owner = account ?: return; val session = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        if (!foreground || mutable.value.authExpired || mutable.value.busy || mutable.value.accountBusy ||
            mutable.value.paymentInFlight || session.phase != HellobikePhase.Ended) return
        val attempt = session.paymentAttempt ?: return
        if (!manual && !attempt.autoQueryAllowed(now())) {
            if (mutable.value.selectedSessionId == id) feedback(id, RechargePhase.TimedOut, detail = "支付结果暂未确认，请稍后点击查询")
            return
        }
        runCommand(owner, requirePage = false, paymentSessionId = session.sessionId) {
            val latest = mutable.value.sessions.firstOrNull { it.sessionId == session.sessionId && !it.dismissible } ?: return@runCommand
            val latestAttempt = latest.paymentAttempt ?: return@runCommand
            if (!manual && !latestAttempt.autoQueryAllowed(now())) {
                feedback(session.sessionId, RechargePhase.TimedOut, detail = "支付结果暂未确认，请稍后点击查询")
                return@runCommand
            }
            feedback(session.sessionId, RechargePhase.Checking, loading = true)
            queryPayment(owner, session.sessionId, polling = polling, manual = manual, reason = reason)
        }
    }
    private suspend fun blockPaymentAttempt(owner: HellobikeAccount, id: String) {
        val current = mutable.value.sessions.firstOrNull { it.sessionId == id && !it.dismissible } ?: return
        val attempt = current.paymentAttempt ?: return
        saveSession(owner, current.copy(paymentAttempt = attempt.markQueryBlocked(now())))
        feedback(id, RechargePhase.TimedOut, detail = "支付结果暂未确认，请稍后点击查询")
    }
    private suspend fun queryPayment(owner: HellobikeAccount, id: String, polling: Boolean = false,
        manual: Boolean = false, reason: String = "manual"): Unit = paymentQueries.withLock {
        if (authBlockedForQuery()) return
        val initial = mutable.value.sessions.firstOrNull { it.sessionId == id && !it.dismissible } ?: return
        val initialAttempt = initial.paymentAttempt ?: return
        if (!manual && !initialAttempt.autoQueryAllowed(now())) {
            feedback(id, RechargePhase.TimedOut, detail = "支付结果暂未确认，请稍后点击查询")
            return
        }
        var billError: Exception? = null
        var authStopped = false
        var queryBlocked = false
        suspend fun refreshBill(): HellobikePayDetail? {
            return try {
                readSettlement(owner, id, checkTrade = false).also { billError = null }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) {
                    when (resolveAuthFailure(e, owner, "pay_detail")) {
                        HellobikeAuthResolution.Expired -> { authStopped = true; return null }
                        HellobikeAuthResolution.Recovered -> { queryBlocked = true; return null }
                        HellobikeAuthResolution.Indeterminate, HellobikeAuthResolution.NotAuth -> { billError = e; return null }
                    }
                }
                billError = e
                null
            }
        }
        refreshBill()
        if (authStopped) return
        if (queryBlocked) { blockPaymentAttempt(owner, id); return }
        val session = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        if (session.settled) { feedback(id, RechargePhase.Paid); return }
        if (session.settlement == HellobikeSettlement.Closed) {
            feedback(id, RechargePhase.Failed, detail = "订单已关闭，请在哈啰查看费用记录"); return
        }
        var attempt = session.paymentAttempt ?: return
        if (attempt.allOrdersConfirmed) {
            if (session.settlement != HellobikeSettlement.Unknown)
                saveSession(owner, session.copy(settlement = HellobikeSettlement.Unknown))
            feedback(id, RechargePhase.Paid)
            return
        }
        if (attempt.orders.isEmpty()) {
            feedback(id, RechargePhase.TimedOut, detail = "缺少原付款单号")
            return
        }
        val exit = attempt.retryableExit
        var confirmed = attempt.confirmedGuids
        var lastError: Exception? = null
        var indeterminateError: Exception? = null
        // Query once (or at most four rounds for immediate payment checks); auth signals stop immediately.
        rounds@ for (index in 0 until if (polling) 4 else 1) {
            if (index > 0) delay(3000)
            ensureOwner(owner)
            lastError = null
            for (checked in attempt.orders) {
                if (checked.guid in confirmed) continue
                val paid = try { api.paymentPaid(owner, checked, attempt.extension) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    lastError = e
                    if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) {
                        when (resolveAuthFailure(e, owner, "orderSingleQuery")) {
                            HellobikeAuthResolution.Expired -> { authStopped = true; break@rounds }
                            HellobikeAuthResolution.Recovered -> { queryBlocked = true; break@rounds }
                            HellobikeAuthResolution.Indeterminate -> { indeterminateError = e; break@rounds }
                            HellobikeAuthResolution.NotAuth -> Unit
                        }
                    }
                    false
                }
                ensureOwner(owner)
                val latest = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
                if (latest.dismissible || latest.paymentAttempt != attempt) return
                if (!paid) continue
                confirmed = confirmed + checked.guid
                attempt = attempt.copy(confirmedGuids = confirmed, retryableExit = null)
                saveSession(owner, latest.copy(settlement = HellobikeSettlement.Unknown, paymentAttempt = attempt))
            }
            if (attempt.allOrdersConfirmed) {
                refreshBill()
                if (authStopped) return
                if (queryBlocked) { blockPaymentAttempt(owner, id); return }
                if (mutable.value.sessions.firstOrNull { it.sessionId == id }?.settlement != HellobikeSettlement.Closed)
                    feedback(id, RechargePhase.Paid)
                return
            }
        }
        if (authStopped) return
        if (queryBlocked) { blockPaymentAttempt(owner, id); return }
        val detail = refreshBill()
        if (authStopped) return
        if (queryBlocked) { blockPaymentAttempt(owner, id); return }
        val current = mutable.value.sessions.firstOrNull { it.sessionId == id } ?: return
        if (current.dismissible || current.paymentAttempt != attempt) return
        if (confirmed.isEmpty() && indeterminateError == null && (exit != null || lastError == null) &&
            detail?.canRetry(attempt, current.rideGuid) == true) {
            val notice = "未能打开支付应用".takeIf { exit == HellobikePaymentExit.LaunchFailed }
            val pending = saveSession(owner, current.copy(settlement = HellobikeSettlement.Pending, paymentAttempt = null))
            val showOptions = visible && mutable.value.paymentVisible && mutable.value.selectedSessionId == id
            val cancelledResult = if (showOptions && exit == HellobikePaymentExit.Cancelled)
                LifePaymentFeedback(id, RechargePhase.Failed, detail = "原订单仍待支付", cancelled = true) else null
            if (mutable.value.selectedSessionId == id) mutable.update { it.copy(
                paymentFeedback = cancelledResult, paymentNotice = notice, payOptions = emptyList(), paymentLoading = showOptions) }
            if (showOptions) {
                try { loadPaymentOptions(owner, pending, detail) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val resolution = if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None)
                        resolveAuthFailure(e, owner, "pay_channels") else HellobikeAuthResolution.NotAuth
                    if (resolution != HellobikeAuthResolution.Expired) report(e, id)
                }
                finally { if (mutable.value.selectedSessionId == id) mutable.update { it.copy(paymentLoading = false) } }
            }
            return
        }
        val settlement = if (confirmed.isEmpty()) HellobikeSettlement.Paying else HellobikeSettlement.Unknown
        saveSession(owner, current.copy(settlement = settlement, paymentAttempt = attempt.copy(confirmedGuids = confirmed,
            retryableExit = exit.takeIf { confirmed.isEmpty() }).markQueryFailure(now())))
        val queryError = indeterminateError ?: lastError ?: billError
        if (queryError is HellobikeException && queryError.officialRequired) report(queryError, id)
        if (exit == HellobikePaymentExit.Cancelled && confirmed.isEmpty() && visible && mutable.value.paymentVisible) {
            feedback(id, RechargePhase.Failed, detail = "原订单状态待确认", cancelled = true)
            return
        }
        feedback(id, RechargePhase.TimedOut, detail = when {
            queryError is HellobikeException && queryError.authSignal != HellobikeAuthSignal.None -> "支付结果暂未确认，请稍后点击查询"
            queryError != null -> failure(queryError)
            detail?.unsupported != null -> detail.unsupported
            confirmed.isNotEmpty() -> null
            detail?.settlement == HellobikeSettlement.Pending -> "待支付账单与本次付款项目不一致"
            else -> null
        })
    }
    private suspend fun authBlockedForQuery(): Boolean {
        if (!mutable.value.authExpired) return false
        feedback(mutable.value.selectedSessionId ?: return true, RechargePhase.TimedOut, detail = "哈啰登录已失效，请重新登录")
        return true
    }
    private fun HellobikePayDetail.canRetry(attempt: HellobikePaymentAttempt, originalRideGuid: String): Boolean {
        if (originalRideGuid.isBlank() || rideGuid != originalRideGuid || !payable) return false
        if (attempt.retryableExit != null) return true
        val original = attempt.billedOrders ?: attempt.orders
        return original.size == orders.size && orders.map { it.guid to it.businessType }.toSet().size == orders.size &&
            original.map { it.guid to it.businessType }.toSet() == orders.map { it.guid to it.businessType }.toSet()
    }
    private fun paymentQueryIncomplete(id: String, detail: String) {
        if (mutable.value.sessions.any { it.sessionId == id && it.paymentAttempt != null && !it.dismissible } &&
            mutable.value.paymentFeedback?.phase != RechargePhase.Paid) feedback(id, RechargePhase.TimedOut, detail = detail)
    }
    private fun feedback(id: String, phase: RechargePhase, loading: Boolean = false, detail: String? = null, cancelled: Boolean = false) {
        if (mutable.value.selectedSessionId == id) mutable.update { it.copy(paymentFeedback = LifePaymentFeedback(id, phase, loading, detail, cancelled)) }
    }
    private fun report(e: Exception, id: String? = mutable.value.selectedSessionId) {
        val message = failure(e)
        if (id != null) {
            if (mutable.value.sessions.none { it.sessionId == id }) return
            errors[id] = message
        } else mutable.value.sessions.filterNot { it.dismissible }.forEach { errors[it.sessionId] = message }
        mutable.update { it.copy(sessionErrors = errors.toMap(),
            error = if (id == null || it.selectedSessionId == id) message else it.error,
            officialRequired = if (id == null || it.selectedSessionId == id) e is HellobikeException && e.officialRequired else it.officialRequired) }
    }
    /** 103/401 等认证信号先单飞 bikeCheck 复核：Valid 只按普通失败处理，Invalid 才标记失效，绝不清账号。 */
    private suspend fun resolveAuthFailure(e: Exception, owner: HellobikeAccount, trigger: String): HellobikeAuthResolution {
        if (e !is HellobikeException || e.authSignal == HellobikeAuthSignal.None) return HellobikeAuthResolution.NotAuth
        if (account !== owner) return HellobikeAuthResolution.NotAuth
        val resolution = authReconciler.resolve(e, owner, trigger)
        if (account !== owner) return HellobikeAuthResolution.NotAuth
        if (resolution == HellobikeAuthResolution.Recovered)
            AppLog.w("hellobike-session-verify", "recovered@$trigger")
        return resolution
    }
    /** 登录失效只标记：保留 account/token/sessions/paymentAttempt/cardPurchases，取消轮询并清瞬态。 */
    private suspend fun markAuthExpired(owner: HellobikeAccount, trigger: String) {
        if (account !== owner) return
        val wasExpired = mutable.value.authExpired
        pollTask?.cancel()
        recoveryTask?.cancel()
        deviceGeneration++
        mutable.update { it.copy(authExpired = true, confirmedSessions = emptySet(), precheck = null,
            closeProof = null, temporaryLockProof = null, checkingTemporaryLock = false,
            loadingDevice = false, locating = false, paymentVisible = false, paymentLoading = false,
            paymentFeedback = null, payDetail = null, payOptions = emptyList(), paymentLaunch = null,
            paymentInFlight = false, paymentNotice = null, busy = false, checkingCard = false,
            inspected = null, error = "哈啰登录已失效，请重新登录") }
        launchedPayment = null
        pendingLocationAction = null
        deviceLocationAction = null
        cards.markAuthExpired()
        verifier.expired()
        if (!wasExpired) AppLog.w("hellobike-session-expired", "marked@$trigger")
    }
    private fun failure(e: Exception): String = when (e) {
        is HellobikeLocationPermissionRequired -> "请允许定位后重试"
        is HellobikeLocationDisabled -> "请打开手机定位后重试"
        is HellobikeException -> e.message ?: "哈啰请求失败，请重试"
        else -> "连接失败，请检查网络后重试"
    }
}
