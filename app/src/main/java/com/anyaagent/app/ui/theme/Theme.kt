package com.anyaagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Anya Nebula Theme — a matte nocturnal interface with warm ember, iris and
 * mint accents. Features and behaviour are unchanged; only the visual system.
 */
@Composable
fun AnyaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GlassColorScheme,
        typography = GlassTypography,
        shapes = GlassShapes
    ) {
        CompositionLocalProvider(LocalSpacing provides Spacing(), content = content)
    }
}
