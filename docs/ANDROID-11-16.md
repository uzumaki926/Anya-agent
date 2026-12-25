# AnyaAgent v8 — Android 11 → 16 compatibility

Target: `minSdk 30` (Android 11) · `compileSdk 36` · `targetSdk 36` (Android 16).

## What was fixed for each Android version

| Android | API | Change that affects Anya | v8 fix |
|---|---|---|---|
| 11 | 30 | Scoped storage; no `TYPE_TOUCH_INTERACTION_START`; direct `/Download` reads blocked | MediaStore `_ID` + content URI streams for photo/video/APK sharing; click-event fallback for "user touched screen → pause"; `WindowMetrics` for display bounds |
| 12 | 31 | `BLUETOOTH_CONNECT` runtime permission; background FGS start restrictions | Bluetooth permission asked only on API 31+; safe FGS start helper reports blocked launches instead of crashing; overlay documented as the reliable background-launch exemption |
| 13 | 33 | `READ_MEDIA_IMAGES`/`VIDEO` replace `READ_EXTERNAL_STORAGE`; `POST_NOTIFICATIONS` | Permissions screen and mic prompt gate these by API level |
| 14 | 34 | Explicit FGS type + `FOREGROUND_SERVICE_MICROPHONE`; mic-type FGS from background can be refused | `startAsForeground` tries `microphone|specialUse`, then falls back to `specialUse` (and type 0 on API 11–13) so the service never dies silently |
| 15 | 35 | Edge-to-edge enforced; SAW apps can start FGS from background only with a visible overlay; background activity launches restricted | `enableEdgeToEdge()` + Scaffold insets; `FLAG_LAYOUT_NO_LIMITS` removed from overlay; no background `ACTION_REQUEST_ENABLE` dialog; safe activity-launch fallbacks |
| 16 | 36 | Edge-to-edge opt-out removed; predictive back default; 16 KB page compat mode; `accessibilityDataSensitive` views | `targetSdk 36`, `enableOnBackInvokedCallback="true"`, Compose `BackHandler`; `android:pageSizeCompat="true"` for the bundled 4 KB Sherpa AAR; accessibility tree naturally respects sensitive-view flags |

## Cross-version reliability fixes

- **Every source/resource file in the v7.2 dump was repeated** (2× for app sources and root files, 3× for the CI workflow — duplicate imports, classes and XML roots meant the project could not compile). v8 is deduplicated.
- Foreground-service type fallback on Android 14+, and `stop()` uses `startService` so Stop works from the notification, overlay and Back button even on Android 16.
- Quick Settings tile uses `unlockAndRun` while locked and falls back to opening `MainActivity` with `EXTRA_START_LISTENING` when Android refuses a background FGS start (known Android 14/15 tile regression).
- `OverlayService` stops itself if the overlay window cannot be added, so Android 15+ never sees a SAW app claiming an exemption without a visible window.
- `GestureResultCallback` now confirms gesture completion before distinguishing a user touch from Anya's own gesture.
- `HardwareBuffer` is always closed on screenshot success or failure; intermediate bitmaps are recycled.
- `AccessibilityNodeInfo` children are recycled during UI traversal to avoid native memory growth on long tasks.
- `accessibility_service_config.xml` now subscribes to `typeViewScrolled`, `typeViewTextChanged`, `typeViewClicked`, `typeViewLongClicked` so event-driven settling and the Android 11 touch-pause fallback actually receive events.
- Undeclared `SEND_SMS` permission request removed (Anya opens the SMS/WhatsApp compose screen; she never sends SMS herself).
- WhatsApp share no longer hardcodes `com.whatsapp`; falls back to the system share chooser (works with WhatsApp Business and other apps).
- Voice/headset: `BluetoothAudio` detects LE Audio (`TYPE_BLE_HEADSET`) on API 31+ and avoids starting classic SCO for those buds; `VoiceListener` resets error/recovery streaks after a successful utterance so hands-free mode never dies permanently; `WakeWord` checks `RECORD_AUDIO` and guards `AudioRecord.startRecording()` and self-join on the wake callback.
- `AnyaNotificationListener` unregisters its call-state listener and receiver in `onDestroy` and unmutes the ringtone if stopped mid-call.
- `RateLimiter` and `ModelRouter` use thread-safe maps and non-blocking rate-limit waits, so overlapping requests cannot corrupt free-tier quota accounting.
- `PermissionsScreen` refreshes rows when the permission dialog closes and opens overlay settings for this specific app package.
- Build prerequisites: `app/libs/sherpa-onnx-2.0.4.aar` (58 MB) and `gradle/wrapper/gradle-wrapper.jar` (43 KB) are binaries not present in the markdown dump — see `README.md` → Build.

## Platform limits that cannot be bypassed without root

- **Secure lock screen**: Android blocks Accessibility on PIN/pattern/password locks. Anya wakes the screen only when there is no secure lock.
- **While-in-use microphone**: on Android 12+, background voice/wake-word listening needs RECORD_AUDIO granted while in use; some OEM battery settings also kill background mic access.
- **System dialogs & sensitive views**: Android 14+ `accessibilityDataSensitive` views and Android's permission/package-installer dialogs are not read or tapped by design.
- **16 KB pages**: Sherpa-ONNX 2.0.4 AAR ships 4 KB-aligned native libraries. `android:pageSizeCompat="true"` shows no warning dialog on Android 16 devices, but Play Store's 16 KB requirement needs a 16 KB-aligned rebuild of that AAR.
- **Background starts**: for reliable launching of apps/services while Anya is in the background, keep "Display over other apps" and battery optimisation exclusion enabled (Permissions screen explains this for MIUI/Vivo too).
