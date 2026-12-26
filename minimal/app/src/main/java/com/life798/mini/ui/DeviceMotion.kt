package com.life798.mini.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.water.WaterUi
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 只切换展示内容，按钮、权限及支付回调始终只有一份。 */
@Composable
internal fun <T> DeviceStatusContent(
    state: T,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        modifier = modifier,
        contentAlignment = alignment,
        transitionSpec = {
            val enter = fadeIn(tween(AppMotion.fadeInMs)) +
                slideInVertically(AppMotion.layout()) { height -> height / 8 }
            (enter togetherWith fadeOut(tween(AppMotion.fadeOutMs)))
                .using(SizeTransform { _, _ -> AppMotion.layout() })
        },
        label = "deviceStatus",
    ) { value -> content(value) }
}

@Composable
internal fun WaterDeviceContent(
    view: WaterUi,
    spacing: Dp,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    // 设备信息独立居中，反馈向下展开。小屏或长文案超出可用高度时仅滚动中间区域。
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .verticalScroll(rememberScrollState()),
        content = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
            DeviceStatusContent(
                state = view.message?.let { it to view.messageIsError },
                modifier = Modifier.fillMaxWidth(),
                alignment = Alignment.TopCenter,
            ) { message ->
                if (message == null) return@DeviceStatusContent
                val (text, isError) = message
                Text(
                    text = text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = spacing, bottom = 12.dp),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                    color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                )
            }
        },
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0)
        val device = measurables[0].measure(childConstraints)
        val feedback = measurables[1].measure(childConstraints)
        val deviceTop = ((constraints.minHeight - device.height) / 2).coerceAtLeast(0)
        val feedbackTop = deviceTop + device.height
        layout(device.width, maxOf(constraints.minHeight, feedbackTop + feedback.height)) {
            device.placeRelative(0, deviceTop)
            feedback.placeRelative(0, feedbackTop)
        }
    }
}
