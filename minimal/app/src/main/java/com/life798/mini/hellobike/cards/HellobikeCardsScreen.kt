package com.life798.mini.hellobike.cards

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.hellobike.core.HellobikeViewModel
import com.life798.mini.hellobike.model.HellobikeCampusProduct
import com.life798.mini.hellobike.model.HellobikeUserCard
import com.life798.mini.ui.AccountEmptyCard
import com.life798.mini.ui.AccountNotice
import com.life798.mini.ui.CompactButton
import com.life798.mini.ui.ContentPlaceholder
import com.life798.mini.ui.DashboardLink
import com.life798.mini.ui.DashboardPullToRefresh
import com.life798.mini.ui.DashboardPlaceholder
import com.life798.mini.ui.HellobikeCardPaymentSheet
import com.life798.mini.ui.HellobikeCardsPlaceholder
import com.life798.mini.ui.InlineRetryFeedback
import com.life798.mini.ui.LocationDisabledDialog
import com.life798.mini.ui.LocationPermissionDialog
import com.life798.mini.ui.ReadContent
import com.life798.mini.ui.openSystemLocationSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val cardDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * LazyColumn 固定 item 顺序：0 我的卡标题 / 1 我的卡 / 2 校园卡标题 / 3 校园卡 / 4 其他骑行卡。
 * 续费按钮滚动到「展开其他骑行卡」时按这个稳定 item 下标定位。
 */
private const val OTHER_CARDS_ITEM_INDEX = 4

private enum class AccountCardMode { Loading, Empty, Cards, Error, Login, Auth, Hidden }

/** 我的骑行卡页：直拷母本 HellobikeAccountContent.kt 卡片区与购卡收银台（无账号头/换号/退出）。 */
@Composable
internal fun HellobikeCardsScreen(model: HellobikeViewModel, onBack: () -> Unit) {
    val bikeState by model.state.collectAsState()
    val controller = model.cards
    val state by controller.state.collectAsState()
    val colors = MiuixTheme.colorScheme
    val context = LocalContext.current
    val connected = bikeState.connected
    val active = true
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    var renewRequested by rememberSaveable { mutableStateOf(false) }
    var wasConnected by remember { mutableStateOf(connected) }
    LaunchedEffect(connected) {
        if (wasConnected && !connected) {
            renewRequested = false
            listState.requestScrollToItem(0)
        }
        wasConnected = connected
    }
    LaunchedEffect(renewRequested, state.ordinaryExpanded) {
        if (renewRequested && state.ordinaryExpanded) {
            // 固定 item 的下标，不再用 2 + cards.size + products.size（卡片/商品在单个 item 内，数量不影响下标）。
            listState.animateScrollToItem(OTHER_CARDS_ITEM_INDEX)
            renewRequested = false
        }
    }
    val enabled = active && !bikeState.accountBusy && !bikeState.busy && !bikeState.restoring &&
        !bikeState.loginVisible && !state.busy && !state.paymentInFlight
    val ownedMode = when {
        !connected -> AccountCardMode.Login
        state.cards.isNotEmpty() -> AccountCardMode.Cards
        state.cardsLoading -> AccountCardMode.Loading
        state.cardsError != null -> AccountCardMode.Error
        else -> AccountCardMode.Empty
    }
    val campusMode = when {
        !connected -> AccountCardMode.Login
        state.auditLoading && state.audit == null -> AccountCardMode.Loading
        state.audit?.studentApproved != true -> AccountCardMode.Auth
        state.products.isNotEmpty() -> AccountCardMode.Cards
        state.productsLoading -> AccountCardMode.Loading
        state.productsError != null -> AccountCardMode.Error
        else -> AccountCardMode.Empty
    }
    val ordinaryMode = when {
        !connected -> AccountCardMode.Login
        state.ordinaryProducts.isNotEmpty() -> AccountCardMode.Cards
        state.ordinaryLoading -> AccountCardMode.Loading
        state.ordinaryError != null -> AccountCardMode.Error
        state.ordinaryLoaded -> AccountCardMode.Empty
        else -> AccountCardMode.Hidden
    }
    Column(Modifier.fillMaxSize().background(colors.background)) {
        TopAppBar(title = "我的骑行卡", largeTitle = "我的骑行卡", color = Color.Transparent,
            scrollBehavior = scrollBehavior, navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(MiuixIcons.Back, contentDescription = "返回", modifier = Modifier.size(22.dp))
                }
            })
        DashboardPullToRefresh(loading = state.loading, onRefresh = {
            if (connected) controller.refresh()
        }, modifier = Modifier.weight(1f).fillMaxWidth(), scrollBehavior = scrollBehavior,
            readIdentity = model.restorationOwner) {
            LazyColumn(state = listState,
                modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(top = 8.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "hellobike-my-cards-title") {
                    // 保持固定 item 下标不变：失效/待确认提示并入标题 item 顶部。
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (bikeState.authExpired || state.authExpired) {
                            Card(Modifier.fillMaxWidth().testTag("hellobike-cards-auth-expired"), cornerRadius = 16.dp) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("哈啰登录已失效，请重新登录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text("本机账号与购卡记录仍然保留。", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                                    }
                                    CompactButton("重新登录", { model.connectAccount(false) },
                                        Modifier.testTag("hellobike-cards-relogin"),
                                        enabled = !bikeState.accountBusy && !bikeState.loggingIn)
                                }
                            }
                        }
                        state.purchase?.takeIf { !it.paid && it.attempt != null }?.let { purchase ->
                            val blocked = purchase.attempt?.queryBlocked == true
                            Card(Modifier.fillMaxWidth().testTag(if (blocked) "hellobike-cards-query-blocked" else "hellobike-cards-query-pending"),
                                cornerRadius = 16.dp) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(if (blocked) "支付结果暂未确认，请稍后点击查询" else "购卡付款结果待确认",
                                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text("本机购卡付款记录已保留。", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                                    }
                                    CompactButton("查询支付结果", controller::checkPayment,
                                        Modifier.testTag("hellobike-cards-query-payment"),
                                        enabled = enabled && !state.busy && !state.paymentInFlight)
                                }
                            }
                        }
                        Box(Modifier.testTag("hellobike-my-cards-title")) {
                            SmallTitle(text = "我的卡", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                item(key = "hellobike-my-cards") {
                    AccountCardsReadContent(state, ownedMode, Modifier.testTag("hellobike-my-cards-section")) { shown, mode, current ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (mode) {
                                AccountCardMode.Login -> AccountEmptyCard("查看我的骑行卡", "登录后查看卡片和有效期")
                                AccountCardMode.Loading -> HellobikeCardsPlaceholder("hellobike-my-cards-loading", owned = true)
                                AccountCardMode.Empty -> AccountEmptyCard("暂无骑行卡", "购买后可在这里查看有效期")
                                AccountCardMode.Cards -> shown.cards.forEach { card ->
                                    key(card.businessType, card.guid) {
                                        HellobikeUserCardContent(card, enabled && current, onRenew = {
                                            if (card.businessType == 1) {
                                                renewRequested = true
                                                controller.expandOrdinary(true)
                                            }
                                        })
                                    }
                                }
                                else -> Unit
                            }
                            shown.cardsError?.takeIf { mode != AccountCardMode.Login }?.let {
                                Box(Modifier.padding(horizontal = 16.dp)) { AccountNotice(it) }
                            }
                            if (connected && shown.nextPages.isNotEmpty()) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.CenterEnd) {
                                    DashboardLink("查看更多", controller::loadMore,
                                        enabled = enabled && current && !shown.loading, arrow = false)
                                }
                            }
                        }
                    }
                }
                item(key = "hellobike-campus-title") {
                    Row(Modifier.fillMaxWidth().testTag("hellobike-campus-purchase-title"),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SmallTitle(text = state.productsTitle, modifier = Modifier.fillMaxWidth())
                        }
                        val status: String? = when {
                            !connected -> ""
                            state.auditLoading && state.audit == null -> null
                            state.audit?.studentApproved == true -> "已认证"
                            state.audit?.authState == 1 -> "审核中"
                            state.audit?.authState == 3 -> "认证失败"
                            state.auditError != null -> "查询失败"
                            else -> "未认证"
                        }
                        ReadContent(status, Modifier.padding(end = 28.dp), pending = { it == null },
                            contentKey = { it == null }) { text ->
                            if (text == null) {
                                ContentPlaceholder(Modifier.width(48.dp).height(10.dp).testTag("hellobike-student-loading"))
                            } else if (text.isNotEmpty()) {
                                Text(text, Modifier.testTag("hellobike-student-status"), fontSize = 12.sp,
                                    color = if (text == "已认证") colors.primary else colors.onSurfaceVariantSummary)
                            }
                        }
                    }
                }
                item(key = "hellobike-campus-cards") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccountCardsReadContent(state, campusMode, Modifier.testTag("hellobike-campus-section")) { shown, mode, current ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (mode) {
                                    AccountCardMode.Login -> AccountEmptyCard("登录后查看校园骑行卡", "登录后可查看学生认证与可购商品")
                                    AccountCardMode.Loading -> HellobikeCardsPlaceholder("hellobike-campus-loading")
                                    AccountCardMode.Empty -> AccountEmptyCard("暂无校园卡商品", "下拉刷新后查看")
                                    AccountCardMode.Cards -> shown.products.forEach { product ->
                                        key(product.key) {
                                            HellobikeProductCard(product, enabled && current) { controller.choose(product.key) }
                                        }
                                    }
                                    AccountCardMode.Auth -> HellobikeStudentNotice(shown)
                                    else -> Unit
                                }
                                if (mode == AccountCardMode.Error || mode == AccountCardMode.Cards) {
                                    shown.productsError?.let { Box(Modifier.padding(horizontal = 16.dp)) { AccountNotice(it) } }
                                }
                            }
                        }
                        // 地区无效时不请求校园卡/其他卡商品；这里给定位提示 + 授权/重试（复用 LocationAction.Cards）。
                        if (connected && !state.ordinaryExpanded) {
                            CardLocationFeedback(state, bikeState, enabled, controller, model,
                                onOpenSettings = { context.openSystemLocationSettings() })
                        }
                    }
                }
                item(key = "hellobike-other-section") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val angle by animateFloatAsState(if (state.ordinaryExpanded) 180f else 0f,
                            tween(180), label = "OtherCardsArrow")
                        Button({ controller.expandOrdinary() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                            .testTag("hellobike-other-cards"), enabled = enabled) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(if (state.ordinaryExpanded) "收起其他骑行卡" else "展开其他骑行卡")
                                Icon(MiuixIcons.ChevronForward, contentDescription = null,
                                    modifier = Modifier.padding(start = 8.dp).size(16.dp).rotate(angle))
                            }
                        }
                        AnimatedVisibility(visible = state.ordinaryExpanded,
                            enter = fadeIn(tween(180)) + expandVertically(tween(180), expandFrom = Alignment.Top),
                            exit = fadeOut(tween(120)) + shrinkVertically(tween(120), shrinkTowards = Alignment.Top)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!connected) {
                                    AccountEmptyCard("登录后查看其他骑行卡", "登录后可查看可购骑行卡")
                                } else {
                                    CardLocationFeedback(state, bikeState, enabled && state.ordinaryExpanded, controller, model,
                                        onOpenSettings = { context.openSystemLocationSettings() })
                                    AccountCardsReadContent(state, ordinaryMode,
                                        Modifier.testTag("hellobike-other-cards-content")) { shown, mode, current ->
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            when (mode) {
                                                AccountCardMode.Cards -> shown.ordinaryProducts.forEach { product ->
                                                    key(product.key) {
                                                        HellobikeProductCard(product,
                                                            enabled && current && state.ordinaryExpanded) { controller.choose(product.key) }
                                                    }
                                                }
                                                AccountCardMode.Loading -> HellobikeCardsPlaceholder("hellobike-ordinary-loading")
                                                AccountCardMode.Empty -> AccountEmptyCard("暂无其他骑行卡", "下拉刷新后查看")
                                                else -> Unit
                                            }
                                            shown.ordinaryError?.let { Box(Modifier.padding(horizontal = 16.dp)) { AccountNotice(it) } }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // 进入页面或失败原因变化时自动弹一次；关闭后保留上方内联按钮，同一原因不重复弹。
    when (state.locationPrompt) {
        HellobikeLocationIssue.Permission -> LocationPermissionDialog(show = true,
            onDismiss = controller::dismissLocationPrompt,
            onGrant = { controller.dismissLocationPrompt(); controller.requestOrdinaryLocation() })
        HellobikeLocationIssue.Disabled -> LocationDisabledDialog(show = true,
            onDismiss = controller::dismissLocationPrompt,
            onOpenSettings = { controller.dismissLocationPrompt(); context.openSystemLocationSettings() })
        null -> Unit
    }
    HellobikeCardPaymentSheet(active && state.paymentVisible, state, model)
}

/** 定位提示 + 授权/重试（复用 LocationAction.Cards：permission 或 refresh；系统定位关闭则打开系统设置）。 */
@Composable
private fun CardLocationFeedback(
    state: HellobikeCardsState,
    bikeState: com.life798.mini.hellobike.core.HellobikeUiState,
    enabled: Boolean,
    controller: HellobikeCardsController,
    model: HellobikeViewModel,
    onOpenSettings: (() -> Unit)? = null,
) {
    val waiting = bikeState.locationPermissionRequest != null
    val disabled = state.locationIssue == HellobikeLocationIssue.Disabled
    InlineRetryFeedback(
        message = state.ordinaryLocationError,
        busy = state.ordinaryLocationLoading || waiting,
        label = when {
            disabled -> "打开系统定位"
            state.ordinaryLocationPermissionRequired && bikeState.locationPermissionBlocked -> "去设置"
            state.ordinaryLocationPermissionRequired -> "开启定位"
            else -> "重新定位"
        },
        onRetry = {
            if (disabled) onOpenSettings?.invoke() else controller.requestOrdinaryLocation()
        },
        modifier = Modifier.padding(horizontal = 16.dp).testTag("hellobike-card-location-notice"),
        enabled = enabled && !state.loading,
        busyLabel = if (waiting) "等待授权" else "正在定位",
        actionModifier = Modifier.testTag("hellobike-card-location-retry"),
        identity = model.restorationOwner,
    )
}

/** 保留各分区的淡入淡出与占位；同一模式内状态更新不重建区块。 */
@Composable
private fun AccountCardsReadContent(state: HellobikeCardsState, mode: AccountCardMode, modifier: Modifier,
    content: @Composable (HellobikeCardsState, AccountCardMode, Boolean) -> Unit) {
    ReadContent(mode to state, modifier.fillMaxWidth(), pending = { it.first == AccountCardMode.Loading },
        contentKey = { it.first }) { (shownMode, shown) ->
        val current = shownMode == mode
        Box(if (current) Modifier else Modifier) { content(shown, shownMode, current) }
    }
}

@Composable
private fun HellobikeStudentNotice(state: HellobikeCardsState) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("hellobike-campus-auth-notice"), cornerRadius = 16.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when {
                state.auditError != null -> "认证状态暂未确认"
                state.audit?.authState == 1 -> "等待学生认证审核"
                else -> "学生认证后可购买"
            }, fontSize = 14.sp)
            if (state.auditError != null) Text(state.auditError, fontSize = 12.sp, lineHeight = 18.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun HellobikeProductCard(product: HellobikeCampusProduct, enabled: Boolean, onBuy: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .testTag("hellobike-campus-product-${product.key}"), cornerRadius = 16.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(product.name, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                    if (product.description.isNotBlank()) Text(product.description, fontSize = 12.sp, lineHeight = 18.sp,
                        modifier = Modifier.testTag("hellobike-product-rules-${product.key}"),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    product.unavailableReason?.let {
                        Text(it, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("¥${product.price}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary)
                    CompactButton(if (product.signingRequired) "开通" else "购买", onBuy,
                        Modifier.widthIn(min = 70.dp).testTag("hellobike-buy-${product.key}"),
                        enabled = enabled && product.purchasable)
                }
            }
        }
    }
}

internal fun hellobikeCardExpiry(seconds: Long?): String? = seconds?.takeIf { it > 0 && it <= Long.MAX_VALUE / 1000 }
    ?.let { cardDateFormatter.format(Instant.ofEpochSecond(it)) }

@Composable
private fun HellobikeUserCardContent(card: HellobikeUserCard, enabled: Boolean, onRenew: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .testTag("hellobike-user-card-${card.guid}"), cornerRadius = 16.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(card.name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(card.statusLabel, fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                        card.remainDay?.let {
                            Text("剩余 $it 天", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                }
                if (card.renewable && card.businessType == 1) {
                    CompactButton("续费", onRenew, Modifier.widthIn(min = 70.dp)
                        .testTag("hellobike-renew-${card.guid}"), enabled = enabled)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    hellobikeCardExpiry(card.expireSecond)?.let {
                        Text("到期时间 $it", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
            }
            if (card.description.isNotBlank()) Text(card.description, fontSize = 12.sp, lineHeight = 18.sp,
                modifier = Modifier.testTag("hellobike-user-rules-${card.guid}"),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
