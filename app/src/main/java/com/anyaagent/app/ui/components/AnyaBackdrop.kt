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
import com.anyaagent.app.ui.theme.AnyaIris
import com.anyaagent.app.ui.theme.AnyaMint

/**
 * Aurora backdrop — the single background material for every screen: a deep
 * ink field with a soft ember bloom from the upper right, an iris wash from the
 * lower left and a quiet mint spark. Static (no idle animation) so it costs
 * nothing and respects reduce-motion.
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
                        AnyaEmber.copy(alpha = 0.20f),
                        AnyaEmber.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.96f, h * 0.04f),
                    radius = w * 0.92f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AnyaIris.copy(alpha = 0.16f),
                        AnyaIris.copy(alpha = 0.04f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.04f, h * 0.72f),
                    radius = w * 1.02f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AnyaMint.copy(alpha = 0.06f),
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
