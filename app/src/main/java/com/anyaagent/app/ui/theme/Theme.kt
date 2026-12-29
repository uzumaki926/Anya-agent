package com.anyaagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Anya Glass Theme — dark only, frosted glass surfaces with teal glow.
 * Brand seed #00D2A0 (teal). Every surface is translucent with a 1px hairline border.
 * All existing features unchanged — only visuals.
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
