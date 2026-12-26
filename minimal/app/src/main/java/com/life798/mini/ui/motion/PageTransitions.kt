package com.life798.mini.ui.motion

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

/** 上层页面全程不透明，仅下层页面做轻微的淡入、缩放和视差位移。 */
object AppPageTransitions {
    private const val durationMs = 280

    fun forward(navDepth: Int = 1): ContentTransform =
        ContentTransform(
            targetContentEnter = slideInHorizontally(tween(durationMs)) { it },
            initialContentExit = slideOutHorizontally(tween(durationMs)) { -it / 4 } +
                fadeOut(tween(durationMs), targetAlpha = 0.8f) +
                scaleOut(tween(durationMs), targetScale = 0.985f),
            targetContentZIndex = navDepth.toFloat(),
        )

    fun backward(navDepth: Int = -1): ContentTransform =
        ContentTransform(
            targetContentEnter = slideInHorizontally(tween(durationMs)) { -it / 4 } +
                fadeIn(tween(durationMs), initialAlpha = 0.8f) +
                scaleIn(tween(durationMs), initialScale = 0.985f),
            initialContentExit = slideOutHorizontally(tween(durationMs)) { it },
            targetContentZIndex = navDepth.toFloat(),
        )
}
