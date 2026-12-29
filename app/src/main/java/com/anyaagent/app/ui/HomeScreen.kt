package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassChip
import com.anyaagent.app.ui.components.GlassCard
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextButton
import com.anyaagent.app.ui.theme.*
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.LinearGradient
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.ChatMessage
import com.anyaagent.app.core.Presets

@Composable
fun HomeScreen(
    onSend: (String) -> Unit,
    onListen: () -> Unit,
    onConfirm: () -> Unit,
    onCancelPending: () -> Unit,
    onLiveCall: () -> Unit = {}
) {
    val status by AppState.status.collectAsStateWithLifecycle()
    val caption by AppState.caption.collectAsStateWithLifecycle()

    // Right after a task: did it work? Yes saves a recipe, no asks what went wrong.
    val feedback by AppState.feedback.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val recipes = remember { com.anyaagent.app.core.RecipeStore(ctx) }
    var askWhy by remember { mutableStateOf(false) }
    val online = rememberOnline()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current

    if (feedback != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                AppState.clearFeedback()
                askWhy = false
            },
            title = {
                Text(if (askWhy) "Kya galat hua?" else "Kaam ho gaya?")
            },
            text = {
                if (!askWhy) {
                    Text("Anya did \"${feedback!!.goal.take(60)}\". Did it work?")
                } else {
                    Column {
                        listOf(
                            "Galat app khula",
                            "Galat button daba",
                            "Samajh nahi aaya",
                            "Aadha kaam hua"
                        ).forEach { reason ->
                            androidx.compose.material3.TextButton(onClick = {
                                recipes.save(feedback!!.goal, feedback!!.actions, ok = false, note = reason, plan = feedback!!.plan)
                                AppState.clearFeedback()
                                askWhy = false
                            }) { Text(reason) }
                        }
                    }
                }
            },
            confirmButton = {
                if (!askWhy) {
                    androidx.compose.material3.TextButton(onClick = {
                        recipes.save(feedback!!.goal, feedback!!.actions, ok = true, plan = feedback!!.plan)
                        AppState.clearFeedback()
                    }) { Text("Yes") }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    if (!askWhy) {
                        askWhy = true
                    } else {
                        AppState.clearFeedback()
                        askWhy = false
                    }
                }) { Text(if (askWhy) "Chhodo" else "Nahi") }
            }
        )
    }
    val messages by AppState.messages.collectAsStateWithLifecycle()
    val pending by AppState.pending.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF050607),
                        Color(0xFF0A0C0E),
                        Color(0xFF050607)
                    ),
                    start = androidx.compose.ui.geometry.Offset(0f, 0f),
                    end = androidx.compose.ui.geometry.Offset(0f, 1400f)
                )
            )
            .imePadding()
    ) {
        AnyaTopBar(title = "Anya", subtitle = statusWord(status))
        if (status == AnyaStatus.THINKING || status == AnyaStatus.ACTING) {
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalSpacing.current.md),
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (!online) {
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalSpacing.current.md),
                shape = MaterialTheme.shapes.medium,
                fillColor = Color(0xFFEF4444).copy(alpha = 0.15f),
                borderColor = Color(0xFFEF4444).copy(alpha = 0.4f)
            ) {
                Text(
                    text = "Internet band hai — Anya tab tak jawab nahi de sakti.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFF87171),
                    modifier = Modifier.padding(LocalSpacing.current.sm)
                )
            }
        }

        // Short screens get a smaller avatar so the chat still has room.
        val shortScreen = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 640
        AnyaAvatar(
            status = status,
            size = if (shortScreen) Dimens.avatarSmall else Dimens.avatarLarge,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = LocalSpacing.current.xs)
        )

        Text(
            text = caption.ifBlank { statusHint(status) },
            style = MaterialTheme.typography.bodyMedium,
            color = if (status == AnyaStatus.ERROR) Color(0xFFF87171) else GlassMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs)
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = LocalSpacing.current.md),
            verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)
        ) {
            if (messages.isEmpty()) {
                item {
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        fillColor = GlassFill.copy(alpha = 0.3f),
                        borderEnabled = false
                    ) {
                        Text(
                            text = "Speak or type — for example \"Open WhatsApp and message Riya that I am 10 minutes late\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GlassMuted,
                            modifier = Modifier.padding(top = LocalSpacing.current.md)
                        )
                    }
                }
            }
            items(messages) { message -> MessageBubble(message) }
        }

        if (pending != null) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = if (animationsEnabled(ctx)) GlassMotion.medium() else androidx.compose.animation.core.tween(0))
                    .padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs)
            ) {
                Column(Modifier.padding(LocalSpacing.current.sm)) {
                    Text(
                        text = "Next step: ${pending!!.action.describe()}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GlassText
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalSpacing.current.sm),
                        horizontalArrangement = Arrangement.End
                    ) {
                        GlassTextButton(
                            onClick = onCancelPending,
                            label = { Text("Nahi", color = GlassMuted) }
                        )
                        Spacer(Modifier.width(LocalSpacing.current.sm))
                        GlassButton(
                            onClick = {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                onConfirm()
                            },
                            primary = true,
                            label = { Text("Yes, go ahead") }
                        )
                    }
                }
            }
        }

        // Quick commands — one tap sends the command the router already knows.
        androidx.compose.foundation.lazy.LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = LocalSpacing.current.sm
            ),
            horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)
        ) {
            items(Presets.all) { preset ->
                GlassChip(
                    selected = false,
                    onClick = { onSend(preset.command) },
                    label = { Text(preset.label, style = MaterialTheme.typography.labelLarge) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalSpacing.current.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask Anya…", color = GlassPlaceholder) },
                shape = MaterialTheme.shapes.extraLarge,
                maxLines = 4,
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = GlassFill.copy(alpha = 0.6f),
                    unfocusedContainerColor = GlassFill.copy(alpha = 0.45f),
                    focusedIndicatorColor = GlassBorderFocused,
                    unfocusedIndicatorColor = GlassBorder,
                    cursorColor = GlassTeal40
                ),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = GlassText),
                placeholderStyle = MaterialTheme.typography.bodyMedium.copy(color = GlassPlaceholder)
            )
            Spacer(Modifier.width(LocalSpacing.current.sm))
            IconButton(
                onClick = onListen,
                modifier = Modifier
                    .size(Dimens.touchTarget)
                    .background(GlassFill.copy(alpha = 0.6f), MaterialTheme.shapes.extraLarge)
                    .border(1.dp, GlassBorder, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_mic
                    ),
                    contentDescription = "Speak",
                    tint = GlassTeal40
                )
            }
            Spacer(Modifier.width(LocalSpacing.current.xs))
            IconButton(
                onClick = onLiveCall,
                modifier = Modifier
                    .size(Dimens.touchTarget)
                    .background(GlassFill.copy(alpha = 0.6f), MaterialTheme.shapes.extraLarge)
                    .border(1.dp, GlassBorder, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_call
                    ),
                    contentDescription = "Live call",
                    tint = GlassViolet40
                )
            }
            Spacer(Modifier.width(LocalSpacing.current.xs))
            IconButton(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        input = ""
                        onSend(text)
                    }
                },
                modifier = Modifier
                    .size(Dimens.touchTarget)
                    .background(GlassTeal40, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    imageVector = Icons.Default.Send,
                    contentDescription = "Send",
                    tint = Color(0xFF000000)
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val fromUser = message.fromUser
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start
    ) {
        GlassSurface(
            modifier = Modifier.fillMaxWidth(0.88f),
            shape = MaterialTheme.shapes.large,
            fillColor = when {
                fromUser -> GlassTeal40.copy(alpha = 0.12f)
                message.error -> Color(0xFFEF4444).copy(alpha = 0.12f)
                else -> GlassFill.copy(alpha = 0.5f)
            },
            borderColor = when {
                fromUser -> GlassBorderFocused.copy(alpha = 0.5f)
                message.error -> Color(0xFFEF4444).copy(alpha = 0.5f)
                else -> GlassBorder.copy(alpha = 0.3f)
            },
            borderEnabled = true
        ) {
            Box(Modifier.padding(horizontal = LocalSpacing.current.sm, vertical = LocalSpacing.current.sm)) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (message.error) Color(0xFFF87171) else GlassText
                )
            }
        }
    }
}

private fun statusWord(status: AnyaStatus): String = when (status) {
    AnyaStatus.IDLE -> "ready"
    AnyaStatus.LISTENING -> "sun rahi hoon"
    AnyaStatus.THINKING -> "soch rahi hoon"
    AnyaStatus.ACTING -> "kaam kar rahi hoon"
    AnyaStatus.SPEAKING -> "bol rahi hoon"
    AnyaStatus.ERROR -> "dikkat"
}

private fun statusHint(status: AnyaStatus): String = when (status) {
    AnyaStatus.IDLE -> "Main yahin hoon. Bolo kya karna hai."
    AnyaStatus.LISTENING -> "Sun rahi hoon…"
    AnyaStatus.THINKING -> "Screen dekh rahi hoon…"
    AnyaStatus.ACTING -> "Chal rahi hoon…"
    AnyaStatus.SPEAKING -> "Bata rahi hoon…"
    AnyaStatus.ERROR -> "Kuch theek nahi chala."
}

/**
 * True while the phone has a working internet connection. The banner on Home shows the
 * offline state, so the user knows why Anya is not answering instead of waiting.
 */
@Composable
private fun rememberOnline(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var online by remember { mutableStateOf(isOnline(ctx)) }
    androidx.compose.runtime.DisposableEffect(ctx) {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { online = true }
            override fun onLost(network: android.net.Network) { online = isOnline(ctx) }
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                capabilities: android.net.NetworkCapabilities
            ) { online = capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
    return online
}

private fun isOnline(ctx: android.content.Context): Boolean {
    val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
