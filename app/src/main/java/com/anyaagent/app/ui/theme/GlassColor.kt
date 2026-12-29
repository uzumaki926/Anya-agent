package com.anyaagent.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Anya Glass — translucent surfaces, soft teal glow, deep dark background.
 * Brand seed stays #00D2A0 (teal). Every surface is a frosted glass layer:
 * low alpha fill + a 1px hairline border + subtle glow. No feature changes,
 * only visuals.
 */

// Glass seed — teal #00D2A0
internal val GlassTeal20 = Color(0xFF004A3A)
internal val GlassTeal30 = Color(0xFF007A5E)
internal val GlassTeal40 = Color(0xFF00D2A0)
internal val GlassTeal50 = Color(0xFF4FFFBF)
internal val GlassTeal60 = Color(0xFF80FFD4)

// Glass secondary — soft violet (complementary, not copied from old theme)
internal val GlassViolet20 = Color(0xFF2A1B4A)
internal val GlassViolet30 = Color(0xFF4A2B8A)
internal val GlassViolet40 = Color(0xFF8B5CF6)
internal val GlassViolet50 = Color(0xFFC084FC)

// Glass neutral — deep dark
internal val GlassNeutral1 = Color(0xFF050607)   // deepest background
internal val GlassNeutral2 = Color(0xFF0A0C0E)   // surface dim
internal val GlassNeutral3 = Color(0xFF0F1316)   // glass base fill
internal val GlassNeutral4 = Color(0xFF171D20)   // glass elevated
internal val GlassNeutral5 = Color(0xFF212A2E)   // glass highest
internal val GlassNeutral90 = Color(0xFFCBD5E1)  // on-surface text
internal val GlassNeutral95 = Color(0xFFE2E8F0)  // bright text
internal val GlassNeutral100 = Color(0xFFFFFFFF) // pure white

// Glass borders — hairline, slightly lighter than surface
internal val GlassBorderLight = Color(0x33FFFFFF) // 20% white
internal val GlassBorderStrong = Color(0x4DFFFFFF) // 30% white
internal val GlassBorderTeal = Color(0x6600D2A0)  // 40% teal

// Glass error — soft red
internal val GlassError40 = Color(0xFFEF4444)
internal val GlassError50 = Color(0xFFF87171)

// Glass success — soft green
internal val GlassSuccess40 = Color(0xFF22C55E)
internal val GlassSuccess50 = Color(0xFF4ADE80)

/** Glass surface fill — translucent dark, lets background bleed through. */
val GlassFill = Color(0xFF0F1316).copy(alpha = 0.6f)

/** Glass surface border — 1px hairline. */
val GlassBorder = GlassBorderLight

/** Glass surface border when focused / active. */
val GlassBorderFocused = GlassBorderTeal

/** Glass surface shadow — soft glow behind. */
val GlassShadow = Color(0xFF000000).copy(alpha = 0.4f)

/** Glass accent glow — teal radial gradient center. */
val GlassGlow = GlassTeal40.copy(alpha = 0.15f)

/** Glass text — near white, high contrast on dark glass. */
val GlassText = GlassNeutral95

/** Glass muted text. */
val GlassMuted = GlassNeutral90.copy(alpha = 0.7f)

/** Glass input placeholder. */
val GlassPlaceholder = GlassNeutral90.copy(alpha = 0.45f)

/** Glass primary button fill. */
val GlassPrimary = GlassTeal40

/** Glass primary button text. */
val GlassOnPrimary = Color(0xFF000000)

/** Glass error text. */
val GlassError = GlassError40

/** Glass success text. */
val GlassSuccess = GlassSuccess40

/** Glass scrim — for modal overlays. */
val GlassScrim = Color(0xFF000000).copy(alpha = 0.45f)

/** Glass surface elevated — slightly lighter fill for cards that float. */
val GlassElevated = Color(0xFF171D20).copy(alpha = 0.55f)
