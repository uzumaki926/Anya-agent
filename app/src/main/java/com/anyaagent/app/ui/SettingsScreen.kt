package com.anyaagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.anyaagent.app.AnyaApp
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import com.anyaagent.app.llm.ModelRouter
import kotlinx.coroutines.launch

private data class ProviderInfo(
    val id: String,
    val title: String,
    val hint: String,
    val keyUrl: String
)

private val PROVIDERS = listOf(
    ProviderInfo(
        "zai", "Z.ai GLM (free)",
        "z.ai se free key · glm-4.7-flash (text), glm-4.6v-flash (screenshot)",
        "https://z.ai/manage-apikey/apikey-list"
    ),
    ProviderInfo(
        "gemini", "Google Gemini", "aistudio.google.com se free key",
        "https://aistudio.google.com/apikey"
    ),
    ProviderInfo(
        "groq", "Groq", "console.groq.com se free key",
        "https://console.groq.com/keys"
    ),
    ProviderInfo(
        "cloudflare", "Cloudflare Workers AI",
        "10,000 neurons/day free — needs token and account id",
        "https://dash.cloudflare.com/profile/api-tokens"
    ),
    ProviderInfo(
        "openrouter", "OpenRouter", "openrouter.ai se free key",
        "https://openrouter.ai/keys"
    )
)

@Composable
fun SettingsScreen(
    prefs: Prefs,
    secure: SecureStore,
    router: ModelRouter,
    onBack: (() -> Unit)? = null,
    onOpenPrivacy: () -> Unit = {},
    onOpenPermissions: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(0) }
    var section by remember { mutableStateOf("models") }
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AnyaBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = AnyaInk)
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = "Settings",
                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
                color = AnyaInk,
                modifier = Modifier.weight(1f)
            )
            androidx.compose.foundation.layout.Box {
                IconButton(onClick = { menuOpen = true }) {
                    androidx.compose.material3.Icon(
                        Icons.Default.Menu,
                        contentDescription = "Sections",
                        tint = AnyaInk
                    )
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false }
                ) {
                    listOf(
                        "models" to "Models",
                        "behaviour" to "Behaviour",
                        "session" to "Session",
                        "voice" to "Voice",
                        "search" to "Search (Tavily)",
                        "autoreply" to "Auto reply",
                        "permissions" to "Permissions",
                        "doctor" to "Doctor",
                        "about" to "About and GitHub"
                    ).forEach { (id, label) ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (section == id) "• $label" else label) },
                            onClick = {
                                section = id
                                menuOpen = false
                            }
                        )
                    }
                }
            }
        }

        if (section == "models") {
        SectionHeader("Models (free tier)")

        PROVIDERS.forEach { info ->
            ProviderCard(
                info = info,
                prefs = prefs,
                secure = secure,
                router = router,
                refreshKey = refresh,
                onChanged = { refresh++ }
            )
        }
        }

        GroupDivider()
        if (section == "behaviour") {
        SectionHeader("Behaviour")
        ToggleRow(
            title = "Send a screenshot too",
            body = "Show the model a picture of the screen, not only the text. Uses more data.",
            checked = prefs.visionEnabled
        ) { prefs.visionEnabled = it; refresh++ }
        ToggleRow(
            title = "Ask me when Anya is unsure",
            body = "Off by default: Anya decides her own questions and finishes the task. On: when the model asks something mid-task, Anya stops and shows it. Payments are refused either way.",
            checked = prefs.confirmBeforeSend
        ) { prefs.confirmBeforeSend = it; refresh++ }
        ToggleRow(
            title = "Speak replies aloud",
            body = "Anya also speaks her replies.",
            checked = prefs.speakReplies
        ) { prefs.speakReplies = it; refresh++ }
        ToggleRow(
            title = "Floating Anya",
            body = "Show a small face over other apps.",
            checked = prefs.overlayBubble
        ) { prefs.overlayBubble = it; refresh++ }
        ToggleRow(
            title = "Dry run",
            body = "Anya plans the task and says the plan, but never taps the screen. Good for a first try.",
            checked = prefs.dryRun
        ) { prefs.dryRun = it; refresh++ }
        ToggleRow(
            title = "Block screenshots on secret screens",
            body = "On: no screenshot is taken while a password field is visible. Off: a screenshot may be sent when a password field is on screen. Banking, UPI and password-manager apps are never captured either way.",
            checked = prefs.strictPrivacy
        ) { prefs.strictPrivacy = it; refresh++ }

        Text(
            text = if (prefs.taskTokenBudget == 0) "Token budget: no limit" else "Token budget: ${prefs.taskTokenBudget} per task",
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = AnyaInk,
            modifier = Modifier.padding(top = 12.dp)
        )
        androidx.compose.material3.Slider(
            value = prefs.taskTokenBudget.toFloat(),
            onValueChange = {
                prefs.taskTokenBudget = (it / 2000).toInt() * 2000
                refresh++
            },
            valueRange = 0f..60000f
        )
        Text(
            text = "When the budget runs out Anya stops cleanly instead of leaving work half done. A smaller budget spends less but a long task may stop early.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        }

        GroupDivider()
        if (section == "session") {
        SectionHeader("Session")
        var noteText by remember { mutableStateOf(prefs.userNote) }
        androidx.compose.material3.TextField(
            value = noteText,
            onValueChange = {
                noteText = it
                prefs.userNote = it
            },
            label = { Text("[ About you — Anya reads this every time ]") },
            singleLine = true,
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                focusedIndicatorColor = AnyaAccent,
                unfocusedIndicatorColor = AnyaMuted
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { AppState.clearMessages() },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Clear chat")
        }

        // Online voice: phone TTS is the default, these need a free key.
        }

        GroupDivider()
        if (section == "voice") {
        SectionHeader("Voice")
        val voiceCtx = androidx.compose.ui.platform.LocalContext.current
        val dlProgress by com.anyaagent.app.voice.ModelDownload.progress.collectAsState()
        val dlFinished by com.anyaagent.app.voice.ModelDownload.finished.collectAsState()
        val wakeReady = com.anyaagent.app.voice.WakeWord.isReady(voiceCtx)

        // One message per finished download, then it is cleared so it is shown once.
        val wakeResult = dlFinished[com.anyaagent.app.voice.ModelDownload.WAKE]
        androidx.compose.runtime.LaunchedEffect(wakeResult) {
            if (wakeResult != null) {
                android.widget.Toast.makeText(
                    voiceCtx,
                    if (wakeResult) "Hey Anya installed ✓ — say \"Hey Anya\"" else "Wake word download failed",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                if (wakeResult && prefs.wakeWordEnabled) {
                    com.anyaagent.app.service.AgentForegroundService.wake(voiceCtx, true)
                }
                com.anyaagent.app.voice.ModelDownload.clearFinished(com.anyaagent.app.voice.ModelDownload.WAKE)
                refresh++
            }
        }

        ToggleRow(
            title = "Hey Anya (wake word)",
            body = when {
                wakeReady -> if (com.anyaagent.app.service.AgentForegroundService.running)
                    "Listening for \"Hey Anya\" now. Stays on while Anya's service is running; the mic closes 30 s after a command or on \"sleep\"."
                else
                    "Model installed. Turn it on — it listens while Anya's service is running (open Anya once after a reboot)."
                dlProgress[com.anyaagent.app.voice.ModelDownload.WAKE] != null ->
                    "Downloading wake word model… ${dlProgress[com.anyaagent.app.voice.ModelDownload.WAKE]}%"
                else -> "Needs a 17 MB model. Turning it on downloads it once. Keeps the mic open — battery."
            },
            checked = prefs.wakeWordEnabled,
            onChange = { on ->
                prefs.wakeWordEnabled = on
                if (on) {
                    if (com.anyaagent.app.voice.WakeWord.isReady(voiceCtx)) {
                        com.anyaagent.app.service.AgentForegroundService.wake(voiceCtx, true)
                    } else {
                        com.anyaagent.app.voice.ModelDownload.start(
                            voiceCtx, com.anyaagent.app.voice.ModelDownload.WAKE
                        )
                    }
                } else {
                    com.anyaagent.app.service.AgentForegroundService.wake(voiceCtx, false)
                }
                refresh++
            }
        )

        Text(
            "Speech recognition uses the phone's own recogniser (en-IN, then hi-IN). There is no offline speech model: the 305 MB one understood only English, so it was removed.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Call answering: the notification's Answer / Decline buttons work always. Voice answer works only while Anya is open — Android 14+ does not let a background app open the microphone.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
        listOf(
            "system" to "Phone voice",
            "voicerss" to "VoiceRSS (free 350/day)",
            "google" to "Google Cloud TTS (free 1M chars/mo)",
            "elevenlabs" to "ElevenLabs (free 10k chars/mo)"
        ).forEach { (id, label) ->
            androidx.compose.material3.TextButton(onClick = {
                prefs.ttsProvider = id
                refresh++
            }) {
                Text(
                    (if (prefs.ttsProvider == id) "✓ " else "   ") + label,
                    color = if (prefs.ttsProvider == id) AnyaAccent else AnyaInk
                )
            }
        }
        var ttsKey by remember { mutableStateOf("") }
        androidx.compose.material3.TextField(
            value = ttsKey,
            onValueChange = { ttsKey = it },
            label = { Text("TTS API key (${prefs.ttsProvider})") },
            singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = AnyaAccent,
                    unfocusedIndicatorColor = AnyaMuted
                ),
            modifier = Modifier.fillMaxWidth()
        )
        androidx.compose.material3.TextButton(onClick = {
            if (prefs.ttsProvider != "system" && ttsKey.isNotBlank()) {
                secure.put("tts_${prefs.ttsProvider}", ttsKey.trim())
                ttsKey = ""
                refresh++
            }
        }) { Text("Save voice key") }
        Text(
            text = "Free keys: voicerss.org · console.cloud.google.com (Text-to-Speech) · elevenlabs.io",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )

        // Device care: MIUI / Vivo kill background apps unless these are set.
        }

        GroupDivider()
        if (section == "autoreply") {
            val arCtx = androidx.compose.ui.platform.LocalContext.current
            var newContact by remember { mutableStateOf("") }
            ToggleRow(
                title = "Auto reply when I am busy",
                body = "After 1 minute without a reply, Anya writes to the people you list here. One-to-one chats only — never groups.",
                checked = com.anyaagent.app.core.AutoReply.isEnabled(arCtx),
                onChange = { on ->
                    com.anyaagent.app.core.AutoReply.setEnabled(arCtx, on)
                    refresh++
                }
            )
            val people = com.anyaagent.app.core.AutoReply.contacts(arCtx)
            if (people.isEmpty()) {
                Text(
                    "No one added yet.",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    color = AnyaMuted
                )
            }
            people.forEach { who ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        who,
                        color = AnyaInk,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        com.anyaagent.app.core.AutoReply.remove(arCtx, who)
                        refresh++
                    }) { Text("Remove") }
                }
            }
            androidx.compose.material3.TextField(
                value = newContact,
                onValueChange = { newContact = it },
                label = { Text("[ Name or number ]") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(onClick = {
                if (newContact.isNotBlank()) {
                    com.anyaagent.app.core.AutoReply.add(arCtx, newContact)
                    newContact = ""
                    refresh++
                }
            }) { Text("Add contact") }
            Text(
                "Anya says: \"" + com.anyaagent.app.core.AutoReply.TEXT + "\"",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = AnyaMuted
            )
        }

        if (section == "search") {
        SectionHeader("Search (Tavily)")
        var tavilyKey by remember { mutableStateOf("") }
        androidx.compose.material3.TextField(
            value = tavilyKey,
            onValueChange = { tavilyKey = it },
            label = { Text("[ Tavily API key ]") },
            singleLine = true,
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                focusedIndicatorColor = AnyaAccent,
                unfocusedIndicatorColor = AnyaMuted
            ),
            modifier = Modifier.fillMaxWidth()
        )
        androidx.compose.material3.TextButton(onClick = {
            if (tavilyKey.isNotBlank()) {
                secure.put("tavily", tavilyKey.trim())
                tavilyKey = ""
                refresh++
            }
        }) { Text("Save Tavily key") }
        Text(
            text = "Free key at tavily.com. Answers are kept for 6 hours, then deleted.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
        }

        GroupDivider()
        if (section == "doctor") {
            SectionHeader("Doctor")
            val doctorCtx = androidx.compose.ui.platform.LocalContext.current
            val notifAccess = runCatching {
                android.provider.Settings.Secure.getString(
                    doctorCtx.contentResolver, "enabled_notification_listeners"
                )?.contains(doctorCtx.packageName) == true
            }.getOrDefault(false)
            val rows = listOf(
                "Screen Control (accessibility)" to com.anyaagent.app.service.ScreenAgentService.isRunning(),
                "Microphone" to (androidx.core.content.ContextCompat.checkSelfPermission(
                    doctorCtx, android.Manifest.permission.RECORD_AUDIO
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED),
                "Notifications" to androidx.core.app.NotificationManagerCompat.from(doctorCtx).areNotificationsEnabled(),
                "Display over other apps" to android.provider.Settings.canDrawOverlays(doctorCtx),
                "Notification access" to notifAccess,
                "An API key is set" to router.hasAnyKey(),
                "Hey Anya model" to com.anyaagent.app.voice.WakeWord.isReady(doctorCtx),
                "Dry run is on" to prefs.dryRun
            )
            rows.forEach { (label, ok) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (ok) "✓" else "✕",
                        color = if (ok) AnyaAccent else AnyaDanger,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        label,
                        color = if (ok) AnyaInk else AnyaMuted,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Skills: " + com.anyaagent.app.core.Skills.count(doctorCtx) + " loaded (JSON files in the app's files/skills folder)",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = AnyaMuted
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Missing something? Permissions, Models, Voice and Behaviour sections have the switches.",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = AnyaMuted
            )
        }

        GroupDivider()
        if (section == "about") {
            SectionHeader("About and GitHub")
            val aboutCtx = androidx.compose.ui.platform.LocalContext.current
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = AnyaSurface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "AnyaAgent ${com.anyaagent.app.BuildConfig.VERSION_NAME}",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = AnyaInk
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Open source, MIT licence. The code, issues and release notes are on GitHub.",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = AnyaMuted
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "github.com/uzumaki926/turbo-spork",
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = AnyaMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            runCatching {
                                aboutCtx.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(GITHUB_URL)
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Open on GitHub") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Privacy policy, permissions and the debug file are in the Permissions section.",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = AnyaMuted
            )
        }

        GroupDivider()
        if (section == "permissions") {
        SectionHeader("Permissions")
        TextButton(onClick = onOpenPermissions) { Text("Open permissions (accessibility, notification access, autostart)") }

        TextButton(onClick = onOpenPrivacy) { Text("Privacy policy and permissions") }

        // One tap: share the newest debug dump (error, file:line, raw reply, prompt).
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Button(
            onClick = {
                val shared = com.anyaagent.app.core.DebugDump.shareLatest(ctx)
                if (!shared) {
                    android.widget.Toast
                        .makeText(ctx, "No debug file yet", android.widget.Toast.LENGTH_SHORT)
                        .show()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Share debug file")
        }

        Text(
            text = "Keys are encrypted in the Android Keystore. The app never sends a key to its own server — every call goes straight to the provider.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted,
            modifier = Modifier.padding(top = 16.dp, bottom = 30.dp)
        )
        }

    }
}

@Composable
private fun ProviderCard(
    info: ProviderInfo,
    prefs: Prefs,
    secure: SecureStore,
    router: ModelRouter,
    refreshKey: Int,
    onChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var keyText by remember(info.id) { mutableStateOf("") }
    var modelText by remember(info.id, refreshKey) { mutableStateOf(prefs.model(info.id)) }
    var models by remember(info.id) { mutableStateOf<List<String>>(emptyList()) }
    var message by remember(info.id) { mutableStateOf("") }
    var working by remember(info.id) { mutableStateOf(false) }

    val savedMask = secure.masked(info.id)
    val enabled = prefs.enabled(info.id)
    val context = LocalContext.current
    var accountId by remember(info.id) { mutableStateOf(prefs.cloudflareAccountId) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 0.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = info.title,
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = AnyaInk
                    )
                    Text(
                        text = if (savedMask.isNotEmpty()) "key: $savedMask" else info.hint,
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = if (savedMask.isNotEmpty()) AnyaAccent else AnyaMuted
                    )
                }
                Switch(checked = enabled, onCheckedChange = {
                    prefs.setEnabled(info.id, it)
                    onChanged()
                })
            }

            androidx.compose.material3.TextField(
                value = keyText,
                onValueChange = { keyText = it },
                label = { Text("[ API key ]") },
                singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = AnyaAccent,
                    unfocusedIndicatorColor = AnyaMuted
                ),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(info.keyUrl)
                            )
                        )
                    }
                }) { Text("Key lo", color = AnyaAccentSoft) }
                TextButton(
                    onClick = {
                        secure.put(info.id, keyText)
                        keyText = ""
                        message = "Saved"
                        onChanged()
                    }
                ) { Text("Save key") }
                if (savedMask.isNotEmpty()) {
                    TextButton(onClick = {
                        secure.clear(info.id)
                        onChanged()
                    }) { Text("Hatao", color = AnyaDanger) }
                }
            }

            if (info.id == "cloudflare") {
                androidx.compose.material3.TextField(
                    value = accountId,
                    onValueChange = {
                        accountId = it
                        prefs.cloudflareAccountId = it
                        onChanged()
                    },
                    label = { Text("Account ID") },
                    singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = AnyaAccent,
                    unfocusedIndicatorColor = AnyaMuted
                ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (info.id == "zai") {
                var baseUrl by remember(info.id) { mutableStateOf(prefs.customBaseUrl(info.id)) }
                androidx.compose.material3.TextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        prefs.setCustomBaseUrl(info.id, it.trim())
                        onChanged()
                    },
                    label = { Text("Base URL (khaali = default)") },
                    placeholder = { Text("https://api.z.ai/api/paas/v4") },
                    singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = AnyaAccent,
                    unfocusedIndicatorColor = AnyaMuted
                ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            androidx.compose.material3.TextField(
                value = modelText,
                onValueChange = {
                    modelText = it
                    prefs.setModel(info.id, it)
                },
                label = { Text("Model") },
                placeholder = { Text(com.anyaagent.app.llm.ProviderConfigs.byId(info.id)?.defaultModel ?: "") },
                singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = AnyaAccent,
                    unfocusedIndicatorColor = AnyaMuted
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "aaj: ${router.requestsToday(info.id)} request",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    color = AnyaMuted
                )
                TextButton(
                    enabled = !working && savedMask.isNotEmpty(),
                    onClick = {
                        working = true
                        message = "Loading models…"
                        scope.launch {
                            val result = router.modelsFor(info.id)
                            working = false
                            message = result.fold(
                                onSuccess = { list ->
                                    models = list.take(14)
                                    if (list.isEmpty()) "no models found" else "${list.size} models"
                                },
                                onFailure = { it.message ?: "could not load the list" }
                            )
                        }
                    }
                ) { Text("Models laao") }
            }

            if (message.isNotEmpty()) {
                Text(
                    text = message,
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    color = AnyaMuted
                )
            }

            models.forEach { id ->
                TextButton(onClick = {
                    modelText = id
                    prefs.setModel(info.id, id)
                }) {
                    Text(
                        text = id,
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = AnyaAccentSoft
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.padding(0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = AnyaInk
                )
                Text(
                    text = body,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = AnyaMuted
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

/** M3 settings style: a small uppercase label above each group, a hairline between groups. */
/** The project's GitHub page, shown in Settings -> About. */
const val GITHUB_URL = "https://github.com/uzumaki926/turbo-spork"

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
        color = AnyaMuted,
        letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp),
        modifier = Modifier.padding(top = 24.dp, bottom = 2.dp)
    )
}

@Composable
private fun GroupDivider() {
    androidx.compose.material3.HorizontalDivider(
        color = AnyaMuted.copy(alpha = 0.18f),
        thickness = 1.dp,
        modifier = Modifier.padding(top = 8.dp)
    )
}
