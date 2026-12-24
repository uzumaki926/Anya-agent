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
    onBack: () -> Unit,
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
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = AnyaInk)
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
                        "permissions" to "Permissions"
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
            title = "Ask before money or messages",
            body = "Off by default: Anya finishes the task on her own. On: she asks before paying, messaging, deleting or posting.",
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
            title = "Strict privacy",
            body = "Full block on banking, UPI, passwords and OTPs.",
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
        ToggleRow(
            title = "Hey Anya (wake word)",
            body = if (com.anyaagent.app.voice.WakeWord.isReady(voiceCtx))
                "Say \"Hey Anya\" to start listening. Model ready. Keeps the mic open — battery."
            else
                "Needs a 17 MB model. Turning it on downloads it once. Keeps the mic open — battery.",
            checked = prefs.wakeWordEnabled,
            onChange = { on ->
                prefs.wakeWordEnabled = on
                if (on && !com.anyaagent.app.voice.WakeWord.isReady(voiceCtx)) {
                    android.widget.Toast.makeText(voiceCtx, "Downloading wake word model…", android.widget.Toast.LENGTH_SHORT).show()
                    Thread {
                        val ok = com.anyaagent.app.voice.WakeWord.download(voiceCtx) { }
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                voiceCtx,
                                if (ok) "Hey Anya model ready — say \"Hey Anya\"" else "Wake word download failed",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }.start()
                }
                refresh++
            }
        )
        TextButton(onClick = {
            android.widget.Toast.makeText(voiceCtx, "Downloading offline voice model…", android.widget.Toast.LENGTH_SHORT).show()
            Thread {
                val ok = com.anyaagent.app.voice.OfflineAsr.download(voiceCtx) { pct ->
                    if (pct % 25 == 0) android.util.Log.d("AnyaAsr", "model $pct%")
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(
                        voiceCtx,
                        if (ok) "Offline voice model ready" else "Download failed",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }.start()
        }) { Text(if (com.anyaagent.app.voice.OfflineAsr.isReady(voiceCtx)) "Offline voice model: ready" else "Download offline voice model (305 MB)") }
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
                placeholder = { Text(router.provider(info.id)?.defaultModel ?: "") },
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

