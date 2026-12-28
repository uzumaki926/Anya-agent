# AnyaAgent (v5.1)

Thank you so much for downloading, installing, testing, and starring this repository! ⭐ Your support and honest feedback help improve AnyaAgent.

---

> ### ⚠️ Important Warning — Read Before Installing
>
> - **Mobile only (Android):** This agent is built **only for Android mobile phones** (Android 11 / API 30+, **64-bit `arm64-v8a` only**). It is not made for desktop, web, or iOS.
> - **For testing only — safety is not yet verified:** This release is strictly for **testing**. Whether AnyaAgent is fully safe and reliable in everyday use is **not confirmed yet** and will depend on real-world user feedback.
> - **Tested on only one phone (Redmi Note 9):** So far, the developer has only built and checked AnyaAgent on a **Redmi Note 9**. It has **NOT** been tested on other phone brands or custom Android systems — including **Funtouch OS, OriginOS, One UI, ColorOS, OxygenOS, Realme UI, HyperOS, Nothing OS, stock Android**, and others.
> - **No guarantee & please stay cautious:** There is **no guarantee** that AnyaAgent will complete every task or work without mistakes. Wrong taps, stuck loops, missed buttons, failed actions, voice/Bluetooth issues, or unexpected behavior can happen.
> - **Sensitive permissions:** AnyaAgent uses Android's **Accessibility Service (`Screen Control`)** to read your screen and perform real taps, swipes, scrolls, and typing. It also declares permissions for microphone, notifications & notification access, contacts, SMS read, call log read, making/answering calls, Bluetooth, floating overlay, and ignoring battery optimizations.
> - **Note on automatic actions:** Payment steps require your tap on the approve button, but **messages, calls, app opens, and scrolling can run without asking first**. Always watch the screen carefully while Anya is running and use the notification **Stop** button whenever needed.

---

## Feedback & Bug Reports

If you notice **any mistake, bug, crash, wrong tap, or unexpected behavior** in the app, please email:

📧 **minatonaiiikaze@gmail.com**

Please include these details in your email so the issue can be understood and fixed:
1. **The problem / mistake** you ran into (and what command you gave Anya)
2. **Phone brand and model** (company name & device)
3. **Software / OS skin & version** (for example: Funtouch OS, OriginOS, MIUI / HyperOS, One UI, ColorOS, OxygenOS, Realme UI, Pixel / stock Android, etc.)

---

## What AnyaAgent Tries To Do

*(These are the features present in the current code. Because this is a testing build, not every feature is guaranteed to work smoothly on every app, phone, or Android version.)*

- **Voice or text control** — speak or type a task; Anya tries to read the screen and act step by step.
- **Screen control via Accessibility** — reads the screen tree (with optional OCR via Play Services ML Kit and optional downscaled screenshots) and attempts real gestures: tap, tap-at coordinates, long-press, type, swipe, scroll, Enter, Back, Home, Recents.
- **Fast local commands (no AI API call needed)** — attempts to handle common actions directly on the phone:
  - Open apps, camera, or settings sections
  - Set alarms and timers
  - Volume up/down, media controls, flashlight (torch)
  - Check current time and battery level
  - Back, Home, Recents, and scrolling
  - Open Wi-Fi / Bluetooth system panels & device connect intents
  - Launch web search, YouTube search, or Google Maps navigation
  - Place a call or start a message (using Contacts lookup)
  - Call/message `report` (local call log & SMS summary) and `tasks` (list recent task tabs)
- **Multi-provider AI failover (bring your own API key)** — the default path is one free key-based provider: **Google Gemini (AI Studio)**, **Groq**, **OpenRouter**, **DeepSeek**, or **Cloudflare Workers AI**, plus any custom OpenAI-compatible URL. Optional keyless trials (**Kilo AI Gateway**, **GrexLabs**) stay **off by default** until you explicitly opt in in Settings → Models. If one provider hits a rate limit or error, it attempts to fall back to the next.
- **Optional web search answers (Tavily + keyless fallback)** — if you add a Tavily key in Settings → Search, Anya answers factual questions via Tavily. With no Tavily key (or if Tavily fails), it can use DuckDuckGo's keyless Instant Answer API. Answers are cached locally for 6 hours.
- **Voice commands & voice options** — speech input uses Android's own system recogniser (your phone locale first, then Indian English/Hindi for Hinglish). Replies use Android TTS by default or optional online TTS (VoiceRSS, Google Cloud TTS, ElevenLabs) with locale fallback, and Anya attempts Bluetooth SCO headset routing. The old ~350 MB sherpa-onnx offline/wake-word model was removed; there is no bundled wake word or offline speech model.
- **Call assistant (off by default) & notification access** — uses Notification Listener & TelecomManager to read notifications locally. The **Call assistant** is off by default: calls are not announced, the ringtone is not muted and nothing listens for voice commands. Turning it on enables caller announcements and Answer/Decline buttons; voice answer and audio takeover need the separate **speaker/audio takeover** opt-in, and your audio/ring settings are restored when the call ends.
- **Task tabs & recipe memory** — keeps the last 10 task tabs (running / done / not done) and stores successful task steps locally to reduce repeat AI calls.
- **Floating overlay & Quick Settings tile** — shows a floating Anya bubble, status captions, a notification with Stop/Mic controls, and a Quick Settings tile.
- **Dedicated Permissions screen** — quick shortcuts to Accessibility, Notification Access, App Permissions, Autostart / background settings (MIUI & Vivo shortcuts + fallback), and Battery optimisation.
- **On-device privacy protections** — blocks sensitive packages (UPI/banking apps, Amazon/Flipkart payment apps, authenticator/password managers, and Android system dialogs like Permission Controller / Package Installer / SystemUI), masks password fields and patterns that look like OTPs/cards/UPI IDs/emails/phones, encrypts API keys via Android Keystore (`AES-GCM`), disables Android backups (`allowBackup="false"`), uses HTTPS only (`usesCleartextTraffic="false"`), and offers a masked shareable debug dump.

---

## Permissions Used

| Permission | Purpose |
|---|---|
| Accessibility Service (`Screen Control`) | Read screen content and perform taps, typing, swipes, and scrolls during tasks |
| Notification Access | Read notifications locally; when Call assistant is on, announce incoming calls and ask whether to answer |
| Microphone (`RECORD_AUDIO`) | Take voice commands |
| Contacts (`READ_CONTACTS`) | Match spoken names to phone numbers |
| SMS (`READ_SMS`) | Answer local "what message came?" queries |
| Call Log (`READ_CALL_LOG`) | Answer local call/message `report` queries |
| Phone (`CALL_PHONE`, `READ_PHONE_STATE`, `ANSWER_PHONE_CALLS`) | Place calls, detect incoming calls, and answer/reject calls |
| Bluetooth (`BLUETOOTH` / `BLUETOOTH_CONNECT`) | Attempt to use Bluetooth headset mic & speaker |
| Display over other apps (`SYSTEM_ALERT_WINDOW`) | Show the floating Anya bubble |
| Notifications (`POST_NOTIFICATIONS`) | Show running status, Stop button, and prompts |
| Foreground Service (`microphone`, `specialUse`) | Keep listening / running tasks in the background |
| Ignore Battery Optimisations | Reduce Android killing the background service / Accessibility |
| Internet / Network State | Talk to your chosen AI provider, optional Tavily/TTS, or fetch a link you share |

You can review or revoke permissions anytime from Android Settings or inside AnyaAgent (**Settings → Permissions**). See [`docs/privacy-policy.md`](docs/privacy-policy.md) for the full privacy policy.

---

## Requirements

- Android 11 (API 30) or newer, **64-bit `arm64-v8a` phone**
- At least one API key from a supported provider (Z.ai, Google Gemini, Groq, Cloudflare Workers AI, OpenRouter, or custom)

---

## Download & Build

### Download APK (Testing Build)

Built APKs (`versionName "5.1"` / `versionCode 7`) are produced by GitHub Actions (`.github/workflows/build.yml`) and uploaded as the **`AnyaAgent-v5.1-apks`** artifact on each run (Actions tab → latest "Build APK" run). Unit tests run as a blocking step before the APK build, and artifact names follow the `versionName` in `app/build.gradle.kts`.

### Build From Source

No prebuilt AAR or model download is needed. Build with Gradle `8.11.1` (JDK 17, Android SDK platform 36 + build-tools 35.0.0):

```bash
gradle :app:testDebugUnitTest  # unit + Robolectric UI tests
gradle :app:assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
gradle :app:assembleRelease    # unsigned release build
```

If you prefer the wrapper, generate the wrapper jar once with Gradle 8.11.1 (`gradle wrapper --gradle-version 8.11.1`); CI uses `gradle/actions/setup-gradle` instead.

GitHub Actions (`.github/workflows/build.yml`) runs the unit tests as a blocking step, then builds Debug & signed Release APKs, verifies every APK with `aapt2`/`apksigner`, and uploads them as workflow artifacts.

---

## Credits

- **Developer & Agent Direction (command dene wale):** **uzumaki**

---

## Known Limitations

- **Untested outside Redmi Note 9:** Aggressive background killing, Accessibility shutdowns, Bluetooth SCO quirks, and permission screens behave very differently on Funtouch OS, OriginOS, ColorOS, Realme UI, One UI, OxygenOS, HyperOS, etc.
- **Not every app is readable:** Games, DRM video, some custom UIs, and blocked apps (banking/UPI/password managers/system dialogs) cannot be controlled by Anya.
- **Free-tier API limits:** Long or multi-step tasks can exhaust daily/minute quotas quickly.
- **Voice:** Speech recognition uses Android's system recogniser and replies use Android TTS or an optional online TTS provider; Bluetooth routing and language support vary across devices. No offline speech or wake-word model is bundled.
- **Model IDs change often:** Use **Models laao** in Settings to refresh the provider's current model list.

---

## Thank You

Once again, thank you for downloading, installing, testing AnyaAgent, and giving this repo a ⭐ star! Your feedback at **minatonaiiikaze@gmail.com** helps make future versions better and safer.

## Licence

MIT, see [`LICENSE`](LICENSE).
