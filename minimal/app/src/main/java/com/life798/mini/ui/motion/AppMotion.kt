package com.life798.mini.ui.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState

/** Shared motion tokens for state changes that affect layout and page content. */
object AppMotion {
    const val fadeInMs = 180
    const val fadeOutMs = 140
    const val colorMs = 180

    val enter: EnterTransition
        get() = fadeIn(tween(fadeInMs)) + expandVertically(animationSpec = layout())

    val exit: ExitTransition
        get() = fadeOut(tween(fadeOutMs)) + shrinkVertically(tween(200))

    fun <T> layout(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.95f, stiffness = Spring.StiffnessMediumLow)
}

/** Small, non-consuming press feedback for cards and controls with their own click handling. */
fun Modifier.pressMotion(scale: Float = 0.98f, enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed this

    var pressed by remember { mutableStateOf(false) }
    val animatedScale by animateFloatAsState(
        targetValue = if (pressed) scale else 1f,
        animationSpec = spring(
            dampingRatio = if (pressed) 1f else 0.92f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "pressScaleX",
    )

    Modifier
        .pointerInput(scale) {
            awaitEachGesture {
                awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                pressed = true
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                pressed = false
            }
        }
        .graphicsLayer {
            scaleX = animatedScale
            scaleY = animatedScale
        }
}
