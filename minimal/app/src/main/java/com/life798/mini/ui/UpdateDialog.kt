package com.life798.mini.ui

import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.BuildConfig
import com.life798.mini.core.UpdateInfo
import com.life798.mini.core.UpdateMessages
import com.life798.mini.core.UpdateStage
import com.life798.mini.core.canDismissDialog
import com.life798.mini.core.formatDownloadProgress
import com.life798.mini.core.updateProgressFraction
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 应用内更新弹窗：在原有「标题行 + 可滚动说明框 + 两个动作」结构上升级状态展示。
 *
 * - 空闲：以后再说 / 立即更新；
 * - 解析、下载：进度条 + 已下载字节（百分比在 Content-Length 可靠时显示）+ 取消下载，禁关弹窗；
 * - 校验：显示「正在校验安装包…」并禁用重复操作；
 * - 未知来源权限：解释原因 + 去授权，不混成通用失败；
 * - 失败：显示简短原因 + 重试 / 以后再说，重试只在当前渠道重新开始。
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo?,
    stage: UpdateStage,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRequestInstallPermission: () -> Unit,
    onLater: () -> Unit,
) {
    if (info == null) return

    val cs = MiuixTheme.colorScheme
    val blocks = remember(info.body) { parseReleaseBody(info.body) }
    val canDismiss = stage.canDismissDialog

    // OverlayDialog 自身没有开关返回键的参数，busy 时在这里消费返回键防止穿透到页面导航。
    BackHandler(enabled = !canDismiss) { }

    OverlayDialog(
        show = true,
        onDismissRequest = { if (canDismiss) onLater() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(AppMotion.layout())
                .heightIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TitleRow(from = BuildConfig.VERSION_NAME, to = info.version)

            // 说明框设为可收缩权重（fill=false）：内容少时自然矮，屏幕小/按钮区变大时内部滚动，
            // 永远不会把底部按钮挤出屏幕。
            if (blocks.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                NotesBox(
                    blocks = blocks,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            AnimatedVisibility(
                visible = stage !is UpdateStage.Idle,
                enter = AppMotion.enter,
                exit = AppMotion.exit,
            ) {
                Spacer(Modifier.height(16.dp))
                UpdateStagePanel(stage)
            }

            Spacer(Modifier.height(if (stage is UpdateStage.Idle) 22.dp else 16.dp))

            when (stage) {
                is UpdateStage.Idle -> {
                    ActionRow {
                        TextButton(
                            text = "以后再说",
                            onClick = onLater,
                            cornerRadius = 16.dp,
                            colors = secondaryTextButtonColors(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        )
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            cornerRadius = 16.dp,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        ) {
                            Text(text = "立即更新", fontSize = 14.sp)
                        }
                    }
                }

                is UpdateStage.Resolving, is UpdateStage.Downloading -> {
                    Button(
                        onClick = onCancelDownload,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(text = "取消下载", fontSize = 14.sp)
                    }
                }

                is UpdateStage.Verifying, is UpdateStage.PendingInstall -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            text = if (stage is UpdateStage.Verifying) "正在校验…" else "准备安装…",
                            fontSize = 14.sp,
                        )
                    }
                }

                is UpdateStage.WaitingInstallPermission -> {
                    ActionRow {
                        TextButton(
                            text = "以后再说",
                            onClick = onLater,
                            cornerRadius = 16.dp,
                            colors = secondaryTextButtonColors(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        )
                        Button(
                            onClick = onRequestInstallPermission,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            cornerRadius = 16.dp,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        ) {
                            Text(text = "去授权", fontSize = 14.sp)
                        }
                    }
                }

                is UpdateStage.Failed -> {
                    ActionRow {
                        TextButton(
                            text = "以后再说",
                            onClick = onLater,
                            cornerRadius = 16.dp,
                            colors = secondaryTextButtonColors(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        )
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            cornerRadius = 16.dp,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                        ) {
                            Text(text = "重试", fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun secondaryTextButtonColors() = ButtonDefaults.textButtonColors(
    color = MiuixTheme.colorScheme.surfaceContainer,
    disabledColor = MiuixTheme.colorScheme.surfaceContainer,
    textColor = MiuixTheme.colorScheme.onSurface,
)

@Composable
private fun ActionRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun UpdateStagePanel(stage: UpdateStage) {
    val cs = MiuixTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (stage) {
            is UpdateStage.Resolving -> {
                Text(
                    text = "正在获取当前渠道的正式 APK 下载地址…",
                    fontSize = 13.sp,
                    color = cs.onSurface,
                )
                UpdateProgressBar(progress = null)
            }

            is UpdateStage.Downloading -> {
                val fraction = updateProgressFraction(stage.downloadedBytes, stage.totalBytes)
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "正在下载安装包…",
                        fontSize = 13.sp,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (fraction != null) {
                        Text(
                            text = "${(fraction * 100f).toInt()}%",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                        )
                    }
                }
                UpdateProgressBar(progress = fraction)
                Text(
                    text = formatDownloadProgress(stage.downloadedBytes, stage.totalBytes),
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariantSummary,
                )
            }

            is UpdateStage.Verifying -> {
                Text(
                    text = "正在校验安装包…",
                    fontSize = 13.sp,
                    color = cs.onSurface,
                )
                UpdateProgressBar(progress = null)
            }

            is UpdateStage.PendingInstall -> {
                Text(
                    text = "安装包已就绪，正在打开系统安装器…",
                    fontSize = 13.sp,
                    color = cs.onSurface,
                )
                UpdateProgressBar(progress = null)
            }

            is UpdateStage.WaitingInstallPermission -> {
                Text(
                    text = UpdateMessages.PERMISSION_HINT,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = cs.onSurface,
                )
                Text(
                    text = "开启权限返回后会自动继续安装。",
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariantSummary,
                )
            }

            is UpdateStage.Failed -> {
                Text(
                    text = stage.message,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = cs.error,
                )
            }

            is UpdateStage.Idle -> Unit
        }
    }
}

/** 直接用 Miuix 0.9.4-rc01 内置 LinearProgressIndicator（progress=null 即不确定动画）。 */
@Composable
private fun UpdateProgressBar(progress: Float?) {
    val cs = MiuixTheme.colorScheme
    val animatedProgress by animateFloatAsState(
        targetValue = progress?.coerceIn(0f, 1f) ?: 0f,
        animationSpec = tween(AppMotion.colorMs),
        label = "updateProgress",
    )
    LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth(),
        progress = if (progress == null) null else animatedProgress,
        colors = ProgressIndicatorDefaults.progressIndicatorColors(
            foregroundColor = cs.primary,
            disabledForegroundColor = cs.primary,
            backgroundColor = cs.primary.copy(alpha = 0.15f),
        ),
        height = 6.dp,
    )
}

@Composable
private fun TitleRow(from: String, to: String) {
    val cs = MiuixTheme.colorScheme

    val version = buildAnnotatedString {
        withStyle(SpanStyle(color = cs.onSurfaceVariantSummary)) { append(from) }
        withStyle(SpanStyle(color = cs.onSurfaceVariantSummary.copy(alpha = 0.5f))) {
            append(" → ")
        }
        withStyle(SpanStyle(color = cs.primary, fontWeight = FontWeight.SemiBold)) {
            append(to)
        }
    }

    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "发现新版本",
            fontSize = 26.sp,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = version,
            fontSize = 11.5.sp,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

@Composable
private fun NotesBox(blocks: List<ReleaseBlock>, modifier: Modifier = Modifier) {
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 384.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is ReleaseBlock.Heading -> Text(
                        text = block.text,
                        fontSize = if (block.level <= 2) 15.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 20.sp,
                        color = MiuixTheme.colorScheme.onSurface,
                    )

                    is ReleaseBlock.Bullet -> Row {
                        Box(
                            modifier = Modifier
                                .padding(top = 7.dp)
                                .size(3.dp)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = block.text,
                            fontSize = 13.sp,
                            lineHeight = 21.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }

                    is ReleaseBlock.Paragraph -> Text(
                        text = block.text,
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        if (scrollState.maxValue > 0) {
            VerticalScrollBar(
                adapter = rememberScrollBarAdapter(scrollState),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(end = 5.dp, top = 10.dp, bottom = 10.dp),
            )
        }
    }
}

private sealed interface ReleaseBlock {
    data class Heading(val text: String, val level: Int) : ReleaseBlock
    data class Bullet(val text: String) : ReleaseBlock
    data class Paragraph(val text: String) : ReleaseBlock
}

private val HEADING = Regex("""^(#{1,6})\s+(.+)$""")
private val BULLET_PREFIXES = listOf("- ", "* ", "• ")
private val ORDERED_PREFIX = Regex("""^\d+[.、)]\s*""")

/**
 * 把 release 正文按行拆成标题、列表项与段落，弹窗里渲染完整说明。
 *
 * 只去掉 Markdown 标记本身（`#`、`**`、反引号），正文一个字都不丢：
 * 版本号、新增/优化/修复分类、安装说明和免责声明都要能看到。
 * 空行不单独成段，块之间的间距由列表的 verticalArrangement 统一控制。
 */
private fun parseReleaseBody(body: String): List<ReleaseBlock> {
    if (body.isBlank()) return emptyList()

    val out = mutableListOf<ReleaseBlock>()
    body.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach

        val heading = HEADING.matchEntire(line)
        if (heading != null) {
            val text = cleanInline(heading.groupValues[2])
            if (text.isNotEmpty()) {
                out += ReleaseBlock.Heading(text, heading.groupValues[1].length)
            }
            return@forEach
        }

        val bullet = BULLET_PREFIXES.firstOrNull { line.startsWith(it) }
        if (bullet != null) {
            val text = cleanInline(line.substring(bullet.length))
            if (text.isNotEmpty()) out += ReleaseBlock.Bullet(text)
            return@forEach
        }

        if (ORDERED_PREFIX.containsMatchIn(line)) {
            val text = cleanInline(ORDERED_PREFIX.replace(line, ""))
            if (text.isNotEmpty()) out += ReleaseBlock.Bullet(text)
            return@forEach
        }

        val text = cleanInline(line)
        if (text.isNotEmpty()) out += ReleaseBlock.Paragraph(text)
    }
    return out
}

private fun cleanInline(text: String): String =
    text.replace("**", "")
        .replace("`", "")
        .trim()
