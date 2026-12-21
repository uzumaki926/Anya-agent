package com.turbospork.agent.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.turbospork.agent.data.api.LlmClient
import com.turbospork.agent.data.api.LlmProviderType
import com.turbospork.agent.data.api.ModelRouter
import com.turbospork.agent.data.api.ProviderHealthSnapshot
import com.turbospork.agent.data.api.ProviderHealthState
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.SecretRedactor
import com.turbospork.agent.service.voice.BtAudioDiagnostics
import com.turbospork.agent.ui.theme.SporkAccent
import com.turbospork.agent.ui.theme.SporkBlue
import com.turbospork.agent.ui.theme.SporkDanger
import com.turbospork.agent.ui.theme.SporkOutline
import com.turbospork.agent.ui.theme.SporkSurface
import com.turbospork.agent.ui.theme.SporkSurfaceHigh
import com.turbospork.agent.ui.theme.SporkTextMuted
import com.turbospork.agent.ui.theme.SporkWarning
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun ApiKeySettingsScreen(
    keystoreManager: KeystoreManager,
    modelRouter: ModelRouter,
    providerHealthList: List<ProviderHealthSnapshot>,
    btDiagnostics: BtAudioDiagnostics,
    onTestBluetoothAudio: () -> Unit,
    onRefreshBluetoothDiagnostics: () -> Unit,
    onConfigChanged: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    // FLAG_SECURE blocks screenshots & Recents previews while viewing/editing API keys
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    var priorityOrder by remember { mutableStateOf(keystoreManager.getProviderPriority()) }
    var selectedProvider by remember { mutableStateOf(keystoreManager.getSelectedProvider()) }
    var apiKeyInput by remember(selectedProvider) { mutableStateOf("") }
    var showKeyText by remember(selectedProvider) { mutableStateOf(false) }
    var savedMaskedKey by remember(selectedProvider) {
        mutableStateOf(KeystoreManager.maskKey(keystoreManager.getApiKey(selectedProvider)))
    }
    var modelInput by remember(selectedProvider) { mutableStateOf(keystoreManager.getModel(selectedProvider)) }
    var autoSelectModel by remember(selectedProvider) {
        mutableStateOf(keystoreManager.isAutoSelectModel(selectedProvider))
    }
    var baseUrlInput by remember(selectedProvider) { mutableStateOf(keystoreManager.getBaseUrl(selectedProvider)) }
    var cachedModels by remember(selectedProvider) { mutableStateOf(keystoreManager.getCachedModels(selectedProvider)) }

    var maxSteps by remember { mutableFloatStateOf(keystoreManager.getMaxSteps().toFloat()) }
    var maxRpm by remember { mutableFloatStateOf(keystoreManager.getMaxRequestsPerMinute().toFloat()) }
    var cacheTtlHours by remember { mutableFloatStateOf(keystoreManager.getModelCacheTtlHours().toFloat()) }
    var speechLang by remember { mutableStateOf(keystoreManager.getSpeechLanguage()) }
    var speakReplies by remember { mutableStateOf(keystoreManager.isSpeakThoughtEnabled()) }
    var preferBt by remember { mutableStateOf(keystoreManager.isPreferBluetoothAudio()) }
    var continuousListen by remember { mutableStateOf(keystoreManager.isContinuousListenMode()) }

    var statusMsg by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "API Keys, Models & BT Audio", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "FLAG_SECURE active (screenshots blocked on this screen). Keys stay AES-256-GCM encrypted & strictly isolated per provider.",
                style = MaterialTheme.typography.bodySmall,
                color = SporkAccent
            )
        }

        // Live Provider Health & Failover Strip
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Live Provider Health", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Tap reset cooldowns",
                            style = MaterialTheme.typography.bodySmall,
                            color = SporkBlue
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        providerHealthList.forEach { snap ->
                            val color = when (snap.state) {
                                ProviderHealthState.OK -> SporkAccent
                                ProviderHealthState.READY -> SporkBlue
                                ProviderHealthState.COOLDOWN_429 -> SporkWarning
                                ProviderHealthState.BAD_KEY, ProviderHealthState.COOLDOWN_ERROR -> SporkDanger
                                ProviderHealthState.NO_KEY -> SporkTextMuted
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                                border = BorderStroke(1.dp, color.copy(alpha = 0.65f)),
                                shape = RoundedCornerShape(10.dp),
                                onClick = {
                                    modelRouter.clearCooldownsFor(snap.provider)
                                    selectedProvider = snap.provider
                                    keystoreManager.setSelectedProvider(snap.provider)
                                    onConfigChanged()
                                }
                            ) {
                                Text(
                                    text = snap.formatCompact(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = color,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Provider Selector & Per-Provider Key Entry
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Select Provider to Configure", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LlmProviderType.entries.forEach { p ->
                            val hasKey = keystoreManager.hasApiKey(p)
                            FilterChip(
                                selected = selectedProvider == p,
                                onClick = {
                                    selectedProvider = p
                                    keystoreManager.setSelectedProvider(p)
                                    statusMsg = null
                                    onConfigChanged()
                                },
                                label = {
                                    Text(if (hasKey) "${p.shortName} ✓" else p.shortName)
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "${selectedProvider.displayName} Key: $savedMaskedKey",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (keystoreManager.hasApiKey(selectedProvider)) SporkAccent else SporkWarning
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Enter ${selectedProvider.shortName} API key") },
                        placeholder = { Text(selectedProvider.keyHint) },
                        visualTransformation = if (showKeyText) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showKeyText = !showKeyText },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (showKeyText) "Hide" else "Show")
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                if (!clipText.isNullOrBlank()) {
                                    apiKeyInput = clipText
                                    statusMsg = "Pasted key into input (tap Save Key to encrypt)."
                                    statusIsError = false
                                }
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Paste")
                        }
                        OutlinedButton(
                            onClick = { apiKeyInput = "" },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Clear")
                        }
                        Button(
                            onClick = {
                                if (apiKeyInput.isNotBlank()) {
                                    keystoreManager.setApiKey(selectedProvider, apiKeyInput)
                                    savedMaskedKey = KeystoreManager.maskKey(apiKeyInput)
                                    apiKeyInput = ""
                                    showKeyText = false
                                    modelRouter.clearCooldownsFor(selectedProvider)
                                    statusMsg = "${selectedProvider.shortName} key encrypted (AES-256-GCM)."
                                    statusIsError = false
                                    onConfigChanged()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SporkAccent),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Save Key", color = Color(0xFF03231B), fontWeight = FontWeight.Bold)
                        }
                        if (keystoreManager.hasApiKey(selectedProvider)) {
                            OutlinedButton(
                                onClick = {
                                    keystoreManager.clearApiKey(selectedProvider)
                                    savedMaskedKey = "Not set"
                                    modelRouter.clearCooldownsFor(selectedProvider)
                                    statusMsg = "Deleted ${selectedProvider.shortName} key."
                                    statusIsError = false
                                    onConfigChanged()
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Delete", color = SporkDanger)
                            }
                        }
                    }
                }
            }
        }

        // Dynamic Model Discovery, Auto-Pick & HTTPS Endpoint
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Dynamic Model Router", style = MaterialTheme.typography.titleSmall)
                        IconButton(
                            enabled = !isBusy,
                            onClick = {
                                isBusy = true
                                statusMsg = "Refreshing live ${selectedProvider.shortName} models..."
                                statusIsError = false
                                scope.launch {
                                    val res = modelRouter.refreshModels(selectedProvider, force = true)
                                    isBusy = false
                                    res.fold(
                                        onSuccess = { list ->
                                            cachedModels = list
                                            modelInput = keystoreManager.getModel(selectedProvider)
                                            statusMsg = "Found ${list.size} active models (top: ${list.firstOrNull()?.id ?: modelInput})."
                                            statusIsError = false
                                            onConfigChanged()
                                        },
                                        onFailure = {
                                            statusMsg = SecretRedactor.redact(it.message ?: "Failed to refresh models")
                                            statusIsError = true
                                        }
                                    )
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Models", tint = SporkAccent)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-select best active vision model", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = autoSelectModel,
                            onCheckedChange = {
                                autoSelectModel = it
                                keystoreManager.setAutoSelectModel(selectedProvider, it)
                                onConfigChanged()
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val displayChips = (cachedModels.take(8).map { m ->
                        m.id to "${m.id}${if (m.supportsVision) " [V]" else ""}"
                    }.ifEmpty {
                        selectedProvider.presetModels.map { it to it }
                    })

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        displayChips.forEach { (id, label) ->
                            FilterChip(
                                selected = modelInput == id,
                                onClick = {
                                    modelInput = id
                                    keystoreManager.setModel(selectedProvider, id)
                                    onConfigChanged()
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = {
                            modelInput = it
                            keystoreManager.setModel(selectedProvider, it)
                        },
                        label = { Text("Active Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = {
                            baseUrlInput = it
                            keystoreManager.setBaseUrl(selectedProvider, it)
                        },
                        label = { Text("HTTPS Base URL (isolated to ${selectedProvider.shortName})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    val urlErr = LlmClient.validateHttpsBaseUrl(baseUrlInput)
                    if (urlErr != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = urlErr, style = MaterialTheme.typography.bodySmall, color = SporkDanger)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !isBusy,
                            onClick = {
                                // Save any unsaved text first before testing
                                if (apiKeyInput.isNotBlank()) {
                                    keystoreManager.setApiKey(selectedProvider, apiKeyInput)
                                    savedMaskedKey = KeystoreManager.maskKey(apiKeyInput)
                                    apiKeyInput = ""
                                    showKeyText = false
                                }
                                keystoreManager.setModel(selectedProvider, modelInput)
                                keystoreManager.setBaseUrl(selectedProvider, baseUrlInput)
                                isBusy = true
                                statusMsg = "Testing & auto-picking best active model on ${selectedProvider.shortName}..."
                                statusIsError = false
                                scope.launch {
                                    val res = modelRouter.testAndAutoPickModel(selectedProvider)
                                    isBusy = false
                                    res.fold(
                                        onSuccess = { msg ->
                                            cachedModels = keystoreManager.getCachedModels(selectedProvider)
                                            modelInput = keystoreManager.getModel(selectedProvider)
                                            statusMsg = msg
                                            statusIsError = false
                                            onConfigChanged()
                                        },
                                        onFailure = {
                                            statusMsg = SecretRedactor.redact(
                                                it.message ?: "Test failed",
                                                keystoreManager.getAllConfiguredKeysForRedaction()
                                            )
                                            statusIsError = true
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (isBusy) "Working..." else "Test & Auto-Pick Model")
                        }
                    }

                    if (statusMsg != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = statusMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (statusIsError) SporkDanger else SporkAccent
                        )
                    }
                }
            }
        }

        // User-Ordered Failover Priority Chain
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Provider Failover Priority Chain", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Missing/429/401 providers are skipped automatically mid-task.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    priorityOrder.forEachIndexed { idx, p ->
                        val hasKey = keystoreManager.hasApiKey(p)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${idx + 1}. ${p.displayName}" + if (hasKey) "  [KEY SAVED]" else "  [no key]",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasKey) SporkAccent else SporkTextMuted
                            )
                            Row {
                                IconButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        val mutable = priorityOrder.toMutableList()
                                        val tmp = mutable[idx - 1]
                                        mutable[idx - 1] = mutable[idx]
                                        mutable[idx] = tmp
                                        priorityOrder = mutable
                                        keystoreManager.setProviderPriority(mutable)
                                        modelRouter.refreshHealthSnapshots()
                                        onConfigChanged()
                                    }
                                ) {
                                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    enabled = idx < priorityOrder.lastIndex,
                                    onClick = {
                                        val mutable = priorityOrder.toMutableList()
                                        val tmp = mutable[idx + 1]
                                        mutable[idx + 1] = mutable[idx]
                                        mutable[idx] = tmp
                                        priorityOrder = mutable
                                        keystoreManager.setProviderPriority(mutable)
                                        modelRouter.refreshHealthSnapshots()
                                        onConfigChanged()
                                    }
                                ) {
                                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bluetooth Audio Diagnostics Card (Broken Internal Mic/Speaker Fix)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkAccent.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Bluetooth Audio Diagnostics", style = MaterialTheme.typography.titleSmall, color = SporkAccent)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "BT Device: ${btDiagnostics.connectedBtDeviceName ?: "None connected"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Mic Route: ${btDiagnostics.micRouteStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (btDiagnostics.btMicRouteActive) SporkAccent else SporkWarning
                    )
                    Text(
                        text = "Speaker Route: ${btDiagnostics.speakerRouteStatus}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    btDiagnostics.lastTestResult?.let {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = "Test: $it", style = MaterialTheme.typography.bodySmall, color = SporkBlue)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Prefer Bluetooth Mic & Speaker", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = preferBt,
                            onCheckedChange = {
                                preferBt = it
                                keystoreManager.setPreferBluetoothAudio(it)
                                onConfigChanged()
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Continuous Listen (OFF = Push-to-Talk)", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = continuousListen,
                            onCheckedChange = {
                                continuousListen = it
                                keystoreManager.setContinuousListenMode(it)
                                onConfigChanged()
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onTestBluetoothAudio,
                            colors = ButtonDefaults.buttonColors(containerColor = SporkAccent),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Test BT Mic & Speak", color = Color(0xFF03231B), fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onRefreshBluetoothDiagnostics,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Refresh")
                        }
                    }
                }
            }
        }

        // Rate Limit, TTL & Speech Language Controls
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Rate Limit, Cache & Voice Language", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Max autonomous steps: ${maxSteps.roundToInt()}", style = MaterialTheme.typography.bodySmall)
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
                    Text("Max RPM pacing: ${maxRpm.roundToInt()} RPM", style = MaterialTheme.typography.bodySmall)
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
                    Text("Model cache TTL: ${cacheTtlHours.roundToInt()} hours", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cacheTtlHours,
                        onValueChange = {
                            cacheTtlHours = it
                            keystoreManager.setModelCacheTtlHours(it.roundToInt())
                        },
                        valueRange = 6f..24f,
                        steps = 5
                    )
                    Spacer(modifier = Modifier.height(6.dp))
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
