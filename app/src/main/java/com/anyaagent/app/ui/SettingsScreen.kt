package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassCard
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextField
import com.anyaagent.app.ui.components.GlassTextButton
import com.anyaagent.app.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        "kilo", "Kilo AI Gateway (keyless trial)",
        "explicit opt-in · Nemotron Super VL (text + screenshot) · free models may keep prompts",
        "https://ai-gateway.kilo.ai"
    ),
    ProviderInfo(
        "grexlabs", "GrexLabs (India, keyless trial)",
        "explicit opt-in · DeepSeek V4 :free · free models may keep prompts",
        "https://www.grexlabs.in"
    ),
    ProviderInfo(
        "gemini", "Google Gemini", "Free key at aistudio.google.com",
        "https://aistudio.google.com/apikey"
    ),
    ProviderInfo(
        "groq", "Groq", "Free key at console.groq.com",
        "https://console.groq.com/keys"
    ),
    ProviderInfo(
        "cloudflare", "Cloudflare Workers AI",
        "10,000 neurons/day free — needs token and account id",
        "https://dash.cloudflare.com/profile/api-tokens"
    ),
    ProviderInfo(
        "deepseek", "DeepSeek", "Key at platform.deepseek.com (low cost)",
        "https://platform.deepseek.com/api_keys"
    ),
    ProviderInfo(
        "openrouter", "OpenRouter", "Free key at openrouter.ai",
        "https://openrouter.ai/keys"
    )
)

/** Settings sections, in the order they appear in the tab row. */
private val SECTIONS = listOf(
    "models" to "Models",
    "behaviour" to "Behaviour",
    "calls" to "Call assistant",
    "session" to "Session",
    "voice" to "Voice",
    "search" to "Search (Tavily)",
    "autoreply" to "Auto reply",
    "permissions" to "Permissions",
    "doctor" to "Doctor",
    "about" to "About and GitHub"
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
    val refreshTick = refresh
    var section by remember { mutableStateOf("models") }
    // Kept above the tab branches: switching Settings sections must not lose typed text.
    var backupPass by remember { mutableStateOf("") }
    var backupMessage by remember { mutableStateOf("") }
    var ttsKey by remember { mutableStateOf("") }
    var newContact by remember { mutableStateOf("") }
    var tavilyKey by remember { mutableStateOf("") }

    // Returning from an Android settings page (permissions, notification access, battery)
    // does not recreate this screen, so refresh the diagnostics on ON_RESUME.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(LocalSpacing.current.md)
        ) {
        AnyaTopBar(title = "Settings", onBack = onBack)

        // Section picker — clean rounded chips, no indicator lines.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SECTIONS.forEach { (id, label) ->
                val isSelected = section == id
                Box(
                    modifier = Modifier
                        .clip(AnyaPill)
                        .background(if (isSelected) AnyaEmber else AnyaSurfaceRaised)
                        .clickable(role = Role.Tab) { section = id }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) AnyaOnEmber else AnyaTextMuted
                    )
                }
            }
        }

        Spacer(Modifier.height(LocalSpacing.current.sm))

        if (section == "models") {
            SectionHeader("Models (free tier)")
            Body(
                "Default path: add one free API key below (Gemini, Groq, OpenRouter, DeepSeek). " +
                    "The keyless trial providers (Kilo, GrexLabs) are off until you explicitly allow them."
            )
            ToggleRow(
                title = "Allow keyless free-model trial (Kilo / GrexLabs)",
                body = "Off by default. Their free endpoints may keep prompts. Enable only if you are comfortable; your own free key is safer.",
                checked = prefs.keylessConsent,
                onChange = { on ->
                    prefs.keylessConsent = on
                    refresh++
                }
            )
            Spacer(Modifier.height(LocalSpacing.current.xs))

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
                title = "Block screenshots on secret screens",
                body = "On: no screenshot is taken while a password field is visible. Off: a screenshot may be sent when a password field is on screen. Banking, UPI and password-manager apps are never captured either way.",
                checked = prefs.strictPrivacy
            ) { prefs.strictPrivacy = it; refresh++ }

            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                text = "Steps per task: ${prefs.maxSteps}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = LocalSpacing.current.sm)
            )
            androidx.compose.material3.Slider(
                value = prefs.maxSteps.toFloat(),
                onValueChange = {
                    prefs.maxSteps = (it / 2).toInt() * 2
                    refresh++
                },
                valueRange = 6f..300f,
                steps = 147
            )
            Text(
                text = "When the step cap runs out the task stops until you say continue.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                text = if (prefs.taskTimeLimitSeconds == 0) {
                    "Time limit: no limit"
                } else {
                    "Time limit: ${prefs.taskTimeLimitSeconds}s per task"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = LocalSpacing.current.sm)
            )
            androidx.compose.material3.Slider(
                value = if (prefs.taskTimeLimitSeconds == 0) 30f else prefs.taskTimeLimitSeconds.toFloat(),
                onValueChange = {
                    prefs.taskTimeLimitSeconds = (it / 30).toInt() * 30
                    refresh++
                },
                valueRange = 30f..1800f,
                steps = 59
            )
            ToggleRow(
                title = "Time limit: Unlimited (off)",
                body = "Turn off the time limit: the task runs until done or another limit.",
                checked = prefs.taskTimeLimitSeconds == 0
            ) { prefs.taskTimeLimitSeconds = 0; refresh++ }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                text = if (prefs.taskTokenBudget == 0) {
                    "Token budget: no limit"
                } else {
                    "Token budget: ${prefs.taskTokenBudget} per task"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = LocalSpacing.current.sm)
            )
            androidx.compose.material3.Slider(
                value = prefs.taskTokenBudget.toFloat(),
                onValueChange = {
                    prefs.taskTokenBudget = (it / 10000).toInt() * 10000
                    refresh++
                },
                valueRange = 0f..500000f,
                steps = 50
            )
            ToggleRow(
                title = "Token budget: Unlimited (off)",
                body = "Turn off the budget: the task runs until done or another limit.",
                checked = prefs.taskTokenBudget == 0
            ) { prefs.taskTokenBudget = 0; refresh++ }
            Text(
                text = "When a limit runs out Anya stops cleanly instead of leaving work half done.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
            )
        }

        if (section == "calls") {
            SectionHeader("Call assistant")
            ToggleRow(
                title = "Call assistant",
                body = "Off by default. When on: announce an incoming call, show Answer / Decline buttons, and allow voice commands while a call is ringing.",
                checked = prefs.callAssistantEnabled,
                onChange = { on ->
                    prefs.callAssistantEnabled = on
                    if (!on) prefs.callAudioTakeover = false
                    refresh++
                }
            )
            ToggleRow(
                title = "Call audio takeover (speaker + mic)",
                body = "Separate explicit opt-in. Switches audio to speakerphone/in-call mode and mutes the ringtone while Anya announces.",
                checked = prefs.callAudioTakeover,
                enabled = prefs.callAssistantEnabled,
                onChange = { on ->
                    if (on) prefs.callAssistantEnabled = true
                    prefs.callAudioTakeover = on
                    refresh++
                }
            )
            Text(
                "Password/OTP fields, payment screens and banking/UPI apps stay blocked. Nothing about calls leaves the phone.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            CallAssistantChecklist(refreshKey = refreshTick, onChanged = { refresh++ })
        }

        if (section == "session") {
            SectionHeader("Session")
            var noteText by remember { mutableStateOf(prefs.userNote) }
            GlassTextField(
                value = noteText,
                onValueChange = {
                    noteText = it
                    prefs.userNote = it
                },
                label = { Text("About you") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            GlassButton(
                onClick = { AppState.clearMessages() },
                primary = false,
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                label = { Text("Clear chat") }
            )

            Spacer(Modifier.height(LocalSpacing.current.md))
            Text(
                text = "Backup (settings + recipes)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = LocalSpacing.current.md)
            )
            val ctx = LocalContext.current
            val pickBackup = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    backupMessage = runCatching {
                        com.anyaagent.app.core.Backup.importFrom(ctx, uri, backupPass)
                    }.getOrElse { "Import failed: ${it.message ?: "invalid file"}" }
                    refresh++
                }
            }
            GlassTextField(
                value = backupPass,
                onValueChange = { backupPass = it },
                label = { Text("Passphrase") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                GlassTextButton(
                    enabled = backupPass.length >= 4,
                    onClick = {
                        backupMessage = runCatching {
                            val file = com.anyaagent.app.core.Backup.exportFile(ctx, backupPass)
                            com.anyaagent.app.core.Backup.share(ctx, file)
                            "Backup file created — share it to save it anywhere."
                        }.getOrElse { "Backup failed: ${it.message}" }
                    },
                    label = { Text("Create backup") }
                )
                GlassTextButton(
                    enabled = backupPass.length >= 4,
                    onClick = { pickBackup.launch(arrayOf("*/*")) },
                    label = { Text("Import") }
                )
            }
            if (backupMessage.isNotEmpty()) {
                Text(
                    text = backupMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (section == "voice") {
            SectionHeader("Voice")
            Text(
                "Choose how Anya reads replies aloud. " +
                    "Live call on Home opens a call-style session with continuous listening.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            listOf(
                "system" to "Phone voice",
                "voicerss" to "VoiceRSS (free 350/day)",
                "google" to "Google Cloud TTS (free 1M chars/mo)",
                "elevenlabs" to "ElevenLabs (free 10k chars/mo)"
            ).forEach { (id, label) ->
                GlassTextButton(
                    onClick = {
                        prefs.ttsProvider = id
                        refresh++
                    },
                    label = {
                        Text(
                            (if (prefs.ttsProvider == id) "✓ " else "   ") + label,
                            color = if (prefs.ttsProvider == id) AnyaEmberBright else MaterialTheme.colorScheme.onSurface
                        )
                    }
                )
            }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            GlassTextField(
                value = ttsKey,
                onValueChange = { ttsKey = it },
                label = { Text("TTS API key (${prefs.ttsProvider})") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            GlassButton(
                onClick = {
                    if (prefs.ttsProvider != "system" && ttsKey.isNotBlank()) {
                        secure.put("tts_${prefs.ttsProvider}", ttsKey.trim())
                        ttsKey = ""
                        refresh++
                    }
                },
                primary = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                label = { Text("Save voice key") }
            )
            Text(
                text = "Free keys: voicerss.org · console.cloud.google.com · elevenlabs.io",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (section == "autoreply") {
            val arCtx = androidx.compose.ui.platform.LocalContext.current
            ToggleRow(
                title = "Auto reply when I am busy",
                body = "After 3 minutes without a reply, Anya writes to the people you list here. One-to-one chats only — never groups, and never while a call is active.",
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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            people.forEach { who ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        who,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    GlassTextButton(
                        onClick = {
                            com.anyaagent.app.core.AutoReply.remove(arCtx, who)
                            refresh++
                        },
                        label = { Text("Remove") }
                    )
                }
            }
            GlassTextField(
                value = newContact,
                onValueChange = { newContact = it },
                label = { Text("Name or number") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            GlassButton(
                onClick = {
                    if (newContact.isNotBlank()) {
                        com.anyaagent.app.core.AutoReply.add(arCtx, newContact)
                        newContact = ""
                        refresh++
                    }
                },
                primary = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                label = { Text("Add contact") }
            )
            Text(
                "Anya says: \"" + com.anyaagent.app.core.AutoReply.TEXT + "\"",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (section == "search") {
            SectionHeader("Search (Tavily)")
            GlassTextField(
                value = tavilyKey,
                onValueChange = { tavilyKey = it },
                label = { Text("Tavily API key") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            GlassButton(
                onClick = {
                    if (tavilyKey.isNotBlank()) {
                        secure.put("tavily", tavilyKey.trim())
                        tavilyKey = ""
                        refresh++
                    }
                },
                primary = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                label = { Text("Save Tavily key") }
            )
            Text(
                text = "Free key at tavily.com. Answers are kept for 6 hours, then deleted.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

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
                "A model provider is available (enabled with key, or keyless trial allowed)" to router.hasAnyKey(),
            )
            rows.forEach { (label, ok) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = LocalSpacing.current.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (ok) "✓" else "✕",
                        color = if (ok) AnyaMint else AnyaError,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.width(LocalSpacing.current.sm))
                    Text(
                        label,
                        color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                "Skills: " + com.anyaagent.app.core.Skills.count(doctorCtx) + " loaded",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (section == "about") {
            SectionHeader("About and GitHub")
            val aboutCtx = androidx.compose.ui.platform.LocalContext.current
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                fillColor = AnyaSurfaceRaised,
                borderColor = AnyaLine
            ) {
                Column(Modifier.fillMaxWidth().padding(LocalSpacing.current.md)) {
                    Text(
                        "AnyaAgent ${com.anyaagent.app.BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(LocalSpacing.current.xs))
                    Text(
                        "Open source, MIT licence.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(LocalSpacing.current.sm))
                    GlassButton(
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
                        primary = true,
                        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                        label = { Text("Open on GitHub") }
                    )
                }
            }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                text = "Privacy policy, permissions and the debug file are in the Permissions section.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (section == "permissions") {
            SectionHeader("Permissions")
            GlassTextButton(
                onClick = onOpenPermissions,
                label = { Text("Open permissions (accessibility, notification access, autostart)") }
            )
            GlassTextButton(
                onClick = onOpenPrivacy,
                label = { Text("Privacy policy and permissions") }
            )
            val ctx = androidx.compose.ui.platform.LocalContext.current
            GlassButton(
                onClick = {
                    val shared = com.anyaagent.app.core.DebugDump.shareLatest(ctx)
                    if (!shared) {
                        android.widget.Toast
                            .makeText(ctx, "No debug file yet", android.widget.Toast.LENGTH_SHORT)
                            .show()
                    }
                },
                primary = false,
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.ctaHeight),
                label = { Text("Share debug file") }
            )
            Text(
                text = "Keys are encrypted in the Android Keystore. The app never sends a key to its own server.",
                style = MaterialTheme.typography.labelSmall,
                color = AnyaTextMuted,
                modifier = Modifier.padding(top = LocalSpacing.current.md, bottom = LocalSpacing.current.md)
            )
        }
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

    androidx.compose.runtime.LaunchedEffect(info.id, savedMask) {
        if (savedMask.isNotEmpty() && prefs.model(info.id).isBlank()) {
            val picked = router.autoPickModel(info.id)
            if (picked != null) modelText = picked
        }
    }
    val context = LocalContext.current
    var accountId by remember(info.id) { mutableStateOf(prefs.cloudflareAccountId) }

    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LocalSpacing.current.xs),
        shape = MaterialTheme.shapes.medium,
        fillColor = AnyaSurfaceRaised,
        borderColor = AnyaLine
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = info.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (savedMask.isNotEmpty()) "key: $savedMask" else info.hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (savedMask.isNotEmpty()) AnyaEmberBright else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        prefs.setEnabled(info.id, it)
                        onChanged()
                    },
                    modifier = Modifier.semantics { contentDescription = info.title }
                )
            }

            GlassTextField(
                value = keyText,
                onValueChange = { keyText = it },
                label = {
                    Text(
                        if (info.id == "kilo" || info.id == "grexlabs") "API key (optional)"
                        else "API key"
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSpacing.current.sm)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                GlassTextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(info.keyUrl)
                                )
                            )
                        }
                    },
                    label = { Text(if (info.id == "kilo" || info.id == "grexlabs") "Details" else "Get key") }
                )
                GlassButton(
                    onClick = {
                        val value = keyText.trim()
                        if (value.isNotBlank()) {
                            secure.put(info.id, value)
                            keyText = ""
                            message = "Saved"
                            onChanged()
                            scope.launch {
                                val picked = router.autoPickModel(info.id)
                                if (picked != null) {
                                    modelText = picked
                                    message = "Saved · model: $picked"
                                }
                            }
                        }
                    },
                    primary = true,
                    label = { Text("Save key") }
                )
                if (savedMask.isNotEmpty()) {
                    GlassTextButton(
                        onClick = {
                            secure.clear(info.id)
                            onChanged()
                        },
                        label = { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    )
                }
            }

            if (info.id == "cloudflare") {
                GlassTextField(
                    value = accountId,
                    onValueChange = {
                        accountId = it
                        prefs.cloudflareAccountId = it
                        onChanged()
                    },
                    label = { Text("Account ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            var advanced by remember(info.id) { mutableStateOf(false) }
            GlassTextButton(
                onClick = { advanced = !advanced },
                label = { Text(if (advanced) "Hide advanced" else "Advanced (choose model)") }
            )
            if (advanced) {
                GlassTextField(
                    value = modelText,
                    onValueChange = {
                        modelText = it
                        prefs.setModel(info.id, it)
                    },
                    label = { Text("Model") },
                    placeholder = { Text(com.anyaagent.app.llm.ProviderConfigs.byId(info.id)?.defaultModel ?: "") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Today: ${router.requestsToday(info.id)} requests",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    GlassButton(
                        enabled = !working && savedMask.isNotEmpty(),
                        onClick = {
                            working = true
                            message = "Loading models…"
                            scope.launch {
                                val result = router.modelsFor(info.id)
                                working = false
                                message = result.fold(
                                    onSuccess = { list ->
                                        models = if (info.id == "openrouter") list.filter { it.endsWith(":free") } else list
                                        if (list.isEmpty()) "no models found"
                                        else "${models.size} models" + if (info.id == "openrouter") " (free)" else ""
                                    },
                                    onFailure = { it.message ?: "could not load the list" }
                                )
                            }
                        },
                        primary = true,
                        label = { Text("Load models") }
                    )
                }

                if (message.isNotEmpty()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                models.forEach { id ->
                    GlassTextButton(
                        onClick = {
                            modelText = id
                            prefs.setModel(info.id, id)
                        },
                        label = { Text(id) }
                    )
                }
            }
        }
    }
}

/**
 * Call assistant setup checklist. Every missing Android piece (role, notification access,
 * permission, battery) is shown with the exact button that opens its settings page.
 */
@Composable
private fun CallAssistantChecklist(refreshKey: Int, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { tick++; onChanged() }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { tick++; onChanged() }

    val checks = remember(refreshKey, tick) {
        com.anyaagent.app.core.CallAssistantDiagnostics.checks(ctx)
    }
    val sdk = android.os.Build.VERSION.SDK_INT
    val roleManager = remember {
        if (sdk >= android.os.Build.VERSION_CODES.Q) {
            runCatching { ctx.getSystemService(android.app.role.RoleManager::class.java) }.getOrNull()
        } else null
    }
    val requiredPerms = buildList {
        add(android.Manifest.permission.READ_PHONE_STATE)
        add(android.Manifest.permission.ANSWER_PHONE_CALLS)
        add(android.Manifest.permission.READ_CONTACTS)
        add(android.Manifest.permission.READ_CALL_LOG)
        if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
            add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    fun openSettings(action: String) {
        runCatching {
            ctx.startActivity(
                android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun applyFix(fix: com.anyaagent.app.core.CallAssistantDiagnostics.Fix) {
        when (fix) {
            com.anyaagent.app.core.CallAssistantDiagnostics.Fix.NONE -> Unit
            com.anyaagent.app.core.CallAssistantDiagnostics.Fix.SCREENING_ROLE -> {
                if (roleManager != null) {
                    runCatching {
                        roleLauncher.launch(
                            roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING)
                        )
                    }
                }
            }
            com.anyaagent.app.core.CallAssistantDiagnostics.Fix.NOTIFICATION_ACCESS ->
                openSettings(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            com.anyaagent.app.core.CallAssistantDiagnostics.Fix.PERMISSIONS ->
                permLauncher.launch(requiredPerms)
            com.anyaagent.app.core.CallAssistantDiagnostics.Fix.BATTERY ->
                openSettings(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    val ready = checks.count { it.ok }
    Text(
        text = "Setup checklist · $ready/${checks.size} ready",
        style = MaterialTheme.typography.titleSmall,
        color = AnyaText,
        modifier = Modifier.padding(top = LocalSpacing.current.xs, bottom = LocalSpacing.current.xs)
    )
    checks.forEach { check ->
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            shape = RoundedCornerShape(14.dp),
            fillColor = AnyaSurfaceRaised,
            borderColor = if (check.ok) AnyaMint.copy(alpha = 0.32f) else AnyaLine
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${if (check.ok) "✓" else "•"} ${check.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AnyaText
                    )
                    Text(
                        text = check.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = AnyaTextMuted
                    )
                }
                if (!check.ok && check.fix != com.anyaagent.app.core.CallAssistantDiagnostics.Fix.NONE) {
                    GlassTextButton(
                        onClick = { applyFix(check.fix) },
                        label = { Text(fixActionLabel(check.fix)) }
                    )
                }
            }
        }
    }
    Text(
        text = "Announcement needs: Call assistant on + Call screening role + Notification access + Phone state. " +
            "Contacts/call log make the name nicer; battery off keeps the watcher alive on lock screen.",
        style = MaterialTheme.typography.labelSmall,
        color = AnyaTextMuted,
        modifier = Modifier.padding(top = LocalSpacing.current.xs)
    )
}

@Composable
private fun fixActionLabel(fix: com.anyaagent.app.core.CallAssistantDiagnostics.Fix): String =
    when (fix) {
        com.anyaagent.app.core.CallAssistantDiagnostics.Fix.SCREENING_ROLE -> "Set call role"
        com.anyaagent.app.core.CallAssistantDiagnostics.Fix.NOTIFICATION_ACCESS -> "Open notification access"
        com.anyaagent.app.core.CallAssistantDiagnostics.Fix.PERMISSIONS -> "Allow permissions"
        com.anyaagent.app.core.CallAssistantDiagnostics.Fix.BATTERY -> "Open battery settings"
        com.anyaagent.app.core.CallAssistantDiagnostics.Fix.NONE -> "Open"
    }

@Composable
private fun ToggleRow(
    title: String,
    body: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        fillColor = AnyaSurfaceRaised,
        borderColor = AnyaLine
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = AnyaText
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = AnyaTextMuted
                )
            }
            Spacer(Modifier.width(LocalSpacing.current.sm))
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onChange,
                modifier = Modifier.semantics { contentDescription = title },
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = AnyaOnEmber,
                    checkedTrackColor = AnyaEmber,
                    uncheckedThumbColor = AnyaTextMuted,
                    uncheckedTrackColor = AnyaSurfaceHigh,
                    uncheckedBorderColor = AnyaLine
                )
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = AnyaTextMuted,
        letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp),
        modifier = Modifier.padding(top = LocalSpacing.current.sm, bottom = LocalSpacing.current.xs)
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
    )
}

/** The project's GitHub page, shown in Settings -> About. */
const val GITHUB_URL = "https://github.com/uzumaki926/turbo-spork"
