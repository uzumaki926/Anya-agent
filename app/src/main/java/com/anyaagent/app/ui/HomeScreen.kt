package com.anyaagent.app.ui

import com.anyaagent.app.ui.theme.*
import androidx.compose.animation.animateContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.ChatMessage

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
            .background(MaterialTheme.colorScheme.background)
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
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalSpacing.current.md)
            ) {
                Text(
                    text = "Internet band hai — Anya tab tak jawab nahi de sakti.",
                    style = MaterialTheme.typography.bodySmall,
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
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = if (status == AnyaStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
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
                    Text(
                        text = "Speak or type — for example \"Open WhatsApp and message Riya that I am 10 minutes late\".",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = LocalSpacing.current.md)
                    )
                }
            }
            items(messages) { message -> MessageBubble(message) }
        }

        if (pending != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = if (animationsEnabled(ctx)) Motion.medium() else androidx.compose.animation.core.tween(0))
                    .padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(Modifier.padding(LocalSpacing.current.sm)) {
                    Text(
                        text = "Next step: ${pending!!.action.describe()}",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalSpacing.current.sm),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onCancelPending) {
                            Text("Nahi", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(LocalSpacing.current.sm))
                        Button(onClick = {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            onConfirm()
                        }) { Text("Yes, go ahead") }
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
            items(com.anyaagent.app.core.Presets.all) { preset ->
                androidx.compose.material3.FilterChip(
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
                placeholder = { Text("Ask Anya…", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                shape = MaterialTheme.shapes.extraLarge,
                maxLines = 4
            )
            Spacer(Modifier.width(LocalSpacing.current.sm))
            IconButton(
                onClick = onListen,
                modifier = Modifier
                    .size(Dimens.touchTarget)
                    .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_mic
                    ),
                    contentDescription = "Speak",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(LocalSpacing.current.xs))
            IconButton(
                onClick = onLiveCall,
                modifier = Modifier
                    .size(Dimens.touchTarget)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_call
                    ),
                    contentDescription = "Live call",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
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
                    .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraLarge)
            ) {
                Icon(
                    imageVector = Icons.Default.Send,
                    contentDescription = "Send",
                    tint = MaterialTheme.colorScheme.onPrimary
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
        Surface(
            color = when {
                fromUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                message.error -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                else -> MaterialTheme.colorScheme.surfaceContainer
            },
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(0.86f)
        ) {
            Box(Modifier.padding(horizontal = LocalSpacing.current.sm, vertical = LocalSpacing.current.sm)) {
                Text(
                    text = message.text,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                    color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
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
