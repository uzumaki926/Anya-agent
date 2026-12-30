package com.anyaagent.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.VisualTransformation
import com.anyaagent.app.ui.theme.AnyaEmber
import com.anyaagent.app.ui.theme.AnyaError
import com.anyaagent.app.ui.theme.AnyaLine
import com.anyaagent.app.ui.theme.AnyaLineStrong
import com.anyaagent.app.ui.theme.AnyaSurfaceRaised
import com.anyaagent.app.ui.theme.AnyaText
import com.anyaagent.app.ui.theme.AnyaTextFaint
import com.anyaagent.app.ui.theme.AnyaTextMuted

/**
 * Nebula input — a matte field with a violet focus ring, visible label and
 * comfortable line height. Visual only; behaviour is unchanged.
 */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    placeholder: @Composable (() -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    enabled: Boolean = true,
    isError: Boolean = false,
    modifier: Modifier = Modifier,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        !enabled -> AnyaLine.copy(alpha = 0.4f)
        isError -> AnyaError
        focused -> AnyaEmber
        else -> AnyaLineStrong
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        singleLine = singleLine,
        maxLines = maxLines,
        enabled = enabled,
        isError = isError,
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = AnyaText),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = AnyaSurfaceRaised,
            unfocusedContainerColor = AnyaSurfaceRaised.copy(alpha = 0.85f),
            disabledContainerColor = AnyaSurfaceRaised.copy(alpha = 0.45f),
            focusedIndicatorColor = borderColor,
            unfocusedIndicatorColor = borderColor,
            disabledIndicatorColor = AnyaLine.copy(alpha = 0.4f),
            errorIndicatorColor = AnyaError,
            focusedLabelColor = AnyaEmber,
            unfocusedLabelColor = AnyaTextFaint,
            errorLabelColor = AnyaError,
            focusedTextColor = AnyaText,
            unfocusedTextColor = AnyaText,
            cursorColor = AnyaEmber,
            focusedPlaceholderColor = AnyaTextMuted,
            unfocusedPlaceholderColor = AnyaTextFaint,
            errorContainerColor = AnyaSurfaceRaised
        ),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth()
    )
}
