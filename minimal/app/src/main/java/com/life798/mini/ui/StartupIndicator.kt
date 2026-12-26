package com.life798.mini.ui

import android.graphics.drawable.Animatable as DrawableAnimatable
import android.widget.ImageView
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
import com.life798.mini.R

/**
 * Android 8–11 没有系统图标动画，在应用内播放同一份矢量资源。
 *
 * 只播一次（不再无限往返），结束后停在末帧并回调 [onFinished]；
 * 门禁还没完成时保持末帧不动，不重播，也不出现额外的「加载中」。
 *
 * Android 12+ 不再走这里：系统启动窗只留背景，由 [installWaterSplash] 的
 * 应用内覆盖层从 0ms 完整播放原 AVD（见 StartupSplash.kt）。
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
