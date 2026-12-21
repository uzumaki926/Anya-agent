package com.turbospork.agent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.turbospork.agent.data.api.LlmClient
import com.turbospork.agent.data.api.LlmProviderType
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.ui.theme.SporkAccent
import com.turbospork.agent.ui.theme.SporkDanger
import com.turbospork.agent.ui.theme.SporkOutline
import com.turbospork.agent.ui.theme.SporkSurface
import com.turbospork.agent.ui.theme.SporkWarning
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ApiKeySettingsScreen(
    keystoreManager: KeystoreManager,
    onConfigChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(keystoreManager.getSelectedProvider()) }
    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var savedMaskedKey by remember(provider) {
        mutableStateOf(KeystoreManager.maskKey(keystoreManager.getApiKey(provider)))
    }
    var modelInput by remember(provider) { mutableStateOf(keystoreManager.getModel(provider)) }
    var baseUrlInput by remember(provider) { mutableStateOf(keystoreManager.getBaseUrl(provider)) }

    var maxSteps by remember { mutableFloatStateOf(keystoreManager.getMaxSteps().toFloat()) }
    var maxRpm by remember { mutableFloatStateOf(keystoreManager.getMaxRequestsPerMinute().toFloat()) }
    var speechLang by remember { mutableStateOf(keystoreManager.getSpeechLanguage()) }
    var speakReplies by remember { mutableStateOf(keystoreManager.isSpeakThoughtEnabled()) }

    var testStatus by remember { mutableStateOf<String?>(null) }
    var testIsError by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "API Keys & Voice", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Keys are encrypted with Android Keystore AES-256-GCM on-device and sent ONLY to your selected HTTPS provider.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        // Provider Selector
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "AI Provider (BYOK Free Tier)", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LlmProviderType.entries.forEach { p ->
                            FilterChip(
                                selected = provider == p,
                                onClick = {
                                    provider = p
                                    keystoreManager.setSelectedProvider(p)
                                    testStatus = null
                                    onConfigChanged()
                                },
                                label = {
                                    Text(
                                        text = if (p == LlmProviderType.GEMINI) "Gemini (Recommended)" else p.displayName
                                    )
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Stored Key: $savedMaskedKey",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (keystoreManager.hasApiKey(provider)) SporkAccent else SporkWarning
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Enter new ${provider.displayName} API Key") },
                        placeholder = { Text(provider.keyHint) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (apiKeyInput.isNotBlank()) {
                                    keystoreManager.setApiKey(provider, apiKeyInput)
                                    savedMaskedKey = KeystoreManager.maskKey(apiKeyInput)
                                    apiKeyInput = ""
                                    testStatus = "Key encrypted & saved locally (AES-256-GCM)."
                                    testIsError = false
                                    onConfigChanged()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SporkAccent),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Save Key", color = Color(0xFF03231B), fontWeight = FontWeight.Bold)
                        }
                        if (keystoreManager.hasApiKey(provider)) {
                            OutlinedButton(
                                onClick = {
                                    keystoreManager.clearApiKey(provider)
                                    savedMaskedKey = "Not set"
                                    testStatus = "Key deleted from device."
                                    testIsError = false
                                    onConfigChanged()
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Delete Key", color = SporkDanger)
                            }
                        }
                    }
                }
            }
        }

        // Model & HTTPS Endpoint Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Model & HTTPS Endpoint", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        provider.presetModels.forEach { preset ->
                            FilterChip(
                                selected = modelInput == preset,
                                onClick = {
                                    modelInput = preset
                                    keystoreManager.setModel(provider, preset)
                                    onConfigChanged()
                                },
                                label = { Text(preset) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = {
                            modelInput = it
                            keystoreManager.setModel(provider, it)
                        },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = {
                            baseUrlInput = it
                            keystoreManager.setBaseUrl(provider, it)
                        },
                        label = { Text("HTTPS Base URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    val urlError = LlmClient.validateHttpsBaseUrl(baseUrlInput)
                    if (urlError != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = urlError, style = MaterialTheme.typography.bodySmall, color = SporkDanger)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            isTesting = true
                            testStatus = "Testing connection..."
                            testIsError = false
                            keystoreManager.setModel(provider, modelInput)
                            keystoreManager.setBaseUrl(provider, baseUrlInput)
                            val cfg = keystoreManager.getProviderConfig(provider)
                            scope.launch {
                                val res = LlmClient.testConnection(cfg)
                                isTesting = false
                                res.fold(
                                    onSuccess = {
                                        testStatus = it
                                        testIsError = false
                                    },
                                    onFailure = {
                                        testStatus = it.message ?: "Connection failed"
                                        testIsError = true
                                    }
                                )
                            }
                        },
                        enabled = !isTesting,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (isTesting) "Testing..." else "Test HTTPS Connection")
                    }
                    if (testStatus != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = testStatus!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testIsError) SporkDanger else SporkAccent
                        )
                    }
                }
            }
        }

        // Free-Tier Rate Limiting & Safety Step Limit
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Rate Limit & Safety Controls", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Max autonomous steps per command: ${maxSteps.roundToInt()}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = maxSteps,
                        onValueChange = {
                            maxSteps = it
                            keystoreManager.setMaxSteps(it.roundToInt())
                            onConfigChanged()
                        },
                        valueRange = 3f..15f,
                        steps = 11
                    )
                    Text(
                        text = "Max requests per minute (free-tier pacing): ${maxRpm.roundToInt()} RPM",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = maxRpm,
                        onValueChange = {
                            maxRpm = it
                            keystoreManager.setMaxRequestsPerMinute(it.roundToInt())
                            onConfigChanged()
                        },
                        valueRange = 2f..20f,
                        steps = 17
                    )
                }
            }
        }

        // Voice Language & TTS Settings
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Voice & Language (Free On-Device)", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    val langs = listOf(
                        "en-IN" to "Hinglish (en-IN)",
                        "hi-IN" to "Hindi (hi-IN)",
                        "en-US" to "English (en-US)"
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        langs.forEach { (tag, label) ->
                            FilterChip(
                                selected = speechLang == tag,
                                onClick = {
                                    speechLang = tag
                                    keystoreManager.setSpeechLanguage(tag)
                                    onConfigChanged()
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Speak replies aloud via TTS", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = speakReplies,
                            onCheckedChange = {
                                speakReplies = it
                                keystoreManager.setSpeakThoughtEnabled(it)
                            }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}
