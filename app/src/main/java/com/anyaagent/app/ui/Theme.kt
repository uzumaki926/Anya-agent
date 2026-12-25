package com.anyaagent.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val AnyaBg = Color(0xFF0B1118)
val AnyaSurface = Color(0xFF141F2A)
val AnyaAccent = Color(0xFF00D2A0)
val AnyaAccentSoft = Color(0xFF6FE7C8)
val AnyaInk = Color(0xFFE8F4F8)
val AnyaMuted = Color(0xFF8FA3B0)
val AnyaDanger = Color(0xFFFF5252)

private val AnyaColors = darkColorScheme(
    primary = AnyaAccent,
    onPrimary = Color(0xFF04120E),
    secondary = AnyaAccentSoft,
    background = AnyaBg,
    onBackground = AnyaInk,
    surface = AnyaSurface,
    onSurface = AnyaInk,
    surfaceVariant = Color(0xFF1B2836),
    onSurfaceVariant = AnyaMuted,
    error = AnyaDanger,
    outline = Color(0xFF2A3A48)
)

private val AnyaTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    // Line heights are set for Devanagari as well as Latin: Hindi matras need the room.
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
    labelSmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun AnyaTheme(content: @Composable () -> Unit) {
    // Anya always wears her own dark colours, whatever the system theme is.
    MaterialTheme(
        colorScheme = AnyaColors,
        typography = AnyaTypography,
        content = content
    )
}
