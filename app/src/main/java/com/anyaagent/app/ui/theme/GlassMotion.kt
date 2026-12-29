package com.anyaagent.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * Anya Glass motion — context-aware timing, spatial continuity.
 * Every duration has a meaning: short for chips, medium for cards, long for full-screen.
 * Respects reduce-motion (animationsEnabled in Motion.kt).
 */

object GlassMotion {
    const val shortMs = 180   // chip toggle, ripple
    const val mediumMs = 280  // card appear, panel slide
    const val longMs = 420    // full-screen transition, tab cross-fade
    const val extraLongMs = 600 // avatar breathe, page entrance

    /** Glass ease — gentle deceleration, feels physical. */
    val glassEase: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Glass spring — for pop-in effects (avatar pulse, button press). */
    val glassSpring: Easing = FastOutSlowInEasing

    /** Short — small state changes. */
    fun <T> short(): TweenSpec<T> = tween(shortMs, easing = glassEase)

    /** Medium — a card or panel appearing. */
    fun <T> medium(): TweenSpec<T> = tween(mediumMs, easing = glassEase)

    /** Long — full-screen transition. */
    fun <T> long(): TweenSpec<T> = tween(longMs, easing = LinearOutSlowInEasing)

    /** Extra long — avatar breathe, slow pulse. */
    fun <T> extraLong(): TweenSpec<T> = tween(extraLongMs, easing = glassEase)
}
