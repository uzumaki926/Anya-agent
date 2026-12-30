# AnyaAgent (v5.6)

Thank you so much for downloading, installing, testing, and starring this repository! ⭐ Your support and honest feedback help improve AnyaAgent.

---

> ### ⚠️ Important Warning — Read Before Installing
>
> - **Mobile only (Android):** This agent is built **only for Android mobile phones** (Android 8.0 / API 26+, all ABIs; screenshots need Android 11+). It is not made for desktop, web, or iOS.
> - **For testing only — safety is not yet verified:** This release is strictly for **testing**. Whether AnyaAgent is fully safe and reliable in everyday use is **not confirmed yet** and will depend on real-world user feedback.
> - **Tested on only one phone (Redmi Note 9):** So far, the developer has only built and checked AnyaAgent on a **Redmi Note 9**. Settings guides exist for MIUI/HyperOS, Funtouch/OriginOS, ColorOS/OxygenOS/Realme UI, One UI, MagicOS, EMUI/HarmonyOS, Transsion, Nothing OS, Motorola, Flyme and ASUS, but AnyaAgent has **NOT** been device-tested on those brands or custom Android systems yet.
> - **No guarantee & please stay cautious:** There is **no guarantee** that AnyaAgent will complete every task or work without mistakes. Wrong taps, stuck loops, missed buttons, failed actions, voice/Bluetooth issues, or unexpected behavior can happen.
> - **Sensitive permissions:** AnyaAgent uses Android's **Accessibility Service (`Screen Control`)** to read your screen and perform real taps, swipes, scrolls, and typing. It also declares permissions for microphone, notifications & notification access, contacts, SMS read, call log read, making/answering calls, Bluetooth, floating overlay, and ignoring battery optimizations.
> - **Note on automatic actions:** **Payments, UPI/banking and OTP/password/card secrets are hard-blocked**; ordinary requests such as messages, calls, app opens, links, sharing and scrolling run naturally without asking first. Always watch the screen carefully while Anya is running and use the notification **Stop** button whenever needed.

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
- **Screen control via Accessibility** — reads the screen tree (with optional bundled on-device ML Kit OCR that works without Play Services, and optional downscaled screenshots on Android 11+) and attempts real gestures: tap, tap-at coordinates, long-press, type, swipe, scroll, Enter, Back, Home, Recents. Typing tries `ACTION_SET_TEXT`, clipboard paste, and an optional Anya IME `commitText` fallback for WebView/Compose fields.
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
- **Voice commands & voice options** — speech input uses Android's on-device recogniser on API 31+ when available and the system recogniser otherwise (your phone locale first, then Indian English/Hindi for Hinglish; requests offline recognition when possible). Continuous listening keeps the mic open across turns, joins a sentence paused mid-way ("Riya ko WhatsApp par… message bhejo"), ignores Anya's own TTS echo, and lets you say "ruko / stop" to interrupt; silence no longer ends hands-free listening. Replies use Android TTS by default or optional online TTS (VoiceRSS, Google Cloud TTS, ElevenLabs) with locale fallback, and Anya attempts Bluetooth SCO headset routing. The old ~350 MB sherpa-onnx offline/wake-word model was removed; there is no bundled wake word. **Live call** (phone button on Home) opens a call-style continuous voice session with spoken replies, transcript, Mute and End call.
- **Call assistant (off by default) & notification access** — uses Notification Listener, call screening role & telephony state to read calls locally; one shared call coordinator de-duplicates ringing signals so a caller is announced once with the best name (contact name over raw number). The **Call assistant** is off by default: calls are not announced, the ringtone is not muted and nothing listens for voice commands. Turning it on enables caller announcements and Answer/Decline buttons; Settings → Call assistant shows a **setup checklist** (screening role, notification access, phone state, answer calls, contacts/call log, notifications, battery) with an Open button for each missing piece. Voice answer and audio takeover need the separate **speaker/audio takeover** opt-in, and your audio/ring settings are restored when the call ends. The separate **Live call** mode on Home is Anya talking with you, not a takeover of a real incoming call.
- **Token-saving by default** — the local router handles common commands without any API call, conversation history (capped and trimmed) is sent only when the sentence refers back to an earlier turn ("iska", "usi number", "aur …") or is a one-word reply, and tasks run under a configurable token budget.
- **Task tabs & recipe memory** — keeps the last 10 task tabs (running / done / not done) and stores successful task steps locally to reduce repeat AI calls.
- **Floating overlay & Quick Settings tile** — shows a floating Anya bubble, status captions, a notification with Stop/Mic controls, and a Quick Settings tile.
- **Dedicated Permissions screen** — quick shortcuts to Accessibility, Notification Access, App Permissions, Autostart / background settings (MIUI/HyperOS, Funtouch/OriginOS, ColorOS/OxygenOS/Realme UI, One UI, MagicOS, EMUI/HarmonyOS, Transsion, Nothing, Motorola, Flyme, ASUS + Android fallback), and Battery optimisation.
- **On-device privacy protections** — blocks sensitive packages (UPI/banking apps, wallets, authenticator/password managers, and system dialogs like Permission Controller / Package Installer / SystemUI; ordinary apps such as Settings, Amazon, Flipkart and Myntra stay usable), refuses payments/UPI/banking, masks password fields and OTP/password/card/secret outgoing text, masks patterns that look like OTPs/cards/UPI IDs/emails/phones, encrypts API keys via Android Keystore (`AES-GCM`), disables Android backups (`allowBackup="false"`), uses HTTPS only (`usesCleartextTraffic="false"`), and offers a masked shareable debug dump.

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

- Android 8.0 (API 26) or newer, any ABI (32-bit and 64-bit). Screenshot/vision and touch-pause features need Android 11+; on Android 8–10 Anya uses the accessibility tree and gestures.
- At least one API key from a supported provider (Z.ai, Google Gemini, Groq, Cloudflare Workers AI, OpenRouter, or custom)

### Compatibility matrix

| Area | Android 8–10 (API 26–29) | Android 11–12 (API 30–31) | Android 13–16 (API 33–36) |
|---|---|---|---|
| Screen tree + gestures | Yes | Yes | Yes |
| Screenshots / vision | Not available (tree only) | Yes | Yes |
| OCR | Not available (needs screenshots; tree only) | Bundled ML Kit (no Play Services needed) | Bundled ML Kit (no Play Services needed) |
| Voice input | System recogniser | On-device recogniser preferred | On-device recogniser preferred |
| Typing | SET_TEXT → clipboard → optional Anya IME | Same | Same |
| Tile listen token | Persisted single-use nonce | Persisted single-use nonce | Persisted single-use nonce |

OEM battery/autostart guide pages exist for Xiaomi/Redmi/POCO (MIUI/HyperOS), vivo/iQOO (Funtouch/OriginOS), Oppo/Realme/OnePlus (ColorOS/OxygenOS/Realme UI), Samsung One UI, Honor MagicOS, Huawei EMUI/HarmonyOS, Transsion (Tecno/Infinix/itel), Nothing OS, Motorola, Meizu Flyme and ASUS, with an Android system fallback. Device testing is still only on Redmi Note 9, so treat other ROMs as best-effort.

---

## Download & Build

### Download APK (Testing Build)

Built APKs (`versionName "5.6"` / `versionCode 12`) are produced by GitHub Actions (`.github/workflows/build.yml`) and uploaded as the **`AnyaAgent-v5.6-apks`** artifact on each run (Actions tab → latest "Build APK" run). Unit tests run as a blocking step before the APK build, and artifact names follow the `versionName` in `app/build.gradle.kts`.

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

- **Untested outside Redmi Note 9:** Aggressive background killing, Accessibility shutdowns, Bluetooth SCO quirks, and permission screens behave very differently on Funtouch OS, OriginOS, ColorOS, Realme UI, One UI, OxygenOS, HyperOS, etc. The OEM guide pages are best-effort and may change between ROM versions.
- **Not every app is readable:** Games, DRM video, some custom UIs, and blocked apps (banking/UPI/password managers/system dialogs) cannot be controlled by Anya.
- **Android 8–10 limitations:** No Accessibility screenshot API, so vision/Set-of-Mark screenshots and OCR of canvas-only screens are unavailable; Android 8–10 uses the accessibility tree and gestures only.
- **Free-tier API limits:** Long or multi-step tasks can exhaust daily/minute quotas quickly.
- **Voice:** Speech recognition prefers the on-device recogniser on Android 12+ when the ROM provides one and falls back to the system recogniser; replies use Android TTS or an optional online TTS provider; Bluetooth routing and language support vary across devices. No bundled wake-word model is included; use the mic button, floating bubble, Quick Settings tile or the call-style **Live call** screen.
- **Optional Anya IME:** The `commitText` typing fallback only works after you explicitly select "AnyaAgent" as a keyboard in Android settings; the app never switches keyboards automatically.
- **Model IDs change often:** Use **Models laao** in Settings to refresh the provider's current model list.

---

## Thank You

Once again, thank you for downloading, installing, testing AnyaAgent, and giving this repo a ⭐ star! Your feedback at **minatonaiiikaze@gmail.com** helps make future versions better and safer.

## Licence

MIT, see [`LICENSE`](LICENSE).
