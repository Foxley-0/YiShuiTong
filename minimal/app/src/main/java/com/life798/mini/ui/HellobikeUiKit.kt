package com.life798.mini.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.hellobike.core.HellobikeUiState
import com.life798.mini.hellobike.core.RechargePhase
import com.life798.mini.ui.devicecard.DeviceIcons
import com.life798.mini.ui.motion.pressMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.icon.extended.Timer
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

// ---------------------------------------------------------------------------
// 母本（CaiXiaoTong）公共页面组件适配：Miuix 0.9.4 + 一水通主题。
// 名称、布局与交互语义与母本保持一致，仅替换玻璃主题与 KMP 平台层。
// ---------------------------------------------------------------------------

internal object DashboardPalette {
    val ink: Color @Composable get() = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.onSurface else Color(0xFF202329)
    val muted: Color @Composable get() = if (isSystemInDarkTheme())
        MiuixTheme.colorScheme.onSurfaceVariantSummary else Color(0xFF929CA9)
    val card: Color @Composable get() = CardDefaults.defaultColors().color
    val field: Color @Composable get() = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.surfaceContainer else Color(0xFFF0F0F0)
}

internal object ContentMotion {
    const val Fade = 150
    const val Append = 180
    const val Layout = 200
    val Easing = FastOutSlowInEasing
}

private val AppRefreshTexts = listOf("下拉刷新", "松开刷新", "正在刷新", "刷新完成")
private val LocalUserRefresh = staticCompositionLocalOf { false }

/** Background reads keep the list usable; only a user pull owns the refresh indicator. */
@Composable
internal fun DashboardPullToRefresh(loading: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(), scrollBehavior: ScrollBehavior? = null,
    readIdentity: Any? = Unit, content: @Composable () -> Unit) {
    var requested by remember(readIdentity) { mutableStateOf(false) }
    LaunchedEffect(loading, requested) { if (!loading) requested = false }
    PullToRefresh(isRefreshing = requested && loading, onRefresh = { requested = true; onRefresh() },
        modifier = modifier, contentPadding = contentPadding, topAppBarScrollBehavior = scrollBehavior,
        color = MiuixTheme.colorScheme.primary, refreshTexts = AppRefreshTexts) {
        CompositionLocalProvider(LocalUserRefresh provides requested) { content() }
    }
}

/** Reserve the same text metrics while data is unknown; placeholders expose no fake values. */
@Composable
internal fun DashboardPlaceholder(fontSize: TextUnit, modifier: Modifier = Modifier,
    fraction: Float = .6f, lineHeight: TextUnit = TextUnit.Unspecified, sample: String = "读取",
    color: Color = MiuixTheme.colorScheme.onSurface.copy(alpha = .08f)) {
    val barHeight = with(LocalDensity.current) { (fontSize * .7f).toDp() }
    Box(modifier.clearAndSetSemantics {}) {
        Text(sample, fontSize = fontSize, lineHeight = lineHeight, maxLines = 1, color = Color.Transparent)
        ContentPlaceholder(Modifier.fillMaxWidth(fraction).height(barHeight).align(Alignment.CenterStart), color = color)
    }
}

@Composable
internal fun ContentPlaceholder(modifier: Modifier = Modifier, cornerRadius: Dp = 4.dp,
    color: Color = MiuixTheme.colorScheme.onSurface.copy(alpha = .08f)) {
    Box(modifier.clearAndSetSemantics {}.background(color, RoundedCornerShape(cornerRadius)))
}

@Composable
internal fun CompactButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    TextButton(text = text, onClick = onClick, modifier = modifier, enabled = enabled,
        minHeight = 32.dp, cornerRadius = 12.dp, insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
        colors = ButtonDefaults.textButtonColors(
            color = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.surfaceContainer else MiuixTheme.colorScheme.primary.copy(alpha = .08f),
            textColor = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.primary))
}

@Composable
internal fun DashboardLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, leading: ImageVector? = null, arrow: Boolean = true,
    color: Color = MiuixTheme.colorScheme.primary, trailingArrowAtEnd: Boolean = false) {
    val contentColor = if (enabled) color else color.copy(alpha = .42f)
    Row(modifier.heightIn(min = 32.dp).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 2.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (leading != null) Icon(leading, null, Modifier.size(16.dp), tint = contentColor)
        Text(text, modifier = if (trailingArrowAtEnd) Modifier.weight(1f) else Modifier,
            fontSize = 12.sp, color = contentColor)
        if (arrow) Icon(MiuixIcons.ChevronForward, null, Modifier.size(13.dp), tint = contentColor)
    }
}

/** 原地保留组件身份的内容淡入淡出；缓存恢复不重播入场。 */
@Composable
internal fun <T> ContentFade(state: T, modifier: Modifier = Modifier, contentKey: (T) -> Any? = { it },
    animateSize: Boolean = false, content: @Composable (T) -> Unit) {
    AnimatedContent(targetState = state, modifier = modifier, contentKey = contentKey,
        transitionSpec = { fadeIn(tween(ContentMotion.Fade)) togetherWith fadeOut(tween(ContentMotion.Fade)) },
        label = "ContentFade") { displayed ->
        Box(Modifier.then(if (animateSize) Modifier.animateContentSize(tween(ContentMotion.Layout, easing = ContentMotion.Easing)) else Modifier)) {
            content(displayed)
        }
    }
}

/** 读取中先保留占位，数据到达后原地替换；高度变化带统一缓动。 */
@Composable
internal fun <T> ReadContent(state: T, modifier: Modifier = Modifier, pending: (T) -> Boolean,
    contentKey: (T) -> Any? = { it }, animateSize: Boolean = true, content: @Composable (T) -> Unit) {
    ContentFade(state, modifier, contentKey) { displayed ->
        CompositionLocalProvider(LocalReadPending provides pending(displayed)) {
            Box(Modifier.then(if (animateSize) Modifier.animateContentSize(tween(ContentMotion.Layout, easing = ContentMotion.Easing)) else Modifier)) {
                content(displayed)
            }
        }
    }
}

private val LocalReadPending = staticCompositionLocalOf { false }

@Composable
internal fun <T> rememberWhileShown(shown: Boolean, value: T): T {
    var displayed by remember { mutableStateOf(value) }
    if (shown) SideEffect { displayed = value }
    return if (shown) value else displayed
}

@Composable
internal fun rememberOverlayMounted(shown: Boolean): Boolean {
    var mounted by remember { mutableStateOf(shown) }
    if (shown) mounted = true
    return mounted
}

@Composable
internal fun rememberOverlaySession(shown: Boolean): Any {
    var wasShown by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf(Any()) }
    if (shown && !wasShown) session = Any()
    wasShown = shown
    return session
}

@Composable
internal fun Modifier.bottomSheetSafeArea(): Modifier = this.navigationBarsPadding().imePadding()

@Composable
internal fun SheetTitle(title: String?) {
    AnimatedContent(targetState = title, modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center,
        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) }, label = "SheetTitle") { text ->
        if (text != null) Text(text, modifier = Modifier.fillMaxWidth(),
            fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun Modifier.sheetContentSize(): Modifier = this

@Stable
internal class SheetPageScroll {
    private var activeScroll by mutableStateOf<androidx.compose.foundation.ScrollState?>(null)
    val offset: () -> Float = { activeScroll?.value?.toFloat() ?: 0f }

    @Composable
    fun rememberState(interactive: Boolean): androidx.compose.foundation.ScrollState {
        val scroll = rememberScrollState()
        if (interactive) SideEffect { activeScroll = scroll }
        return scroll
    }
}

/** 页面枚举做转场目标；出栈页保留绘制但不再接受操作。 */
@Composable
internal fun <T : Enum<T>> SheetPageContent(targetPage: T, modifier: Modifier = Modifier,
    content: @Composable (page: T, interactive: Boolean) -> Unit) {
    val distance = with(LocalDensity.current) { 24.dp.roundToPx() }
    AnimatedContent(targetState = targetPage, modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter, transitionSpec = {
            val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
            ((fadeIn(tween(220)) + slideInHorizontally(tween(320, easing = ContentMotion.Easing)) { direction * distance }) togetherWith
                (fadeOut(tween(180)) + slideOutHorizontally(tween(320, easing = ContentMotion.Easing)) { -direction * distance }))
                .using(SizeTransform { _, _ -> tween(320, easing = ContentMotion.Easing) })
        }, label = "SheetPage") { page ->
        Box(Modifier.fillMaxWidth().testTag("sheet-read-layout")) { content(page, page == targetPage) }
    }
}

/** 统一底部弹层：标题交给 Miuix 原生头，内容自己滚动并避开手势条。 */
@Composable
internal fun AppScrollableBottomSheet(show: Boolean, onDismissRequest: () -> Unit, title: String? = null,
    modifier: Modifier = Modifier, allowDismiss: Boolean = true,
    insideMargin: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    content: @Composable (PaddingValues) -> Unit) {
    if (!rememberOverlayMounted(show)) return
    OverlayBottomSheet(show = show, title = title, modifier = modifier, onDismissRequest = onDismissRequest,
        allowDismiss = allowDismiss, backgroundColor = MiuixTheme.colorScheme.surfaceContainer,
        renderInRootScaffold = true, enableWindowDim = true) {
        content(insideMargin)
    }
}

@Composable
internal fun LifeAccountLoginSheet(show: Boolean, title: String, tag: String, onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit) {
    val session = rememberOverlaySession(show)
    val scroll = key(session) { rememberScrollState() }
    AppScrollableBottomSheet(show = show, title = title, onDismissRequest = onDismiss) { headerPadding ->
        key(session) {
            Column(Modifier.fillMaxWidth().bottomSheetSafeArea().verticalScroll(scroll).padding(headerPadding)
                .testTag(tag), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

// ---------------------------------------------------------------------------
// 内联反馈
// ---------------------------------------------------------------------------

@Composable
internal fun FeedbackTransition(showing: Boolean, modifier: Modifier = Modifier,
    topSpacing: Dp = 0.dp, bottomSpacing: Dp = 0.dp, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = showing, modifier = modifier.fillMaxWidth(),
        enter = fadeIn(tween(ContentMotion.Fade)) + expandVertically(tween(ContentMotion.Layout, easing = ContentMotion.Easing), expandFrom = Alignment.Top),
        exit = fadeOut(tween(ContentMotion.Fade)) + shrinkVertically(tween(ContentMotion.Layout, easing = ContentMotion.Easing), shrinkTowards = Alignment.Top)) {
        Box(Modifier.fillMaxWidth().padding(top = topSpacing, bottom = bottomSpacing)) { content() }
    }
}

@Composable
internal fun InlineError(message: String?, modifier: Modifier = Modifier, maxLines: Int = 1,
    preserveMessage: Boolean = false, trailingContent: (@Composable () -> Unit)? = null) {
    if (message.isNullOrBlank()) return
    val dark = isSystemInDarkTheme()
    val container = MiuixTheme.colorScheme.error.copy(alpha = if (dark) .20f else .08f)
    val foreground = if (dark) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.error
    Row(modifier.fillMaxWidth().background(container, RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(MiuixIcons.Info, null, Modifier.size(18.dp), tint = foreground)
        Text(message, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp,
            maxLines = if (preserveMessage) Int.MAX_VALUE else maxLines,
            overflow = if (preserveMessage) TextOverflow.Clip else TextOverflow.Ellipsis, color = foreground)
        trailingContent?.invoke()
    }
}

@Composable
internal fun AnimatedInlineError(message: String?, modifier: Modifier = Modifier,
    topSpacing: Dp = 0.dp, bottomSpacing: Dp = 0.dp, preserveMessage: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null) {
    val showing = !message.isNullOrBlank()
    val target = rememberWhileShown(showing, message.orEmpty())
    FeedbackTransition(showing, topSpacing = topSpacing, bottomSpacing = bottomSpacing) {
        InlineError(target, modifier, preserveMessage = preserveMessage, trailingContent = trailingContent)
    }
}

@Composable
internal fun InlineErrorGroup(message: String?, spacing: Dp, modifier: Modifier = Modifier,
    preserveMessage: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        AnimatedInlineError(message, bottomSpacing = spacing, preserveMessage = preserveMessage)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

@Stable
internal class RetryFeedbackState(private val scope: CoroutineScope) {
    var dispatching by mutableStateOf(false)
        private set

    fun dispatch(action: () -> Unit) {
        if (dispatching) return
        dispatching = true
        scope.launch { delay(ContentMotion.Append.toLong()); dispatching = false }
        action()
    }
}

@Composable
internal fun rememberRetryFeedbackState(identity: Any? = Unit): RetryFeedbackState {
    val scope = rememberCoroutineScope()
    return remember(identity) { RetryFeedbackState(scope) }
}

@Composable
internal fun InlineRetryFeedback(message: String?, busy: Boolean, label: String, onRetry: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, busyLabel: String = "正在检查",
    actionModifier: Modifier = Modifier, identity: Any? = Unit,
    retryFeedback: RetryFeedbackState? = null, showProgress: Boolean = true) {
    key(identity) {
        var lastFailure by rememberSaveable { mutableStateOf(message.orEmpty()) }
        val feedback = retryFeedback ?: rememberRetryFeedbackState(identity)
        val checking = busy || feedback.dispatching
        SideEffect {
            if (!message.isNullOrBlank()) lastFailure = message
            else if (!checking) lastFailure = ""
        }
        val displayed = if (checking) message?.takeIf(String::isNotBlank) ?: lastFailure else message
        AnimatedInlineError(displayed, modifier, preserveMessage = true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showProgress && checking) CircularProgressIndicator(Modifier.size(14.dp))
                DashboardLink(if (checking) busyLabel else label, { feedback.dispatch(onRetry) }, actionModifier,
                    enabled = enabled && !checking && !message.isNullOrBlank(), arrow = false)
            }
        }
    }
}

@Composable
internal fun InlineLifeLoginNotice(visible: Boolean, onLogin: () -> Unit, enabled: Boolean = true,
    text: String = "登录胖乖生活，扫码接水、淋浴或洗衣", tag: String = "life-login-notice",
    onDismiss: (() -> Unit)? = null) {
    FeedbackTransition(visible, bottomSpacing = 12.dp) {
        val foreground = MiuixTheme.colorScheme.onSurfaceVariantSummary
        val accent = MiuixTheme.colorScheme.primary
        val background = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.surfaceContainer
        else MiuixTheme.colorScheme.primary.copy(alpha = .06f)
        Row(Modifier.fillMaxWidth().background(background, RoundedCornerShape(12.dp)),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(enabled = visible && enabled, onClick = onLogin)
                .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(MiuixIcons.Scan, null, Modifier.size(18.dp), tint = accent)
                Text(text, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp, color = foreground)
                if (onDismiss == null) Icon(MiuixIcons.ChevronForward, null, Modifier.size(14.dp), tint = foreground)
            }
            if (onDismiss != null) Box(Modifier.size(44.dp).clickable(enabled = visible && enabled, onClick = onDismiss)
                .testTag("$tag-dismiss"), contentAlignment = Alignment.Center) {
                Icon(MiuixIcons.Close, "关闭登录提醒", Modifier.size(14.dp), tint = foreground.copy(alpha = .65f))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 设备页壳与卡片（LifeDevice*）
// ---------------------------------------------------------------------------

@Composable
internal fun LifeDeviceShell(title: String, scrollBehavior: ScrollBehavior, onBack: () -> Unit,
    onHelp: () -> Unit, showHelp: Boolean, listState: LazyListState?,
    footer: @Composable () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    val currentContent by rememberUpdatedState(content)
    val body = remember { movableContentOf<PaddingValues> { padding -> currentContent(padding) } }
    val ink = MiuixTheme.colorScheme.onSurface
    Scaffold(
        topBar = {
            TopAppBar(title = title, largeTitle = title, color = Color.Transparent, scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(MiuixIcons.Back, contentDescription = "返回", tint = ink, modifier = Modifier.size(22.dp)) }
                }, actions = {
                    if (showHelp) IconButton(onClick = onHelp) {
                        Icon(MiuixIcons.Info, contentDescription = "帮助", tint = ink, modifier = Modifier.size(22.dp))
                    }
                })
        },
        bottomBar = { footer() },
        containerColor = MiuixTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)) { body(padding) }
    }
}

@Composable
internal fun LifeDeviceActionFooter(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface)
        .padding(horizontal = 16.dp).padding(top = 14.dp).bottomSheetSafeArea().padding(bottom = 20.dp)
        .testTag(tag), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

internal enum class LifeFeature { Ride }

@Composable
internal fun LifeDeviceHero(name: String, location: String, feature: LifeFeature) {
    val cs = MiuixTheme.colorScheme
    Card(Modifier.fillMaxWidth().testTag("life-device-hero"), cornerRadius = 24.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(70.dp).background(cs.primary.copy(alpha = .08f), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center) {
                Icon(DeviceIcons.Bike, null, Modifier.size(40.dp), tint = cs.primary)
            }
            Spacer(Modifier.height(15.dp))
            Text(name.ifBlank { "哈啰单车" }, Modifier.testTag("life-device-name"), fontSize = 19.sp,
                lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (location.isNotBlank()) Text(location, Modifier.padding(top = 6.dp).testTag("life-device-location"),
                fontSize = 12.sp, lineHeight = 20.sp, color = DashboardPalette.muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun LifeDeviceField(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(label, fontSize = 12.sp, lineHeight = 20.sp, color = DashboardPalette.muted)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { content() }
    }
}

@Composable
internal fun LifeDeviceInfoCard(rows: List<Pair<String, String>>, tag: String,
    extra: (@Composable () -> Unit)? = null) {
    Card(Modifier.fillMaxWidth().testTag(tag), cornerRadius = 24.dp) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            rows.forEachIndexed { index, (label, value) ->
                LifeDeviceField(label) { Text(value, fontSize = 12.sp, lineHeight = 20.sp, textAlign = TextAlign.End) }
                if (index < rows.lastIndex || extra != null) HorizontalDivider(color = MiuixTheme.colorScheme.onSurface.copy(alpha = .04f))
            }
            extra?.invoke()
        }
    }
}

@Composable
internal fun LifeDeviceNoticeCard(title: String, detail: String?, tag: String, loading: Boolean = false,
    loadingTag: String = "$tag-loading") {
    Card(Modifier.fillMaxWidth().testTag(tag), cornerRadius = 24.dp) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp).testTag(loadingTag))
                Text(title, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            if (detail != null) Text(detail, fontSize = 12.sp, lineHeight = 20.sp, color = DashboardPalette.muted)
        }
    }
}

@Composable
internal fun lifeSuccessInk(): Color = if (isSystemInDarkTheme()) Color(0xFF96C7AF) else Color(0xFF549276)

@Composable
internal fun LifeDeviceProgress(ended: Boolean, status: String, completion: String, detail: String,
    startedAt: Long?, endedAt: Long?, tag: String, caption: String, feeNote: String?,
    nowMillis: () -> Long = { System.currentTimeMillis() }) {
    var now by remember(startedAt) { mutableStateOf(nowMillis()) }
    LaunchedEffect(ended, startedAt) {
        while (!ended) { now = nowMillis(); delay(1000) }
    }
    Column(Modifier.fillMaxWidth().padding(top = if (ended) 30.dp else 36.dp, bottom = 24.dp)
        .testTag("$tag-progress"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ended) {
            Box(Modifier.size(64.dp).background(lifeSuccessInk().copy(alpha = .12f), CircleShape)
                .testTag("$tag-ended-icon"), contentAlignment = Alignment.Center) {
                Icon(MiuixIcons.Basic.Check, null, Modifier.size(32.dp), tint = lifeSuccessInk())
            }
            Text(completion, Modifier.padding(top = 18.dp), fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, Modifier.padding(top = 7.dp), fontSize = 12.sp, color = DashboardPalette.muted, textAlign = TextAlign.Center)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(6.dp).background(lifeSuccessInk(), CircleShape))
                Text(status, fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
            startedAt?.let { started ->
                val seconds = ((endedAt ?: now) - started).coerceAtLeast(0) / 1000
                Text(String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60),
                    Modifier.padding(top = 22.dp, bottom = 9.dp).testTag("$tag-elapsed"),
                    fontSize = 60.sp, lineHeight = 72.sp, fontWeight = FontWeight.SemiBold)
                Text(caption, fontSize = 12.sp, color = DashboardPalette.muted)
            }
            if (feeNote != null) Text(feeNote, Modifier.padding(top = 3.dp), fontSize = 10.sp, color = DashboardPalette.muted)
        }
    }
}

// ---------------------------------------------------------------------------
// 支付方式横向标签与收银台（PaymentDialogContent）
// ---------------------------------------------------------------------------

/** 卡片页加载占位：保持与真实卡片相同的行高和左右边距。 */
@Composable
internal fun HellobikeCardsPlaceholder(tag: String, owned: Boolean = false) {
    Column(Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = "正在加载骑行卡" },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(if (owned) 1 else 2) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), cornerRadius = 16.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DashboardPlaceholder(15.sp, Modifier.fillMaxWidth(), fraction = .65f)
                            DashboardPlaceholder(12.sp, Modifier.fillMaxWidth(), fraction = .8f)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!owned) ContentPlaceholder(Modifier.width(48.dp).height(14.dp))
                            ContentPlaceholder(Modifier.width(70.dp).height(32.dp), cornerRadius = 12.dp)
                        }
                    }
                    if (owned) {
                        DashboardPlaceholder(12.sp, Modifier.fillMaxWidth(), fraction = .6f)
                        DashboardPlaceholder(12.sp, Modifier.fillMaxWidth(), fraction = .85f)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccountNotice(text: String) {
    Text(text, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
internal fun AccountEmptyCard(title: String, detail: String) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("hellobike-cards-empty"), cornerRadius = 16.dp) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(DeviceIcons.Qr, null, Modifier.size(28.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

/** One host for payment forms and results: title, page motion, scroll, insets and spacing. */
@Composable
internal fun <T : Enum<T>> PaymentSheetPages(show: Boolean, page: T, isResultPage: (T) -> Boolean,
    title: String?, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(T, Boolean) -> Unit) {
    if (!rememberOverlayMounted(show)) return
    val session = rememberOverlaySession(show)
    val targetPage = rememberWhileShown(show, page)
    val currentPage by rememberUpdatedState(targetPage)
    val displayTitle = rememberWhileShown(show, title)
    val currentContent by rememberUpdatedState(content)
    val currentShowing by rememberUpdatedState(show)
    val pageScroll = remember(session, targetPage) { SheetPageScroll() }
    AppScrollableBottomSheet(show = show, onDismissRequest = onDismissRequest, title = displayTitle,
        modifier = modifier, insideMargin = PaddingValues(0.dp)) { _ ->
        key(session) {
            SheetPageContent(currentPage, Modifier.bottomSheetSafeArea()) { shownPage, interactive ->
                Column(Modifier.fillMaxWidth().verticalScroll(pageScroll.rememberState(interactive))
                    .then(if (isResultPage(shownPage)) Modifier.padding(horizontal = 24.dp)
                        else Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    currentContent(shownPage, currentShowing && interactive)
                }
            }
        }
    }
}

@Composable
internal fun HallNeutralTabs(tabs: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    if (tabs.isEmpty()) return
    val background = if (isSystemInDarkTheme()) MiuixTheme.colorScheme.surface else DashboardPalette.field
    val content = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val colors = if (isSystemInDarkTheme()) TabRowDefaults.tabRowColors()
    else TabRowDefaults.tabRowColors(backgroundColor = background, contentColor = content,
        selectedBackgroundColor = DashboardPalette.card, selectedContentColor = MiuixTheme.colorScheme.onSurface)
    if (selected !in tabs.indices) {
        Row(Modifier.fillMaxWidth().height(TabRowDefaults.TabRowWithContourHeight)
            .clip(RoundedCornerShape(TabRowDefaults.TabRowWithContourCornerRadius + 5.dp))
            .background(background).padding(5.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            tabs.forEachIndexed { index, label ->
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(TabRowDefaults.TabRowWithContourCornerRadius))
                    .selectable(selected == index, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) }),
                    contentAlignment = Alignment.Center) {
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = content)
                }
            }
        }
    } else {
        val disabledModifier = if (enabled) Modifier else Modifier
            .semantics { disabled() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
        Box(Modifier.fillMaxWidth().then(disabledModifier)) {
            TabRowWithContour(tabs = tabs, selectedTabIndex = selected,
                onTabSelected = { if (enabled) onSelect(it) }, colors = colors,
                modifier = Modifier.fillMaxWidth().then(if (enabled) Modifier else Modifier.clearAndSetSemantics {}))
        }
    }
}

@Composable
internal fun PaymentFixedAmount(amount: String?, loading: Boolean, modifier: Modifier = Modifier, detail: String? = null) {
    if (!detail.isNullOrBlank()) Text(detail, Modifier.fillMaxWidth(), fontSize = 13.sp,
        textAlign = TextAlign.Center, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(Modifier.size(24.dp))
        else Text(amount?.let { "¥$it" } ?: "—", fontSize = 32.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun PaymentMethodActions(methods: List<String>, selected: Int, onSelect: (Int) -> Unit,
    label: String, onSubmit: () -> Unit, enabled: Boolean, canSubmit: Boolean,
    error: String? = null, modifier: Modifier = Modifier, preserveError: Boolean = false,
    onCancel: (() -> Unit)? = null, cancelModifier: Modifier = Modifier) {
    InlineErrorGroup(error, 16.dp, preserveMessage = preserveError) {
        Text("支付方式", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (methods.isNotEmpty()) HallNeutralTabs(methods, selected, enabled) { if (enabled && it != selected) onSelect(it) }
        if (onCancel != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onCancel, enabled = enabled, modifier = cancelModifier.weight(1f)) { Text("取消支付") }
            Button(onClick = { if (enabled && canSubmit) onSubmit() }, enabled = enabled && canSubmit,
                modifier = modifier.weight(1f), colors = ButtonDefaults.buttonColorsPrimary()) { Text(label) }
        } else Button(onClick = { if (enabled && canSubmit) onSubmit() }, enabled = enabled && canSubmit,
            modifier = modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) { Text(label) }
    }
}

@Composable
internal fun PaymentResultContent(
    phase: RechargePhase,
    loading: Boolean,
    amountCents: Long,
    detail: String?,
    onFinish: () -> Unit,
    subject: String = "充值",
    enabled: Boolean = true,
    onCheck: (() -> Unit)? = null,
    paymentApp: String = "微信",
    preserveError: Boolean = false,
    cancelled: Boolean = false,
    onResumePayment: (() -> Unit)? = null,
    amountYuan: String? = null,
) {
    val busy = loading || phase == RechargePhase.AwaitingPayment
    val failed = phase in setOf(RechargePhase.Failed, RechargePhase.TimedOut) && !busy
    val queryError = phase == RechargePhase.Checking && !loading
    val title = when (phase) {
        RechargePhase.Paid -> subject + "成功"
        RechargePhase.Failed -> if (cancelled) "本次支付已取消" else subject + "失败"
        RechargePhase.TimedOut -> "支付超时"
        RechargePhase.Checking -> if (loading) "正在查询结果" else "支付结果"
        RechargePhase.Creating -> "正在发起" + subject
        else -> "请在${paymentApp}中完成支付"
    }
    val color = when (phase) {
        RechargePhase.Paid -> MiuixTheme.colorScheme.primary
        RechargePhase.Failed -> if (cancelled) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Column(Modifier.fillMaxWidth().padding(top = 0.dp, bottom = if (busy) 36.dp else 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (busy) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) }
        } else if (!queryError) {
            ResultMark(phase, color)
        }
        if (!queryError) Spacer(Modifier.height(if (busy) 16.dp else 20.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(if (busy) 8.dp else 12.dp))
        Text(
            if (failed) detail?.takeIf { it.isNotEmpty() } ?: "若扣款成功，请稍后在账单查看"
            else "¥ " + (amountYuan ?: amountCents.let { yuan(it) }),
            modifier = Modifier.fillMaxWidth(),
            fontSize = if (failed) 17.sp else 36.sp,
            fontWeight = if (failed) FontWeight.Normal else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        AnimatedInlineError(detail.takeIf { queryError }, topSpacing = 16.dp, preserveMessage = preserveError)
        val resultNote = detail.takeUnless { phase == RechargePhase.Paid }
        if (!queryError && !busy && !failed && resultNote != null) {
            Spacer(Modifier.height(12.dp))
            Text(resultNote, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        if (failed && onResumePayment != null) {
            Spacer(Modifier.height(28.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onFinish, enabled = enabled, modifier = Modifier.weight(1f)) { Text("取消支付") }
                Button(onClick = onResumePayment, enabled = enabled, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary()) { Text("继续支付原订单") }
            }
        } else if (!busy) {
            Spacer(Modifier.height(28.dp))
            if (queryError && onCheck != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onFinish, enabled = enabled, modifier = Modifier.weight(1f)) { Text("完成") }
                    Button(onClick = onCheck, enabled = enabled, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary()) { Text("查询结果") }
                }
            } else Button(onClick = onFinish, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary()) { Text("完成") }
        }
    }
}

private fun yuan(cents: Long): String = if (cents % 100 == 0L) "${cents / 100}.00" else String.format(java.util.Locale.ROOT, "%.2f", cents / 100.0)

@Composable
private fun ResultMark(phase: RechargePhase, color: Color) {
    val darkFailure = isSystemInDarkTheme() && phase == RechargePhase.Failed
    val foreground = if (darkFailure) MiuixTheme.colorScheme.error else color
    val background = if (darkFailure) MiuixTheme.colorScheme.error.copy(alpha = .20f) else color.copy(alpha = 0.10f)
    val icon = when (phase) {
        RechargePhase.Paid -> MiuixIcons.Basic.Check
        RechargePhase.Failed -> MiuixIcons.Close
        else -> MiuixIcons.Timer
    }
    Box(Modifier.size(76.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(40.dp), tint = foreground)
    }
}
