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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.AnyaStatus

@Composable
fun OnboardingScreen(
    hasKey: Boolean,
    accessibilityOn: Boolean,
    overlayOn: Boolean,
    micOn: Boolean,
    notifOn: Boolean,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onAskMic: () -> Unit,
    onAskNotif: () -> Unit,
    onOpenKeys: () -> Unit,
    onFinish: () -> Unit
) {
    // No key gate: the app opens without one, the key can be added any time later.
    val ready = accessibilityOn
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AnyaBg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        AnyaAvatar(
            status = AnyaStatus.IDLE,
            size = 132.dp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            text = "I am Anya",
            style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
            color = AnyaInk,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
        )
        Text(
            text = "I live on your phone. Tell me what to do — I read the screen and tap, type and scroll myself. Runs on free-tier APIs.",
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = AnyaMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 18.dp)
        )

        StepCard(
            number = 1,
            title = "API key (optional)",
            body = "You can add it later too. Gemini, Groq and OpenRouter free tiers work.",
            done = hasKey,
            actionLabel = if (hasKey) "Badlo" else "Key daalo",
            onAction = onOpenKeys
        )
        StepCard(
            number = 2,
            title = "Screen Control permission",
            body = "Without it I cannot see or touch the screen. Turn AnyaAgent on in Android settings.",
            done = accessibilityOn,
            actionLabel = if (accessibilityOn) "On hai" else "Settings kholo",
            onAction = onOpenAccessibility
        )
        StepCard(
            number = 3,
            title = "Floating Anya",
            body = "A small face over other apps — tap it and speak. Optional.",
            done = overlayOn,
            actionLabel = if (overlayOn) "On hai" else "Allow karo",
            onAction = onOpenOverlay
        )
        StepCard(
            number = 4,
            title = "Microphone",
            body = "So you can give commands by voice.",
            done = micOn,
            actionLabel = if (micOn) "On hai" else "Allow karo",
            onAction = onAskMic
        )
        StepCard(
            number = 5,
            title = "Notifications",
            body = "So I can report progress and the Stop button is always visible.",
            done = notifOn,
            actionLabel = if (notifOn) "On hai" else "Allow karo",
            onAction = onAskNotif
        )

        Spacer(Modifier.height(18.dp))
        Button(
            onClick = onFinish,
            enabled = ready,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(26.dp)
        ) {
            Text(if (ready) "Shuru karo" else "Pehle key aur Screen Control chahiye")
        }
        Text(
            text = "Privacy: password fields, banking/UPI apps and OTPs never reach the model.",
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = AnyaMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 24.dp)
        )
    }
}

@Composable
private fun StepCard(
    number: Int,
    title: String,
    body: String,
    done: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = AnyaSurface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (done) "✓" else "$number",
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = if (done) AnyaAccent else AnyaMuted
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = AnyaInk,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onAction) {
                    Text(actionLabel, color = if (done) AnyaAccent else AnyaAccentSoft)
                }
            }
            Text(
                text = body,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = AnyaMuted
            )
        }
    }
}

