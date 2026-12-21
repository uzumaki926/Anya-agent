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
import com.turbospork.agent.data.api.LlmProviderType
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
    selectedProvider: LlmProviderType,
    hasApiKey: Boolean,
    strictPrivacyOn: Boolean,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onTogglePause: () -> Unit,
    onEmergencyStop: () -> Unit,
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
                    Text(text = "SporkAgent", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = if (strictPrivacyOn) "Privacy Shield ON · On-Device Redaction" else "Privacy Shield Custom",
                        style = MaterialTheme.typography.bodySmall,
                        color = SporkAccent
                    )
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                    shape = RoundedCornerShape(20.dp),
                    onClick = onOpenApiSettings
                ) {
                    Text(
                        text = if (hasApiKey) selectedProvider.displayName else "Add API Key",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasApiKey) SporkAccent else SporkWarning,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Setup reminder chips if missing key or core permissions
        if (!hasApiKey || !permissions.hasMic || !permissions.hasAccessibility) {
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
                            if (!hasApiKey) add("Free-tier API Key")
                            if (!permissions.hasMic) add("Microphone")
                            if (!permissions.hasAccessibility) add("Accessibility Service")
                        }
                        Text(
                            text = "Enable: ${missing.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!permissions.hasMic || !permissions.hasAccessibility) {
                                OutlinedButton(onClick = onOpenPermissions, shape = RoundedCornerShape(10.dp)) {
                                    Text("Fix Permissions")
                                }
                            }
                            if (!hasApiKey) {
                                OutlinedButton(onClick = onOpenApiSettings, shape = RoundedCornerShape(10.dp)) {
                                    Text("Set API Key")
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

        // Hero Agent Status & Controls Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, if (uiState.isServiceRunning) statusColor.copy(alpha = 0.7f) else SporkOutline),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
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
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = when {
                            uiState.partialTranscript.isNotBlank() -> "Hearing: \"${uiState.partialTranscript}\""
                            uiState.currentThought.isNotBlank() -> uiState.currentThought
                            uiState.isServiceRunning -> "Voice listener active. Speak in Hindi, English, or Hinglish."
                            else -> "Tap Start Agent to enable continuous on-device listening & floating Stop bubble."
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

        // Manual Text Command Input + Quick Hinglish/English Chips
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Type a Command", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = commandInput,
                            onValueChange = { commandInput = it },
                            placeholder = { Text("e.g. YouTube kholo / Time kya hua?") },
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
                        "Time kya hua?",
                        "Kiska message aya hai?",
                        "Screen par kya dikh raha hai?",
                        "Google par weather search karo",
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

        // Local Sanitized Activity Log
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Activity Log (Local Only)", style = MaterialTheme.typography.titleSmall)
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

        if (uiState.logs.isEmpty()) {
            item {
                Text(
                    text = "No commands yet. Sensitive data is always masked before anything hits your AI key or this log.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 24.dp)
                )
            }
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
