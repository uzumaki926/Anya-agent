package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.GlassButton
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = LocalSpacing.current.lg, vertical = LocalSpacing.current.md)
        ) {
            AnyaTopBar(
                title = "Privacy Policy",
                subtitle = "AnyaAgent · last updated 29 December 2026",
                onBack = onBack
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))

            Section("What this app does")
            Body("AnyaAgent is a phone agent. You say or type a task — the app reads the screen, taps, types and scrolls, and tells you when the work is done.")

            Section("Data that stays on your phone")
            Body("Chat history, task plans, task tabs, the call and message log, the search answer cache (6 hours), your About-you memory and API keys stay on your phone. API keys are encrypted with the Android Keystore (AES-GCM). There is no offline speech model: voice input uses Android's own speech recogniser (which may send audio to Google under Google's privacy policy), and replies use Android TTS or an online voice you choose.")
            Body("Call and message events are kept on the phone (last 40) for the report command. Nothing is uploaded.")

            Section("Data that leaves the phone")
            Body("When you give a task, the screen text (and a screenshot only when needed) plus your goal go to the AI provider you chose in Settings (Gemini, Groq, OpenRouter, DeepSeek, Cloudflare — and Kilo or GrexLabs only if you switch them on). If you save a Tavily key, your search question goes to Tavily; if no Tavily key is saved or Tavily fails, the search question may go to DuckDuckGo's keyless Instant Answer API. If you pick an online voice, the reply text goes to that provider.")
            Body("Those providers handle the data under their own privacy policies; AnyaAgent does not share it with anyone else.")

            Section("Keyless trial providers (off by default — explicit opt-in)")
            Body("Kilo AI Gateway and GrexLabs work without an API key, so they are disabled until you explicitly allow the keyless trial (checkbox in onboarding, the consent switch in Settings → Models, or switching an individual keyless provider on). Their free models may keep the prompts they receive (Kilo's free endpoints say: trial use only, do not send personal or confidential data). Anya still masks phone numbers, emails, card numbers, UPI ids and keys before anything is sent, but enable them only if you are comfortable with that.")
            Body("Your own API keys are used only for the provider you saved them for. Nothing is sent to a provider you have not enabled.")

            Section("Calls and audio (off by default)")
            Body("The Call assistant is off by default: notifications are not used to announce or answer calls, the ringtone is never muted, and nothing takes over audio. If you switch Call assistant on, Anya can announce a ringing call, show Answer / Decline buttons, and offer missed-call reporting. Call audio takeover is a second, separate opt-in: it temporarily switches the audio route to in-call/speaker mode and mutes the ringtone while Anya announces, then restores your previous audio mode and speaker setting. Voice answer also needs the microphone and only runs while Anya's service is active.")

            Section("Permissions — which and why")
            Body("Every permission is asked on the Permissions screen (Settings → Permissions) with its reason written next to it. You can refuse any of them and revoke them in Android Settings at any time.")
            Perm("Accessibility (Screen Control)", "To read the screen and tap, type and scroll. Without it the app cannot work. The screen is read only for the task you gave.")
            Perm("Display over other apps", "Show the floating Anya bubble.")
            Perm("Microphone", "Take commands by voice (hands-free).")
            Perm("Notifications", "Show the running task status, Stop / Mic off and the \"Did Anya do it right?\" question.")
            Perm("Notification access", "Read notifications locally; when Call assistant is on, announce an incoming call and ask whether to answer.")
            Perm("Contacts", "Turn a spoken name (\"call Satyam\") into a phone number, and a number into a name.")
            Perm("Phone / Answer calls", "When Call assistant is on, announce an incoming call and answer or reject it when you say so.")
            Perm("Call phone", "Place the call when you say \"Satyam ko call karo\".")
            Perm("Call log (read)", "Answer \"report\" — which calls came, were answered or missed.")
            Perm("SMS read", "Answer \"what message came?\" — Anya never sends SMS herself.")
            Perm("Photos and videos", "Attach a photo or video when you ask her to share one.")
            Perm("Bluetooth", "Use a Bluetooth headset microphone and speaker.")
            Perm("Ignore battery optimisation", "Finish a task in the background.")

            Section("Deleting your data")
            Body("Settings → Session → Clear chat deletes the chat history, and 'About you' can be cleared there or by saying 'sab bhool jao'. Settings → Permissions lets you revoke any permission. Uninstalling the app deletes everything: chat, memory, tabs, logs, cache and keys.")

            Section("Privacy contact")
            Body("AnyaAgent developer")

            Spacer(Modifier.height(LocalSpacing.current.md))
            if (consent) {
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    fillColor = AnyaSurface,
                    borderColor = if (agreed) AnyaMint.copy(alpha = 0.34f) else AnyaLine
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = LocalSpacing.current.xs, vertical = LocalSpacing.current.xs)
                    ) {
                        Checkbox(
                            checked = agreed,
                            onCheckedChange = { agreed = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = AnyaEmber,
                                uncheckedColor = AnyaTextFaint,
                                checkmarkColor = AnyaOnEmber
                            ),
                            modifier = Modifier.semantics {
                                contentDescription = "I have read the privacy policy and I agree"
                            }
                        )
                        Text(
                            text = "I have read the privacy policy and I agree",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AnyaText
                        )
                    }
                }
                Spacer(Modifier.height(LocalSpacing.current.sm))
                GlassButton(
                    onClick = onAccept,
                    enabled = agreed,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Continue") }
                )
            } else {
                GlassButton(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Back") }
                )
            }
            Spacer(Modifier.height(LocalSpacing.current.lg))
        }
    }
}

@Composable
private fun Section(title: String) {
    Row(
        modifier = Modifier.padding(top = LocalSpacing.current.lg, bottom = LocalSpacing.current.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .padding(end = LocalSpacing.current.sm)
                .height(18.dp)
                .width(3.dp)
                .background(AnyaEmber, RoundedCornerShape(50))
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = AnyaEmberBright,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = AnyaTextMuted,
        modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
    )
}

@Composable
private fun Perm(name: String, why: String) {
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LocalSpacing.current.xs),
        shape = RoundedCornerShape(14.dp),
        fillColor = AnyaSurface,
        borderColor = AnyaLine
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalSpacing.current.sm)
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                color = AnyaText,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = why,
                style = MaterialTheme.typography.bodySmall,
                color = AnyaTextMuted
            )
        }
    }
}
