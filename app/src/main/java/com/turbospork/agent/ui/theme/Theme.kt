package com.turbospork.agent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val SporkBg = Color(0xFF0C1219)
val SporkSurface = Color(0xFF141E28)
val SporkSurfaceHigh = Color(0xFF1C2937)
val SporkOutline = Color(0xFF2B3B4D)
val SporkAccent = Color(0xFF00D2A0)
val SporkAccentDim = Color(0xFF0A3A33)
val SporkBlue = Color(0xFF4DA3FF)
val SporkWarning = Color(0xFFFFB74D)
val SporkDanger = Color(0xFFFF5252)
val SporkDangerDim = Color(0xFF3E181A)
val SporkText = Color(0xFFEBF2F7)
val SporkTextMuted = Color(0xFF8FA3B8)

private val SporkColorScheme = darkColorScheme(
    primary = SporkAccent,
    onPrimary = Color(0xFF03231B),
    primaryContainer = SporkAccentDim,
    onPrimaryContainer = Color(0xFF89F7DA),
    secondary = SporkBlue,
    onSecondary = Color(0xFF071D38),
    tertiary = SporkWarning,
    error = SporkDanger,
    errorContainer = SporkDangerDim,
    onErrorContainer = Color(0xFFFFC1C1),
    background = SporkBg,
    onBackground = SporkText,
    surface = SporkSurface,
    onSurface = SporkText,
    surfaceVariant = SporkSurfaceHigh,
    onSurfaceVariant = SporkTextMuted,
    outline = SporkOutline
)

private val SporkTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
        color = SporkText
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = SporkText
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = SporkText
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = SporkText
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = SporkTextMuted
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium
    )
)

@Composable
fun SporkAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SporkColorScheme,
        typography = SporkTypography,
        content = content
    )
}
