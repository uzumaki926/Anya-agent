package com.anyaagent.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * Motion tokens — the durations and easings the screens use for every
 * animation, so nothing carries its own one-off timings. The factories are
 * generic so the same token works for Float animations and IntSize.
 */
object Motion {
    const val shortMs = 200
    const val mediumMs = 300
    const val longMs = 450

    /** Standard ease — gentle start, decisive settle. */
    val standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Emphasized ease — for entering elements. */
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    fun <T> short(): TweenSpec<T> = tween(shortMs, easing = standard)
    fun <T> medium(): TweenSpec<T> = tween(mediumMs, easing = standard)
    fun <T> long(): TweenSpec<T> = tween(longMs, easing = emphasized)
}

/**
 * False when the system animation scale is 0 ("Remove animations" in
 * Accessibility). Screens check this before using a motion token, so a
 * reduce-motion user sees no animation at all.
 */
fun animationsEnabled(context: android.content.Context): Boolean {
    val scale = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
    }.getOrDefault(1f)
    return scale > 0f
}
