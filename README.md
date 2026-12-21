# Turbo Spork (SporkAgent) v2

Privacy-first, **zero-ads / zero-tracking / zero-backend** autonomous Android screen & voice agent (Android 11–16, `minSdk = 30`, `compileSdk = 36`, `targetSdk = 35`).

## What's New in v2

- **Dynamic Model Discovery & Cross-Provider Failover (`ModelRouter.kt`):**
  - Supports **6 providers**: **Google Gemini**, **Groq**, **OpenRouter**, **Mistral AI**, **Cerebras**, and **Custom OpenAI-Compatible HTTPS**.
  - Discovers active models from each provider's live `/models` endpoint, caches locally with configurable **6–24h TTL** (default 12h), and auto-ranks vision/fast/free-tier models.
  - Skips missing keys without crashing; handles `404` (next model immediately), `429` (cooldown countdown + failover), `401/403` (provider cooldown + failover), and `5xx`/timeouts seamlessly mid-task.
  - User-ordered priority chain with a **Live Provider Health & Cooldown Strip** on Home & API screens.
- **API Key Isolation & Leak Prevention (`SecretRedactor.kt` + `KeystoreManager.kt`):**
  - AES-256-GCM hardware-backed Keystore encryption; `FLAG_SECURE` enabled on `ApiKeySettingsScreen` (blocks screenshots & Recents previews).
  - Strict per-provider isolation — Provider A's key is never sent to Provider B's URL.
  - Strips saved keys, `?key=`, `Bearer`, `x-goog-api-key`, and provider-prefixed tokens from logs, errors, and snackbars.
- **Bluetooth-First Audio Routing (`VoiceManager.kt` + `TtsManager.kt`):**
  - Built for phones with broken internal mic/speaker!
  - API 31+ `TYPE_BLE_HEADSET` / `TYPE_BLUETOOTH_SCO` via `setCommunicationDevice()` + `OnCommunicationDeviceChangedListener` with settle delay; API 30 guarded SCO fallback; dynamic `AudioAttributes` for BT A2DP/SCO TTS + Devanagari `hi-IN` auto-switch.
  - Includes **BT Audio Diagnostics Card** + **"Test BT Mic & Speak"** button, **Continuous Listen** vs **Push-to-Talk** (overlay mic bubble), and leak-free `release()`.
- **Multi-Strategy Smart Keyboard Engine (`TypingEngine.kt`):**
  - Understands Roman Hinglish & Devanagari Hindi commands (e.g. `"YouTube par jaake Arijit Singh ke naye gaane search karo"` -> `"Arijit Singh ke naye gaane"`) and strips filler words before typing.
  - Pipeline: focus/click -> `ACTION_SET_TEXT` -> `EXTRA_IS_SENSITIVE` clipboard `ACTION_PASTE` (auto-cleared after ~900ms) -> `ACTION_IME_ENTER` / Search/Send button fallback.
  - Blocks auto-typing into password, OTP, and banking fields.
- **Safety, Shortcuts & Run Log:**
  - **Dry-Run / Action Preview Gate** before destructive actions (`Pay`, `Send`, `Delete`, `Uninstall`, `Transfer`).
  - **Screen-Region Tap Guard** (~260ms glowing indicator dot before `dispatchGesture`).
  - **Offline Zero-API Shortcuts**: `Stop`, `Pause`, `Volume up/down`, `Wi-Fi settings`, `Bluetooth settings`, `Time kya hua?`, `Kiska message aya?`, `Test BT`, `Go home`, `Go back`.
  - **Compact local Run Log** (last 20 redacted entries).

## Download & Install

Pre-built APKs are published automatically on GitHub Releases:
- **Releases:** [`latest-apk`](https://github.com/uzumaki926/turbo-spork/releases/tag/latest-apk)
  - `SporkAgent-release.apk` (signed in GitHub Actions via repo secrets — no keystore or `signingConfigs` in Gradle/repo!)
  - `SporkAgent-debug.apk` (debug APK for sideloading/testing)

On Android 13–16 sideloaded APKs: **App Info -> 3-dot menu -> Allow restricted settings** before enabling Accessibility / Notification Access.

## Security Guarantees

- `android:allowBackup="false"` + backup exclusion rules.
- `usesCleartextTraffic="false"` + strict HTTPS endpoint validation.
- Zero `signingConfigs`, zero `keystore.properties`, zero committed `.jks` files in the repository.
- On-device `PrivacySanitizer` + `SecretRedactor` + `AppBlocklist` execute before any data leaves the device.
