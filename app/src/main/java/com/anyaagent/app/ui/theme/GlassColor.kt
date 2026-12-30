package com.anyaagent.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Anya "Aurora" palette.
 *
 * Deep aubergine-ink surfaces with a warm ember primary, iris secondary and mint
 * signal accent. Text and accent pairs are chosen for WCAG AA contrast on every
 * surface. The old `Glass*` names are kept as aliases so existing screens keep
 * compiling while the visual system moves to the new roles.
 */

// Base inks and surfaces
val AnyaInk = Color(0xFF080610)
val AnyaInkSoft = Color(0xFF0E0B19)
val AnyaSurface = Color(0xFF141020)
val AnyaSurfaceRaised = Color(0xFF1B1630)
val AnyaSurfaceHigh = Color(0xFF272042)

// Lines and borders
val AnyaLine = Color(0x24FFFFFF)
val AnyaLineStrong = Color(0x3DFFFFFF)

// Text
val AnyaText = Color(0xFFF6F3FC)
val AnyaTextMuted = Color(0xFFB6B0CB)
val AnyaTextFaint = Color(0xFF8D87A3)

// Primary — warm ember
val AnyaEmber = Color(0xFFFF8F5E)
val AnyaEmberBright = Color(0xFFFFB18B)
val AnyaEmberDeep = Color(0xFF3B1A0B)
val AnyaOnEmber = Color(0xFF200B02)

// Secondary — iris
val AnyaIris = Color(0xFFBDA5FF)
val AnyaIrisBright = Color(0xFFD9CCFF)
val AnyaIrisDeep = Color(0xFF2A1E55)
val AnyaOnIris = Color(0xFF160E33)

// Tertiary / success — mint
val AnyaMint = Color(0xFF6BE8C8)
val AnyaMintDeep = Color(0xFF0C332B)
val AnyaOnMint = Color(0xFF04231C)
val AnyaSuccess = Color(0xFF5FE3A1)

// Status
val AnyaWarning = Color(0xFFFFC566)
val AnyaError = Color(0xFFFF7A88)
val AnyaErrorBright = Color(0xFFFFA0AA)
val AnyaErrorDeep = Color(0xFF451019)
val AnyaOnError = Color(0xFF2A060B)

// ---------------------------------------------------------------------------
// Legacy aliases (used by older code paths and shared components)
// ---------------------------------------------------------------------------

internal val GlassTeal20 = AnyaEmberDeep
internal val GlassTeal30 = Color(0xFF7A3A1E)
internal val GlassTeal40 = AnyaEmber
internal val GlassTeal50 = AnyaEmberBright
internal val GlassTeal60 = Color(0xFFFFD0BA)

internal val GlassViolet20 = AnyaIrisDeep
internal val GlassViolet30 = Color(0xFF49368A)
internal val GlassViolet40 = AnyaIris
internal val GlassViolet50 = AnyaIrisBright

internal val GlassNeutral1 = AnyaInk
internal val GlassNeutral2 = AnyaInkSoft
internal val GlassNeutral3 = AnyaSurface
internal val GlassNeutral4 = AnyaSurfaceRaised
internal val GlassNeutral5 = AnyaSurfaceHigh
internal val GlassNeutral90 = AnyaTextMuted
internal val GlassNeutral95 = AnyaText
internal val GlassNeutral100 = Color(0xFFFFFFFF)

internal val GlassBorderLight = AnyaLine
internal val GlassBorderStrong = AnyaLineStrong
internal val GlassBorderTeal = AnyaEmber.copy(alpha = 0.45f)

internal val GlassError40 = AnyaError
internal val GlassError50 = AnyaErrorBright
internal val GlassSuccess40 = AnyaSuccess
internal val GlassSuccess50 = AnyaMint

/** Surface fill used by shared cards. */
val GlassFill = AnyaSurfaceRaised

/** Default hairline border. */
val GlassBorder = AnyaLine

/** Border for focused / active surfaces. */
val GlassBorderFocused = AnyaEmber.copy(alpha = 0.65f)

/** Soft shadow behind floating panels. */
val GlassShadow = Color(0x80000000)

/** Warm radial glow behind the avatar. */
val GlassGlow = AnyaEmber.copy(alpha = 0.16f)

/** Primary readable text. */
val GlassText = AnyaText

/** Secondary readable text. */
val GlassMuted = AnyaTextMuted

/** Placeholder / hint text. */
val GlassPlaceholder = AnyaTextFaint

/** Primary action fill. */
val GlassPrimary = AnyaEmber

/** Text on primary action fill. */
val GlassOnPrimary = AnyaOnEmber

/** Error text. */
val GlassError = AnyaError

/** Success text. */
val GlassSuccess = AnyaSuccess

/** Modal scrim. */
val GlassScrim = Color(0xB3000000)

/** Slightly raised card fill. */
val GlassElevated = AnyaSurfaceRaised
