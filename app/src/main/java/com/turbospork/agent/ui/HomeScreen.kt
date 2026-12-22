package com.turbospork.agent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turbospork.agent.R
import com.turbospork.agent.data.api.ProviderHealthState
import com.turbospork.agent.service.agent.AgentStatus
import com.turbospork.agent.service.agent.AgentUiState
import com.turbospork.agent.ui.theme.SporkAccent
import com.turbospork.agent.ui.theme.SporkAccentDim
import com.turbospork.agent.ui.theme.SporkBlue
import com.turbospork.agent.ui.theme.SporkDanger
import com.turbospork.agent.ui.theme.SporkDangerDim
import com.turbospork.agent.ui.theme.SporkOutline
import com.turbospork.agent.ui.theme.SporkSurface
import com.turbospork.agent.ui.theme.SporkSurfaceHigh
import com.turbospork.agent.ui.theme.SporkTextMuted
import com.turbospork.agent.ui.theme.SporkWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    uiState: AgentUiState,
    permissions: PermissionStatusSnapshot,
    configuredProviderCount: Int,
    strictPrivacyOn: Boolean,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onTogglePause: () -> Unit,
    onPushToTalk: () -> Unit,
    onEmergencyStop: () -> Unit,
    onToggleDryRun: () -> Unit,
    onSubmitCommand: (String) -> Unit,
    onResolveConfirmation: (Boolean) -> Unit,
    onRequestVisualProjection: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenApiSettings: () -> Unit
) {
    var commandInput by remember { mutableStateOf("") }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val statusColor = when (uiState.status) {
        AgentStatus.LISTENING -> SporkAccent
        AgentStatus.THINKING -> SporkBlue
        AgentStatus.ACTING -> SporkWarning
        AgentStatus.SPEAKING -> Color(0xFF00E5FF)
        AgentStatus.INTERRUPTED -> Color(0xFFFF7043)
        AgentStatus.AWAITING_CONFIRMATION -> SporkWarning
        AgentStatus.RATE_LIMITED -> SporkWarning
        AgentStatus.ERROR -> SporkDanger
        AgentStatus.PAUSED -> SporkTextMuted
        AgentStatus.IDLE -> SporkTextMuted
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(text = "Turbo Spork v2", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = if (strictPrivacyOn) "Privacy Shield ON · BT Audio Ready" else "Privacy Shield Custom",
                        style = MaterialTheme.typography.bodySmall,
                        color = SporkAccent
                    )
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                    shape = RoundedCornerShape(20.dp),
                    onClick = onToggleDryRun
                ) {
                    Text(
                        text = if (uiState.dryRunPreviewEnabled) "Preview: ON" else "Preview: Core",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (uiState.dryRunPreviewEnabled) SporkAccent else SporkWarning,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Live Provider Health & Cooldown Strip
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(14.dp),
                onClick = onOpenApiSettings
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Provider Health & Auto-Failover",
                            style = MaterialTheme.typography.labelMedium,
                            color = SporkTextMuted
                        )
                        Text(
                            text = "$configuredProviderCount key(s) ready",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (configuredProviderCount > 0) SporkAccent else SporkWarning
                        )
                    }
                    if (uiState.sessionTokensUsed > 0 || uiState.sessionCallsSaved > 0 || uiState.persistedSessionsCount > 0) {
                        Spacer(modifier = Modifier.height(3.dp))
                        val cachedSuffix = if (uiState.sessionCachedTokens > 0) " (${uiState.sessionCachedTokens} cached)" else ""
                        Text(
                            text = "Tokens: ${uiState.sessionTokensUsed}$cachedSuffix · Saved: ${uiState.sessionCallsSaved} call(s) · Sessions: ${uiState.persistedSessionsCount}/40",
                            style = MaterialTheme.typography.bodySmall,
                            color = SporkTextMuted
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val configured = uiState.providerHealthList.filter { it.state != ProviderHealthState.NO_KEY }
                    if (configured.isEmpty()) {
                        Text(
                            text = "No API keys added yet. Tap here to add Gemini, Groq, OpenRouter, Mistral or Cerebras.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SporkWarning
                        )
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            configured.forEach { snap ->
                                val chipColor = when (snap.state) {
                                    ProviderHealthState.OK -> SporkAccent
                                    ProviderHealthState.READY -> SporkBlue
                                    ProviderHealthState.COOLDOWN_429 -> SporkWarning
                                    ProviderHealthState.BAD_KEY, ProviderHealthState.COOLDOWN_ERROR -> SporkDanger
                                    ProviderHealthState.NO_KEY -> SporkTextMuted
                                }
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                                    border = BorderStroke(1.dp, chipColor.copy(alpha = 0.65f)),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = snap.formatCompact(),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = chipColor,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Setup reminder if missing key or core permissions
        if (configuredProviderCount == 0 || !permissions.hasMic || !permissions.hasAccessibility) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                    border = BorderStroke(1.dp, SporkWarning.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Quick Setup Needed",
                            style = MaterialTheme.typography.titleSmall,
                            color = SporkWarning
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        val missing = buildList {
                            if (configuredProviderCount == 0) add("API Key")
                            if (!permissions.hasMic) add("Microphone")
                            if (!permissions.hasAccessibility) add("Accessibility Service")
                        }
                        Text(text = "Enable: ${missing.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!permissions.hasMic || !permissions.hasAccessibility) {
                                OutlinedButton(onClick = onOpenPermissions, shape = RoundedCornerShape(10.dp)) {
                                    Text("Setup Permissions")
                                }
                            }
                            if (configuredProviderCount == 0) {
                                OutlinedButton(onClick = onOpenApiSettings, shape = RoundedCornerShape(10.dp)) {
                                    Text("Add Keys")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pending Destructive Action Confirmation Card
        uiState.pendingConfirmation?.let { pending ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkDangerDim),
                    border = BorderStroke(1.dp, SporkWarning),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Safety Confirmation Required",
                            style = MaterialTheme.typography.titleMedium,
                            color = SporkWarning
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = pending.summary, style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onResolveConfirmation(false) },
                                colors = ButtonDefaults.buttonColors(containerColor = SporkDanger),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Cancel", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { onResolveConfirmation(true) },
                                colors = ButtonDefaults.buttonColors(containerColor = SporkAccent),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Allow Tap", color = Color(0xFF03231B), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Vivo / OEM Screen-Share Fallback Banner (shown automatically when MediaProjection is blocked)
        uiState.captureBlockedBanner?.let { banner ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                    border = BorderStroke(1.dp, SporkWarning.copy(alpha = 0.75f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Capture Fallback Active (${uiState.captureModeLabel})",
                            style = MaterialTheme.typography.titleSmall,
                            color = SporkWarning
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = banner, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Hero Agent Status & Controls Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, if (uiState.isServiceRunning) statusColor.copy(alpha = 0.7f) else SporkOutline),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = uiState.status.label + if (uiState.currentStep > 0) " (${uiState.currentStep}/${uiState.maxSteps})" else "",
                                style = MaterialTheme.typography.titleMedium,
                                color = statusColor
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (uiState.lastStepLatencyMs > 0L) {
                                Text(
                                    text = "${uiState.lastStepLatencyMs}ms",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SporkBlue
                                )
                            }
                            if (uiState.btDiagnostics.btMicRouteActive || uiState.btDiagnostics.connectedBtDeviceName != null) {
                                Text(
                                    text = "BT: ${uiState.btDiagnostics.connectedBtDeviceName ?: "Connected"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SporkAccent
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (uiState.taskPillText.isNotBlank()) {
                            uiState.taskPillText
                        } else {
                            "Mic: ${uiState.micState.label} · Capture: ${uiState.captureModeLabel} · Route: ${uiState.activeRouteLabel}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.taskPillText.isNotBlank()) SporkAccent else SporkTextMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            uiState.partialTranscript.isNotBlank() -> "Hearing: \"${uiState.partialTranscript}\""
                            uiState.currentThought.isNotBlank() -> uiState.currentThought
                            uiState.isServiceRunning && uiState.continuousListenMode -> "Continuous listening active. Speak Hindi, English, or Hinglish."
                            uiState.isServiceRunning -> "Push-to-Talk mode active. Tap Speak or overlay mic bubble."
                            else -> "Tap Start Agent to enable voice routing, BT audio & floating Emergency Stop."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )

                    if (uiState.lastError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = uiState.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = SporkDanger
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = if (uiState.isServiceRunning) onStopService else onStartService,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.isServiceRunning) SporkDanger else SporkAccent
                            )
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (uiState.isServiceRunning) R.drawable.ic_stop else R.drawable.ic_mic
                                ),
                                contentDescription = null,
                                tint = if (uiState.isServiceRunning) Color.White else Color(0xFF03231B),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (uiState.isServiceRunning) "Stop Service" else "Start Agent",
                                color = if (uiState.isServiceRunning) Color.White else Color(0xFF03231B),
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (uiState.isServiceRunning) {
                            OutlinedButton(
                                onClick = onPushToTalk,
                                modifier = Modifier.height(46.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Speak")
                            }
                            OutlinedButton(
                                onClick = onTogglePause,
                                modifier = Modifier.height(46.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (uiState.isPaused) "Resume" else "Pause")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onEmergencyStop,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SporkDanger.copy(alpha = 0.7f))
                        ) {
                            Text("EMERGENCY STOP", color = SporkDanger, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onRequestVisualProjection,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (permissions.hasMediaProjectionSession) "Visual: Active" else "Visual Consent",
                                color = if (permissions.hasMediaProjectionSession) SporkAccent else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Command Input + Offline Zero-API Shortcuts
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Type a Command / Offline Shortcuts", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = commandInput,
                            onValueChange = { commandInput = it },
                            placeholder = { Text("e.g. YouTube par Arijit ke gaane search karo") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                val cmd = commandInput.trim()
                                if (cmd.isNotEmpty()) {
                                    onSubmitCommand(cmd)
                                    commandInput = ""
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SporkAccentDim)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Send,
                                contentDescription = "Run command",
                                tint = SporkAccent
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    val samples = listOf(
                        "Status",
                        "Time kya hua?",
                        "Scroll down",
                        "Display settings",
                        "Test BT",
                        "Kiska message aya?",
                        "Wi-Fi settings",
                        "Bluetooth settings",
                        "Volume up",
                        "Screen par kya dikh raha hai?",
                        "Go home"
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        samples.forEach { sample ->
                            AssistChip(
                                onClick = { onSubmitCommand(sample) },
                                label = { Text(sample, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                }
            }
        }

        // Compact Local Run Log (last 20 redacted entries)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Run Log (Local · Last 20 Redacted)", style = MaterialTheme.typography.titleSmall)
                if (uiState.logs.isNotEmpty()) {
                    IconButton(onClick = onClearLogs) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Clear logs",
                            tint = SporkTextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (uiState.logs.isEmpty() && uiState.recentSessions.isEmpty()) {
            item {
                Text(
                    text = "No commands yet. Keys, tokens, phone numbers, OTPs & balances are redacted locally before hitting logs or AI.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 24.dp)
                )
            }
        } else if (uiState.logs.isEmpty() && uiState.recentSessions.isNotEmpty()) {
            items(uiState.recentSessions, key = { it.id }) { sess ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurface),
                    border = BorderStroke(1.dp, SporkOutline),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${sess.status} · ${sess.steps} step(s) · ${sess.totalTokens} tok",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (sess.status == "DONE") SporkAccent else SporkWarning
                            )
                            Text(
                                text = timeFmt.format(Date(sess.startedAtMs)),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${sess.goal}${if (sess.provider.isNotBlank()) " [${sess.provider}]" else ""}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (sess.errorSummary.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = sess.errorSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = SporkDanger
                            )
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(20.dp)) }
        } else {
            items(uiState.logs, key = { it.id }) { entry ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurface),
                    border = BorderStroke(1.dp, SporkOutline),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = when (entry.status) {
                                    AgentStatus.ERROR -> SporkDanger
                                    AgentStatus.INTERRUPTED -> Color(0xFFFF7043)
                                    AgentStatus.RATE_LIMITED, AgentStatus.AWAITING_CONFIRMATION -> SporkWarning
                                    AgentStatus.SPEAKING, AgentStatus.LISTENING -> SporkAccent
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                            )
                            Text(
                                text = timeFmt.format(Date(entry.timestampMs)),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (entry.detail.isNotBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(text = entry.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }
}
