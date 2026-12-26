package com.life798.mini.hellobike.cards

import com.life798.mini.hellobike.model.*
import com.life798.mini.hellobike.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 骑行卡页定位失败的两种原因：权限缺失 / 系统定位关闭。 */
enum class HellobikeLocationIssue { Permission, Disabled }

data class HellobikeCardsState(
    val loading: Boolean = false, val cards: List<HellobikeUserCard> = emptyList(), val cardsError: String? = null,
    val nextPages: Map<Int, Int> = emptyMap(), val audit: HellobikeStudentAudit? = null, val auditError: String? = null,
    val products: List<HellobikeCampusProduct> = emptyList(), val productsTitle: String = "校园骑行卡", val productsError: String? = null,
    val purchase: HellobikeCardPurchase? = null, val paymentVisible: Boolean = false, val busy: Boolean = false,
    val options: List<HellobikePayOption> = emptyList(), val method: String? = null, val paymentError: String? = null,
    val feedback: LifePaymentFeedback? = null, val paymentLaunch: LifePaymentLaunch? = null, val paymentInFlight: Boolean = false,
    val ordinaryExpanded: Boolean = false, val ordinaryLoading: Boolean = false, val ordinaryLoaded: Boolean = false,
    val ordinaryProducts: List<HellobikeCampusProduct> = emptyList(), val ordinaryError: String? = null,
    val ordinaryLocationError: String? = null, val ordinaryLocationPermissionRequired: Boolean = false,
    val ordinaryLocationLoading: Boolean = false,
    val cardsLoading: Boolean = false, val auditLoading: Boolean = false, val productsLoading: Boolean = false,
    val locationReady: Boolean = false,
    /** 当前定位失败原因（成功为 null）。 */
    val locationIssue: HellobikeLocationIssue? = null,
    /** 非空表示需要自动弹出的权限/系统定位弹窗；关闭后置空，内联重试仍在。 */
    val locationPrompt: HellobikeLocationIssue? = null,
    val authExpired: Boolean = false,
)

/** Account detail operations share the ViewModel's account and encrypted store, never a ride session. */
internal class HellobikeCardsController(
    private val scope: CoroutineScope, private val api: HellobikeService, private val store: HellobikeStore,
    private val io: CoroutineDispatcher, private val account: () -> HellobikeAccount?,
    private val region: () -> HellobikeRegion?, private val location: HellobikeLocationService,
    private val canSubmit: () -> Boolean, private val expired: suspend (Exception, HellobikeAccount) -> Unit,
    private val now: () -> Long,
    private val requestLocationPermission: () -> Unit = {},
    private val authBlocked: () -> Boolean = { false },
    private val resolveAuth: suspend (Exception, HellobikeAccount, String) -> HellobikeAuthResolution =
        { _, _, _ -> HellobikeAuthResolution.NotAuth },
) {
    private val mutable = MutableStateFlow(HellobikeCardsState())
    val state = mutable.asStateFlow()
    // 一次性弹窗标记：同一失败原因只自动弹一次；原因变化或定位恢复后复位。
    private var promptedLocationIssue: HellobikeLocationIssue? = null
    private var foreground = false
    private var visible = false
    private var generation = 0L
    private var readTask: Job? = null
    private var ordinaryTask: Job? = null
    private var ordinaryGeneration = 0L
    private var resolvingLocation = false
    private var operation: Job? = null
    private var position: HellobikePosition? = null
    private var selectedRegion: HellobikeRegion? = null
    private var launchOwner: HellobikeAccount? = null
    private var launchId: Long? = null
    private var claimed = false
    private var counter = 0L
    val occupied get() = state.value.busy || state.value.paymentInFlight
    val canRequestOrdinaryLocation get() = foreground && visible && account() != null

    suspend fun stopAndJoin() {
        generation++; ordinaryGeneration++; resolvingLocation = false
        val tasks = listOfNotNull(readTask, ordinaryTask, operation)
        tasks.forEach { it.cancel() }; tasks.joinAll()
        readTask = null; ordinaryTask = null; operation = null
    }
    fun bind(purchase: HellobikeCardPurchase?) {
        generation++; ordinaryGeneration++; resolvingLocation = false
        promptedLocationIssue = null
        readTask?.cancel(); ordinaryTask?.cancel(); operation?.cancel()
        position = null; selectedRegion = null; launchOwner = null; launchId = null; claimed = false
        // Restored IDs are only a query handle. Historical local result flags never
        // become a fresh cloud payment or cancellation status.
        mutable.value = HellobikeCardsState(purchase = purchase?.copy(paid = false, paymentCancelled = false),
            authExpired = authBlocked())
        if (foreground && visible && account() != null && !authBlocked()) refresh()
    }
    fun environment(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active && visible) {
            // 启动/回前台不自动查询陈旧购卡 attempt；只刷新卡片列表（authExpired 时直接拦截）。
            if (authBlocked()) markAuthExpired() else refresh()
        } else if (!active) stopVisibleWork()
    }
    fun pageVisible(active: Boolean) {
        if (visible == active) return
        visible = active
        if (active && foreground) {
            // 进入开卡页/返回不自动查询旧 attempt，仅打开收银台、支付 App 返回或手动查询才触发。
            if (authBlocked()) markAuthExpired() else refresh()
        } else if (!active) { stopVisibleWork(); dismissPayment() }
    }
    /** 登录失效只清瞬态并阻断操作，不清购卡订单。 */
    fun markAuthExpired() {
        generation++; ordinaryGeneration++; resolvingLocation = false
        readTask?.cancel(); ordinaryTask?.cancel(); operation?.cancel()
        launchOwner = null; launchId = null; claimed = false
        mutable.update { it.copy(authExpired = true, loading = false, ordinaryLoading = false, busy = false,
            cardsLoading = false, auditLoading = false, productsLoading = false, ordinaryLocationLoading = false,
            paymentInFlight = false, paymentLaunch = null, feedback = it.feedback?.copy(loading = false)) }
    }
    /** 重登并通过 bikeCheck 后解除卡片页的失效门禁。 */
    fun clearAuthExpired() {
        if (state.value.authExpired) mutable.update { it.copy(authExpired = false) }
        if (foreground && visible && account() != null && !authBlocked()) refresh()
    }
    private fun stopVisibleWork() {
        generation++; ordinaryGeneration++; resolvingLocation = false
        readTask?.cancel(); ordinaryTask?.cancel(); operation?.cancel()
        if (!claimed) { launchOwner = null; launchId = null }
        mutable.update { it.copy(loading = false, ordinaryLoading = false, busy = false, paymentLaunch = null,
            ordinaryLocationLoading = false,
            cardsLoading = false, auditLoading = false, productsLoading = false,
            paymentInFlight = claimed, feedback = it.feedback?.copy(loading = false)) }
    }
    private suspend fun ensure(owner: HellobikeAccount, request: Long) {
        currentCoroutineContext().ensureActive()
        if (account() != owner || request != generation) throw CancellationException("Account detail changed")
    }
    private suspend fun readFailure(e: Exception, owner: HellobikeAccount): String {
        if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) {
            return when (resolveAuth(e, owner, "cards")) {
                HellobikeAuthResolution.Recovered -> e.message?.takeIf(String::isNotBlank) ?: "暂时无法确认骑行卡状态，请重试"
                HellobikeAuthResolution.Indeterminate -> "暂时无法确认骑行卡状态，请重试"
                HellobikeAuthResolution.Expired -> "哈啰登录已失效，请重新登录"
                HellobikeAuthResolution.NotAuth -> "连接失败，请检查网络后重试"
            }
        }
        expired(e, owner)
        return e.message?.takeIf(String::isNotBlank) ?: "连接失败，请检查网络后重试"
    }
    fun refresh() {
        val owner = account() ?: return
        if (authBlocked()) { markAuthExpired(); return }
        if (!foreground || !visible || state.value.loading || state.value.busy) return
        readTask?.cancel()
        ordinaryGeneration++; ordinaryTask?.cancel(); ordinaryTask = null
        resolvingLocation = true
        val request = ++generation
        mutable.update { it.copy(loading = true, cardsLoading = true, auditLoading = true, productsLoading = true,
            ordinaryLocationLoading = true, locationReady = false, locationIssue = null, locationPrompt = null,
            cardsError = null, auditError = null, productsError = null, ordinaryLoaded = false,
            ordinaryLoading = it.ordinaryExpanded, ordinaryError = null) }
        readTask = scope.launch {
            try {
                var warning: String? = null
                var permissionRequired = false
                var locationDisabled = false
                val available = try { location.availability() } catch (e: CancellationException) { throw e } catch (_: Exception) { true }
                val point = try { location.current() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    // 区分「权限缺失」与「系统定位关闭」，两者都不得发空地区商品请求。
                    permissionRequired = e is HellobikeLocationPermissionRequired
                    locationDisabled = e is HellobikeLocationDisabled || (!permissionRequired && !available)
                    warning = when {
                        permissionRequired -> "定位未授权"
                        locationDisabled -> "系统定位已关闭"
                        else -> "未获取到位置"
                    }
                    null
                } ?: null
                if (point == null && !permissionRequired && !locationDisabled && !available) {
                    locationDisabled = true
                    warning = "系统定位已关闭"
                }
                ensure(owner, request)
                var area = region()
                if (point != null) {
                    try { val resolved = api.region(point); ensure(owner, request); area = resolved }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { warning = "暂无法确认地区" }
                }
                val areaValid = area?.valid == true
                val issue = when {
                    permissionRequired -> HellobikeLocationIssue.Permission
                    locationDisabled -> HellobikeLocationIssue.Disabled
                    else -> null
                }
                // 无有效 cityCode/adCode 时不得请求校园卡/其他卡商品，界面改为定位提示 + 授权/重试。
                val locationError = when {
                    issue == HellobikeLocationIssue.Permission && !areaValid -> "定位未授权，无法查询骑行卡"
                    issue == HellobikeLocationIssue.Permission -> "定位未授权，骑行卡可能不全"
                    issue == HellobikeLocationIssue.Disabled && !areaValid -> "请打开手机定位后重试"
                    issue == HellobikeLocationIssue.Disabled -> "系统定位已关闭，骑行卡可能不全"
                    !areaValid -> "未获取到所在地区，无法查询骑行卡"
                    warning != null -> "$warning，骑行卡可能不全"
                    else -> null
                }
                // 进入页面或失败原因变化时自动弹一次；同一原因不重复弹；定位恢复后复位以便下次再弹。
                val prompt = issue?.takeIf { it != promptedLocationIssue }
                promptedLocationIssue = issue
                ensure(owner, request); position = point; selectedRegion = area
                resolvingLocation = false
                mutable.update { it.copy(ordinaryLoading = false, ordinaryLocationLoading = false,
                    locationReady = areaValid, ordinaryLocationError = locationError,
                    ordinaryLocationPermissionRequired = permissionRequired,
                    locationIssue = issue, locationPrompt = prompt) }
                if (areaValid && state.value.ordinaryExpanded) expandOrdinary(true)
                try {
                    val audit = api.studentAudit(owner); ensure(owner, request)
                    mutable.update { it.copy(audit = audit, auditLoading = false, productsLoading = audit.studentApproved,
                        products = if (audit.studentApproved) it.products else emptyList()) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { val message = readFailure(e, owner); ensure(owner, request); mutable.update { it.copy(audit = null, auditError = message, products = emptyList(), auditLoading = false, productsLoading = false) } }
                val cards = mutableListOf<HellobikeUserCard>()
                val next = mutableMapOf<Int, Int>()
                val errors = mutableListOf<String>()
                for (type in 1..2) {
                    try {
                        val page = api.userCards(owner, selectedRegion, position, type, 0); ensure(owner, request)
                        cards += page.cards
                        if (page.hasNext) next[type] = 1
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { errors += readFailure(e, owner); ensure(owner, request) }
                }
                mutable.update { it.copy(cards = cards.distinctBy { c -> c.businessType to c.guid }, nextPages = next, cardsLoading = false,
                    cardsError = errors.distinct().takeIf { it.isNotEmpty() }?.joinToString("\n")) }
                if (state.value.audit?.studentApproved == true) {
                    if (areaValid) {
                        try {
                            val products = api.campusProducts(owner, selectedRegion, position); ensure(owner, request)
                            mutable.update { it.copy(products = products.products, productsTitle = products.title, productsLoading = false) }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { val message = readFailure(e, owner); ensure(owner, request); mutable.update { it.copy(products = emptyList(), productsError = message, productsLoading = false) } }
                    } else {
                        mutable.update { it.copy(products = emptyList(), productsLoading = false) }
                    }
                }
            } finally {
                if (request == generation) {
                    if (resolvingLocation) {
                        resolvingLocation = false
                        mutable.update { it.copy(ordinaryLoading = false, ordinaryLocationLoading = false) }
                    }
                    mutable.update { it.copy(loading = false, cardsLoading = false, auditLoading = false, productsLoading = false) }
                }
            }
        }
    }
    fun loadMore() {
        val owner = account() ?: return
        if (!foreground || !visible || state.value.loading || state.value.busy || state.value.nextPages.isEmpty()) return
        val request = generation
        val pages = state.value.nextPages
        mutable.update { it.copy(loading = true, cardsError = null) }
        readTask = scope.launch {
            try {
                for ((type, index) in pages) {
                    val page = api.userCards(owner, selectedRegion, position, type, index); ensure(owner, request)
                    mutable.update { it.copy(cards = (it.cards + page.cards).distinctBy { c -> c.businessType to c.guid },
                        nextPages = if (page.hasNext) it.nextPages + (type to index + 1) else it.nextPages - type) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { val message = readFailure(e, owner); ensure(owner, request); mutable.update { it.copy(cardsError = message) } }
            finally { if (request == generation) mutable.update { it.copy(loading = false) } }
        }
    }
    fun expandOrdinary(expanded: Boolean = !state.value.ordinaryExpanded) {
        mutable.update { it.copy(ordinaryExpanded = expanded) }
        if (expanded && resolvingLocation) {
            mutable.update { it.copy(ordinaryLoading = true) }
            return
        }
        if (!expanded || state.value.ordinaryLoaded || state.value.ordinaryLoading || !foreground || !visible) return
        val owner = account() ?: return
        val area = selectedRegion ?: region()
        // 没有有效地区时不发商品请求，由页面定位提示引导授权/重试。
        if (area?.valid != true) {
            mutable.update { it.copy(ordinaryError = null, ordinaryLoaded = false, ordinaryLoading = false) }
            return
        }
        val request = generation
        val ordinaryRequest = ++ordinaryGeneration
        val point = position
        mutable.update { it.copy(ordinaryLoading = true, ordinaryError = null) }
        ordinaryTask = scope.launch {
            try {
                val products = api.ordinaryProducts(owner, area, point)
                ensureOrdinary(owner, request, ordinaryRequest)
                mutable.update { it.copy(ordinaryProducts = products, ordinaryLoaded = true) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureOrdinary(owner, request, ordinaryRequest)
                val message = readFailure(e, owner); ensureOrdinary(owner, request, ordinaryRequest)
                mutable.update { it.copy(ordinaryError = message) }
            }
            finally { if (request == generation && ordinaryRequest == ordinaryGeneration) mutable.update { it.copy(ordinaryLoading = false) } }
        }
    }
    private suspend fun ensureOrdinary(owner: HellobikeAccount, request: Long, ordinaryRequest: Long) {
        ensure(owner, request)
        if (ordinaryRequest != ordinaryGeneration) throw CancellationException("Card location changed")
    }
    fun requestOrdinaryLocation() {
        if (!canRequestOrdinaryLocation || occupied || resolvingLocation) return
        if (state.value.ordinaryLocationPermissionRequired) requestLocationPermission() else refresh()
    }
    /** 关闭自动弹窗后保留内联提示与重试按钮，不再对同一原因重复弹。 */
    fun dismissLocationPrompt() {
        if (state.value.locationPrompt != null) mutable.update { it.copy(locationPrompt = null) }
    }
    private suspend fun save(owner: HellobikeAccount, purchase: HellobikeCardPurchase?, request: Long) {
        ensure(owner, request)
        withContext(NonCancellable) {
            withContext(io) { store.saveCardPurchase(owner.userGuid, purchase?.copy(paid = false, paymentCancelled = false)) }
            if (account() == owner) mutable.update { it.copy(purchase = purchase) }
        }
        ensure(owner, request)
    }
    private fun runOperation(block: suspend (HellobikeAccount, Long) -> Unit) {
        val owner = account() ?: return
        if (authBlocked()) { markAuthExpired(); return }
        if (!foreground || !visible || occupied || !canSubmit()) return
        val request = generation
        mutable.update { it.copy(busy = true, paymentError = null) }
        operation = scope.launch {
            try { block(owner, request) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = readFailure(e, owner); ensure(owner, request)
                mutable.update { it.copy(paymentError = message, feedback = if (it.purchase?.attempt != null)
                    LifePaymentFeedback("campus-card", RechargePhase.Checking, detail = message) else null) }
            } finally { if (request == generation) mutable.update { it.copy(busy = false, feedback = it.feedback?.copy(loading = false)) } }
        }
    }
    fun choose(productKey: String) {
        val product = (state.value.products + state.value.ordinaryProducts).firstOrNull { it.key == productKey } ?: return
        if (!product.campus && resolvingLocation) return
        if (product.campus && state.value.audit?.studentApproved != true || !product.purchasable) return
        if (state.value.purchase?.let { !it.paid && it.attempt != null } == true) {
            showPurchase(); return
        }
        readTask?.cancel(); mutable.update { it.copy(loading = false, cardsLoading = false, auditLoading = false, productsLoading = false) }
        runOperation { owner, request ->
            mutable.update { it.copy(paymentVisible = true, options = emptyList(), feedback = null, method = null) }
            val purchase = try { api.preOrderCard(owner, product, selectedRegion, position) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if ((e as? HellobikeException)?.rejected == true) throw e
                val cause = e as? HellobikeException
                throw HellobikeException((e.message ?: "预下单结果暂未确认") + "\n下单结果未返回，请先核对原订单。",
                    loginExpired = cause?.loginExpired == true, authSignal = cause?.authSignal ?: HellobikeAuthSignal.None,
                    action = cause?.action, httpStatus = cause?.httpStatus, businessCode = cause?.businessCode)
            }
            save(owner, purchase, request)
            val options = api.cardPayChannels(owner, purchase); ensure(owner, request)
            mutable.update { it.copy(options = options, method = initialMethod(options)) }
        }
    }
    fun showPurchase() {
        val purchase = state.value.purchase ?: return
        mutable.update { it.copy(paymentVisible = true) }
        if (purchase.paid) mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.Paid)) }
        else if (purchase.attempt != null) checkPaymentInternal(manual = false, reason = "cashier_open")
        else runOperation { owner, request ->
            val options = api.cardPayChannels(owner, purchase); ensure(owner, request)
            mutable.update { it.copy(options = options, feedback = null, method = initialMethod(options)) }
        }
    }
    fun dismissPayment() { mutable.update { it.copy(paymentVisible = false) } }
    /** 启动/回前台/登录后不自动查询陈旧购卡 attempt；保留 attempt/queryBlocked，等待手动或支付返回。 */
    fun resumePendingPayment() {
        if (authBlocked()) { markAuthExpired(); return }
    }
    /** Cancelling a cashier is not a remote order cancellation. An uncertain dispatch stays queryable. */
    fun cancelPayment() {
        if (occupied) return
        val purchase = state.value.purchase
        if (purchase?.attempt != null && !purchase.paid &&
            (!purchase.paymentCancelled || state.value.feedback?.phase != RechargePhase.Failed)) { dismissPayment(); return }
        runOperation { owner, request ->
            save(owner, null, request)
            mutable.update { it.copy(paymentVisible = false, options = emptyList(), method = null, feedback = null, paymentError = null) }
        }
    }
    fun continueCancelledPayment() {
        val purchase = state.value.purchase?.takeIf { it.paymentCancelled && !it.paid } ?: return
        runOperation { owner, request ->
            query(owner, request, manual = true, reason = "resume_cancelled")
            if (state.value.purchase?.paid == true) return@runOperation
            // The SDK explicitly cancelled this invocation. Retry the same server order;
            // never create a replacement order for an unconfirmed payment.
            val resumed = purchase.copy(attempt = null, paymentCancelled = false)
            val options = api.cardPayChannels(owner, resumed); ensure(owner, request)
            save(owner, resumed, request)
            mutable.update { it.copy(options = options, feedback = null, method = initialMethod(options)) }
        }
    }
    private fun initialMethod(options: List<HellobikePayOption>): String? =
        (options.firstOrNull { it.channel.available == true && it.defaultSelected }
            ?: options.firstOrNull { it.channel.available == true })?.selectionId
    fun selectMethod(method: String) {
        if (!occupied && state.value.options.any { it.selectionId == method })
            mutable.update { it.copy(method = method) }
    }
    fun pay() {
        val purchase = state.value.purchase ?: return
        val option = state.value.options.firstOrNull { it.selectionId == state.value.method && it.channel.available == true } ?: return
        if (purchase.attempt != null || purchase.paid || !state.value.paymentVisible) return
        runOperation { owner, request ->
            val orders = purchase.orders
            val attempt = HellobikePaymentAttempt(orders, option.channel.method, now(), option.extension, displayAmount = option.amount)
            save(owner, purchase.copy(attempt = attempt), request)
            mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.Creating, loading = true)) }
            val component = api.payCard(owner, purchase, orders, option); ensure(owner, request)
            save(owner, purchase.copy(attempt = attempt.copy(orders = component.orders, channel = component.channel, extension = component.extension)), request)
            if (component.channel == "003") query(owner, request, polling = true, reason = "post_pay")
            else {
                val method = component.channel.hellobikeBridgeMethod() ?: throw HellobikeException("返回的支付方式需要在哈啰处理，请查询原订单")
                val payload = component.payload?.takeIf(String::isNotBlank) ?: throw HellobikeException("支付凭据未返回，请查询原订单")
                val id = ++counter
                launchOwner = owner; launchId = id; claimed = false
                mutable.update { it.copy(paymentInFlight = true, paymentLaunch = LifePaymentLaunch(id, orders.first().guid, payload, method),
                    feedback = LifePaymentFeedback("campus-card", RechargePhase.AwaitingPayment)) }
            }
        }
    }
    fun claimPayment(id: Long): Boolean {
        if (!foreground || account() != launchOwner || launchId != id || claimed || state.value.paymentLaunch?.id != id) return false
        claimed = true; mutable.update { it.copy(paymentLaunch = null) }; return true
    }
    fun paymentReturned(id: Long, status: String?) {
        if (id != launchId || account() != launchOwner) return
        launchId = null; launchOwner = null; claimed = false
        mutable.update { it.copy(busy = true, paymentInFlight = false, paymentLaunch = null, feedback = LifePaymentFeedback("campus-card", RechargePhase.Checking,
            detail = if (status == "launch_failed") "未能打开支付应用，请查询本笔结果" else "正在核对本笔付款结果")) }
        val cancelled = status == "6001" || status.equals("cancel", true)
        val owner = account() ?: return
        val request = generation
        operation = scope.launch {
            try {
                if (cancelled) state.value.purchase?.let { save(owner, it.copy(paymentCancelled = true), request) }
                if (foreground && visible) query(owner, request, manual = false, reason = "payment_return")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = readFailure(e, owner); ensure(owner, request)
                mutable.update { it.copy(paymentError = message, feedback = LifePaymentFeedback("campus-card", RechargePhase.Checking, detail = message)) }
            } finally { if (request == generation) mutable.update { it.copy(busy = false, feedback = it.feedback?.copy(loading = false)) } }
        }
    }
    /** 手动查询：不受 queryBlocked/失败退避限制，每次点击最多查询一轮。 */
    fun checkPayment() { checkPaymentInternal(manual = true, reason = "manual") }
    /** 支付 App 返回后的自动查询：仍受 queryBlocked 与退避限制，只自动查询一次。 */
    fun checkPaymentAfterReturn() { checkPaymentInternal(manual = false, reason = "payment_return") }
    private fun blockedFeedback() {
        mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.TimedOut,
            detail = "支付结果暂未确认，请稍后点击查询")) }
    }
    private fun checkPaymentInternal(manual: Boolean, reason: String) {
        val purchase = state.value.purchase ?: return
        if (purchase.attempt == null || purchase.paid) return
        if (authBlocked()) { markAuthExpired(); return }
        if (!manual && !purchase.attempt.autoQueryAllowed(now())) {
            blockedFeedback()
            return
        }
        runOperation { owner, request -> query(owner, request, manual = manual, reason = reason) }
    }
    private suspend fun recordQueryFailure(owner: HellobikeAccount, request: Long) {
        val purchase = state.value.purchase ?: return
        val attempt = purchase.attempt ?: return
        try { save(owner, purchase.copy(attempt = attempt.markQueryFailure(now())), request) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* keep the original attempt on disk */ }
    }
    private suspend fun query(owner: HellobikeAccount, request: Long, polling: Boolean = false,
        manual: Boolean = false, reason: String = "manual") {
        val purchase = state.value.purchase ?: return
        val attempt = purchase.attempt ?: return
        if (authBlocked()) { markAuthExpired(); return }
        if (!manual && !attempt.autoQueryAllowed(now())) { blockedFeedback(); return }
        mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.Checking, loading = true)) }
        // BasePayModule.w uses the designated order, or componentData.orders[0].
        // It does not add an all-orders-success requirement to this cashier result.
        val order = attempt.orders.firstOrNull() ?: return
        var paid = false
        for (index in 0 until if (polling) 4 else 1) {
            if (index > 0) delay(3000)
            paid = try { api.cardPaymentPaid(owner, order, attempt.extension) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is HellobikeException && e.authSignal != HellobikeAuthSignal.None) {
                    when (resolveAuth(e, owner, "card_orderSingleQuery")) {
                        HellobikeAuthResolution.Recovered -> {
                            ensure(owner, request)
                            val latest = state.value.purchase
                            val latestAttempt = latest?.attempt
                            if (latest != null && latestAttempt != null)
                                save(owner, latest.copy(attempt = latestAttempt.markQueryBlocked(now())), request)
                            blockedFeedback()
                            return
                        }
                        HellobikeAuthResolution.Indeterminate -> {
                            ensure(owner, request)
                            recordQueryFailure(owner, request)
                            blockedFeedback()
                            return
                        }
                        HellobikeAuthResolution.Expired -> {
                            mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.TimedOut,
                                detail = "哈啰登录已失效，请重新登录")) }
                            return
                        }
                        HellobikeAuthResolution.NotAuth -> Unit
                    }
                }
                if (!polling || index == 3) {
                    recordQueryFailure(owner, request)
                    throw e
                }
                false
            }
            ensure(owner, request)
            if (paid) break
        }
        if (paid) {
            val latest = state.value.purchase ?: purchase
            save(owner, latest.copy(paid = true, paymentCancelled = false,
                attempt = latest.attempt?.markQueryCleared()), request)
            mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card", RechargePhase.Paid, detail = "付款已确认，正在刷新我的卡")) }
            val cards = mutableListOf<HellobikeUserCard>(); val next = mutableMapOf<Int, Int>()
            try {
                for (type in 1..2) {
                    val page = api.userCards(owner, selectedRegion ?: region(), position, type, 0); ensure(owner, request)
                    cards += page.cards; if (page.hasNext) next[type] = 1
                }
                mutable.update { it.copy(cards = cards.distinctBy { c -> c.businessType to c.guid }, nextPages = next, cardsError = null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { val message = readFailure(e, owner); ensure(owner, request); mutable.update { it.copy(cardsError = message) } }
        } else {
            recordQueryFailure(owner, request)
            mutable.update { it.copy(feedback = LifePaymentFeedback("campus-card",
                if (purchase.paymentCancelled) RechargePhase.Failed else RechargePhase.Checking,
                detail = if (purchase.paymentCancelled) "支付应用已取消本次付款，原订单尚未确认支付成功" else "原订单尚未确认支付成功，请稍后查询")) }
        }
    }
}
