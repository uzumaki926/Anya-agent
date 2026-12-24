package com.anyaagent.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Privacy policy + permission list, readable inside the app. Google Play asks every app to
 * show its privacy policy in the app itself, to describe each sensitive access, and to name
 * a privacy contact — this screen does all three.
 */
@Composable
fun PrivacyScreen(
    onBack: () -> Unit,
    consent: Boolean = false,
    onAccept: () -> Unit = {}
) {
    val scroll = rememberScrollState()
    var agreed by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Text(
            text = "Privacy Policy",
            style = MaterialTheme.typography.headlineSmall,
            color = AnyaInk
        )
        Text(
            text = "AnyaAgent · last updated 24 December 2026",
            style = MaterialTheme.typography.labelSmall,
            color = AnyaMuted,
            modifier = Modifier.padding(top = 2.dp, bottom = 14.dp)
        )

        Section("What this app does")
        Body("AnyaAgent is a phone agent. You say or type a task — the app reads the screen, taps, types and scrolls, and tells you when the work is done.")

        Section("Data that stays on your phone")
        Body("Chat history, task plans, task tabs, the call and message log, the search answer cache (6 hours), your optional About-you line and API keys stay on your phone. API keys are encrypted with the Android Keystore (AES-GCM). The offline speech model is downloaded once and runs on the phone — no audio is uploaded.")
        Body("Call and message events are kept on the phone (last 40) for the report command. Nothing is uploaded.")

        Section("Data that leaves the phone")
        Body("When you give a task, the screen text (and a screenshot only when needed) plus your goal go to the AI provider you chose in Settings. If you save a Tavily key, your search question goes to Tavily. If you pick an online voice, the reply text goes to that provider.")
        Body("That provider handles the data under its own privacy policy; AnyaAgent does not share it with anyone else.")

        Section("Permissions — which and why")
        Perm("Accessibility (Screen Control)", "To read the screen and tap, type and scroll. Without it the app cannot work. The screen is read only for the task you gave.")
        Perm("Display over other apps", "Show the floating Anya bubble.")
        Perm("Microphone", "Take commands by voice (hands-free).")
        Perm("Notifications", "Show the running task status.")
        Perm("Notification access", "Read notifications locally; nothing leaves the phone.")
        Perm("Contacts", "Turn a spoken name (\"call Satyam\") into a phone number.")
        Perm("Phone / Answer calls", "Announce an incoming call and answer or reject it when you say so.")
        Perm("SMS read", "Answer \"what message came?\"")
        Perm("Bluetooth", "Use a Bluetooth headset microphone and speaker.")
        Perm("Ignore battery optimisation", "Finish a task in the background.")

        Section("Deleting your data")
        Body("Settings → Session → Clear chat deletes the chat history. Settings → Permissions lets you revoke any permission. Uninstalling the app deletes everything: chat, memory, tabs, logs, cache, keys and the speech model.")

        Section("Privacy contact")
        Body("AnyaAgent developer")

        Spacer(Modifier.height(18.dp))
        if (consent) {
            androidx.compose.foundation.layout.Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                androidx.compose.material3.Checkbox(
                    checked = agreed,
                    onCheckedChange = { agreed = it }
                )
                Text(
                    text = "I have read the privacy policy and I agree",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AnyaInk
                )
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onAccept,
                enabled = agreed,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Continue") }
        } else {
            Button(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Back") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Section(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = AnyaAccent,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = AnyaInk,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
private fun Perm(name: String, why: String) {
    Text(
        text = name,
        style = MaterialTheme.typography.bodyMedium,
        color = AnyaInk,
        fontWeight = FontWeight.SemiBold
    )
    Text(
        text = why,
        style = MaterialTheme.typography.bodySmall,
        color = AnyaMuted,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

