package com.anyaagent.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Anya's colour tokens — one seed (#00D2A0, teal) and its tonal palette.
 * Dark is the app's theme (dark only, by choice); the light scheme is defined from the
 * same tones so a light theme can be switched on later without new colours.
 */

// Primary — teal seed #00D2A0
private val Primary20 = Color(0xFF00664E)
private val Primary30 = Color(0xFF009975)
private val Primary40 = Color(0xFF00CC9B)
private val Primary80 = Color(0xFF99FFE7)
private val Primary90 = Color(0xFFCCFFF3)
private val Primary95 = Color(0xFFE5FFF9)

// Secondary — muted teal
private val Secondary20 = Color(0xFF21453C)
private val Secondary30 = Color(0xFF32675B)
private val Secondary80 = Color(0xFFBADED5)
private val Secondary90 = Color(0xFFDDEEEA)

// Tertiary — cool blue (complementary)
private val Tertiary20 = Color(0xFF17414F)
private val Tertiary30 = Color(0xFF226277)
private val Tertiary80 = Color(0xFFB0DAE8)
private val Tertiary90 = Color(0xFFD7EDF4)

// Neutral — surfaces and text
private val Neutral4 = Color(0xFF0A0B0B)
private val Neutral6 = Color(0xFF0E1010)
private val Neutral10 = Color(0xFF181B1A)
private val Neutral12 = Color(0xFF1D2020)
private val Neutral17 = Color(0xFF292E2D)
private val Neutral22 = Color(0xFF353B3A)
private val Neutral24 = Color(0xFF3A413F)
private val Neutral90 = Color(0xFFE4E7E6)
private val Neutral98 = Color(0xFFFAFAFA)
private val Neutral100 = Color(0xFFFFFFFF)

// Neutral variant — outlines
private val NeutralVariant30 = Color(0xFF455451)
private val NeutralVariant50 = Color(0xFF738C86)
private val NeutralVariant60 = Color(0xFF8FA39E)
private val NeutralVariant80 = Color(0xFFC7D1CF)

// Error
private val Error20 = Color(0xFF590D0D)
private val Error30 = Color(0xFF861313)
private val Error80 = Color(0xFFF2A6A6)
private val Error90 = Color(0xFFF9D2D2)

val AnyaDarkColors = darkColorScheme(
    primary = Primary80,
    onPrimary = Primary20,
    primaryContainer = Primary20,
    onPrimaryContainer = Primary95,
    inversePrimary = Primary40,
    secondary = Secondary80,
    onSecondary = Secondary20,
    secondaryContainer = Secondary30,
    onSecondaryContainer = Secondary90,
    tertiary = Tertiary80,
    onTertiary = Tertiary20,
    tertiaryContainer = Tertiary30,
    onTertiaryContainer = Tertiary90,
    error = Error80,
    onError = Error20,
    errorContainer = Error30,
    onErrorContainer = Error90,
    background = Neutral6,
    onBackground = Neutral90,
    surface = Neutral6,
    onSurface = Neutral90,
    surfaceVariant = Neutral22,
    onSurfaceVariant = NeutralVariant80,
    surfaceTint = Primary80,
    inverseSurface = Neutral90,
    inverseOnSurface = Neutral10,
    outline = NeutralVariant60,
    outlineVariant = NeutralVariant30,
    scrim = Neutral4,
    surfaceBright = Neutral24,
    surfaceDim = Neutral6,
    surfaceContainerLowest = Neutral4,
    surfaceContainerLow = Neutral10,
    surfaceContainer = Neutral12,
    surfaceContainerHigh = Neutral17,
    surfaceContainerHighest = Neutral22
)

val AnyaLightColors = lightColorScheme(
    primary = Primary40,
    onPrimary = Primary95,
    primaryContainer = Primary90,
    onPrimaryContainer = Primary20,
    inversePrimary = Primary80,
    secondary = Secondary30,
    onSecondary = Secondary90,
    secondaryContainer = Secondary90,
    onSecondaryContainer = Secondary20,
    tertiary = Tertiary30,
    onTertiary = Tertiary90,
    tertiaryContainer = Tertiary90,
    onTertiaryContainer = Tertiary20,
    error = Error30,
    onError = Error90,
    errorContainer = Error90,
    onErrorContainer = Error20,
    background = Neutral98,
    onBackground = Neutral10,
    surface = Neutral98,
    onSurface = Neutral10,
    surfaceVariant = NeutralVariant80,
    onSurfaceVariant = NeutralVariant30,
    surfaceTint = Primary40,
    inverseSurface = Neutral22,
    inverseOnSurface = Neutral90,
    outline = NeutralVariant50,
    outlineVariant = NeutralVariant80,
    scrim = Neutral4,
    surfaceBright = Neutral98,
    surfaceDim = Neutral90,
    surfaceContainerLowest = Neutral100,
    surfaceContainerLow = Neutral98,
    surfaceContainer = Neutral90,
    surfaceContainerHigh = NeutralVariant80,
    surfaceContainerHighest = NeutralVariant80
)

// ---- Legacy names (used by the screens today; Phase 2 replaces them with the M3 roles) ----
val AnyaBg = AnyaDarkColors.background
val AnyaSurface = AnyaDarkColors.surfaceContainer
val AnyaAccent = AnyaDarkColors.primary
val AnyaAccentSoft = AnyaDarkColors.secondary
val AnyaInk = AnyaDarkColors.onSurface
val AnyaMuted = AnyaDarkColors.onSurfaceVariant
val AnyaDanger = AnyaDarkColors.error
