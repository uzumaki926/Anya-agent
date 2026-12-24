# AnyaAgent

AnyaAgent is a phone assistant that does the tapping for you. You speak or type
what you want — Anya looks at the screen, decides the next step and performs it:
tap, swipe, scroll, type, open an app, go back. She answers out loud and lives on
your screen as a small floating face.

It is the Android counterpart of a desktop "computer use" agent, built to run on
**free-tier API keys**. There is no AnyaAgent server: your phone talks straight to
the model provider you pick.

## What it does

- **Voice or text** — say a task, watch it happen step by step.
- **Reads the screen** through Android's Accessibility API and acts with real
  gestures, so it works in ordinary apps without any integration.
- **Three free providers with failover** — Google Gemini (AI Studio), Groq and
  OpenRouter. If one hits its free-tier limit, the next one takes over.
- **Thrifty with quota** — small commands (open an app, back, home, scroll, the
  time) are answered on the phone with no API call at all; each step sends a
  compact screen list and asks for a short JSON action, so a task costs far fewer
  tokens than a chat-style agent.
- **Says what it is doing** — a caption under the avatar, a notification, and a
  floating bubble you can tap from any app.
- **Bluetooth headsets work** — the headset is connected (SCO) *before* the
  recogniser starts, so the headset microphone is the one that listens, not the
  phone's.
- **She finishes the goal** — one task, no interruptions: typing, opening apps,
  scrolling and playing something need no permission, and if the model tries to
  ask a question mid-task she decides it herself. Only money, sending a message to
  another person, deleting and posting ask first, and that prompt appears in the
  floating panel next to her face, so the app never has to be opened.
- **Stops on its own terms** — before sending a message, opening a link or paying,
  she asks you first. The notification always has a Stop button.

## Privacy

Everything sensitive is stopped on the phone, before any network call:

- Banking, UPI, wallet and password-manager apps are **blocked**: Anya refuses to
  act inside them.
- Password fields are never read; their text becomes `••••`.
- Text that looks like an OTP, card number, UPI id, e-mail or phone number is
  masked before it goes into a prompt.
- Screenshots are optional (off by default), downscaled, and never written to disk.
- API keys are encrypted with a key held in the Android Keystore.
- Chat history stays in the app's private storage and can be cleared from Settings.

## Requirements

- Android 11 (API 30) or newer.
- One free API key:
  - Gemini — <https://aistudio.google.com/apikey>
  - Groq — <https://console.groq.com/keys>
  - OpenRouter — <https://openrouter.ai/keys>

## Build

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease   # unsigned release build
```

Toolchain used here: Android Gradle Plugin 8.9.2, Gradle 8.11.1, Kotlin 2.1.21,
compileSdk 36, minSdk 30, targetSdk 35, JDK 17+.

GitHub Actions builds an APK on every push — see
`.github/workflows/build.yml` and download it from the run's Artifacts.

## First run

1. Open the app, paste one API key.
2. Allow **Screen Control** (accessibility), **Mic**, **Notifications** and, if you
   want the floating face, **Display over other apps**.
3. Talk to Anya, or type a task.

## Layout

```
app/src/main/java/com/anyaagent/app/
├── MainActivity.kt              onboarding, home and settings host
├── AnyaApp.kt                   channels + shared singletons
├── agent/                       the loop: prompt, actions, redaction
│   ├── AgentController.kt       look → decide → act, bounded to 12 steps
│   ├── AgentAction.kt           action model + JSON parser
│   ├── Prompts.kt               Anya's system prompt
│   ├── Redactor.kt              blocked apps and masking
│   └── ScreenSnapshot.kt        screen model
├── llm/                         providers and failover
│   ├── GeminiProvider.kt
│   ├── OpenAiCompatProvider.kt  Groq, OpenRouter, custom
│   └── ModelRouter.kt
├── service/
│   ├── ScreenAgentService.kt    accessibility: read + gestures + screenshot
│   ├── AgentForegroundService.kt task runner and mic
│   ├── OverlayService.kt        floating Anya
│   └── AnyaTileService.kt       quick settings tile
├── ui/                          Compose screens and the animated avatar
├── voice/                       speech recognition and text to speech
└── core/                        settings, encrypted keys, chat log, shared state
```

## Limitations

- Free tiers are small: a long task can use up a day's quota quickly. The settings
  screen shows how many requests you have made today per provider.
- Some apps draw their own custom screens (games, some banking apps, DRM video)
  and expose nothing readable to accessibility; Anya cannot act there.
- The accessibility tree is not a screenshot: if a control has no text and no
  label, Anya may need a scroll or a retry to find it. Turning on screenshots helps.
- Model IDs change often. Use **Models laao** in Settings to fetch the current list
  from the provider instead of relying on a hard-coded name.

## Licence

MIT, see `LICENSE`.
