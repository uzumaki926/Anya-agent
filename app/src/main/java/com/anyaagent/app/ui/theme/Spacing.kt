package com.anyaagent.app.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Spacing tokens — balanced density. */
data class Spacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp
)

val LocalSpacing = staticCompositionLocalOf { Spacing() }

/** Fixed component sizes that are not spacing — touch targets and character sizes. */
object Dimens {
    /** Minimum touch target (Material 3 / accessibility). */
    val touchTarget: Dp = 48.dp
    val avatarLarge: Dp = 150.dp
    val avatarSmall: Dp = 132.dp
    val avatarDefault: Dp = 168.dp
    val ctaHeight: Dp = 52.dp
    val divider: Dp = 1.dp
}
