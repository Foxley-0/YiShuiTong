package com.life798.mini.ui

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable as DrawableAnimatable
import android.os.Build
import android.view.animation.PathInterpolator
import android.window.SplashScreenView
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable as CoreAnimatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.animation.doOnEnd
import androidx.lifecycle.lifecycleScope
import com.life798.mini.R
import com.life798.mini.core.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Android 12+ 系统开屏：动画、读本地会话、联网校验并行，**门禁完成且动画播完**即转场。
 *
 * - 门禁先完成：补足图标动画剩余时间（API 33+ 才能拿到起止时间，API 31/32 直接交接）；
 * - 动画先播完：停在水滴末帧等待，门禁完成立刻淡入，不重播；
 * - 不等更新检查 / 账单 / 扫码引擎预热。
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun ComponentActivity.installWaterSplash(ui: StateFlow<UiState>) {
    splashScreen.setOnExitAnimationListener { splash ->
        // 只让开屏覆盖在内容上，首帧照常绘制。直接订阅门禁结果，避免依赖某次重组。
        lifecycleScope.launch {
            ui.first { it.ready }
            // 开屏动画没播完就等它播完，播完立刻进入界面，不再额外停顿。
            val remain = splash.iconAnimationRemainingMs()
            if (remain > 0L) delay(remain)
            AppLog.i("Startup", "开屏交接 剩余动画=${remain}ms")
            splash.postOnAnimation { splash.fadeIntoContent() }
        }
    }
}

/** 距离开屏图标动画播完还有多少毫秒；已播完或取不到时间返回 0。 */
@RequiresApi(Build.VERSION_CODES.S)
private fun SplashScreenView.iconAnimationRemainingMs(): Long {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 0L
    val start = iconAnimationStart ?: return 0L
    val duration = iconAnimationDuration ?: return 0L
    val endAt = start.toEpochMilli() + duration.toMillis()
    return (endAt - System.currentTimeMillis()).coerceAtLeast(0L)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun SplashScreenView.fadeIntoContent() {
    if (!isAttachedToWindow) return
    // 动画图标是独立的 Surface，分别设置绝对透明度，避免父层反复叠乘导致骤隐。
    val icon = iconView
    ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 280L
        interpolator = PathInterpolator(0.30f, 0f, 0.24f, 1f)
        addUpdateListener { animation ->
            val t = animation.animatedFraction
            background?.alpha = (255 * (1f - t)).toInt()
            icon?.alpha = 1f - t
            icon?.scaleX = 1f + 0.035f * t
            icon?.scaleY = 1f + 0.035f * t
        }
        doOnEnd { remove() }
        start()
    }
}

/**
 * Android 8–11 没有系统图标动画，在应用内播放同一份矢量资源。
 *
 * 只播一次（不再无限往返），结束后停在末帧并回调 [onFinished]；
 * 门禁还没完成时保持末帧不动，不重播，也不出现额外的「加载中」。
 */
@Composable
internal fun StartupIndicator(
    play: Boolean = true,
    onFinished: () -> Unit = {},
) {
    val drift = remember { CoreAnimatable(if (play) 0f else -3f) }
    LaunchedEffect(play) {
        if (play) {
            drift.animateTo(-3f, tween(1100, easing = FastOutSlowInEasing))
            onFinished()
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.size(288.dp).graphicsLayer { translationY = drift.value.dp.toPx() },
            factory = { context ->
                ImageView(context).apply {
                    contentDescription = "正在启动"
                    setImageResource(R.drawable.splash_icon_animated)
                    (drawable as? DrawableAnimatable)?.start()
                }
            },
            onRelease = { (it.drawable as? DrawableAnimatable)?.stop() },
        )
    }
}
