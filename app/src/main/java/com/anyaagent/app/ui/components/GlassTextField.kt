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
import androidx.compose.ui.text.input.VisualTransformation
import com.anyaagent.app.ui.theme.GlassBorder
import com.anyaagent.app.ui.theme.GlassBorderFocused
import com.anyaagent.app.ui.theme.GlassError40
import com.anyaagent.app.ui.theme.GlassFill
import com.anyaagent.app.ui.theme.GlassPlaceholder
import com.anyaagent.app.ui.theme.GlassTeal40
import com.anyaagent.app.ui.theme.GlassText

/**
 * GlassTextField — translucent outlined input with visible label and teal focus border.
 * Visual only — no feature changes.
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
        !enabled -> GlassBorder.copy(alpha = 0.3f)
        isError -> GlassError40
        focused -> GlassBorderFocused
        else -> GlassBorder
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
        shape = MaterialTheme.shapes.extraLarge,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = GlassText),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = GlassFill.copy(alpha = 0.6f),
            unfocusedContainerColor = GlassFill.copy(alpha = 0.45f),
            disabledContainerColor = GlassFill.copy(alpha = 0.3f),
            focusedIndicatorColor = borderColor,
            unfocusedIndicatorColor = borderColor,
            disabledIndicatorColor = GlassBorder.copy(alpha = 0.3f),
            focusedLabelColor = GlassTeal40,
            unfocusedLabelColor = GlassPlaceholder,
            cursorColor = GlassTeal40
        ),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth()
    )
}
