package com.life798.mini.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.R
import com.life798.mini.ui.devicecard.DeviceCard
import com.life798.mini.ui.devicecard.DeviceCardItem
import com.life798.mini.ui.devicecard.DeviceChevron
import com.life798.mini.ui.devicecard.DeviceIcons
import com.life798.mini.ui.devicecard.homeCards
import com.life798.mini.ui.devicecard.heroActionsVisible
import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

// ---------------------------------------------------------------------------
// 扫描卡
// ---------------------------------------------------------------------------

/** 取景框 66 + 间距 18 + 按钮 46。最初版空态内容最小高度。 */
private val HeroContentMinHeight = 130.dp

@Composable
internal fun HeroCard(
    devices: List<DeviceCardItem>,
    enabled: Boolean,
    onStartScan: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenDevice: (DeviceCardItem) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val heroAlpha = animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(AppMotion.colorMs),
        label = "scanAvailability"
    )
    val visibleDevices = remember(devices) { devices.homeCards() }
    val empty = visibleDevices.isEmpty()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .graphicsLayer { alpha = heroAlpha.value },
        insideMargin = if (empty) PaddingValues(horizontal = 20.dp, vertical = 24.dp) else PaddingValues(16.dp),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
    ) {
        // 动画只跟随会话进出；骑行状态、计时和预计结束时间的刷新不触发整栏转场。
        AnimatedContent(
            targetState = visibleDevices,
            modifier = Modifier.fillMaxWidth().then(if (empty) Modifier.heightIn(min = HeroContentMinHeight) else Modifier),
            contentAlignment = Alignment.Center,
            contentKey = { list -> list.map { it.key } },
            transitionSpec = { swapContent() },
            label = "runningDevices"
        ) { shown ->
            if (shown.isEmpty()) {
                // 0 台设备时恢复最初版外观：取景框 + 相机图标，下方时钟圆钮 + 开始扫描胶囊。
                // 整卡不再可点，只有这两个按钮可以触发操作。
                EmptyHero(
                    enabled = enabled && shown == visibleDevices,
                    onStartScan = onStartScan,
                    onOpenRecent = onOpenRecent,
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    shown.forEach { item ->
                        DeviceCard(
                            item = item,
                            containerColor = cs.background,
                            cornerRadius = 14.dp,
                            enabled = enabled && shown == visibleDevices,
                            onClick = { onOpenDevice(item) }
                        )
                    }
                    // 操作栏（时钟「最近 7 天」+ 胶囊「开始扫描」）放卡片栏底部，
                    // 1~2 台在用时显示，三台占满后整行消失。
                    if (heroActionsVisible(shown.size)) {
                        Row(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val actionsEnabled = enabled && shown == visibleDevices
                            RecentButton(enabled = actionsEnabled, onClick = onOpenRecent)
                            ScanButton(enabled = actionsEnabled, onClick = onStartScan)
                        }
                    }
                }
            }
        }
    }
}

/** 主按钮：原版胶囊样式（扫码图标 + 文字），不拉成长条。 */
@Composable
private fun ScanButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        minWidth = 0.dp,
        minHeight = 46.dp,
        insideMargin = PaddingValues(horizontal = 22.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColorsPrimary()
    ) {
        Icon(
            imageVector = MiuixIcons.Scan,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = Color.White
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "开始扫描",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp
        )
    }
}

/** 次级入口：时钟圆钮，打开「最近 7 天」记录抽屉。 */
@Composable
private fun RecentButton(enabled: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(cs.onSurface.copy(alpha = 0.07f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = DeviceIcons.Clock,
            contentDescription = "最近 7 天",
            modifier = Modifier.size(20.dp),
            tint = cs.onSurfaceVariantSummary
        )
    }
}

private fun swapContent(): ContentTransform =
    (fadeIn(tween(AppMotion.fadeInMs)) + slideInVertically(AppMotion.layout()) { it / 8 }) togetherWith
        (fadeOut(tween(AppMotion.fadeOutMs)) + slideOutVertically(tween(AppMotion.fadeOutMs)) { -it / 8 })

/**
 * 1 台设备都没有时的样子 —— 最初版的取景框 + 相机图标 + 时钟圆钮 + 开始扫描胶囊。
 */
@Composable
private fun EmptyHero(
    enabled: Boolean,
    onStartScan: () -> Unit,
    onOpenRecent: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ScanFrame()
        Spacer(Modifier.height(18.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 时钟放左边：右手单手握机时拇指落在右下，右边留给主按钮。
            GhostButton(enabled = enabled, onClick = onOpenRecent)
            PrimaryButton(enabled = enabled, onClick = onStartScan)
        }
    }
}

/** 取景框：只保留上面两个角，下面两个角会跟按钮挤在一起。 */
@Composable
private fun ScanFrame() {
    val frameColor = MiuixTheme.colorScheme.onSurface
    Box(
        modifier = Modifier.size(width = 168.dp, height = 66.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(1.dp)) {
            val stroke = 2.dp.toPx()
            val half = stroke / 2f
            val arm = 28.dp.toPx() - half
            val radius = 12.dp.toPx() - half
            val w = size.width
            val color = frameColor.copy(alpha = 0.34f)

            val topLeft = Path().apply {
                moveTo(0f, arm)
                lineTo(0f, radius)
                quadraticTo(0f, 0f, radius, 0f)
                lineTo(arm, 0f)
            }
            val topRight = Path().apply {
                moveTo(w - arm, 0f)
                lineTo(w - radius, 0f)
                quadraticTo(w, 0f, w, radius)
                lineTo(w, arm)
            }
            val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(topLeft, color, style = style)
            drawPath(topRight, color, style = style)
        }
        Icon(
            painter = painterResource(R.drawable.ic_camera),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = frameColor.copy(alpha = 0.62f),
        )
    }
}

/** 主按钮：直接用 miuix 的 primary 配色，不自己调色。 */
@Composable
private fun PrimaryButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        modifier = Modifier.pressMotion(scale = 0.96f, enabled = enabled),
        onClick = onClick,
        enabled = enabled,
        minWidth = 0.dp,
        minHeight = 46.dp,
        insideMargin = PaddingValues(horizontal = 22.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColorsPrimary(),
    ) {
        Icon(
            imageVector = MiuixIcons.Scan,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = Color.White,
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "开始扫描",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
        )
    }
}

/** 次级入口：浅色圆钮，打开最近 7 天记录。 */
@Composable
private fun GhostButton(enabled: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .size(46.dp)
            .pressMotion(scale = 0.94f, enabled = enabled)
            .clip(CircleShape)
            .background(cs.onSurface.copy(alpha = 0.07f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = DeviceIcons.Clock,
            contentDescription = "最近 7 天",
            modifier = Modifier.size(20.dp),
            tint = cs.onSurfaceVariantSummary,
        )
    }
}

// ---------------------------------------------------------------------------
// 设备区
// ---------------------------------------------------------------------------

/**
 * 常用设备区。
 *
 * 管理模式下标题行原地变成操作条 —— 不新开页面、不隐藏底栏。
 * 这一块只影响下面那几张卡，没必要全屏接管；卡片多了往下滚就行。
 *
 * 齿轮放在**这一块的标题行**里，而不是页头右上角：
 * 挂页头上，用户会以为它管的是整个扫码页；放这里才看得出它管的是常用设备。
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.deviceSection(
    favorites: List<DeviceCardItem>,
    /** 正在使用的设备键集合。跨平台，不能用裸编号。 */
    activeKeys: Set<String>,
    managing: Boolean,
    selected: Set<String>,
    onPick: (DeviceCardItem) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onToggleManage: () -> Unit,
    onRename: (DeviceCardItem) -> Unit,
    onRemove: () -> Unit,
    onOpenLaundryHistory: () -> Unit,
    onAddDevice: () -> Unit,
) {
    stickyHeader(key = "favorites-header") {
        val cs = MiuixTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.background)
                // 常用设备紧贴「正在使用」卡，标题行上下留白压到最薄
                .padding(start = 22.dp, end = 12.dp, top = 2.dp, bottom = 2.dp)
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedContent(
                targetState = if (managing) "已选 ${selected.size} 项" else "常用设备",
                transitionSpec = { swapContent() },
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
                label = "favoriteTitle"
            ) { title ->
                Text(
                    text = title,
                    color = cs.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            AnimatedContent(
                targetState = managing,
                contentAlignment = Alignment.CenterEnd,
                transitionSpec = { swapContent() },
                label = "favoriteActions"
            ) { isManaging ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (isManaging) {
                        IconButton(onClick = onAddDevice, minWidth = 40.dp, minHeight = 40.dp) {
                            Icon(
                                imageVector = MiuixIcons.Add,
                                contentDescription = "添加设备",
                                modifier = Modifier.size(20.dp),
                                tint = cs.primary,
                            )
                        }
                        // 全选 / 取消全选：批量删的时候不用一台台点
                        val allSelected = favorites.isNotEmpty() && selected.size == favorites.size
                        Text(
                            text = if (allSelected) "取消全选" else "全选",
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = favorites.isNotEmpty(), onClick = onSelectAll)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            color = if (favorites.isEmpty()) {
                                cs.onSurfaceVariantSummary.copy(alpha = 0.45f)
                            } else {
                                cs.primary
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "删除",
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = selected.isNotEmpty(), onClick = onRemove)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            color = if (selected.isEmpty()) {
                                cs.onSurfaceVariantSummary.copy(alpha = 0.45f)
                            } else {
                                cs.error
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(
                            text = "完成",
                            onClick = onToggleManage,
                            insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            minWidth = 44.dp,
                            minHeight = 36.dp
                        )
                    } else {
                        // 洗衣记录与管理入口放在同一行，状态切换时由 AnimatedContent 整体过渡
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenLaundryHistory)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "洗衣记录",
                                color = cs.primary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = MiuixIcons.ChevronForward,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = cs.primary
                            )
                        }
                        IconButton(
                            onClick = onToggleManage,
                            minWidth = 40.dp,
                            minHeight = 40.dp
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Settings,
                                contentDescription = "管理常用设备",
                                modifier = Modifier.size(20.dp),
                                tint = cs.onSurfaceVariantSummary
                            )
                        }
                    }
                }
            }
        }
    }
    if (favorites.isEmpty()) {
        item(key = "favorites-empty") { EmptyDevices(managing) }
    } else {
        items(favorites, key = { it.key }) { item ->
            val cs = MiuixTheme.colorScheme
            val active = item.key in activeKeys
            DeviceCard(
                item = if (active && !managing) item.copy(badge = "在用") else item,
                modifier = Modifier.animateItem().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                leading = {
                    AnimatedVisibility(
                        visible = managing,
                        enter = expandHorizontally(tween(AppMotion.fadeInMs)) + fadeIn(tween(AppMotion.fadeInMs)),
                        exit = shrinkHorizontally(tween(AppMotion.fadeOutMs)) + fadeOut(tween(AppMotion.fadeOutMs))
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SelectCircle(checked = item.key in selected, color = cs.primary)
                            Spacer(Modifier.width(11.dp))
                        }
                    }
                },
                // 箭头与重命名共用固定槽，普通态在用设备仅显示徽标。
                trailing = if (active && !managing) null else {
                    {
                        AnimatedContent(
                            targetState = managing,
                            modifier = Modifier.size(34.dp),
                            contentAlignment = Alignment.Center,
                            transitionSpec = { swapContent() },
                            label = "favoriteTrailing"
                        ) { editing ->
                            if (editing) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(11.dp))
                                        .clickable(enabled = managing) { onRename(item) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = DeviceIcons.Pencil,
                                        contentDescription = "重命名",
                                        modifier = Modifier.size(18.dp),
                                        tint = cs.onSurfaceVariantSummary
                                    )
                                }
                            } else {
                                DeviceChevron()
                            }
                        }
                    }
                },
                showChevron = false,
                onClick = {
                    if (managing) onToggleSelect(item.key) else onPick(item)
                }
            )
        }
    }
}


/** 选择圈：22dp 圆环，选中时填充主色并显示 miuix 对号。 */
@Composable
private fun SelectCircle(checked: Boolean, color: Color) {
    val fill by animateColorAsState(
        targetValue = if (checked) color else Color.Transparent,
        animationSpec = tween(AppMotion.colorMs),
        label = "selectionFill"
    )
    val stroke by animateFloatAsState(
        targetValue = if (checked) 0f else 0.35f,
        animationSpec = tween(AppMotion.colorMs),
        label = "selectionStroke"
    )
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(fill)
            .border(1.8.dp, color.copy(alpha = stroke), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = checked,
            enter = fadeIn(tween(AppMotion.fadeInMs)) + scaleIn(tween(AppMotion.fadeInMs), initialScale = 0.72f),
            exit = fadeOut(tween(AppMotion.fadeOutMs)) + scaleOut(tween(AppMotion.fadeOutMs), targetScale = 0.72f)
        ) {
            Icon(
                imageVector = MiuixIcons.Basic.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** 一台常用设备都没有时的引导。 */
@Composable
private fun EmptyDevices(managing: Boolean) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cs.onSurface.copy(alpha = 0.05f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = DeviceIcons.Qr,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = cs.onSurface.copy(alpha = 0.28f)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (managing) "点 + 从最近 7 天的记录中添加设备" else "暂无常用设备，点击齿轮可添加设备",
            color = cs.onSurfaceVariantSummary,
            fontSize = 12.5.sp,
            lineHeight = 21.sp,
            textAlign = TextAlign.Center
        )
    }
}

// ---------------------------------------------------------------------------
// 最近 7 天抽屉内容
// ---------------------------------------------------------------------------

/** 最近七天的使用流水。点整行打开设备，点右侧加号加入常用。 */
@Composable
internal fun RecentSheetContent(
    recent: List<DeviceCardItem>,
    favoriteKeys: Set<String>,
    listHeight: Dp,
    onPick: (DeviceCardItem) -> Unit,
    onAdd: (DeviceCardItem) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    // 抽屉贴底，最后一行不能被手势条压住
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    if (recent.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(listHeight),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "最近 7 天还没有记录",
                color = cs.onSurfaceVariantSummary,
                fontSize = 13.sp
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .height(listHeight)
            .scrollEndHaptic()
            .overScrollVertical(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = navBottom + 12.dp),
    ) {
        items(recent, key = { "${it.key}:${it.at}" }) { item ->
            val added = item.key in favoriteKeys
            DeviceCard(
                item = item,
                modifier = Modifier.animateItem(),
                showChevron = false,
                trailing = if (added) {
                    {
                        Text(
                            text = "已添加",
                            modifier = Modifier.padding(horizontal = 6.dp),
                            color = cs.onSurfaceVariantSummary,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    {
                        IconButton(onClick = { onAdd(item) }) {
                            Icon(
                                imageVector = MiuixIcons.Add,
                                contentDescription = "添加到常用设备",
                                tint = cs.primary
                            )
                        }
                    }
                },
                onClick = { onPick(item) }
            )
        }
    }
}
