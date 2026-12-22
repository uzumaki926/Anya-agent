package com.turbospork.agent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.service.notification.SmartNotificationListener
import com.turbospork.agent.ui.theme.SporkAccent
import com.turbospork.agent.ui.theme.SporkAccentDim
import com.turbospork.agent.ui.theme.SporkDanger
import com.turbospork.agent.ui.theme.SporkOutline
import com.turbospork.agent.ui.theme.SporkSurface
import com.turbospork.agent.ui.theme.SporkSurfaceHigh
import com.turbospork.agent.ui.theme.SporkWarning

@Composable
fun PrivacySettingsScreen(
    keystoreManager: KeystoreManager,
    onSettingsChanged: () -> Unit
) {
    var strictPrivacy by remember { mutableStateOf(keystoreManager.isStrictPrivacyMode()) }
    var allowMessages by remember { mutableStateOf(keystoreManager.isAllowReadMessages()) }
    var visualFallback by remember { mutableStateOf(keystoreManager.isVisualFallbackEnabled()) }
    var onlineSpeech by remember { mutableStateOf(keystoreManager.isPreferOnlineSpeech()) }
    var dryRunPreview by remember { mutableStateOf(keystoreManager.isDryRunPreviewEnabled()) }
    var clearClipboard by remember { mutableStateOf(keystoreManager.isClearClipboardAfterPaste()) }
    var customBlocked by remember { mutableStateOf(keystoreManager.getCustomBlockedPackages().sorted()) }
    var overridden by remember { mutableStateOf(keystoreManager.getOverriddenPackages()) }
    var newBlockPkg by remember { mutableStateOf("") }
    var pendingOverridePkg by remember { mutableStateOf<String?>(null) }

    var testerInput by remember {
        mutableStateOf("Your OTP is 482910. Pay rahul@okaxis Rs. 1,500. Call +91 98765 43210. PAN ABCDE1234F.")
    }
    val testerResult = remember(testerInput) {
        PrivacySanitizer.sanitizeTextWithStats(testerInput, maskCurrencyAmounts = true)
    }

    if (pendingOverridePkg != null) {
        AlertDialog(
            onDismissRequest = { pendingOverridePkg = null },
            title = { Text("Override Protection?", color = SporkWarning) },
            text = {
                Text(
                    "Allowing AI access to $pendingOverridePkg increases privacy risk. Password fields and FLAG_SECURE windows stay redacted regardless. Continue?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pkg = pendingOverridePkg!!
                        keystoreManager.setPackageOverride(pkg, true)
                        overridden = keystoreManager.getOverriddenPackages()
                        pendingOverridePkg = null
                        onSettingsChanged()
                    }
                ) {
                    Text("Allow Override", color = SporkDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingOverridePkg = null }) {
                    Text("Keep Blocked")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "Privacy Shield", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "All redaction runs strictly on-device BEFORE any text or image leaves your phone.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        item {
            PrivacyToggleCard(
                title = "Strict Privacy Mode",
                subtitle = "Blocks WhatsApp, Telegram, Signal, SMS & chat contents from being read or sent to AI.",
                checked = strictPrivacy,
                onCheckedChange = {
                    strictPrivacy = it
                    keystoreManager.setStrictPrivacyMode(it)
                    if (it && !allowMessages) SmartNotificationListener.clearCache()
                    onSettingsChanged()
                }
            )
        }

        item {
            PrivacyToggleCard(
                title = "Allow Reading Messages / Notifications",
                subtitle = "OFF by default. When ON, caches non-banking notifications in RAM only and reads them ONLY on your voice command via BT TTS.",
                checked = allowMessages,
                onCheckedChange = {
                    allowMessages = it
                    keystoreManager.setAllowReadMessages(it)
                    if (!it) SmartNotificationListener.clearCache()
                    onSettingsChanged()
                }
            )
        }

        item {
            PrivacyToggleCard(
                title = "Dry-Run / Action Preview Gate",
                subtitle = "Shows confirmation before tapping destructive keywords (Pay, Send, Delete, Uninstall, Transfer).",
                checked = dryRunPreview,
                onCheckedChange = {
                    dryRunPreview = it
                    keystoreManager.setDryRunPreviewEnabled(it)
                    onSettingsChanged()
                }
            )
        }

        item {
            PrivacyToggleCard(
                title = "Clear Clipboard After Paste",
                subtitle = "When TypingEngine uses clipboard paste fallback, auto-clears the clipboard ~0.9s later.",
                checked = clearClipboard,
                onCheckedChange = {
                    clearClipboard = it
                    keystoreManager.setClearClipboardAfterPaste(it)
                    onSettingsChanged()
                }
            )
        }

        item {
            PrivacyToggleCard(
                title = "Online Hinglish Speech Mode",
                subtitle = "Uses online SpeechRecognizer (top-3 alternatives) for much better Hindi-English mixing. Auto-falls back offline if network drops.",
                checked = onlineSpeech,
                onCheckedChange = {
                    onlineSpeech = it
                    keystoreManager.setPreferOnlineSpeech(it)
                    onSettingsChanged()
                }
            )
        }

        item {
            PrivacyToggleCard(
                title = "Hybrid Visual Screenshot Mode",
                subtitle = "Captures ONE redacted 576px JPEG (black boxes over sensitive fields) on visual Qs, sparse/icon-only screens, or stagnation.",
                checked = visualFallback,
                onCheckedChange = {
                    visualFallback = it
                    keystoreManager.setVisualFallbackEnabled(it)
                    onSettingsChanged()
                }
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkAccent.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Live On-Device Redaction Tester",
                        style = MaterialTheme.typography.titleSmall,
                        color = SporkAccent
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = testerInput,
                        onValueChange = { testerInput = it },
                        label = { Text("Sample sensitive text") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SporkAccentDim.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "What AI receives (${testerResult.redactionCount} items masked):",
                                style = MaterialTheme.typography.labelMedium,
                                color = SporkAccent
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = testerResult.text,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { SmartNotificationListener.clearCache() },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Clear In-Memory Notification Cache")
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurface),
                border = BorderStroke(1.dp, SporkOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = "Custom Blocked Packages", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newBlockPkg,
                            onValueChange = { newBlockPkg = it },
                            placeholder = { Text("e.g. com.example.vault") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                if (newBlockPkg.isNotBlank()) {
                                    keystoreManager.addCustomBlockedPackage(newBlockPkg)
                                    customBlocked = keystoreManager.getCustomBlockedPackages().sorted()
                                    newBlockPkg = ""
                                    onSettingsChanged()
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add block", tint = SporkAccent)
                        }
                    }
                    customBlocked.forEach { pkg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = pkg, style = MaterialTheme.typography.bodySmall)
                            IconButton(
                                onClick = {
                                    keystoreManager.removeCustomBlockedPackage(pkg)
                                    customBlocked = keystoreManager.getCustomBlockedPackages().sorted()
                                    onSettingsChanged()
                                }
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = SporkDanger)
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Default Protected Apps (Banking, UPI & Password Managers)",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "${AppBlocklist.DEFAULT_SENSITIVE_PACKAGES.size} packages blocked automatically, plus System Security screens & heuristic .bank/wallet apps.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        val showcasePackages = listOf(
            "com.google.android.apps.nbu.paisa.user" to "Google Pay",
            "com.phonepe.app" to "PhonePe",
            "net.one97.paytm" to "Paytm",
            "in.org.npci.upiapp" to "BHIM UPI",
            "com.dreamplug.androidapp" to "CRED",
            "com.sbi.lotusintouch" to "YONO SBI",
            "com.snapwork.hdfc" to "HDFC Bank",
            "com.csam.icici.bank.imobile" to "ICICI iMobile",
            "com.x8bit.bitwarden" to "Bitwarden",
            "com.google.android.apps.authenticator2" to "Google Authenticator"
        )

        items(showcasePackages, key = { it.first }) { (pkg, label) ->
            val isOverridden = overridden.contains(pkg.lowercase())
            Card(
                colors = CardDefaults.cardColors(containerColor = SporkSurfaceHigh),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = label, style = MaterialTheme.typography.titleSmall)
                        Text(text = pkg, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(
                        onClick = {
                            if (isOverridden) {
                                keystoreManager.setPackageOverride(pkg, false)
                                overridden = keystoreManager.getOverriddenPackages()
                                onSettingsChanged()
                            } else {
                                pendingOverridePkg = pkg
                            }
                        }
                    ) {
                        Text(
                            text = if (isOverridden) "Overridden" else "Blocked",
                            color = if (isOverridden) SporkWarning else SporkAccent
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun PrivacyToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SporkSurface),
        border = BorderStroke(1.dp, SporkOutline),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
