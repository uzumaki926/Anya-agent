# AnyaAgent 5.0 — Android 8 → 16 compatibility

Target: `minSdk 26` (Android 8.0) · `compileSdk 36` · `targetSdk 36` (Android 16). Screenshot/vision features need Android 11+ and degrade gracefully to the accessibility tree on Android 8–10.

## What was fixed for each Android version

| Android | API | Change that affects Anya | 5.0 fix |
|---|---|---|---|
| 8–10 | 26–29 | No Accessibility `takeScreenshot`; legacy external storage | Tree-only screen reading/gestures; OCR is unavailable without screenshots; API 29+ uses MediaStore, API 26–28 uses direct public Downloads/Pictures with legacy storage permission; screenshots return null instead of crashing |
| 11 | 30 | Scoped storage; no `TYPE_TOUCH_INTERACTION_START`; direct `/Download` reads blocked | MediaStore `_ID` + content URI streams for photo/video/APK sharing; click-event fallback for "user touched screen → pause"; `WindowMetrics` for display bounds |
| 12 | 31 | `BLUETOOTH_CONNECT` runtime permission; background FGS start restrictions | Bluetooth permission asked only on API 31+; safe FGS start helper reports blocked launches instead of crashing; overlay documented as the reliable background-launch exemption |
| 13 | 33 | `READ_MEDIA_IMAGES`/`VIDEO` replace `READ_EXTERNAL_STORAGE`; `POST_NOTIFICATIONS` | Permissions screen and mic prompt gate these by API level |
| 14 | 34 | Explicit FGS type + `FOREGROUND_SERVICE_MICROPHONE`; mic-type FGS from background can be refused | `startAsForeground` tries `microphone|specialUse`, then falls back to `specialUse` (and type 0 on API 11–13) so the service never dies silently |
| 15 | 35 | Edge-to-edge enforced; SAW apps can start FGS from background only with a visible overlay; background activity launches restricted | `enableEdgeToEdge()` + Scaffold insets; `FLAG_LAYOUT_NO_LIMITS` removed from overlay; no background `ACTION_REQUEST_ENABLE` dialog; safe activity-launch fallbacks |
| 16 | 36 | Edge-to-edge opt-out removed; predictive back default; 16 KB page requirement; `accessibilityDataSensitive` views | `targetSdk 36`, `enableOnBackInvokedCallback="true"`, Compose `BackHandler`; no app-specific native libraries, and the one tiny AndroidX `.so` is 16 KB-aligned so the app is 16 KB-page compatible; accessibility tree naturally respects sensitive-view flags |

## Cross-version reliability fixes

- **Every source/resource file in the v7.2 dump was repeated** (2× for app sources and root files, 3× for the CI workflow — duplicate imports, classes and XML roots meant the project could not compile). 5.0 is deduplicated.
- Foreground-service type fallback on Android 14+, and `stop()` uses `startService` so Stop works from the notification, overlay and Back button even on Android 16.
- Quick Settings tile uses `unlockAndRun` while locked and falls back to opening `MainActivity` with a short-lived, single-use nonce persisted in app-private preferences when Android refuses a background FGS start (known Android 14/15 tile regression). The nonce survives process death, rejects forged/expired/replayed intents, and shows a visible error if validation fails.
- `OverlayService` stops itself if the overlay window cannot be added, so Android 15+ never sees a SAW app claiming an exemption without a visible window.
- `GestureResultCallback` now confirms gesture completion before distinguishing a user touch from Anya's own gesture.
- `HardwareBuffer` is always closed on screenshot success or failure; intermediate bitmaps are recycled.
- `AccessibilityNodeInfo` children are recycled during UI traversal to avoid native memory growth on long tasks.
- `accessibility_service_config.xml` now subscribes to `typeViewScrolled`, `typeViewTextChanged`, `typeViewClicked`, `typeViewLongClicked` so event-driven settling and the Android 11 touch-pause fallback actually receive events.
- Undeclared `SEND_SMS` permission request removed (Anya opens the SMS/WhatsApp compose screen; she never sends SMS herself).
- WhatsApp share no longer hardcodes `com.whatsapp`; falls back to the system share chooser (works with WhatsApp Business and other apps).
- **Voice/headset:** `BluetoothAudio` detects LE Audio (`TYPE_BLE_HEADSET`) on API 31+ and avoids starting classic SCO for those buds; `VoiceListener` resets error/recovery streaks after a successful utterance so hands-free mode never dies permanently; voice input prefers `createOnDeviceSpeechRecognizer` on API 31+ when the ROM provides it, requests offline recognition, and falls back to the system `SpeechRecognizer` (sherpa-onnx and the wake word were removed, so the app no longer ships the 350 MB model bundle). The call-style **Live call** screen runs on the same foreground voice service with continuous listening, spoken replies, Mute and End call, and works without OEM-specific components.
- `AnyaNotificationListener` unregisters its call-state listener and receiver in `onDestroy` and unmutes the ringtone if stopped mid-call.
- `RateLimiter` and `ModelRouter` use thread-safe maps and non-blocking rate-limit waits, so overlapping requests cannot corrupt free-tier quota accounting.
- `PermissionsScreen` refreshes rows when the permission dialog closes and opens overlay settings for this specific app package.
- Build prerequisites: JDK 17 and Android SDK platform 36 + build-tools 35.0.0. CI uses `gradle/actions/setup-gradle` with system Gradle 8.11.1; the wrapper scripts exist, but generate `gradle/wrapper/gradle-wrapper.jar` once with `gradle wrapper --gradle-version 8.11.1` if you want to run `./gradlew` locally. There is no AAR or model to download.

## Platform limits that cannot be bypassed without root

- **Secure lock screen**: Android blocks Accessibility on PIN/pattern/password locks. Anya wakes the screen only when there is no secure lock.
- **While-in-use microphone**: on Android 12+, background voice listening needs RECORD_AUDIO granted while in use; some OEM battery settings also kill background mic access.
- **System dialogs & sensitive views**: Android 14+ `accessibilityDataSensitive` views and Android's permission/package-installer dialogs are not read or tapped by design.
- **16 KB pages**: the app ships no app-specific `.so` libraries (sherpa-onnx was removed). The only bundled native file is AndroidX's ~10 KB `libandroidx.graphics.path.so`; its ELF load segments are 16 KB-aligned and it is stored uncompressed on a 16 KB-aligned offset in the APK, so no `pageSizeCompat` opt-in is needed.
- **Background starts**: for reliable launching of apps/services while Anya is in the background, keep "Display over other apps" and battery optimisation exclusion enabled (Permissions screen has OEM guides for MIUI/HyperOS, Funtouch/OriginOS, ColorOS/OxygenOS/Realme UI, One UI, MagicOS, EMUI/HarmonyOS, Transsion, Nothing, Motorola, Flyme and ASUS).
