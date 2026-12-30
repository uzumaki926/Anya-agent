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
    const val shortMs = Motion.shortMs
    const val mediumMs = Motion.mediumMs
    const val longMs = Motion.longMs
    const val extraLongMs = 600 // avatar breathe, page entrance

    /** Glass ease — gentle deceleration, feels physical. */
    val glassEase: Easing = Motion.standard

    /** Glass spring — for pop-in effects (avatar pulse, button press). */
    val glassSpring: Easing = Motion.emphasized

    /** Short — small state changes. */
    fun <T> short(): TweenSpec<T> = Motion.short()

    /** Medium — a card or panel appearing. */
    fun <T> medium(): TweenSpec<T> = Motion.medium()

    /** Long — full-screen transition. */
    fun <T> long(): TweenSpec<T> = Motion.long()

    /** Extra long — avatar breathe, slow pulse. */
    fun <T> extraLong(): TweenSpec<T> = tween(extraLongMs, easing = Motion.standard)
}
