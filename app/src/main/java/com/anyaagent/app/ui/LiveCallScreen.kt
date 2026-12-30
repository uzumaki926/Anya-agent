package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.AnyaPillTag
import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassOutlinedButton
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextButton
import com.anyaagent.app.ui.components.GlassTextField
import com.anyaagent.app.ui.theme.*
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Live voice session — a focused call-style screen with the orb avatar, timer,
 * live status capsule, recent transcript, pending confirmation, text fallback
 * and Mute / End call controls. Same behaviour as before; Aurora visuals only.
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

    val stageColor = when {
        muted -> AnyaTextMuted
        status == AnyaStatus.LISTENING -> AnyaMint
        status == AnyaStatus.THINKING -> AnyaIris
        status == AnyaStatus.ACTING -> AnyaEmber
        status == AnyaStatus.SPEAKING -> AnyaEmberBright
        status == AnyaStatus.ERROR -> AnyaError
        else -> AnyaEmber
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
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
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Live call",
                        style = MaterialTheme.typography.titleLarge,
                        color = AnyaText,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (muted) "Mic muted" else "Anya is on the line",
                        style = MaterialTheme.typography.bodySmall,
                        color = AnyaTextMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .background(AnyaSurfaceRaised, RoundedCornerShape(50))
                        .border(1.dp, AnyaLine, RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = timer,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        color = AnyaEmberBright,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            AnyaAvatar(
                status = if (muted) AnyaStatus.IDLE else status,
                size = 152.dp,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .graphicsLayer { alpha = if (muted) 0.55f else 1f }
            )
            Spacer(Modifier.height(10.dp))

            AnyaPillTag(
                text = liveStatusText(status, muted),
                color = stageColor
            )
            if (caption.isNotBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = AnyaTextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, start = 12.dp, end = 12.dp)
                )
            }

            Spacer(Modifier.height(14.dp))

            // Latest lines — Aurora transcript bubbles anchored to the bottom.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
            ) {
                recent.forEach { message ->
                    val fromUser = message.fromUser
                    val shape = if (fromUser) {
                        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 6.dp, bottomStart = 18.dp)
                    } else {
                        RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
                    }
                    GlassSurface(
                        modifier = Modifier
                            .fillMaxWidth(if (message.fromUser) 0.85f else 0.9f)
                            .align(if (message.fromUser) Alignment.End else Alignment.Start),
                        shape = shape,
                        fillColor = when {
                            fromUser -> AnyaEmber.copy(alpha = 0.16f)
                            message.error -> AnyaError.copy(alpha = 0.14f)
                            else -> AnyaSurfaceRaised.copy(alpha = 0.86f)
                        },
                        borderColor = when {
                            fromUser -> AnyaEmber.copy(alpha = 0.42f)
                            message.error -> AnyaError.copy(alpha = 0.45f)
                            else -> AnyaLine
                        }
                    ) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (message.error) AnyaErrorBright else AnyaText,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            if (pending != null) {
                Spacer(Modifier.height(8.dp))
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    fillColor = AnyaSurfaceRaised,
                    borderColor = AnyaEmber.copy(alpha = 0.40f)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = "Next: ${pending!!.action.describe()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = AnyaText
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlassTextButton(
                                onClick = onCancelPending,
                                label = { Text("Nahi", color = AnyaTextMuted) }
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
                    label = { Text("Type instead…", color = AnyaTextFaint) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                GlassButton(
                    enabled = draft.isNotBlank(),
                    primary = true,
                    heightDp = 46.dp,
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
                        .height(54.dp),
                    label = { Text(if (muted) "Unmute" else "Mute") }
                )
                GlassButton(
                    onClick = {
                        haptics.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                        onEnd()
                    },
                    primary = true,
                    containerColor = AnyaError,
                    contentColor = AnyaOnError,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    label = { Text("End call") }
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
