package com.anyaagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Anya Glass Theme — wraps Material 3 with glass color, type, shape tokens.
 * Dark only (deep dark background, frosted glass surfaces). Brand teal #00D2A0.
 */

val GlassColorScheme = darkColorScheme(
    primary = GlassTeal40,
    onPrimary = GlassOnPrimary,
    primaryContainer = GlassTeal20,
    onPrimaryContainer = GlassTeal60,
    inversePrimary = GlassTeal50,
    secondary = GlassViolet40,
    onSecondary = GlassNeutral100,
    secondaryContainer = GlassViolet20,
    onSecondaryContainer = GlassViolet50,
    tertiary = GlassViolet30,
    onTertiary = GlassNeutral100,
    tertiaryContainer = GlassViolet20,
    onTertiaryContainer = GlassViolet40,
    error = GlassError40,
    onError = GlassNeutral100,
    errorContainer = GlassError40.copy(alpha = 0.15f),
    onErrorContainer = GlassError50,
    background = GlassNeutral1,
    onBackground = GlassNeutral95,
    surface = GlassNeutral3,
    onSurface = GlassNeutral95,
    surfaceVariant = GlassNeutral4,
    onSurfaceVariant = GlassNeutral90,
    surfaceTint = GlassTeal40,
    inverseSurface = GlassNeutral95,
    inverseOnSurface = GlassNeutral1,
    outline = GlassBorder,
    outlineVariant = GlassBorderLight,
    scrim = GlassScrim,
    surfaceBright = GlassNeutral4,
    surfaceDim = GlassNeutral2,
    surfaceContainerLowest = GlassNeutral1,
    surfaceContainerLow = GlassNeutral2,
    surfaceContainer = GlassNeutral3,
    surfaceContainerHigh = GlassNeutral4,
    surfaceContainerHighest = GlassNeutral5
)

@Composable
fun GlassTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GlassColorScheme,
        typography = GlassTypography,
        shapes = GlassShapes
    ) {
        CompositionLocalProvider(LocalSpacing provides Spacing(), content = content)
    }
}

/** Legacy aliases so existing screen code that referenced Anya* tokens still compiles. */
val GlassBg = GlassColorScheme.background
val GlassSurface = GlassColorScheme.surfaceContainer
val GlassAccent = GlassColorScheme.primary
val GlassAccentSoft = GlassColorScheme.secondary
val GlassInk = GlassColorScheme.onSurface
val GlassMutedLegacy = GlassColorScheme.onSurfaceVariant
val GlassDanger = GlassColorScheme.error
