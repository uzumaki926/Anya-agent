package com.anyaagent.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.anyaagent.app.ui.theme.AnyaEmber
import com.anyaagent.app.ui.theme.AnyaInk
import com.anyaagent.app.ui.theme.AnyaInkSoft
import com.anyaagent.app.ui.theme.AnyaMint

/**
 * Nebula backdrop — the single background material for every screen: a near-black
 * ink field with a soft violet bloom from the upper right and a quiet glow from
 * the lower left. Static, so it costs nothing and respects reduce-motion.
 */
@Composable
fun AnyaBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    Box(modifier = modifier.background(AnyaInk)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(AnyaInk, AnyaInkSoft, AnyaInk)
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AnyaEmber.copy(alpha = 0.22f),
                        AnyaEmber.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.94f, h * 0.04f),
                    radius = w * 0.95f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AnyaEmber.copy(alpha = 0.14f),
                        AnyaEmber.copy(alpha = 0.03f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.04f, h * 0.70f),
                    radius = w * 1.0f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AnyaMint.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.92f, h * 0.62f),
                    radius = w * 0.55f
                )
            )
        }
        content()
    }
}
