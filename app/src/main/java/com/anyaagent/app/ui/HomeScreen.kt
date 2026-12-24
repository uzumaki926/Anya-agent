package com.anyaagent.app.ui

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
import androidx.compose.material.icons.filled.Settings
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
    onOpenSettings: () -> Unit,
    onSend: (String) -> Unit,
    onListen: () -> Unit,
    onConfirm: () -> Unit,
    onCancelPending: () -> Unit
) {
    val status by AppState.status.collectAsStateWithLifecycle()
    val caption by AppState.caption.collectAsStateWithLifecycle()

    // Right after a task: did it work? Yes saves a recipe, no asks what went wrong.
    val feedback by AppState.feedback.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val recipes = remember { com.anyaagent.app.core.RecipeStore(ctx) }
    var askWhy by remember { mutableStateOf(false) }

    if (feedback != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { },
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
            .background(AnyaBg)
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Anya",
                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
                color = AnyaInk
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusWord(status),
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = AnyaAccent
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = AnyaMuted)
            }
        }

        AnyaAvatar(
            status = status,
            size = 150.dp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 4.dp)
        )

        Text(
            text = caption.ifBlank { statusHint(status) },
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = if (status == AnyaStatus.ERROR) AnyaDanger else AnyaMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 6.dp)
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        text = "Speak or type — for example \"Open WhatsApp and message Riya that I am 10 minutes late\".",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = AnyaMuted,
                        modifier = Modifier.padding(top = 18.dp)
                    )
                }
            }
            items(messages) { message -> MessageBubble(message) }
        }

        if (pending != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = AnyaSurface)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        text = "Next step: ${pending!!.action.describe()}",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = AnyaInk
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onCancelPending) {
                            Text("Nahi", color = AnyaMuted)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = onConfirm) { Text("Yes, go ahead") }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask Anya…", color = AnyaMuted) },
                shape = RoundedCornerShape(24.dp),
                maxLines = 4
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onListen,
                modifier = Modifier
                    .size(48.dp)
                    .background(AnyaSurface, RoundedCornerShape(24.dp))
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_mic
                    ),
                    contentDescription = "Speak",
                    tint = AnyaAccent
                )
            }
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        input = ""
                        onSend(text)
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .background(AnyaAccent, RoundedCornerShape(24.dp))
            ) {
                Icon(
                    imageVector = Icons.Default.Send,
                    contentDescription = "Send",
                    tint = Color(0xFF04120E)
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
                fromUser -> AnyaAccent.copy(alpha = 0.16f)
                message.error -> AnyaDanger.copy(alpha = 0.14f)
                else -> AnyaSurface
            },
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (fromUser) 16.dp else 4.dp,
                bottomEnd = if (fromUser) 4.dp else 16.dp
            ),
            modifier = Modifier.fillMaxWidth(0.86f)
        ) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text(
                    text = message.text,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                    color = if (message.error) AnyaDanger else AnyaInk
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

