package com.anyaagent.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Anya Aurora colour scheme — matte dark surfaces with ember, iris and mint
 * accents. Dark only by choice; every role is a semantic token from
 * [GlassColor.kt].
 */
val GlassColorScheme = darkColorScheme(
    primary = AnyaEmber,
    onPrimary = AnyaOnEmber,
    primaryContainer = AnyaEmberDeep,
    onPrimaryContainer = AnyaEmberBright,
    inversePrimary = AnyaEmberBright,
    secondary = AnyaIris,
    onSecondary = AnyaOnIris,
    secondaryContainer = AnyaIrisDeep,
    onSecondaryContainer = AnyaIrisBright,
    tertiary = AnyaMint,
    onTertiary = AnyaOnMint,
    tertiaryContainer = AnyaMintDeep,
    onTertiaryContainer = AnyaMint,
    error = AnyaError,
    onError = AnyaOnError,
    errorContainer = AnyaErrorDeep,
    onErrorContainer = AnyaErrorBright,
    background = AnyaInk,
    onBackground = AnyaText,
    surface = AnyaSurface,
    onSurface = AnyaText,
    surfaceVariant = AnyaSurfaceRaised,
    onSurfaceVariant = AnyaTextMuted,
    surfaceTint = AnyaEmber,
    inverseSurface = AnyaText,
    inverseOnSurface = AnyaInk,
    outline = AnyaLineStrong,
    outlineVariant = AnyaLine,
    scrim = Color(0xFF000000),
    surfaceBright = AnyaSurfaceHigh,
    surfaceDim = AnyaInkSoft,
    surfaceContainerLowest = AnyaInk,
    surfaceContainerLow = AnyaInkSoft,
    surfaceContainer = AnyaSurface,
    surfaceContainerHigh = AnyaSurfaceRaised,
    surfaceContainerHighest = AnyaSurfaceHigh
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

/** Legacy aliases so older references still compile. */
val GlassBg = GlassColorScheme.background
val GlassSurface = GlassColorScheme.surfaceContainer
val GlassAccent = GlassColorScheme.primary
val GlassAccentSoft = GlassColorScheme.secondary
val GlassInk = GlassColorScheme.onSurface
val GlassMutedLegacy = GlassColorScheme.onSurfaceVariant
val GlassDanger = GlassColorScheme.error
