package com.life798.mini.ui

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.window.SplashScreenView
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.ui.platform.ComposeView
import androidx.core.animation.doOnEnd
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.life798.mini.R
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Android 12+ 开屏交接。
 *
 * 1. 系统启动窗（themes-v31）只留 `@color/window_background` 纯背景，图标透明、时长 0；
 * 2. 应用窗口里挂一层全屏同色覆盖层（[overlay]），居中放 288dp 图标渲染盒并装载
 *    `splash_preroll_pose`（静态姿态），首帧 `alpha=0, scale=0.94`，因此覆盖层首帧为纯背景；
 * 3. 系统启动窗退出时（`setOnExitAnimationListener`），覆盖层首帧已经画好，移除系统启动窗后用
 *    135ms `ViewPropertyAnimator` + `LinearInterpolator` 将图标整体 alpha 0→1、scale 0.94→1
 *    淡入（不含圆环等任何附加装饰，期间不启动 AVD）；结束回调或超时兜底归位到 alpha=1、scale=1 后
 *    直接**从 0ms** 启动原 `splash_icon_animated`（完整 480ms）；
 * 4. AVD 播完停在末帧，与 [UiState.ready] 并行，两者都完成且下方真实目标页已绘制后，
 *    按原 280ms / PathInterpolator(0.30, 0, 0.24, 1) / alpha + 1.035 缩放淡出；
 * 5. 只在真正冷启动（进程内首次且非重建）播一次；热启动 / 返回 / 重建直接移除系统启动窗，
 *    不重播也不阻塞。
 *
 * 不修改动画资源、颜色、时长与缓动；8–11 仍走 [StartupIndicator]。
 */

private const val TAG = "798/Startup"

/** 覆盖层首帧画好后，等系统启动窗退出回调的兜底时长；个别 OEM 偶发不回调退出监听。 */
private const val EXIT_FALLBACK_MS = 220L

/** 交接后图标整体透明淡入时长（单次，不循环）。 */
private const val FADE_IN_DURATION_MS = 135L

/**
 * 注册系统启动窗退出监听（须在 setContent 之前），返回一个在 setContent 之后挂载覆盖层的动作。
 * 非冷启动返回 null。
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun ComponentActivity.installWaterSplash(
    ui: StateFlow<UiState>,
    coldStart: Boolean,
): (() -> Unit)? {
    if (!coldStart) {
        splashScreen.setOnExitAnimationListener { splash ->
            Log.i(TAG, "非冷启动：直接移除系统启动窗")
            splash.remove()
        }
        return null
    }
    val controller = ColdStartSplash(this, ui)
    splashScreen.setOnExitAnimationListener { splash -> controller.onSystemSplashExit(splash) }
    return { controller.attach() }
}

@RequiresApi(Build.VERSION_CODES.S)
private class ColdStartSplash(
    private val activity: ComponentActivity,
    private val ui: StateFlow<UiState>,
) {
    private val t0 = SystemClock.uptimeMillis()
    private val handler = Handler(Looper.getMainLooper())
    private val overlay = FrameLayout(activity)
    private val icon = ImageView(activity)

    private val backgroundArgb: Int = activity.getColor(R.color.window_background)

    private var overlayDrawn = false
    private var exitHandled = false
    private var fadeInStarted = false
    private var fadeInDone = false
    private var fadeInCancelled = false
    private var avdStarted = false
    private var avdDone = false
    private var ready = false
    private var targetDrawn = false
    private var fading = false
    private var fadeInStartedAt = 0L
    private var avdStartedAt = 0L
    private var fadeStartedAt = 0L
    private var fadeAnimator: ValueAnimator? = null
    private var pendingSplash: SplashScreenView? = null

    private val exitFallback: Runnable = Runnable {
        if (!fadeInStarted && !avdStarted) {
            log("未收到系统启动窗退出回调，兜底启动淡入 t=${sinceStart()}ms")
            pendingSplash?.let { splash ->
                pendingSplash = null
                exitHandled = true
                splash.remove()
            }
            startFadeIn()
        }
    }

    private val fadeInFallback: Runnable = Runnable {
        if (!fadeInCancelled && fadeInStarted && !fadeInDone && !avdStarted && !activity.isDestroyed) {
            log("淡入结束回调超时，兜底归位 t=${sinceStart()}ms")
            fadeInCancelled = true
            icon.animate().cancel()
            icon.alpha = 1f
            icon.scaleX = 1f
            icon.scaleY = 1f
            fadeInDone = true
            handler.removeCallbacks(fadeInFallback)
            startAvdFromZero()
        }
    }

    private val avdFallback = Runnable {
        if (avdStarted && !avdDone) {
            log("AVD 动画结束回调超时，按完成处理")
            onAvdDone()
        }
    }

    fun attach() {
        overlay.setBackgroundColor(backgroundArgb)
        overlay.isClickable = true

        val iconPx = dp(288)
        icon.layoutParams = FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        icon.contentDescription = "正在启动"
        // 预装载静态姿态但首帧透明（alpha=0, scale=0.94），保证覆盖层首帧是纯背景
        icon.setImageResource(R.drawable.splash_preroll_pose)
        icon.alpha = 0f
        icon.scaleX = 0.94f
        icon.scaleY = 0.94f
        overlay.addView(icon)

        overlay.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (overlayDrawn) return
                overlayDrawn = true
                log("覆盖层首帧绘制 t=${sinceStart()}ms")
                overlay.post {
                    if (overlay.viewTreeObserver.isAlive) {
                        overlay.viewTreeObserver.removeOnDrawListener(this)
                    }
                }
                pendingSplash?.let { splash ->
                    pendingSplash = null
                    handoff(splash)
                }
                if (!fadeInStarted && !exitHandled) {
                    handler.postDelayed(exitFallback, EXIT_FALLBACK_MS)
                }
            }
        })

        activity.addContentView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        log(
            "冷启动覆盖层已挂载 t=${sinceStart()}ms bg=#${Integer.toHexString(backgroundArgb)} " +
                "icon=${iconPx}px"
        )

        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                fadeInCancelled = true
                handler.removeCallbacksAndMessages(null)
                icon.animate().cancel()
                fadeAnimator?.cancel()
                fadeAnimator = null
            }
        })

        activity.lifecycleScope.launch {
            ui.first { it.ready }
            ready = true
            log("门禁 ready t=${sinceStart()}ms")
            awaitTargetDrawn()
        }
    }

    fun onSystemSplashExit(splash: SplashScreenView) {
        if (exitHandled || fadeInStarted || avdStarted) {
            log("系统启动窗退出回调到达（已交接），仅移除启动窗 t=${sinceStart()}ms")
            splash.remove()
            return
        }
        exitHandled = true
        handler.removeCallbacks(exitFallback)
        if (overlayDrawn) {
            handoff(splash)
        } else {
            // 极少数情况退出回调早于覆盖层首帧：等覆盖层真正画出来再移除系统启动窗，避免白/黑闪。
            pendingSplash = splash
        }
    }

    private fun handoff(splash: SplashScreenView) {
        log("移除系统启动窗 t=${sinceStart()}ms（覆盖层已绘制=$overlayDrawn）")
        handler.removeCallbacks(exitFallback)
        splash.remove()
        startFadeIn()
    }

    /** 移除系统启动窗后仅对图标整体做 135ms 透明淡入，不画任何圆环或附加装饰。 */
    private fun startFadeIn() {
        if (fadeInStarted || avdStarted) return
        fadeInStarted = true
        fadeInCancelled = false
        handler.removeCallbacks(exitFallback)
        icon.alpha = 0f
        icon.scaleX = 0.94f
        icon.scaleY = 0.94f
        fadeInStartedAt = SystemClock.uptimeMillis()
        log("淡入开始 t=${sinceStart()}ms 计划=${FADE_IN_DURATION_MS}ms（AVD 未启动）")

        icon.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(FADE_IN_DURATION_MS)
            .setInterpolator(LinearInterpolator())
            .withEndAction { finishFadeIn() }
            .start()

        handler.postDelayed(fadeInFallback, FADE_IN_DURATION_MS + 1_000L)
    }

    private fun finishFadeIn() {
        if (fadeInCancelled || fadeInDone || avdStarted || activity.isDestroyed) return
        handler.removeCallbacks(fadeInFallback)
        icon.alpha = 1f
        icon.scaleX = 1f
        icon.scaleY = 1f
        fadeInDone = true
        val elapsed = SystemClock.uptimeMillis() - fadeInStartedAt
        log("淡入结束 实测=${elapsed}ms t=${sinceStart()}ms（归位 alpha=1/scale=1，启动原 AVD）")
        startAvdFromZero()
    }

    private fun startAvdFromZero() {
        if (avdStarted) return
        handler.removeCallbacks(fadeInFallback)
        avdStarted = true
        icon.alpha = 1f
        icon.scaleX = 1f
        icon.scaleY = 1f
        icon.setImageResource(R.drawable.splash_icon_animated)
        val drawable = icon.drawable
        if (drawable is AnimatedVectorDrawable) {
            drawable.registerAnimationCallback(object : Animatable2.AnimationCallback() {
                override fun onAnimationEnd(drawable: Drawable) {
                    val elapsed = SystemClock.uptimeMillis() - avdStartedAt
                    log("AVD 播完 实测=${elapsed}ms t=${sinceStart()}ms")
                    handler.removeCallbacks(avdFallback)
                    onAvdDone()
                }
            })
            avdStartedAt = SystemClock.uptimeMillis()
            drawable.start()
            log("AVD 从 0ms 开始播放 t=${sinceStart()}ms")
            // 兜底：极端情况下动画回调丢失也不能卡住开屏
            handler.postDelayed(avdFallback, 1_000L)
        } else {
            log("AVD 资源类型异常：${drawable?.javaClass?.simpleName ?: "null"}")
            onAvdDone()
        }
    }

    private fun onAvdDone() {
        if (avdDone) return
        avdDone = true
        maybeFade()
    }

    /** 门禁完成后，等真实目标页（ComposeView）真正画出一帧再允许淡出，避免露出空白页。 */
    private fun awaitTargetDrawn() {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        var compose: View? = null
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child is ComposeView) {
                compose = child
                break
            }
        }
        val target = compose ?: content
        target.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (targetDrawn) return
                targetDrawn = true
                log("目标页已绘制 t=${sinceStart()}ms")
                target.post {
                    if (target.viewTreeObserver.isAlive) {
                        target.viewTreeObserver.removeOnDrawListener(this)
                    }
                }
                target.postOnAnimation { maybeFade() }
            }
        })
        // 若 Compose 已处于 ready 且没有新的重绘请求，主动触发一帧
        target.invalidate()
    }

    private fun maybeFade() {
        if (fading || !ready || !avdDone || !targetDrawn) return
        fading = true
        fadeStartedAt = SystemClock.uptimeMillis()
        log(
            "淡出开始 t=${sinceStart()}ms（AVD完成, 目标页已绘制, 280ms）"
        )
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = PathInterpolator(0.30f, 0f, 0.24f, 1f)
            addUpdateListener { animation ->
                val t = animation.animatedFraction
                val alpha = (255 * (1f - t)).toInt().coerceIn(0, 255)
                overlay.setBackgroundColor(
                    Color.argb(
                        alpha,
                        Color.red(backgroundArgb),
                        Color.green(backgroundArgb),
                        Color.blue(backgroundArgb),
                    )
                )
                icon.alpha = 1f - t
                icon.scaleX = 1f + 0.035f * t
                icon.scaleY = 1f + 0.035f * t
            }
            doOnEnd {
                val elapsed = SystemClock.uptimeMillis() - fadeStartedAt
                log("淡出完成 实测=${elapsed}ms t=${sinceStart()}ms，移除覆盖层")
                detach()
            }
            start()
        }
        fadeAnimator = animator
    }

    private fun detach() {
        fadeInCancelled = true
        fadeInDone = true
        handler.removeCallbacksAndMessages(null)
        handler.removeCallbacks(fadeInFallback)
        icon.animate().cancel()
        fadeAnimator = null
        (icon.drawable as? AnimatedVectorDrawable)?.stop()
        (overlay.parent as? ViewGroup)?.removeView(overlay)
    }

    private fun sinceStart(): Long = SystemClock.uptimeMillis() - t0

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    private fun log(msg: String) {
        Log.i(TAG, msg)
    }
}
