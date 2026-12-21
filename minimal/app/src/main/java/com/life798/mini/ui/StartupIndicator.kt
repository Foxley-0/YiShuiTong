package com.life798.mini.ui

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable
import android.os.Build
import android.view.animation.PathInterpolator
import android.window.SplashScreenView
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.animation.doOnEnd
import androidx.lifecycle.lifecycleScope
import com.life798.mini.R
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 系统启动图直接过渡到第一帧内容，避免默认退出后再画一枚水滴。 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun ComponentActivity.installWaterSplash(ui: StateFlow<UiState>) {
    splashScreen.setOnExitAnimationListener { splash ->
        // 只让开屏覆盖在内容上，首帧照常绘制。直接订阅校验结果，避免依赖某次重组。
        lifecycleScope.launch {
            ui.first { it.ready }
            splash.postOnAnimation { splash.fadeIntoContent() }
        }
    }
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

/** Android 8–11 没有系统图标动画，在应用内播放同一份矢量资源。 */
@Composable
internal fun StartupIndicator() {
    val drift by rememberInfiniteTransition(label = "water").animateFloat(
        initialValue = 0f,
        targetValue = -3f,
        animationSpec = infiniteRepeatable(
            tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse,
        ),
        label = "drift",
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.size(288.dp).graphicsLayer { translationY = drift.dp.toPx() },
            factory = { context ->
                ImageView(context).apply {
                    contentDescription = "正在连接"
                    setImageResource(R.drawable.splash_icon_animated)
                    (drawable as? Animatable)?.start()
                }
            },
            onRelease = { (it.drawable as? Animatable)?.stop() },
        )
    }
}
