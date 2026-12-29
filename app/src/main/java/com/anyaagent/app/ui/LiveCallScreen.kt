package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassOutlinedButton
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextButton
import com.anyaagent.app.ui.components.GlassTextField
import com.anyaagent.app.ui.theme.*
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Call-style live voice: glass frosted surface, teal glow avatar, smooth status
 * transitions. Same features — Mute, End call, text input, pending confirm — only
 * visuals changed to glass animation style.
 */
@Composable
fun LiveCallScreen(
    onEnd: () -> Unit,
    onMute: () -> Unit,
    onSendText: (String) -> Unit = {},
    onConfirm: () -> Unit = {},
    onCancelPending: () -> Unit = {}
) {
    val status by AppState.status.collectAsStateWithLifecycle()
    val caption by AppState.caption.collectAsStateWithLifecycle()
    val messages by AppState.messages.collectAsStateWithLifecycle()
    val pending by AppState.pending.collectAsStateWithLifecycle()
    val muted by AppState.callMuted.collectAsStateWithLifecycle()
    val startedAt by AppState.callStartedAt.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current

    var elapsedSec by remember { mutableStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsedSec = if (startedAt > 0L) {
                ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
            } else 0L
            delay(1000L)
        }
    }
    val timer = String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)

    var draft by remember { mutableStateOf("") }
    val recent = messages.takeLast(4)

    // Glass background gradient — deep dark to slightly lighter at bottom
    val bgBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF050607),
                Color(0xFF0A0C0E),
                Color(0xFF050607)
            ),
            start = androidx.compose.ui.geometry.Offset(0f, 0f),
            end = androidx.compose.ui.geometry.Offset(0f, 1400f)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Live call",
                        style = MaterialTheme.typography.titleLarge,
                        color = GlassText,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                    Text(
                        text = if (muted) "Mic muted" else "Anya is on the line",
                        style = MaterialTheme.typography.bodySmall,
                        color = GlassMuted
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = timer,
                    style = MaterialTheme.typography.titleLarge,
                    color = GlassText,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
            }

            Spacer(Modifier.height(20.dp))
            AnyaAvatar(
                status = if (muted) AnyaStatus.IDLE else status,
                size = 140.dp,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .graphicsLayer { alpha = if (muted) 0.6f else 1f }
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = liveStatusText(status, muted),
                style = MaterialTheme.typography.titleMedium,
                color = GlassTeal40,
                textAlign = TextAlign.Center,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
            )
            if (caption.isNotBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = GlassMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            // Latest lines — glass transcript bubbles, scrollable
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
            ) {
                recent.forEach { message ->
                    GlassSurface(
                        modifier = Modifier
                            .fillMaxWidth(if (message.fromUser) 0.85f else 0.9f)
                            .align(if (message.fromUser) Alignment.End else Alignment.Start),
                        shape = RoundedCornerShape(16.dp),
                        fillColor = when {
                            message.fromUser -> GlassTeal40.copy(alpha = 0.14f)
                            message.error -> Color(0xFFEF4444).copy(alpha = 0.14f)
                            else -> GlassFill.copy(alpha = 0.45f)
                        },
                        borderColor = when {
                            message.fromUser -> GlassBorderFocused.copy(alpha = 0.5f)
                            message.error -> Color(0xFFEF4444).copy(alpha = 0.5f)
                            else -> GlassBorder.copy(alpha = 0.3f)
                        }
                    ) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (message.error) Color(0xFFF87171) else GlassText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            if (pending != null) {
                Spacer(Modifier.height(8.dp))
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    fillColor = GlassElevated,
                    borderColor = GlassBorderFocused.copy(alpha = 0.6f)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            text = "Next: ${pending!!.action.describe()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassText
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            GlassTextButton(
                                onClick = onCancelPending,
                                label = { Text("Nahi", color = GlassMuted) }
                            )
                            GlassButton(
                                onClick = onConfirm,
                                primary = true,
                                label = { Text("Haan") },
                                heightDp = 40.dp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Type instead…", color = GlassPlaceholder) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                GlassButton(
                    enabled = draft.isNotBlank(),
                    primary = true,
                    heightDp = 44.dp,
                    label = { Text("Send") },
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            draft = ""
                            onSendText(text)
                        }
                    }
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GlassOutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                        onMute()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    label = { Text(if (muted) "Unmute" else "Mute") }
                )
                GlassButton(
                    onClick = {
                        haptics.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                        onEnd()
                    },
                    primary = false,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    label = { Text("End call", color = Color(0xFFF87171)) }
                )
            }
        }
    }
}

private fun liveStatusText(status: AnyaStatus, muted: Boolean): String = when {
    muted -> "Mic muted — tap Unmute to talk"
    status == AnyaStatus.LISTENING -> "Listening…"
    status == AnyaStatus.THINKING -> "Thinking…"
    status == AnyaStatus.ACTING -> "Doing it…"
    status == AnyaStatus.SPEAKING -> "Speaking…"
    status == AnyaStatus.ERROR -> "Something went wrong"
    else -> "Connected — just speak"
}
