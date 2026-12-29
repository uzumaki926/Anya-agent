package com.anyaagent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ChipDefaults
import androidx.compose.material3.ChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.ui.theme.GlassBorder
import com.anyaagent.app.ui.theme.GlassBorderFocused
import com.anyaagent.app.ui.theme.GlassElevated
import com.anyaagent.app.ui.theme.GlassFill
import com.anyaagent.app.ui.theme.GlassTeal40

/**
 * GlassSurface — a frosted glass layer: translucent gradient fill + 1px hairline
 * border, used across screens so the whole app has one coherent visual language.
 * Visual only — no feature changes.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    borderEnabled: Boolean = true,
    borderColor: Color = GlassBorder,
    borderDp: Dp = 1.dp,
    filled: Boolean = true,
    fillColor: Color = GlassFill,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .then(
                if (filled) {
                    Modifier.background(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                fillColor.copy(alpha = 0.65f),
                                fillColor.copy(alpha = 0.45f)
                            )
                        ),
                        shape = shape
                    )
                } else Modifier
            )
            .then(
                if (borderEnabled) Modifier.border(borderDp, borderColor, shape) else Modifier
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** GlassCard — a glass surface with a soft shadow for floating cards. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    elevated: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier.then(
            if (elevated) Modifier.shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f))
            else Modifier
        ),
        shape = shape,
        fillColor = GlassElevated,
        borderColor = GlassBorder
    ) {
        content()
    }
}

/** GlassChip — pill-shaped glass chip for quick commands and tags. */
@Composable
fun GlassChip(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    label: @Composable () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = { onClick?.invoke() },
        label = label,
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        border = if (selected) null else androidx.compose.foundation.BorderStroke(1.dp, GlassBorder),
        colors = ChipDefaults.filterChipColors(
            containerColor = GlassFill.copy(alpha = 0.6f),
            selectedContainerColor = GlassTeal40.copy(alpha = 0.25f)
        )
    )
}
