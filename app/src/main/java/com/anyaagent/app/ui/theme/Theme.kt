package com.anyaagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Anya's theme: dark only, brand seed #00D2A0, dynamic colour off.
 * Colour, type, shape and spacing all come from the token files next to this one.
 */
@Composable
fun AnyaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AnyaDarkColors,
        typography = AnyaTypography,
        shapes = AnyaShapes
    ) {
        CompositionLocalProvider(LocalSpacing provides Spacing(), content = content)
    }
}
