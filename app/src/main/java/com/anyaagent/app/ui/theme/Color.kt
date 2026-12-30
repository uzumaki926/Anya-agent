package com.anyaagent.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Material colour schemes for the Nebula palette. Dark is the app's theme by
 * choice; a light scheme is derived from the same roles so a future switch does
 * not need a second palette.
 */

val AnyaDarkColors = darkColorScheme(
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

val AnyaLightColors = lightColorScheme(
    primary = Color(0xFF5B38E8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE6DEFF),
    onPrimaryContainer = Color(0xFF1D0F55),
    inversePrimary = AnyaEmberBright,
    secondary = Color(0xFF5F4CB8),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7DDFF),
    onSecondaryContainer = Color(0xFF1B1240),
    tertiary = Color(0xFF0E7C72),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB8F5EF),
    onTertiaryContainer = Color(0xFF04231F),
    error = Color(0xFFB3202F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFD9DD),
    onErrorContainer = Color(0xFF3B0A10),
    background = Color(0xFFFBF9FF),
    onBackground = Color(0xFF181524),
    surface = Color(0xFFFBF9FF),
    onSurface = Color(0xFF181524),
    surfaceVariant = Color(0xFFEDE7FA),
    onSurfaceVariant = Color(0xFF4B4560),
    surfaceTint = Color(0xFF5B38E8),
    inverseSurface = Color(0xFF2E293C),
    inverseOnSurface = Color(0xFFF4EEFF),
    outline = Color(0xFF7C7592),
    outlineVariant = Color(0xFFD5CEE4),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE5DEF0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FF),
    surfaceContainer = Color(0xFFF1EBFC),
    surfaceContainerHigh = Color(0xFFEBE4F7),
    surfaceContainerHighest = Color(0xFFE5DEF0)
)

// Legacy aliases kept for older references.
val AnyaBg = AnyaDarkColors.background
val AnyaSurfaceLegacy = AnyaDarkColors.surfaceContainer
val AnyaAccent = AnyaDarkColors.primary
val AnyaAccentSoft = AnyaDarkColors.secondary
val AnyaInkLegacy = AnyaDarkColors.onSurface
val AnyaMuted = AnyaDarkColors.onSurfaceVariant
val AnyaDanger = AnyaDarkColors.error
