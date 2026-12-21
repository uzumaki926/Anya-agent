# SporkAgent (`turbo-spork`)

A **privacy-first, zero-ad, zero-tracking, BYOK Android Autonomous Screen & Voice Agent** built natively in Kotlin + Jetpack Compose (Material 3) for **Android 11–16** (`minSdk = 30`, `compileSdk = 36`, `targetSdk = 35`).

Works without root across **Vivo / iQOO, Xiaomi / Redmi / POCO, Realme / Oppo / OnePlus, Tecno / Infinix / itel, Samsung, Motorola, Pixel**, and other Android 11+ phones.

## Download APK

The latest verified APK is automatically built by GitHub Actions and published to:
- **GitHub Releases:** `https://github.com/uzumaki926/turbo-spork/releases/tag/latest-apk` (`SporkAgent-debug.apk`)
- **GitHub Actions Artifacts:** Actions tab → latest green run → `SporkAgent-debug-apk`

### Installing on Android 13–16 (Vivo / Redmi / Realme / Oppo / Tecno / Samsung)
1. Download and install `SporkAgent-debug.apk`.
2. Open **SporkAgent** → **Setup** tab.
3. If Android shows **"Restricted setting"** when enabling Accessibility or Notification Access:
   - Tap **Open App Info** → top-right **3-dot menu** → **Allow restricted settings** → return and enable the service.
4. Tap **Autostart / Battery** in Setup to apply OEM-specific background settings for your phone brand.

---

## Architecture & Module Map

```text
app/src/main/java/com/turbospork/agent/
├── SporkAgentApp.kt                        # On-device singleton container (no analytics/telemetry)
├── MainActivity.kt                         # Edge-to-edge Material 3 UI, navigation & permission launchers
├── data/
│   ├── security/
│   │   ├── KeystoreManager.kt              # Android Keystore AES-256-GCM key encryption & local prefs
│   │   ├── AppBlocklist.kt                 # UPI/banking/auth/chat/system-security blocklists & safety keywords
│   │   └── PrivacySanitizer.kt             # On-device regex, node & JPEG bitmap redaction engine
│   └── api/
│       ├── LlmModels.kt                    # Provider configs, JSON action schema & result types
│       ├── ActionParser.kt                 # Strict JSON validator, <think>/fence stripper & coord clamping
│       ├── LlmClient.kt                    # HTTPS-only OkHttp client, system prompt & 429 exponential backoff
│       ├── GeminiProvider.kt               # Google Gemini v1beta REST client (x-goog-api-key header)
│       ├── GroqProvider.kt                 # Groq OpenAI-compatible vision/text client
│       └── OpenAICompatProvider.kt         # OpenRouter / custom HTTPS OpenAI-compatible client
├── service/
│   ├── agent/
│   │   ├── AgentState.kt                   # Immutable status & confirmation state machine
│   │   ├── AgentController.kt              # Fast-path commands, max-step loop, RPM pacing & safety gates
│   │   ├── AgentForegroundService.kt       # Android 14/15/16 FGS (specialUse|mediaProjection|microphone)
│   │   └── AgentQuickSettingsTileService.kt# Notification-shade Quick Settings toggle tile
│   ├── accessibility/
│   │   └── ScreenControlAccessibilityService.kt # Compact UI tree, gestures, typing & API 30+ takeScreenshot
│   ├── media/
│   │   └── ScreenCaptureManager.kt         # Android 14+ MediaProjection + A11y screenshot fallback
│   ├── voice/
│   │   └── VoiceManager.kt                 # On-device SpeechRecognizer loop (HI/EN/Hinglish) + TTS
│   └── notification/
│       └── SmartNotificationListener.kt    # RAM-only notification cache (on-demand & sanitized)
└── ui/
    ├── theme/Theme.kt                      # High-contrast dark Material 3 palette
    ├── OemHelper.kt                        # Vivo/Redmi/Realme/Oppo/Tecno/Samsung battery & autostart intents
    ├── PermissionUtils.kt                  # Checks & Settings deep links for all 8 permissions
    ├── FloatingOverlayService.kt           # Draggable bubble, Emergency STOP pill, tap dot & confirm card
    ├── OnboardingScreen.kt                 # Step-by-step permissions & OEM setup checklist
    ├── HomeScreen.kt                       # Live agent status, emergency stop, typed/quick commands & log
    ├── PrivacySettingsScreen.kt            # Privacy toggles, live redaction tester & blocklist manager
    └── ApiKeySettingsScreen.kt             # BYOK provider/model config, rate limits, voice lang & ping test
```

## Privacy & Safety Guarantees

- `android:allowBackup="false"` + `backup_rules.xml` / `data_extraction_rules.xml` excluding all app data.
- `cleartextTrafficPermitted="false"` via `network_security_config.xml` — HTTPS only.
- API keys encrypted locally with **Android Keystore AES-256-GCM**; never logged or sent in query URLs.
- Default `STRICT_PRIVACY_MODE = ON` blocks WhatsApp, Telegram, Signal, SMS, UPI/banking apps (GPay, PhonePe, Paytm, BHIM, CRED, SBI, HDFC, ICICI, etc.), password managers, and System Settings security screens.
- Regex redaction masks OTPs (English & Hindi), phone numbers, UPI IDs, Luhn-checked card numbers, CVVs/PINs, Aadhaar, PAN, IFSC, bank accounts, balances, and API keys before leaving the device.
- Screenshot fallback draws black boxes over sensitive node bounds, scales to max `800px` wide, and compresses to JPEG quality `68%`.
- Multi-step loops are hard-capped (default `12`, max `15` steps) with mandatory user confirmation before tapping buttons matching destructive/payment keywords (`Pay`, `Send Money`, `Transfer`, `Delete`, `Uninstall`, `Factory Reset`, etc.).
- 1-tap **Emergency STOP** button on the floating bubble, persistent notification, and Home screen immediately halts any ongoing loop.

## Supported Free-Tier BYOK Providers

1. **Google Gemini** *(Default recommended)* — `gemini-2.5-flash` / `gemini-2.5-flash-lite` / `gemini-3.1-flash-lite`
2. **Groq** — `qwen/qwen3.8-27b` (vision + text) / `openai/gpt-oss-120b` / `openai/gpt-oss-20b`
3. **OpenRouter / Custom HTTPS** — `google/gemma-3-27b-it:free`, `openrouter/free`, or any custom OpenAI-compatible HTTPS endpoint

## Building Locally

Requires **JDK 17**, **Android SDK Platform 36**, **Build Tools 35.0.0**, and **Gradle 8.11.1**:

```bash
gradle testDebugUnitTest assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

## License

MIT License — see [LICENSE](LICENSE).
