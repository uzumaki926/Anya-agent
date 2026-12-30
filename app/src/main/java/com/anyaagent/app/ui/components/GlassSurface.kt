package com.anyaagent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.ui.theme.AnyaEmber
import com.anyaagent.app.ui.theme.AnyaLine
import com.anyaagent.app.ui.theme.AnyaOnEmber
import com.anyaagent.app.ui.theme.AnyaPill
import com.anyaagent.app.ui.theme.AnyaSurface
import com.anyaagent.app.ui.theme.AnyaSurfaceRaised
import com.anyaagent.app.ui.theme.AnyaText

/**
 * Nebula surface — a flat matte card with a quiet hairline. The single
 * container primitive used by every screen.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    borderEnabled: Boolean = true,
    borderColor: Color = AnyaLine,
    borderDp: Dp = 1.dp,
    filled: Boolean = true,
    fillColor: Color = AnyaSurface,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .then(if (filled) Modifier.background(fillColor) else Modifier)
            .then(
                if (borderEnabled && borderColor.alpha > 0f) {
                    Modifier.border(borderDp, borderColor, shape)
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** Elevated matte card for floating surfaces. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    elevated: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier.then(
            if (elevated) {
                Modifier.shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f))
            } else Modifier
        ),
        shape = shape,
        fillColor = AnyaSurfaceRaised,
        borderColor = AnyaLine
    ) {
        content()
    }
}

/** Nebula chip — pill-shaped quick command / tag with a clear selected state. */
@Composable
fun GlassChip(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    label: @Composable () -> Unit
) {
    val shape = AnyaPill
    val container = if (selected) AnyaEmber else AnyaSurfaceRaised
    val border = if (selected) AnyaEmber else AnyaLine
    val content = if (selected) AnyaOnEmber else AnyaText
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(container)
            .border(1.dp, border, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            label()
        }
    }
}
