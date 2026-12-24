# AnyaAgent (v4.2)

> **Important Note — Experimental Project (No Guarantee)**
>
> AnyaAgent is an experimental phone automation assistant. It **does not guarantee**
> that every task will succeed, finish, or be performed accurately and reliably.
> Results depend heavily on the target app's UI, Android/OEM behavior, free-tier
> AI API limits, and model accuracy. Wrong taps, stuck steps, missed elements,
> Bluetooth mic issues, or failed tasks can happen. Keep an eye on the screen and
> double-check sensitive actions (messages, calls, posts, deletions, or payments).

AnyaAgent is an Android assistant that tries to tap through tasks for you. You
speak or type what you want — Anya reads the screen, chooses a next step and
attempts it: tap, swipe, scroll, type, open an app, go back. She responds out
loud and can appear as a small floating face.

It is an Android counterpart to a desktop "computer use" agent, designed to run
on **free-tier API keys**. There is no AnyaAgent server: your phone talks straight
to the model provider you pick.

## What it tries to do

- **Voice or text** — speak or type a task and watch each step as it runs.
- **Reads the screen** through Android's Accessibility API and performs gestures,
  so it can interact with many ordinary apps without app-specific integration
  (results vary by app layout and accessibility support).
- **Three free providers with failover** — Google Gemini (AI Studio), Groq and
  OpenRouter. When one hits a limit or error, it attempts to fall back to the next.
- **Tries to save quota** — simple commands (open an app, back, home, scroll,
  Wi-Fi/Bluetooth panel intents, time) are handled locally with no API call; each
  model step sends a compact screen list and asks for a short JSON action to keep
  token usage lower.
- **Says what it is doing** — a caption under the avatar, a notification, and a
  floating bubble you can tap from other apps.
- **Bluetooth headset attempt** — tries to connect SCO before starting speech
  recognition so the headset mic is preferred; actual behavior varies by Android
  version, OEM, and headset.
- **Best-effort multi-step flow** — aims to continue through normal steps (typing,
  opening apps, scrolling) without constant prompts. Actions involving money,
  sending a message to another person, deleting, or posting ask for confirmation
  first (depending on what the app/model recognizes). Do not rely solely on these
  prompts; always supervise important actions.
- **Stop button** — the notification includes a Stop button to interrupt a run.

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

## Build & Download

Download prebuilt APKs from [GitHub Releases](https://github.com/uzumaki926/turbo-spork/releases/tag/anyaagent-v4.2) (`AnyaAgent-v4.2-release.apk` or `AnyaAgent-v4.2-debug.apk`).

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease   # unsigned release build
```

Toolchain used here: Android Gradle Plugin 8.9.2, Gradle 8.11.1, Kotlin 2.1.21,
compileSdk 36, minSdk 30, targetSdk 35, JDK 17+.

Note: `gradle/wrapper/gradle-wrapper.jar` is not included in the repository;
GitHub Actions uses Gradle `8.11.1` directly via `gradle/actions/setup-gradle@v4`.
GitHub Actions runs unit tests, builds Debug & signed Release APKs, uploads them
as Artifacts, and publishes them to GitHub Releases — see `.github/workflows/build.yml`.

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

- **No guarantee of task completion:** AnyaAgent is experimental and will not
  succeed at every task or work consistently across all apps and workflows.
  Small UI changes, unexpected popups, or model mistakes can stop a run or
  cause wrong taps.
- Free tiers are small: a long task can use up a day's quota quickly. The settings
  screen shows how many requests you have made today per provider.
- Some apps draw their own custom screens (games, some banking apps, DRM video)
  and expose nothing readable to accessibility; Anya cannot act there.
- Android system dialogs (permission prompts, package installer, SystemUI) are
  not tapped by Anya — you need to handle those yourself.
- On Android 10+, apps cannot toggle Wi-Fi directly; Anya opens the system panel
  instead.
- The accessibility tree is not a screenshot: if a control has no text and no
  label, Anya may need a scroll or a retry — or may miss it. Turning on
  screenshots may help, at higher token cost.
- Voice recognition, Bluetooth SCO headset routing, and background execution vary
  across Android versions and OEMs.
- Model IDs change often. Use **Models laao** in Settings to fetch the current list
  from the provider instead of relying on a hard-coded name.

## Licence

MIT, see `LICENSE`.
