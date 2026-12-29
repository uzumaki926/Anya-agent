package com.anyaagent.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.ui.theme.Dimens
import com.anyaagent.app.ui.theme.GlassBorderFocused
import com.anyaagent.app.ui.theme.GlassFill
import com.anyaagent.app.ui.theme.GlassMuted
import com.anyaagent.app.ui.theme.GlassOnPrimary
import com.anyaagent.app.ui.theme.GlassTeal40
import com.anyaagent.app.ui.theme.GlassTeal50
import com.anyaagent.app.ui.theme.GlassText

/**
 * GlassButton — primary teal glass pill or secondary outlined glass pill.
 * Maintains 48dp touch target; visual only.
 */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    primary: Boolean = true,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    heightDp: Dp = Dimens.ctaHeight
) {
    if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = heightDp),
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = GlassTeal40,
                contentColor = GlassOnPrimary,
                disabledContainerColor = GlassFill.copy(alpha = 0.3f),
                disabledContentColor = GlassMuted
            )
        ) { label() }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = heightDp),
            shape = shape,
            border = BorderStroke(1.dp, GlassBorderFocused),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = GlassFill.copy(alpha = 0.45f),
                contentColor = GlassText,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = GlassMuted
            )
        ) { label() }
    }
}

/** GlassOutlinedButton — border-only glass button. */
@Composable
fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    heightDp: Dp = Dimens.ctaHeight
) {
    GlassButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        label = label,
        primary = false,
        shape = shape,
        heightDp = heightDp
    )
}

/** GlassTextButton — subtle text button with teal tint. */
@Composable
fun GlassTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    color: Color = GlassTeal40
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = Color.Transparent,
            contentColor = if (enabled) color else GlassMuted,
            disabledContentColor = GlassMuted
        )
    ) { label() }
}
