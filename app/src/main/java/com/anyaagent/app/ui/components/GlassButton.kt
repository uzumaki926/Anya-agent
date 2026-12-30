package com.anyaagent.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.ui.theme.AnyaEmber
import com.anyaagent.app.ui.theme.AnyaEmberBright
import com.anyaagent.app.ui.theme.AnyaLine
import com.anyaagent.app.ui.theme.AnyaOnEmber
import com.anyaagent.app.ui.theme.AnyaSurfaceHigh
import com.anyaagent.app.ui.theme.AnyaSurfaceRaised
import com.anyaagent.app.ui.theme.AnyaText
import com.anyaagent.app.ui.theme.AnyaTextFaint
import com.anyaagent.app.ui.theme.Dimens

/**
 * Nebula buttons — a violet primary and a matte outlined secondary. Maintains a
 * 48dp+ touch target; visual only.
 */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    primary: Boolean = true,
    shape: Shape = RoundedCornerShape(18.dp),
    heightDp: Dp = Dimens.ctaHeight,
    containerColor: Color = AnyaEmber,
    contentColor: Color = AnyaOnEmber
) {
    if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = heightDp),
            shape = shape,
            border = BorderStroke(1.dp, AnyaEmberBright.copy(alpha = 0.22f)),
            colors = ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = AnyaSurfaceHigh.copy(alpha = 0.6f),
                disabledContentColor = AnyaTextFaint
            )
        ) { label() }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.heightIn(min = heightDp),
            shape = shape,
            border = BorderStroke(1.dp, AnyaLine),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = AnyaSurfaceRaised,
                contentColor = AnyaText,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = AnyaTextFaint
            )
        ) { label() }
    }
}

/** Border-only secondary button. */
@Composable
fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    shape: Shape = RoundedCornerShape(18.dp),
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

/** Subtle text action tinted with the primary or a supplied status colour. */
@Composable
fun GlassTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
    color: Color = AnyaEmberBright
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = Color.Transparent,
            contentColor = if (enabled) color else AnyaTextFaint,
            disabledContentColor = AnyaTextFaint
        )
    ) { label() }
}
