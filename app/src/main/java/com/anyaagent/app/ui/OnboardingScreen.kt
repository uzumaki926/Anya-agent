package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.components.GlassTextButton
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    onFinish: () -> Unit,
    keylessConsent: Boolean = false,
    onKeylessConsent: (Boolean) -> Unit = {}
) {
    var keylessOn by remember { mutableStateOf(keylessConsent) }
    // No key gate: the app opens without one, the key can be added any time later.
    val ready = accessibilityOn

    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalSpacing.current.lg, vertical = LocalSpacing.current.lg)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(10.dp)
                    .background(AnyaEmber, CircleShape)
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            AnyaAvatar(
                status = AnyaStatus.IDLE,
                size = Dimens.avatarSmall,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
            Text(
                text = "I am Anya",
                style = MaterialTheme.typography.headlineMedium,
                color = AnyaText,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSpacing.current.md)
            )
            Text(
                text = "I live on your phone. Tell me what to do — I read the screen and tap, type and scroll myself. Runs on free-tier APIs.",
                style = MaterialTheme.typography.bodyMedium,
                color = AnyaTextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSpacing.current.xs, bottom = LocalSpacing.current.lg)
            )

            StepCard(
                number = 1,
                title = "Add a free model key",
                body = "Default path: one free API key (Gemini, Groq, OpenRouter, DeepSeek). Keyless trial providers (Kilo / GrexLabs) are off unless you explicitly allow them below or in Settings → Models.",
                done = hasKey || keylessOn,
                actionLabel = if (hasKey) "Models" else "Models kholo",
                onAction = onOpenKeys
            )
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalSpacing.current.xs),
                shape = RoundedCornerShape(16.dp),
                fillColor = AnyaSurface,
                borderColor = AnyaLine
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = LocalSpacing.current.sm,
                        vertical = LocalSpacing.current.xs
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = keylessOn,
                        onCheckedChange = {
                            keylessOn = it
                            onKeylessConsent(it)
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = AnyaEmber,
                            uncheckedColor = AnyaTextFaint,
                            checkmarkColor = AnyaOnEmber
                        ),
                        modifier = Modifier.semantics {
                            contentDescription = "Allow keyless trial (Kilo / GrexLabs)"
                        }
                    )
                    Text(
                        text = "Allow keyless trial (Kilo / GrexLabs) — free endpoints may keep prompts",
                        style = MaterialTheme.typography.labelSmall,
                        color = AnyaTextMuted
                    )
                }
            }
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

            Spacer(Modifier.height(LocalSpacing.current.md))
            GlassButton(
                onClick = onFinish,
                enabled = ready,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimens.ctaHeight),
                label = { Text(if (ready) "Shuru karo" else "Pehle Screen Control on karo") }
            )
            Text(
                text = "Privacy: password fields, banking/UPI apps and OTPs never reach the model.",
                style = MaterialTheme.typography.labelSmall,
                color = AnyaTextFaint,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSpacing.current.sm, bottom = LocalSpacing.current.lg)
            )
        }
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
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LocalSpacing.current.xs),
        shape = RoundedCornerShape(18.dp),
        fillColor = AnyaSurface,
        borderColor = if (done) AnyaMint.copy(alpha = 0.32f) else AnyaLine
    ) {
        Column(Modifier.fillMaxWidth().padding(LocalSpacing.current.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(
                            if (done) AnyaMint.copy(alpha = 0.16f) else AnyaEmber.copy(alpha = 0.14f),
                            CircleShape
                        )
                        .border(
                            1.dp,
                            if (done) AnyaMint.copy(alpha = 0.45f) else AnyaEmber.copy(alpha = 0.40f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (done) "✓" else "$number",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (done) AnyaMint else AnyaEmberBright
                    )
                }
                Spacer(Modifier.width(LocalSpacing.current.sm))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = AnyaText,
                    modifier = Modifier.weight(1f)
                )
                GlassTextButton(
                    onClick = onAction,
                    label = {
                        Text(
                            actionLabel,
                            color = if (done) AnyaMint else AnyaEmberBright
                        )
                    }
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = AnyaTextMuted,
                modifier = Modifier.padding(top = LocalSpacing.current.xs)
            )
        }
    }
}
