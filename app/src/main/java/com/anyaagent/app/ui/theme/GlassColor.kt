package com.anyaagent.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Anya "Nebula" palette — an obsidian interface with a violet primary, a soft
 * lavender secondary and a cyan signal accent, matching the clean dashboard look.
 * Text and accent pairs keep WCAG AA contrast on every dark surface.
 *
 * The old `Anya*` / `Glass*` names are kept as aliases so existing call sites
 * compile while the visual system lives in one place.
 */

// Base inks and surfaces
val AnyaInk = Color(0xFF05050A)
val AnyaInkSoft = Color(0xFF090910)
val AnyaSurface = Color(0xFF11111A)
val AnyaSurfaceRaised = Color(0xFF171722)
val AnyaSurfaceHigh = Color(0xFF20202F)

// Lines and borders — deliberately quiet, never decorative
val AnyaLine = Color(0x1FFFFFFF)
val AnyaLineStrong = Color(0x38FFFFFF)

// Text
val AnyaText = Color(0xFFF6F6FB)
val AnyaTextMuted = Color(0xFFA9A9BC)
val AnyaTextFaint = Color(0xFF7A7A90)

// Primary — violet (fill colour; use AnyaEmberBright for text/icons on dark)
val AnyaEmber = Color(0xFF6D4AFF)
val AnyaEmberBright = Color(0xFFB8A6FF)
val AnyaEmberDeep = Color(0xFF211647)
val AnyaOnEmber = Color(0xFFFFFFFF)

// Secondary — lavender
val AnyaIris = Color(0xFF9B8CFF)
val AnyaIrisBright = Color(0xFFD6CEFF)
val AnyaIrisDeep = Color(0xFF241E4A)
val AnyaOnIris = Color(0xFF120E2E)

// Tertiary / signal — cyan
val AnyaMint = Color(0xFF5EEAD4)
val AnyaMintDeep = Color(0xFF0C2E2A)
val AnyaOnMint = Color(0xFF04201D)
val AnyaSuccess = Color(0xFF34D399)

// Status
val AnyaWarning = Color(0xFFFBBF24)
val AnyaError = Color(0xFFFF6B81)
val AnyaErrorBright = Color(0xFFFF9AAA)
val AnyaErrorDeep = Color(0xFF3A0E1A)
val AnyaOnError = Color(0xFF2A060B)

// ---------------------------------------------------------------------------
// Legacy aliases (used by older code paths and shared components)
// ---------------------------------------------------------------------------

internal val GlassTeal20 = AnyaEmberDeep
internal val GlassTeal30 = Color(0xFF3B2A7A)
internal val GlassTeal40 = AnyaEmber
internal val GlassTeal50 = AnyaEmberBright
internal val GlassTeal60 = Color(0xFFD6CEFF)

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
internal val GlassBorderTeal = AnyaEmberBright.copy(alpha = 0.45f)

internal val GlassError40 = AnyaError
internal val GlassError50 = AnyaErrorBright
internal val GlassSuccess40 = AnyaSuccess
internal val GlassSuccess50 = AnyaMint

/** Surface fill used by shared cards. */
val GlassFill = AnyaSurfaceRaised

/** Default hairline border. */
val GlassBorder = AnyaLine

/** Border for focused / active surfaces. */
val GlassBorderFocused = AnyaEmberBright.copy(alpha = 0.65f)

/** Soft shadow behind floating panels. */
val GlassShadow = Color(0x80000000)

/** Soft violet glow behind the avatar. */
val GlassGlow = AnyaEmber.copy(alpha = 0.20f)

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
