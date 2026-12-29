package com.anyaagent.app.ui

import com.anyaagent.app.ui.theme.*
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
        "deepseek", "DeepSeek", "platform.deepseek.com se key (paid, bahut sasta)",
        "https://platform.deepseek.com/api_keys"
    ),
    ProviderInfo(
        "openrouter", "OpenRouter", "openrouter.ai se free key",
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
    // Read here, at the top of the screen: a switch flips at once (before this, only the
    // Models section read `refresh`, so a toggle in Behaviour stayed stale until you
    // left the screen and came back).
    val refreshTick = refresh
    var section by remember { mutableStateOf("models") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 640.dp)
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(LocalSpacing.current.md)
    ) {
        AnyaTopBar(title = "Settings", onBack = onBack)

        // Sections are tabs now: which one is open is visible at a glance, and nothing is
        // hidden behind a menu button.
        androidx.compose.material3.ScrollableTabRow(
            selectedTabIndex = SECTIONS.indexOfFirst { it.first == section }.coerceAtLeast(0),
            edgePadding = LocalSpacing.current.xs,
            containerColor = MaterialTheme.colorScheme.background
        ) {
            SECTIONS.forEach { (id, label) ->
                androidx.compose.material3.Tab(
                    selected = section == id,
                    onClick = { section = id },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge) }
                )
            }
        }

        if (section == "models") {
        SectionHeader("Models (free tier)")
        Text(
            "Default path: add one free API key below (Gemini, Groq, OpenRouter, DeepSeek). " +
                "The keyless trial providers (Kilo, GrexLabs) are off until you explicitly allow them.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
            title = "Block screenshots on secret screens",
            body = "On: no screenshot is taken while a password field is visible. Off: a screenshot may be sent when a password field is on screen. Banking, UPI and password-manager apps are never captured either way.",
            checked = prefs.strictPrivacy
        ) { prefs.strictPrivacy = it; refresh++ }

        Text(
            text = if (prefs.taskTokenBudget == 0) "Token budget: no limit" else "Token budget: ${prefs.taskTokenBudget} per task",
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = LocalSpacing.current.sm)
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
        )
        }

        GroupDivider()
        if (section == "calls") {
            SectionHeader("Call assistant")
            ToggleRow(
                title = "Call assistant",
                body = "Off by default. When on: announce an incoming call, show Answer / Decline buttons, and allow voice commands while a call is ringing. Missed-call reporting works separately for the report command.",
                checked = prefs.callAssistantEnabled,
                onChange = { on ->
                    prefs.callAssistantEnabled = on
                    if (!on) prefs.callAudioTakeover = false
                    refresh++
                }
            )
            ToggleRow(
                title = "Call audio takeover (speaker + mic)",
                body = "Separate explicit opt-in. Switches audio to speakerphone/in-call mode and mutes the ringtone while Anya announces, so the microphone can hear the call. Restores your audio settings afterwards. Only works while Call assistant is on.",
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
                focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { AppState.clearMessages() },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium
        ) {
            Text("Clear chat")
        }

        // Backup: settings + recipes, encrypted with a passphrase you choose. API keys
        // are never in the file.
        var backupPass by remember { mutableStateOf("") }
        var backupMessage by remember { mutableStateOf("") }
        val ctx = LocalContext.current
        val pickBackup = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                backupMessage = runCatching {
                    com.anyaagent.app.core.Backup.importFrom(ctx, uri, backupPass)
                }.getOrElse { "Import nahi hua: ${it.message ?: "file galat hai"}" }
                refresh++
            }
        }
        Text(
            text = "Backup (settings + recipes)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = LocalSpacing.current.md)
        )
        androidx.compose.material3.OutlinedTextField(
            value = backupPass,
            onValueChange = { backupPass = it },
            label = { Text("[ Passphrase — yaad rakhna ]") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                enabled = backupPass.length >= 4,
                onClick = {
                    backupMessage = runCatching {
                        val file = com.anyaagent.app.core.Backup.exportFile(ctx, backupPass)
                        com.anyaagent.app.core.Backup.share(ctx, file)
                        "Backup file bana di — share karke kahin bhi rakh lo."
                    }.getOrElse { "Backup nahi bana: ${it.message}" }
                }
            ) { Text("Backup banao") }
            TextButton(
                enabled = backupPass.length >= 4,
                onClick = { pickBackup.launch(arrayOf("*/*")) }
            ) { Text("Import karo") }
        }
        if (backupMessage.isNotEmpty()) {
            Text(
                text = backupMessage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Online voice: phone TTS is the default, these need a free key.
        }

        GroupDivider()
        if (section == "voice") {
        SectionHeader("Voice")
        Text(
            "Wake word (\"Hey Anya\") was removed together with the 350 MB sherpa-onnx model. " +
                "Speak with the mic button, the floating bubble or the Quick Settings tile. " +
                "Live call (phone button on Home) opens a call-style session with continuous listening, spoken replies, Mute and End call.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(LocalSpacing.current.sm))
        Text(
            "Speech recognition uses the phone's own recogniser: your phone locale first, then the other Indian language (en-IN / hi-IN) for Hinglish. No offline speech model is bundled — that keeps the app small instead of ~350 MB.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(LocalSpacing.current.sm))
        Text(
            "Call answering lives in the Call assistant section and is off by default. Voice answer needs Call assistant + Call audio takeover and works only while Anya's service is running — Android 14+ does not let a background app open the microphone.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    color = if (prefs.ttsProvider == id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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
                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                    unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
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
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Device care: MIUI / Vivo kill background apps unless these are set.
        }

        GroupDivider()
        if (section == "autoreply") {
            val arCtx = androidx.compose.ui.platform.LocalContext.current
            var newContact by remember { mutableStateOf("") }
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
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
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
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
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
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                "A model provider is available (enabled with key, or keyless trial allowed)" to router.hasAnyKey(),
            )
            rows.forEach { (label, ok) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = LocalSpacing.current.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (ok) "✓" else "✕",
                        color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.width(LocalSpacing.current.sm))
                    Text(
                        label,
                        color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                "Skills: " + com.anyaagent.app.core.Skills.count(doctorCtx) + " loaded (JSON files in the app's files/skills folder)",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(LocalSpacing.current.xs))
            Text(
                "Missing something? Permissions, Models, Voice and Behaviour sections have the switches.",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        GroupDivider()
        if (section == "about") {
            SectionHeader("About and GitHub")
            val aboutCtx = androidx.compose.ui.platform.LocalContext.current
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(Modifier.padding(LocalSpacing.current.md)) {
                    Text(
                        "AnyaAgent ${com.anyaagent.app.BuildConfig.VERSION_NAME}",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(LocalSpacing.current.xs))
                    Text(
                        "Open source, MIT licence. The code, issues and release notes are on GitHub.",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(LocalSpacing.current.sm))
                    Text(
                        "github.com/uzumaki926/turbo-spork",
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(LocalSpacing.current.sm))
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
                        shape = MaterialTheme.shapes.medium
                    ) { Text("Open on GitHub") }
                }
            }
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Text(
                "Privacy policy, permissions and the debug file are in the Permissions section.",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
            shape = MaterialTheme.shapes.medium
        ) {
            Text("Share debug file")
        }

        Text(
            text = "Keys are encrypted in the Android Keystore. The app never sends a key to its own server — every call goes straight to the provider.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = LocalSpacing.current.md, bottom = LocalSpacing.current.md)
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
    // Purani key ka model khaali ho to screen khulte hi ek free model chun lo.
    androidx.compose.runtime.LaunchedEffect(info.id, savedMask) {
        if (savedMask.isNotEmpty() && prefs.model(info.id).isBlank()) {
            val picked = router.autoPickModel(info.id)
            if (picked != null) modelText = picked
        }
    }
    val context = LocalContext.current
    var accountId by remember(info.id) { mutableStateOf(prefs.cloudflareAccountId) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LocalSpacing.current.sm)
    ) {
        Column(Modifier.padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = info.title,
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (savedMask.isNotEmpty()) "key: $savedMask" else info.hint,
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = if (savedMask.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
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

            androidx.compose.material3.TextField(
                value = keyText,
                onValueChange = { keyText = it },
                label = {
                    Text(
                        if (info.id == "kilo" || info.id == "grexlabs") "[ API key (optional) ]"
                        else "[ API key ]"
                    )
                },
                singleLine = true,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                    unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSpacing.current.sm)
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
                }) {
                    Text(
                        if (info.id == "kilo" || info.id == "grexlabs") "Details" else "Key lo",
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                TextButton(
                    onClick = {
                        secure.put(info.id, keyText)
                        keyText = ""
                        message = "Saved"
                        onChanged()
                        // Key ke saath model bhi khud chun lo — user ko model id likhna nahi padega.
                        scope.launch {
                            val picked = router.autoPickModel(info.id)
                            if (picked != null) {
                                modelText = picked
                                message = "Saved · model: $picked"
                            }
                        }
                    }
                ) { Text("Save key") }
                if (savedMask.isNotEmpty()) {
                    TextButton(onClick = {
                        secure.clear(info.id)
                        onChanged()
                    }) { Text("Hatao", color = MaterialTheme.colorScheme.error) }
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
                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                    unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Advanced: model id, model list. Normal use needs only the key — Anya picks
            // a model herself (key daalo, kaam shuru).
            var advanced by remember(info.id) { mutableStateOf(false) }
            TextButton(onClick = { advanced = !advanced }) {
                Text(if (advanced) "Advanced band karo" else "Advanced (model chuno)")
            }
            if (advanced) {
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
                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                    unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                    // OpenRouter lists 400+ models; the free ones are the ones
                                    // this app can actually use with a free key.
                                    models = if (info.id == "openrouter") list.filter { it.endsWith(":free") } else list
                                    if (list.isEmpty()) "no models found"
                                    else "${models.size} models" + if (info.id == "openrouter") " (free)" else ""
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            }
        }
    }
}@Composable
private fun ToggleRow(
    title: String,
    body: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LocalSpacing.current.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.padding(LocalSpacing.current.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = body,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(LocalSpacing.current.sm))
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onChange,
                modifier = Modifier.semantics { contentDescription = title }
            )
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
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp),
        modifier = Modifier.padding(top = LocalSpacing.current.lg, bottom = LocalSpacing.current.xs)
    )
}

@Composable
private fun GroupDivider() {
    androidx.compose.material3.HorizontalDivider(
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f),
        thickness = Dimens.divider,
        modifier = Modifier.padding(top = LocalSpacing.current.sm)
    )
}
