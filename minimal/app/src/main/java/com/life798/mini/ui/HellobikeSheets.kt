package com.life798.mini.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.hellobike.cards.HellobikeCardsState
import com.life798.mini.hellobike.model.HellobikeSlider
import com.life798.mini.hellobike.core.HellobikeUiState
import com.life798.mini.hellobike.core.HellobikeViewModel
import com.life798.mini.hellobike.core.LifePaymentFeedback
import com.life798.mini.hellobike.core.RechargePhase
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class HellobikeLoginPage { Phone, Verification }
private enum class HellobikePaymentPage { Methods, Result }

/** 哈啰登录弹层：手机号/验证码、滑块安全验证（母本 HellobikePages.kt）。 */
@Composable
internal fun HellobikeLoginSheet(state: HellobikeUiState, model: HellobikeViewModel, active: Boolean = true) {
    val show = active && state.loginVisible
    val showing by rememberUpdatedState(show)
    val currentState by rememberUpdatedState(state)
    val keyboard = LocalSoftwareKeyboardController.current
    val page = rememberWhileShown(show, if (state.sliderVerification) HellobikeLoginPage.Verification else HellobikeLoginPage.Phone)
    val currentPage by rememberUpdatedState(page)
    LifeAccountLoginSheet(show, if (page == HellobikeLoginPage.Verification) "安全验证"
        else if (state.changingAccount) "更换哈啰账户" else "登录哈啰", "hellobike-login-sheet", {
        keyboard?.hide(); model.dismissLogin()
    }) {
        SheetPageContent(currentPage) { displayPage, interactive ->
            // 只保留展示字段；验证码等仍由模型状态提供。
            val display = rememberWhileShown(showing && interactive,
                currentState.copy(slider = null, code = "", paymentLaunch = null))
            val enabled = showing && interactive && !currentState.loggingIn && !currentState.sendingCode &&
                !currentState.sliderLoading && !currentState.accountBusy
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (displayPage == HellobikeLoginPage.Verification) {
                    if (currentState.sliderLoading) Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp).testTag("hellobike-slider-loading"))
                    }
                    if (showing && interactive) currentState.slider?.let { slider ->
                        HellobikeSliderContent(slider, currentState.sliderOffset, model::sliderOffsetChanged, enabled,
                            onFinished = { if (enabled) model.sendCode(submitSlider = true) })
                    }
                    if (currentState.sendingCode) Text("正在验证…", fontSize = 13.sp, color = DashboardPalette.muted)
                    AnimatedInlineError(display.loginError, preserveMessage = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(text = "返回登录", onClick = model::cancelSlider, enabled = enabled,
                            modifier = Modifier.testTag("hellobike-slider-back"))
                        TextButton(text = "换一张", onClick = model::refreshSlider, enabled = enabled,
                            modifier = Modifier.testTag("hellobike-slider-refresh"))
                    }
                } else {
                    DigitTextField(value = display.phone, onValueChange = model::phoneChanged, label = "手机号",
                        maxLength = 11, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("hellobike-login-phone"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        DigitTextField(value = if (showing && interactive) currentState.code else "",
                            onValueChange = model::codeChanged, label = "短信验证码", maxLength = 8, enabled = enabled,
                            modifier = Modifier.weight(1f).testTag("hellobike-login-code"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (enabled) { keyboard?.hide(); model.login() }
                            }))
                        TextButton(text = when {
                            display.sendingCode -> "发送中…"
                            display.codeSeconds > 0 -> "${display.codeSeconds} 秒"
                            else -> "发送验证码"
                        }, onClick = { keyboard?.hide(); model.sendCode() },
                            enabled = enabled && display.phone.length == 11 && display.codeSeconds == 0,
                            modifier = Modifier.testTag("hellobike-send-code"))
                    }
                    InlineErrorGroup(display.loginError, 16.dp, preserveMessage = true) {
                        Button(onClick = { keyboard?.hide(); model.login() },
                            enabled = enabled && display.phone.length == 11 && currentState.code.length in 4..8,
                            modifier = Modifier.fillMaxWidth().testTag("hellobike-login-submit"),
                            colors = ButtonDefaults.buttonColorsPrimary()) {
                            Text(if (display.loggingIn) "正在登录…" else if (display.changingAccount) "登录并更换账户" else "登录并继续",
                                fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        }
                    }
                }
                // 定位提醒只做文字提示，不检查、不阻断登录。
                Text("哈啰开锁需要手机定位；未授权或定位未开启不影响登录，开锁前会提示开启。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = DashboardPalette.muted,
                    modifier = Modifier.testTag("hellobike-login-location-hint"))
            }
        }
    }
}

@Composable
internal fun HellobikeSliderContent(slider: HellobikeSlider, offset: Int, onOffset: (Int) -> Unit, enabled: Boolean,
    onFinished: () -> Unit) {
    val background = remember(slider.background) {
        BitmapFactory.decodeByteArray(slider.background, 0, slider.background.size)?.asImageBitmap()
    }
    val piece = remember(slider.piece) {
        BitmapFactory.decodeByteArray(slider.piece, 0, slider.piece.size)?.asImageBitmap()
    }
    if (background == null || piece == null) {
        AnimatedInlineError("验证图片加载失败，请刷新", preserveMessage = true)
        return
    }
    Column(Modifier.fillMaxWidth().testTag("hellobike-slider"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("拖动滑块，将拼图放入缺口", fontSize = 12.sp, color = DashboardPalette.muted)
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(slider.width.toFloat() / slider.height)) {
            val scale = maxWidth / slider.width
            Image(background, contentDescription = "滑块验证背景", modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds)
            Image(piece, contentDescription = "滑块拼图",
                modifier = Modifier.offset(x = scale * offset, y = scale * slider.y)
                    .size(scale * slider.pieceWidth, scale * slider.pieceHeight))
        }
        Slider(value = offset.toFloat(), onValueChange = { onOffset(it.roundToInt().coerceIn(0, slider.maximum)) },
            valueRange = 0f..slider.maximum.toFloat(), onValueChangeFinished = onFinished,
            enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("hellobike-slider-drag"))
    }
}

/** 一笔骑行费用的收银台（母本 HellobikePages.kt → PaymentDialogContent）。 */
@Composable
internal fun HellobikePaymentSheet(show: Boolean, state: HellobikeUiState, model: HellobikeViewModel) {
    val currentState by rememberUpdatedState(state)
    val result = state.paymentFeedback?.takeUnless { it.phase == RechargePhase.Creating }
    val isResult = result != null
    val attempt = state.session?.paymentAttempt
    val resultDisplay = rememberWhileShown(show && isResult, HellobikePaymentResultDisplay(
        result?.phase?.let { if (it == RechargePhase.TimedOut) RechargePhase.Checking else it } ?: RechargePhase.Checking,
        result?.loading == true,
        attempt?.displayAmount ?: state.payDetail?.amount ?: state.session?.amount ?: attempt?.orders?.singleOrNull()?.amount,
        result?.detail, when (attempt?.channel) { "003" -> "哈啰"; "1201" -> "银联"; else -> "支付宝" },
        cancelled = result?.cancelled == true, canResume = result?.cancelled == true && state.canShowPayment))
    val page = rememberWhileShown(show, if (isResult) HellobikePaymentPage.Result else HellobikePaymentPage.Methods)
    val currentPage by rememberUpdatedState(page)
    val currentResult by rememberUpdatedState(resultDisplay)
    PaymentSheetPages(show, page, { it == HellobikePaymentPage.Result }, if (isResult) null else "付款",
        model::dismissPayment, Modifier.testTag("hellobike-payment-sheet")) { shownPage, enabled ->
        if (shownPage == HellobikePaymentPage.Result) {
            val display = currentResult
            PaymentResultContent(display.phase, display.loading, 0, display.detail, model::dismissPayment, subject = "支付",
                enabled = enabled && currentPage == HellobikePaymentPage.Result &&
                    (!currentState.busy || display.phase == RechargePhase.Paid),
                onCheck = model::queryPaymentManually, paymentApp = display.paymentApp, preserveError = true,
                cancelled = display.cancelled,
                onResumePayment = if (display.canResume) model::continueCancelledPayment else null,
                amountYuan = display.amount ?: "—")
        } else {
            val display = rememberWhileShown(enabled && currentPage == HellobikePaymentPage.Methods,
                currentState.copy(phone = "", code = "", slider = null, paymentLaunch = null))
            val options = display.payOptions
            val selected = options.indexOfFirst { it.selectionId == currentState.paymentMethod }.takeIf { it >= 0 }
                ?: options.indexOfFirst { it.channel.available && !it.channel.needsOpen }.coerceAtLeast(0)
            val option = options.getOrNull(selected)
            PaymentFixedAmount(option?.amount ?: display.payDetail?.amount, display.paymentLoading)
            PaymentMethodActions(options.map { it.channel.name }, selected,
                { model.selectPaymentMethod(options[it].selectionId) },
                if (display.busy) "正在发起…" else option?.channel?.name?.let { "${it}支付" } ?: "确认支付",
                { if (enabled && option != null) model.pay(option.selectionId) },
                enabled = enabled && currentPage == HellobikePaymentPage.Methods && !currentState.busy &&
                    !currentState.paymentLoading && !currentState.paymentInFlight,
                canSubmit = option?.channel?.available == true && !option.channel.needsOpen && currentState.canShowPayment,
                error = display.error ?: display.paymentNotice ?: option?.channel?.remark
                    ?: "暂无可用的支付方式".takeIf { display.canShowPayment && !display.paymentLoading && options.isEmpty() },
                modifier = Modifier.testTag("hellobike-pay-submit"), preserveError = true,
                onCancel = model::dismissPayment)
        }
    }
}

private data class HellobikePaymentResultDisplay(val phase: RechargePhase, val loading: Boolean, val amount: String?,
    val detail: String?, val paymentApp: String, val cancelled: Boolean, val canResume: Boolean)

/** 购卡收银台（母本 HellobikeAccountContent.kt：两页语义 + 横向支付方式 + 结果页）。 */
@Composable
internal fun HellobikeCardPaymentSheet(show: Boolean, state: HellobikeCardsState, model: HellobikeViewModel) {
    val controller = model.cards
    val isResult = state.feedback != null && state.feedback.phase != RechargePhase.Creating
    val page = rememberWhileShown(show, if (isResult) HellobikePaymentPage.Result else HellobikePaymentPage.Methods)
    val currentPage by rememberUpdatedState(page)
    PaymentSheetPages(show, page, { it == HellobikePaymentPage.Result }, if (isResult) null else "付款",
        controller::dismissPayment, Modifier.testTag("hellobike-card-payment-sheet")) { shownPage, interactive ->
        val display = rememberWhileShown(interactive, state.copy(paymentLaunch = null))
        val enabled = interactive && !state.busy && !state.paymentInFlight
        val purchase = display.purchase
        val feedback = display.feedback
        if (shownPage == HellobikePaymentPage.Result) {
            val amount = purchase?.attempt?.displayAmount ?: purchase?.amount
            val cancelled = purchase?.paymentCancelled == true && feedback?.phase == RechargePhase.Failed
            PaymentResultContent(feedback?.phase ?: RechargePhase.Checking,
                display.busy || feedback?.loading == true, 0, feedback?.detail,
                if (cancelled) controller::cancelPayment else controller::dismissPayment,
                subject = "支付", enabled = enabled, onCheck = controller::checkPayment,
                paymentApp = when (purchase?.attempt?.channel) {
                    "003" -> "哈啰"; "1201" -> "银联"; else -> "支付宝"
                }, preserveError = true, cancelled = cancelled,
                onResumePayment = if (cancelled) controller::continueCancelledPayment else null,
                amountYuan = amount ?: "—")
        } else {
            val selected = display.options.indexOfFirst { it.selectionId == display.method }
            val option = display.options.getOrNull(selected)
            PaymentFixedAmount(option?.amount ?: purchase?.amount, display.busy && purchase == null,
                Modifier.testTag("hellobike-card-payment-amount"), detail = purchase?.name)
            if (purchase?.signingFields?.isNotEmpty() == true) {
                Text("连续包月，需在支付宝确认自动续费签约", fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            val error = display.paymentError ?: option?.channel?.remark
                ?: "暂无可用的付款方式，请刷新重试".takeIf { !display.busy && display.options.isEmpty() }
            PaymentMethodActions(display.options.map { it.channel.name }, selected,
                { controller.selectMethod(display.options[it].selectionId) },
                if (display.busy) "正在发起…" else if (purchase?.signingFields?.isNotEmpty() == true) "签约并支付"
                else option?.channel?.name?.let { "${it}支付" } ?: "确认支付",
                controller::pay, enabled,
                option?.channel?.available == true && purchase?.attempt == null && purchase != null,
                error = error, modifier = Modifier.testTag("hellobike-card-pay-submit"),
                preserveError = true, onCancel = controller::cancelPayment,
                cancelModifier = Modifier.testTag("hellobike-card-pay-cancel"))
            if (purchase != null && !display.busy && display.options.isEmpty()) {
                Button(onClick = controller::showPurchase, modifier = Modifier.fillMaxWidth(),
                    enabled = enabled) { Text("刷新付款方式") }
            }
        }
    }
}
