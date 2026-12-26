package com.life798.mini.ui

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.hellobike.cards.RideCardBannerKind
import com.life798.mini.hellobike.cards.rideCardBannerKind
import com.life798.mini.hellobike.core.HellobikeUiState
import com.life798.mini.hellobike.core.HellobikeViewModel
import com.life798.mini.hellobike.core.checkingBill
import com.life798.mini.hellobike.core.endedPaymentAvailable
import com.life798.mini.hellobike.core.monotonicMillis
import com.life798.mini.hellobike.core.showPaymentSheet
import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeRideCardState
import com.life798.mini.hellobike.model.HellobikeSettlement
import com.life798.mini.hellobike.model.HellobikeTemporaryAction
import com.life798.mini.ui.devicecard.DeviceIcons
import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class HellobikePrimaryAction {
    Login, Permission, LocationSettings, Return, Refresh, Payment, Unlock, Check, Resume, ConfirmUnlock
}

/**
 * 骑行设备页：有卡/无卡共用同一单车页；骑行卡只决定是否自动开锁。
 */
@Composable
internal fun HellobikeScreen(
    model: HellobikeViewModel,
    onBack: () -> Unit,
    onScan: () -> Unit,
    onOpenCards: () -> Unit,
    active: Boolean = true,
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    DisposableEffect(model, active) { model.pageVisible(active); onDispose { model.pageVisible(false) } }
    var help by rememberSaveable { mutableStateOf(false) }
    var clock by remember { mutableLongStateOf(monotonicMillis()) }
    LaunchedEffect(active, state.precheck, state.closeProof) {
        while (active) { clock = monotonicMillis(); delay(1000) }
    }
    val session = state.session
    val phase = session?.phase
    // 收银台门禁与母本一致：有可支付账单，或存在未关闭的原支付尝试时才恢复收银台。
    val showPayment = showPaymentSheet(active, state)
    val interactive = active && !state.loginVisible && !showPayment
    val feedbackIdentity = model.restorationOwner to (state.selectedSessionId ?: state.scannedBikeNo)
    val retryFeedback = rememberRetryFeedbackState(feedbackIdentity)
    val busy = state.restoring || state.busy || state.loadingDevice || state.locating || state.paymentInFlight ||
        state.precheck?.skipConfirmation == true || state.locationPermissionRequest != null || retryFeedback.dispatching
    val checkingBill = checkingBill(session, state.loadingDevice, state.busy)
    val precheckFresh = state.precheck?.fresh(clock) == true
    val precheck = state.precheck
    val primary = when {
        state.restoring -> "正在恢复账号…"
        !state.connected -> "登录并继续"
        state.authExpired -> "重新登录"
        state.locationPermissionRequest != null -> "等待定位授权…"
        state.checkingTemporaryLock -> "还车"
        session == null && state.checkingCard -> "正在确认骑行卡…"
        session == null && state.loadingDevice -> "正在检查车辆…"
        session == null && state.locating -> "正在获取位置…"
        checkingBill -> if (session?.paymentAttempt == null) "正在查询费用…" else "正在查询付款结果…"
        busy -> if (phase == HellobikePhase.Opening || session?.temporaryAction != null) "${session?.title ?: "正在开锁"}…"
            else if (precheck?.skipConfirmation == true) "正在开锁…" else "正在处理…"
        state.locationPermissionRequired -> if (state.locationPermissionBlocked) "去设置开启定位" else "开启定位"
        state.locationDisabled -> "打开系统定位"
        phase == HellobikePhase.Opening || phase == HellobikePhase.Closing || session?.temporaryAction != null -> "查询车辆状态"
        phase == HellobikePhase.Riding && session.temporarilyLocked -> "继续骑行"
        phase == HellobikePhase.Riding -> "还车"
        phase == HellobikePhase.Ended -> if (session.paymentAttempt != null) "查询支付结果" else "支付"
        session == null -> when {
            precheckFresh && precheck != null && !precheck.skipConfirmation -> "确认计费并开锁"
            state.inspected != null && state.scannedBikeNo != null -> "确认计费并开锁"
            state.scannedBikeNo != null -> "重新检查车辆"
            else -> "重新扫码"
        }
        else -> "重新检查车辆"
    }
    val primaryAction = when {
        session?.dismissible == true -> null
        !state.connected -> HellobikePrimaryAction.Login
        state.authExpired -> HellobikePrimaryAction.Login
        state.locationPermissionRequired -> HellobikePrimaryAction.Permission
        state.locationDisabled -> HellobikePrimaryAction.LocationSettings
        session == null && (state.checkingCard || state.loadingDevice || state.locating) -> null
        session == null && precheck != null && precheckFresh && !precheck.skipConfirmation -> HellobikePrimaryAction.Unlock
        session == null && precheck != null && !precheckFresh -> HellobikePrimaryAction.Check
        session == null && state.inspected != null && state.scannedBikeNo != null -> HellobikePrimaryAction.ConfirmUnlock
        session?.temporaryAction != null -> HellobikePrimaryAction.Refresh
        phase == HellobikePhase.Riding && session.temporarilyLocked -> HellobikePrimaryAction.Resume
        phase == HellobikePhase.Riding -> HellobikePrimaryAction.Return
        phase == HellobikePhase.Opening || phase == HellobikePhase.Closing -> HellobikePrimaryAction.Refresh
        // Ended 主操作仅当 checkingBill || state.canShowPayment 才显示；有卡 0 元/不可支付时不再露出支付按钮。
        phase == HellobikePhase.Ended -> HellobikePrimaryAction.Payment.takeIf {
            endedPaymentAvailable(state) || session?.paymentAttempt != null
        }
        session != null -> HellobikePrimaryAction.Check
        state.scannedBikeNo != null -> HellobikePrimaryAction.Check
        else -> HellobikePrimaryAction.Check
    }
    val title = when (phase) {
        HellobikePhase.Riding, HellobikePhase.Closing -> "骑行进度"
        HellobikePhase.Ended -> "骑行结束"
        else -> "扫码骑行"
    }
    val stage = when (phase) { null -> "ready"; HellobikePhase.Ended -> "ended"; else -> "progress" }
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    var topBarListState by remember { mutableStateOf<LazyListState?>(null) }
    LifeDeviceShell(title, scrollBehavior, onBack, { help = true }, true, listState = topBarListState, footer = {
        LifeDeviceActionFooter("hellobike-action-footer") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (phase == HellobikePhase.Riding && session.temporaryAction == null) {
                    key(feedbackIdentity, session.temporarilyLocked) {
                        if (session.temporarilyLocked) Button({ retryFeedback.dispatch(model::checkClose) },
                            Modifier.weight(1f).testTag("hellobike-paused-return"), enabled = interactive && !busy) { Text("还车") }
                        else if (session.temporaryLockSupported) Button({ retryFeedback.dispatch(model::checkTemporaryLock) },
                            Modifier.weight(1f).testTag("hellobike-temporary-lock"), enabled = interactive && !busy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.checkingTemporaryLock) CircularProgressIndicator(Modifier.size(16.dp).testTag("hellobike-action-progress"))
                                ContentFade(if (state.checkingTemporaryLock) "正在检查…" else "临时锁车") { Text(it) }
                            }
                        }
                    }
                }
                // 替换操作会取消进行中的按压，而不是把松开事件绑到新动作上。
                if (primaryAction != null) {
                    key(feedbackIdentity, primaryAction, state.precheck.takeIf { primaryAction == HellobikePrimaryAction.Unlock }) {
                        val needsScannedBike = primaryAction != HellobikePrimaryAction.Login &&
                            primaryAction != HellobikePrimaryAction.Permission &&
                            primaryAction != HellobikePrimaryAction.LocationSettings
                        Button({ when (primaryAction) {
                            HellobikePrimaryAction.Login -> model.connectAccount(false)
                            HellobikePrimaryAction.Permission, HellobikePrimaryAction.Check -> retryFeedback.dispatch(model::retryDeviceCheck)
                            HellobikePrimaryAction.LocationSettings -> {
                                model.dismissLocationDisabledDialog()
                                context.openSystemLocationSettings()
                            }
                            HellobikePrimaryAction.Return -> retryFeedback.dispatch(model::checkClose)
                            HellobikePrimaryAction.Refresh -> retryFeedback.dispatch(model::refreshState)
                            HellobikePrimaryAction.Payment -> model.showPayment()
                            HellobikePrimaryAction.Unlock -> model.startRide(state.precheck)
                            HellobikePrimaryAction.Resume -> model.resumeRide()
                            HellobikePrimaryAction.ConfirmUnlock -> retryFeedback.dispatch(model::confirmUnlock)
                        } }, enabled = interactive && !busy && (!needsScannedBike || session != null || state.scannedBikeNo != null),
                            modifier = Modifier.weight(1f).pressMotion(scale = 0.98f, enabled = interactive && !busy)
                                .testTag("hellobike-primary-action"),
                            colors = ButtonDefaults.buttonColorsPrimary()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!state.checkingTemporaryLock && (state.restoring || state.busy || state.loadingDevice ||
                                        state.locating || state.locationPermissionRequest != null || retryFeedback.dispatching)) {
                                    CircularProgressIndicator(Modifier.size(16.dp).testTag("hellobike-action-progress"))
                                }
                                ContentFade(primary) { Text(it) }
                            }
                        }
                    }
                }
            }
            if (session == null) DashboardLink("重新扫码", onScan, enabled = interactive && !busy, arrow = false,
                modifier = Modifier.testTag("hellobike-rescan"), color = DashboardPalette.muted)
            else Button(onBack, Modifier.fillMaxWidth(), enabled = interactive) { Text("返回") }
        }
    }) { padding ->
        AnimatedContent(stage, Modifier.fillMaxSize(), transitionSpec = {
            ((fadeIn(tween(ContentMotion.Append, delayMillis = 120)) +
                slideInVertically(tween(ContentMotion.Append, delayMillis = 120)) { it / 45 })
                togetherWith fadeOut(tween(120))).using(SizeTransform(clip = false))
        }, label = "hellobike-device-stage") { displayedStage ->
            val display = rememberWhileShown(displayedStage == stage,
                state.copy(phone = "", code = "", slider = null, paymentLaunch = null))
            val ride = display.session
            val listState = rememberLazyListState()
            val bannerNowSeconds = System.currentTimeMillis() / 1000L
            val bannerKind = rideCardBannerKind(display.connected, display.authExpired, display.restoring,
                display.cardAccess, display.cardExpireSecond, bannerNowSeconds)
            val vehicle = display.precheck ?: display.inspected
            SideEffect { if (displayedStage == stage) topBarListState = listState }
            DashboardPullToRefresh(
                loading = display.loadingDevice || display.locating,
                onRefresh = {
                    if (interactive && displayedStage == stage && !display.busy && !display.paymentInFlight &&
                        ride?.phase != HellobikePhase.Ended && !display.locationPermissionRequired &&
                        !display.locationDisabled && display.locationPermissionRequest == null) model.retryDeviceCheck()
                },
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp),
                scrollBehavior = scrollBehavior,
                readIdentity = feedbackIdentity,
            ) {
                LazyColumn(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)
                    .testTag("hellobike-device-page"), state = listState,
                    contentPadding = PaddingValues(top = padding.calculateTopPadding() + 16.dp,
                        bottom = padding.calculateBottomPadding() + 20.dp, start = 16.dp, end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // 顶部统一骑行卡条幅：有卡/无卡共用同一单车页，条幅不阻塞操作。
                    item(key = "hellobike-card-banner") {
                        RideCardBanner(
                            kind = bannerKind,
                            enabled = interactive && !busy && !display.loadingDevice,
                            onOpenCards = onOpenCards,
                            onRetry = { retryFeedback.dispatch(model::retryCardCheck) },
                        )
                    }
                    if (display.authExpired) item(key = "hellobike-auth-expired") {
                        AuthExpiredNotice(model, interactive && !busy, Modifier.testTag("hellobike-auth-expired-notice"))
                    }
                    if (!display.restoring && !display.connected && !display.authExpired) item(key = "hellobike-login-notice") {
                        InlineLifeLoginNotice(true, { model.connectAccount(false) },
                            enabled = interactive && displayedStage == stage,
                            text = "登录哈啰，继续扫码骑行", tag = "hellobike-device-login-notice")
                    }
                    if (display.recoveryRequired) item(key = "hellobike-recovery") { HellobikeRecoveryNotice(model, interactive && !busy) }
                    if (ride == null) {
                        item(key = "hellobike-hero") { LifeDeviceHero("哈啰单车", display.region?.label.orEmpty(), LifeFeature.Ride) }
                        item(key = "hellobike-device-info") {
                            LifeDeviceInfoCard(buildList {
                                display.scannedBikeNo?.let { add("车辆编号" to it) }
                                add("服务提供方" to "哈啰")
                            }, "hellobike-device-info")
                        }
                        item(key = "hellobike-precheck") {
                            val noticeTitle = when {
                                display.restoring -> "正在恢复账号"
                                display.authExpired -> "哈啰登录已失效"
                                display.checkingCard -> "正在确认骑行卡"
                                display.loadingDevice -> "正在检查车辆"
                                vehicle != null -> "计费规则"
                                !display.connected -> "登录后继续查询车辆"
                                else -> "等待检查车辆"
                            }
                            val noticeDetail = when {
                                noticeTitle == "计费规则" -> vehicle?.priceRule?.takeIf(String::isNotBlank)
                                    ?: "车辆信息已获取，点击「确认计费并开锁」继续。"
                                display.authExpired -> "哈啰登录已失效，请重新登录后继续。"
                                display.checkingCard -> "正在核对该账号的骑行卡状态。"
                                display.loadingDevice -> "正在获取车辆信息与计费规则。"
                                !display.connected -> "登录哈啰账号后查看车辆信息与计费规则。"
                                else -> "扫码后查看车辆信息与计费规则；骑行卡生效时可自动开锁，其他情况确认计费后开锁。"
                            }
                            LifeDeviceNoticeCard(noticeTitle, noticeDetail, "hellobike-precheck")
                        }
                        vehicle?.notice?.takeIf(String::isNotBlank)?.let { notice ->
                            item(key = "hellobike-official-notice") { LifeDeviceNoticeCard("哈啰提示", notice, "hellobike-official-notice") }
                        }
                        if (display.precheck != null && display.precheck?.fresh(clock) == false) item(key = "hellobike-precheck-stale") {
                            Text("车辆检查已过期，请重新检查", fontSize = 12.sp, color = DashboardPalette.muted)
                        }
                    } else {
                        if (ride.phase != HellobikePhase.Opening) item(key = "hellobike-progress") {
                            LifeDeviceProgress(ride.phase == HellobikePhase.Ended, ride.title, "骑行已结束",
                                if (ride.settled) "本笔费用已结清" else "车辆已结束本次骑行",
                                ride.startedAtMillis, ride.endedAtMillis, "hellobike",
                                "骑行参考计时", "实际时长与费用以哈啰记录为准")
                        }
                        item(key = "hellobike-ride-info") {
                            LifeDeviceInfoCard(buildList {
                                add("车辆编号" to ride.bikeNo)
                                ride.region?.label?.takeIf(String::isNotBlank)?.let { add("地区" to it) }
                                ride.amount?.let { add("骑行费用" to "¥$it") }
                                if (ride.phase == HellobikePhase.Ended) add("费用状态" to ride.title)
                                ride.distance?.let { add("骑行距离" to "$it 公里") }
                                add("服务提供方" to "哈啰")
                            }, "hellobike-device-info")
                        }
                        if (ride.phase != HellobikePhase.Ended) item(key = "hellobike-usage-notice") {
                            LifeDeviceNoticeCard(
                                if (ride.phase == HellobikePhase.Riding && !ride.temporarilyLocked && ride.temporaryAction == null)
                                    "到达后记得还车" else ride.title,
                                when (ride.phase) {
                                    HellobikePhase.Opening -> "正在读取车辆响应。请留意现场锁具，结果待确认时继续查询原订单。"
                                    HellobikePhase.Riding -> when {
                                        ride.temporaryAction != null -> "已提交${if (ride.temporaryAction == HellobikeTemporaryAction.Lock) "临时锁车" else "继续骑行"}，正在确认车辆状态。请留意现场锁具。"
                                        ride.temporarilyLocked -> "临时锁车期间继续计费，时限结束后车辆会自动开锁。需要继续使用时点击继续骑行，结束用车请还车。"
                                        else -> "请在允许停车的位置还车。离开页面不会结束骑行，可从付款页继续查看。"
                                    }
                                    HellobikePhase.Closing -> "已提交关锁，正在查询本次还车结果。请核对现场锁具状态。"
                                    HellobikePhase.Ended -> ""
                                }, "hellobike-usage-notice")
                        }
                    }
                    if (ride != null && ride.phase == HellobikePhase.Ended && !ride.dismissible && ride.paymentAttempt != null) {
                        item(key = "hellobike-payment-query-manual") {
                            PaymentQueryNotice(model, blocked = ride.paymentAttempt.queryBlocked,
                                enabled = interactive && !busy && !display.paymentInFlight)
                        }
                    }
                    item(key = "hellobike-device-error-slot") {
                        AnimatedInlineError(display.error
                            ?: display.paymentFeedback?.detail.takeIf { ride?.dismissible == false && !display.canShowPayment },
                            Modifier.testTag("hellobike-device-error"), preserveMessage = true)
                    }
                }
            }
        }
    }
    val temporaryProof = state.temporaryLockProof
    val temporaryConfirm = interactive && temporaryProof != null && temporaryProof.sessionId == session?.sessionId &&
        session.phase == HellobikePhase.Riding && !session.temporarilyLocked && session.temporaryAction == null
    OverlayDialog(show = temporaryConfirm, title = "确认临时锁车", summary =
        "临时锁车期间按正常骑行时间收费。" + (temporaryProof?.canPauseSeconds?.let { "本次最多可临时锁车${(it.toLong() + 59) / 60}分钟。" } ?: "") +
            "临时锁车时间结束后，车辆会自动开锁进入骑行中。", onDismissRequest = model::dismissTemporaryLock) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(model::dismissTemporaryLock, Modifier.weight(1f), enabled = temporaryConfirm && !busy) { Text("取消") }
            Button(model::commitTemporaryLock, Modifier.weight(1f).testTag("hellobike-confirm-temporary-lock"),
                enabled = temporaryConfirm && !busy, colors = ButtonDefaults.buttonColorsPrimary()) { Text("确定锁车") }
        }
    }
    val proof = state.closeProof
    val confirm = interactive && proof != null && proof.sessionId == session?.sessionId
    val confirming by rememberUpdatedState(confirm)
    OverlayDialog(show = confirm, title = "确认还车", summary = if (proof?.fresh(clock) == true)
        proof.detail ?: "此处可以还车。请停稳车辆，确认后留意车锁是否关闭。" else "位置已过期，请返回后重新还车。",
        onDismissRequest = model::dismissClose) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(model::dismissClose, Modifier.weight(1f), enabled = confirming) { Text("暂不还车") }
            Button(model::commitClose, Modifier.weight(1f).testTag("hellobike-confirm-close"),
                enabled = confirming && proof?.fresh(clock) == true && !busy,
                colors = ButtonDefaults.buttonColorsPrimary()) { Text("确认还车") }
        }
    }
    AppScrollableBottomSheet(show = active && help, title = "骑行帮助",
        onDismissRequest = { help = false }) { headerPadding ->
        Column(Modifier.fillMaxWidth().bottomSheetSafeArea().verticalScroll(rememberScrollState()).padding(headerPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("扫描哈啰普通单车二维码后，会先展示车辆信息与计费规则；骑行卡生效时可按官方规则自动开锁，其他情况确认计费后开锁。请在车辆旁扫码并留意锁具。骑行中支持的车辆可临时锁车，锁车期间继续计费，时限结束后自动开锁。骑行中可从付款页状态卡返回；离开页面不会还车。停好车辆后点击还车，按哈啰返回的要求决定是否需要再次确认，并留意锁具是否关闭。骑行结束后自动核对费用，支持平台返回的余额、支付宝和普通银联。需要实名认证、蓝牙、异常停车或其他支付方式时，请在哈啰处理。",
                fontSize = 13.sp, lineHeight = 22.sp, color = DashboardPalette.muted)
            Button({ help = false }, Modifier.fillMaxWidth(), enabled = active && help,
                colors = ButtonDefaults.buttonColorsPrimary()) { Text("知道了") }
        }
    }
    // 系统定位关闭：一次性弹窗；关闭后主操作仍保留「打开系统定位」，返回后自动重新定位。
    LocationDisabledDialog(show = active && state.locationDisabledDialog, onDismiss = model::dismissLocationDisabledDialog,
        onOpenSettings = {
            model.dismissLocationDisabledDialog()
            context.openSystemLocationSettings()
        })
    // 收银台只在设备页 active 且满足支付门禁时挂载，避免空收银台常驻。
    HellobikePaymentSheet(showPayment, state, model)
}

@Composable
private fun HellobikeRecoveryNotice(model: HellobikeViewModel, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LifeDeviceNoticeCard("请核对原订单", "本机的部分骑行记录无法恢复。请在哈啰核对未结束的骑行和待付费用，再继续使用。",
            "hellobike-recovery-notice")
        TextButton(text = "已在哈啰核对", onClick = model::acknowledgeRecovery, enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag("hellobike-recovery-acknowledge"))
    }
}

@Composable
private fun AuthExpiredNotice(model: HellobikeViewModel, enabled: Boolean, modifier: Modifier = Modifier) {
    val cs = MiuixTheme.colorScheme
    Card(modifier.fillMaxWidth(), cornerRadius = 24.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(DeviceIcons.Warning, contentDescription = null, modifier = Modifier.size(20.dp), tint = cs.error)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("哈啰登录已失效，请重新登录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                Text("本机账号和订单记录仍然保留。", fontSize = 12.sp, color = DashboardPalette.muted)
            }
            CompactButton("重新登录", { model.connectAccount(false) }, Modifier.testTag("hellobike-relogin"), enabled = enabled)
        }
    }
}

@Composable
private fun PaymentQueryNotice(model: HellobikeViewModel, blocked: Boolean, enabled: Boolean) {
    Card(Modifier.fillMaxWidth().testTag(if (blocked) "hellobike-query-blocked" else "hellobike-query-pending"),
        cornerRadius = 24.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (blocked) "支付结果暂未确认" else "付款结果待确认",
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onSurface)
                Text(if (blocked) "支付结果暂未确认，请稍后点击查询" else "已保留本机支付记录，点击可核对本次付款结果",
                    fontSize = 12.sp, lineHeight = 18.sp, color = DashboardPalette.muted)
            }
            CompactButton("查询支付结果", model::queryPaymentManually,
                Modifier.testTag("hellobike-query-payment-manual"), enabled = enabled)
        }
    }
}

/** 顶部骑行卡条幅：红/黄/中性共用同一位置，淡入展开、淡出收起、状态切换带微纵移与弹簧尺寸。 */
@Composable
private fun RideCardBanner(kind: RideCardBannerKind, enabled: Boolean, onOpenCards: () -> Unit, onRetry: () -> Unit) {
    val visible = kind != RideCardBannerKind.Hidden
    val displayed = rememberWhileShown(visible, kind.takeIf { it != RideCardBannerKind.Hidden } ?: RideCardBannerKind.NeutralActive)
    AnimatedVisibility(
        visible = visible,
        enter = AppMotion.enter,
        exit = AppMotion.exit,
    ) {
        AnimatedContent(
            targetState = displayed,
            contentKey = { it },
            transitionSpec = {
                ((fadeIn(tween(AppMotion.fadeInMs)) +
                    slideInVertically(tween(AppMotion.fadeInMs)) { height -> height / 10 }) togetherWith
                    fadeOut(tween(AppMotion.fadeOutMs))).using(SizeTransform { _, _ -> AppMotion.layout() })
            },
            label = "rideCardBannerState",
        ) { shown ->
            val dark = isSystemInDarkTheme()
            val cs = MiuixTheme.colorScheme
            val containerTarget = when (shown) {
                RideCardBannerKind.NoCard, RideCardBannerKind.Uncertain ->
                    cs.error.copy(alpha = if (dark) .18f else .08f)
                RideCardBannerKind.Expiring ->
                    if (dark) Color(0xFF3D3118) else Color(0xFFFFF3D6)
                RideCardBannerKind.NeutralActive -> cs.surfaceContainer
                RideCardBannerKind.Hidden -> cs.surfaceContainer
            }
            val inkTarget = when (shown) {
                RideCardBannerKind.NoCard, RideCardBannerKind.Uncertain -> cs.error
                RideCardBannerKind.Expiring -> if (dark) Color(0xFFFFD27D) else Color(0xFF8A5A00)
                else -> cs.onSurface
            }
            val iconTarget = when (shown) {
                RideCardBannerKind.Expiring -> if (dark) Color(0xFFFFD27D) else Color(0xFFC07A00)
                RideCardBannerKind.NoCard, RideCardBannerKind.Uncertain -> cs.error
                else -> cs.primary
            }
            val container by animateColorAsState(containerTarget, tween(AppMotion.colorMs), label = "bannerContainer")
            val ink by animateColorAsState(inkTarget, tween(AppMotion.colorMs), label = "bannerInk")
            val iconTint by animateColorAsState(iconTarget, tween(AppMotion.colorMs), label = "bannerIconTint")
            val title = when (shown) {
                RideCardBannerKind.NoCard -> "暂无可用骑行卡/已过期"
                RideCardBannerKind.Uncertain -> "骑行卡状态暂未确认"
                RideCardBannerKind.Expiring -> "骑行卡即将过期"
                RideCardBannerKind.NeutralActive -> "骑行卡生效中"
                RideCardBannerKind.Hidden -> ""
            }
            val detail = when (shown) {
                RideCardBannerKind.NoCard -> "开锁将按普通计费，仍可确认计费并开锁；开通骑行卡后可享卡权益。"
                RideCardBannerKind.Uncertain -> "未能确认骑行卡状态，请重试；仍可确认计费并手动开锁。"
                RideCardBannerKind.Expiring -> "当前骑行卡7天内到期，开锁时将按骑行卡规则自动开锁。"
                RideCardBannerKind.NeutralActive -> "当前普通单车骑行卡有效，开锁时可自动开锁。"
                RideCardBannerKind.Hidden -> ""
            }
            val actionLabel = when (shown) {
                RideCardBannerKind.NoCard -> "去开卡"
                RideCardBannerKind.Uncertain -> "重试"
                RideCardBannerKind.Expiring -> "去续卡"
                else -> null
            }
            val actionTag = when (shown) {
                RideCardBannerKind.NoCard -> "hellobike-card-banner-open"
                RideCardBannerKind.Uncertain -> "hellobike-card-banner-retry"
                RideCardBannerKind.Expiring -> "hellobike-card-banner-renew"
                else -> ""
            }
            val action = when (shown) {
                RideCardBannerKind.NoCard, RideCardBannerKind.Expiring -> onOpenCards
                RideCardBannerKind.Uncertain -> onRetry
                else -> null
            }
            Row(
                Modifier.fillMaxWidth()
                    .background(container, RoundedCornerShape(20.dp))
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("hellobike-card-banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.weight(1f).padding(start = 16.dp, top = 13.dp, bottom = 13.dp, end = if (actionLabel == null) 16.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BannerIcon(shown, iconTint)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ink,
                            modifier = Modifier.testTag("hellobike-card-banner-title"))
                        Text(detail, fontSize = 12.sp, lineHeight = 18.sp, color = ink.copy(alpha = .76f),
                            modifier = Modifier.testTag("hellobike-card-banner-detail"))
                    }
                }
                if (actionLabel != null && action != null) {
                    CompactButton(actionLabel, action,
                        Modifier.padding(end = 8.dp).pressMotion(scale = 0.98f, enabled = enabled)
                            .testTag(actionTag), enabled = enabled)
                }
            }
        }
    }
}

/** 红/黄图标轻微呼吸；系统动画缩放为 0 时保持静止。 */
@Composable
private fun BannerIcon(kind: RideCardBannerKind, tint: Color) {
    val context = LocalContext.current
    val breathing = kind == RideCardBannerKind.NoCard || kind == RideCardBannerKind.Uncertain ||
        kind == RideCardBannerKind.Expiring
    val animationsEnabled = remember {
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        scale > 0f && ValueAnimator.areAnimatorsEnabled()
    }
    val icon = if (kind == RideCardBannerKind.NeutralActive) DeviceIcons.Bike else DeviceIcons.Warning
    if (breathing && animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "bannerIconBreath")
        val alpha by transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "bannerIconAlpha",
        )
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint.copy(alpha = alpha))
    } else {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
    }
}

/** 登录弹层全局挂载入口（设置页「登录哈啰」也可用）。 */
@Composable
internal fun BikeLogin(model: HellobikeViewModel, state: HellobikeUiState) = HellobikeLoginSheet(state, model)

@Composable
internal fun BikeHeader(title: String, onBack: () -> Unit, onHelp: (() -> Unit)? = null) {
    SmallTopAppBar(title = title, navigationIcon = {
        IconButton(onClick = onBack) { Icon(MiuixIcons.Back, contentDescription = "返回", modifier = Modifier.size(22.dp)) }
    }, actions = {
        if (onHelp != null) IconButton(onClick = onHelp) {
            Icon(MiuixIcons.Info, contentDescription = "骑行帮助", modifier = Modifier.size(22.dp))
        }
    })
}
