package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.AnyaSectionLabel
import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassChip
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextButton
import com.anyaagent.app.ui.theme.*
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
        AlertDialog(
            containerColor = AnyaSurfaceRaised,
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
                            TextButton(onClick = {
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
                    TextButton(onClick = {
                        recipes.save(feedback!!.goal, feedback!!.actions, ok = true, plan = feedback!!.plan)
                        AppState.clearFeedback()
                    }) { Text("Yes") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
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

    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            AnyaTopBar(title = "Anya", subtitle = statusWord(status))
            if (status == AnyaStatus.THINKING || status == AnyaStatus.ACTING) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalSpacing.current.md)
                        .clip(RoundedCornerShape(50)),
                    color = AnyaEmber,
                    trackColor = AnyaSurfaceHigh
                )
            }

            if (!online) {
                GlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalSpacing.current.md, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    fillColor = AnyaErrorDeep,
                    borderColor = AnyaError.copy(alpha = 0.45f)
                ) {
                    Text(
                        text = "Internet band hai — Anya tab tak jawab nahi de sakti.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AnyaErrorBright,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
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
                    .padding(top = 2.dp)
            )

            Text(
                text = caption.ifBlank { statusHint(status) },
                style = MaterialTheme.typography.bodyMedium,
                color = if (status == AnyaStatus.ERROR) AnyaError else AnyaTextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalSpacing.current.md, vertical = 2.dp)
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        GlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            fillColor = AnyaSurfaceRaised.copy(alpha = 0.72f),
                            borderColor = AnyaLine
                        ) {
                            Column(Modifier.padding(18.dp)) {
                                AnyaSectionLabel("Try saying")
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Speak or type — for example \"Open WhatsApp and message Riya that I am 10 minutes late\".",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AnyaTextMuted
                                )
                            }
                        }
                    }
                }
                items(messages) { message -> MessageBubble(message) }
            }

            if (pending != null) {
                GlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = if (animationsEnabled(ctx)) Motion.medium()
                            else androidx.compose.animation.core.tween(0)
                        )
                        .padding(horizontal = LocalSpacing.current.md, vertical = 4.dp),
                    shape = RoundedCornerShape(18.dp),
                    fillColor = AnyaSurfaceRaised,
                    borderColor = AnyaEmber.copy(alpha = 0.40f)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = "Next step: ${pending!!.action.describe()}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AnyaText
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlassTextButton(
                                onClick = onCancelPending,
                                label = { Text("Nahi", color = AnyaTextMuted) }
                            )
                            Spacer(Modifier.width(6.dp))
                            GlassButton(
                                onClick = {
                                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                    onConfirm()
                                },
                                primary = true,
                                heightDp = 42.dp,
                                label = { Text("Yes, go ahead") }
                            )
                        }
                    }
                }
            }

            // Quick commands — one tap sends the command the router already knows.
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(Presets.all) { preset ->
                    GlassChip(
                        selected = false,
                        onClick = { onSend(preset.command) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelLarge) }
                    )
                }
            }

            // Input dock — one cohesive capsule holding the field and the three actions.
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(26.dp),
                fillColor = AnyaSurfaceRaised,
                borderColor = AnyaLineStrong
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Ask Anya…", color = AnyaTextFaint) },
                        shape = RoundedCornerShape(20.dp),
                        maxLines = 4,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            cursorColor = AnyaEmber,
                            focusedTextColor = AnyaText,
                            unfocusedTextColor = AnyaText,
                            focusedPlaceholderColor = AnyaTextFaint,
                            unfocusedPlaceholderColor = AnyaTextFaint
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = AnyaText)
                    )
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onListen,
                        modifier = Modifier
                            .size(44.dp)
                            .background(AnyaSurfaceHigh, CircleShape)
                            .border(1.dp, AnyaLine, CircleShape)
                    ) {
                        Icon(
                            painter = painterResource(com.anyaagent.app.R.drawable.ic_mic),
                            contentDescription = "Speak",
                            tint = AnyaEmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onLiveCall,
                        modifier = Modifier
                            .size(44.dp)
                            .background(AnyaIrisDeep.copy(alpha = 0.72f), CircleShape)
                            .border(1.dp, AnyaIris.copy(alpha = 0.35f), CircleShape)
                    ) {
                        Icon(
                            painter = painterResource(com.anyaagent.app.R.drawable.ic_call),
                            contentDescription = "Live call",
                            tint = AnyaIris,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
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
                            .size(44.dp)
                            .background(AnyaEmber, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "Send",
                            tint = AnyaOnEmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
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
        val shape = if (fromUser) {
            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)
        } else {
            RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 20.dp)
        }
        GlassSurface(
            modifier = Modifier.fillMaxWidth(0.88f),
            shape = shape,
            fillColor = when {
                fromUser -> AnyaEmber.copy(alpha = 0.16f)
                message.error -> AnyaError.copy(alpha = 0.14f)
                else -> AnyaSurfaceRaised.copy(alpha = 0.88f)
            },
            borderColor = when {
                fromUser -> AnyaEmber.copy(alpha = 0.42f)
                message.error -> AnyaError.copy(alpha = 0.45f)
                else -> AnyaLine
            },
            borderEnabled = true
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (message.error) AnyaErrorBright else AnyaText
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
