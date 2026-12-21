package com.turbospork.agent.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turbospork.agent.ui.theme.SporkAccent
import com.turbospork.agent.ui.theme.SporkAccentDim
import com.turbospork.agent.ui.theme.SporkOutline
import com.turbospork.agent.ui.theme.SporkSurface
import com.turbospork.agent.ui.theme.SporkSurfaceHigh
import com.turbospork.agent.ui.theme.SporkTextMuted
import com.turbospork.agent.ui.theme.SporkWarning

@Composable
fun OnboardingScreen(
    permissions: PermissionStatusSnapshot,
    onRequestMic: () -> Unit,
    onRequestBluetoothConnect: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onRequestMediaProjection: () -> Unit,
    onRefresh: () -> Unit,
    onContinueHome: () -> Unit
) {
    val context = LocalContext.current
    val oem = OemHelper.getGuidance()
    val requiredReady = permissions.hasMic && permissions.hasAccessibility && permissions.hasOverlay

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Permissions & Phone Setup",
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Turbo Spork v2 · No root, no ads, no cloud backend. Bluetooth mic/speaker supported natively.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissions.hasAccessibility) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                    border = BorderStroke(1.dp, SporkWarning.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = SporkWarning,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Installed via APK? (Android 13–16)",
                                style = MaterialTheme.typography.titleSmall,
                                color = SporkWarning
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "If Android grays out Accessibility or Notification Access as 'Restricted setting', open App Info -> tap the 3-dot menu (top right) -> 'Allow restricted settings', then come back and enable it.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { OemHelper.openAppDetailsSettings(context) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Open App Info")
                        }
                    }
                }
            }
        }

        item {
            PermissionRowCard(
                step = "1",
                title = "Internet (HTTPS Only)",
                description = "Required to call your configured AI provider HTTPS API keys directly.",
                granted = permissions.hasInternet,
                required = true,
                actionLabel = "Granted",
                onAction = {}
            )
        }

        item {
            PermissionRowCard(
                step = "2",
                title = "Microphone (Voice Commands)",
                description = "Used by SpeechRecognizer for free Hindi, English & Hinglish commands (via BT mic or internal mic).",
                granted = permissions.hasMic,
                required = true,
                actionLabel = if (permissions.hasMic) "Allowed" else "Allow Mic",
                onAction = onRequestMic
            )
        }

        item {
            PermissionRowCard(
                step = "3",
                title = "Bluetooth Headset Routing (Android 12+)",
                description = "Lets SporkAgent capture voice from your Bluetooth HFP/SCO or LE Audio headset mic and speak replies through BT earphones/speaker.",
                granted = permissions.hasBluetoothConnect,
                required = false,
                actionLabel = if (permissions.hasBluetoothConnect) "Allowed" else "Allow BT",
                onAction = onRequestBluetoothConnect
            )
        }

        item {
            PermissionRowCard(
                step = "4",
                title = "Notifications (Android 13+)",
                description = "Displays the persistent control bar with Pause and instant Emergency STOP buttons.",
                granted = permissions.hasPostNotifications,
                required = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                actionLabel = if (permissions.hasPostNotifications) "Allowed" else "Allow Alerts",
                onAction = onRequestPostNotifications
            )
        }

        item {
            PermissionRowCard(
                step = "5",
                title = "Display Over Other Apps",
                description = "Shows the draggable bubble, Push-to-Talk mic, tap-preview dot, and 1-tap Emergency Stop.",
                granted = permissions.hasOverlay,
                required = true,
                actionLabel = if (permissions.hasOverlay) "Enabled" else "Open Settings",
                onAction = { PermissionUtils.openOverlaySettings(context) }
            )
        }

        item {
            PermissionRowCard(
                step = "6",
                title = "Accessibility Service (Screen Control)",
                description = "Reads sanitized UI trees and runs smart typing, taps, and swipes ONLY on your command.",
                granted = permissions.hasAccessibility,
                required = true,
                actionLabel = if (permissions.hasAccessibility) "Enabled" else "Enable Service",
                onAction = { PermissionUtils.openAccessibilitySettings(context) }
            )
        }

        item {
            PermissionRowCard(
                step = "7",
                title = "Notification Access (Optional)",
                description = "Enables on-demand 'Kiska message aya hai?' reading from RAM-only cache via BT TTS.",
                granted = permissions.hasNotificationListener,
                required = false,
                actionLabel = if (permissions.hasNotificationListener) "Enabled" else "Configure",
                onAction = { PermissionUtils.openNotificationListenerSettings(context) }
            )
        }

        item {
            PermissionRowCard(
                step = "8",
                title = "Visual Screen Capture (Optional)",
                description = "Grants per-session MediaProjection consent for PDFs/WebViews/games. Android 11+ Accessibility screenshot fallback also works automatically.",
                granted = permissions.hasMediaProjectionSession,
                required = false,
                actionLabel = if (permissions.hasMediaProjectionSession) "Active" else "Allow Session",
                onAction = onRequestMediaProjection
            )
        }

        item {
            PermissionRowCard(
                step = "9",
                title = "Ignore Battery Optimizations (Optional)",
                description = "Keeps voice & Accessibility alive on Vivo, Redmi, Realme, Oppo, Tecno & Samsung phones.",
                granted = permissions.ignoresBatteryOptimizations,
                required = false,
                actionLabel = if (permissions.ignoresBatteryOptimizations) "Unrestricted" else "Allow",
                onAction = { PermissionUtils.requestIgnoreBatteryOptimizations(context) }
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Device Battery Guide: ${oem.brandLabel}",
                        style = MaterialTheme.typography.titleSmall,
                        color = SporkAccent
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    oem.steps.forEachIndexed { idx, s ->
                        Text(
                            text = "${idx + 1}. $s",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { OemHelper.openOemBackgroundSettings(context) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Autostart / Battery")
                        }
                        OutlinedButton(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Refresh Status")
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onContinueHome,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (requiredReady) SporkAccent else SporkSurfaceHigh
                )
            ) {
                Text(
                    text = if (requiredReady) "All Set — Open SporkAgent" else "Continue to Home",
                    fontWeight = FontWeight.SemiBold,
                    color = if (requiredReady) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PermissionRowCard(
    step: String,
    title: String,
    description: String,
    granted: Boolean,
    required: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (granted) SporkAccentDim.copy(alpha = 0.45f) else SporkSurface),
        border = BorderStroke(1.dp, if (granted) SporkAccent.copy(alpha = 0.55f) else SporkOutline),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (granted) SporkAccent else if (required) SporkWarning else SporkTextMuted,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$step. $title" + if (required && !granted) " *" else "",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (granted) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = SporkAccent
                )
            } else {
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
