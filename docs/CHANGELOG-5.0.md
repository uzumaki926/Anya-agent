# AnyaAgent 5.0 — what changed

AnyaAgent 5.0 starts from the attached full **v7.2** source dump. The earlier
`anyagent4.2` tree was incomplete (missing UI/voice/core source files), so 5.0 keeps the
complete v7.2 tree and re-applies verified fixes plus the requested removals and free
providers.

## Requested changes

- **z.ai removed** from providers, settings, router and defaults.
- **350 MB sherpa-onnx voice layer removed** — `sherpa-onnx-2.0.4.aar`,
  `WakeWord.kt`, `ModelDownload.kt`, wake-word UI/settings and foreground-service
  wake hooks are gone. Voice input uses Android's system `SpeechRecognizer`
  (en-IN, then hi-IN); replies use Android TTS or the optional online TTS providers.
- **Free keyless providers added:**
  - **Kilo AI Gateway** — `https://ai-gateway.kilo.ai/api/v1`, default
    `nvidia/nemotron-3.5-super-vl:free` (text + image), no signup or API key. An
    optional key can still be saved and is sent as `Authorization: Bearer ...`.
  - **GrexLabs (India)** — `https://www.grexlabs.in/api/v1` (the non-www apex
    redirects POST into a failing GET), default `deepseek/deepseek-v4:free`, no
    signup or key; optional key supported.
  - Default provider order: `kilo, grexlabs, gemini, groq, openrouter`
    (Cloudflare Workers AI joins when an account id is set).
  - Keyless providers report `hasKey() == true` without a stored key, skip the
    `Authorization` header when no key is saved, and never throw “API key not set”.
    This fixes the 4.2 bug where Kilo/GrexLabs were never called unless a dummy key
    was entered.

## New agent improvements

- **Voice/text memory commands** (`MemoryCommand`): `yaad rakho ki ...`,
  `remember that ...`, `mujhe kya yaad hai?`, `what do you remember`,
  `sab bhool jao`, `clear memory`. Facts are merged into the existing “About you”
  note (200 chars, duplicates removed, oldest dropped first), handled on-device
  with zero model calls, and never swallow reminder tasks like “yaad dilao ...”
  or “remember to call mom”.
- **Remembered user facts in chat** — the “About you” note is now added to chat
  and link-reader prompts as well as screen-task prompts.
- **Per-app layout tips** (`AppTips`) — short hints for WhatsApp, YouTube,
  Instagram, Telegram, Gmail, Chrome, Maps, Settings, Spotify and Play Store are
  added to the task prompt only when that app is on screen (`TIP:` line).
- **Doctor fix** — “model provider available” now ignores providers the user has
  switched off.

## UI / docs truthfulness

- Onboarding explains that Kilo and GrexLabs need no key.
- In-app privacy screen and `docs/privacy-policy.md` no longer claim an offline
  speech model; they explain Android system speech recognition and online TTS.
- Settings → Voice explains that the wake word/offline model was removed, and
  Settings → Models labels key fields for Kilo/GrexLabs as optional.
- README, EVAL checklist, Android 11–16 notes and comparison doc updated for 5.0.
- Version: `versionCode = 6`, `versionName = "5.0"`; `targetSdk = 36`,
  `compileSdk = 36`, `minSdk = 30`, arm64-v8a.

## Build / packaging

- Vertex/legacy patch compile blockers fixed: `MainActivity.onNewIntent` now uses the
  `Intent` signature required by `ComponentActivity`; `OverlayService` calls
  `Rect.height()` instead of treating it as a property; the invalid
  `android:pageSizeCompat="true"` manifest value was removed (the app has no
  app-specific native libraries, so API 36 page compatibility needs no opt-in).
- `app/build.gradle.kts` no longer references `sherpa-onnx` or `commons-compress`.
- CI workflow builds `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`
  with Gradle 8.11.1, aligns shared libraries to 16 KB (`zipalign -P 16`) and names
  artifacts `AnyaAgent-v5.0-*`. `lint { checkReleaseBuilds = false }` keeps
  `assembleRelease` from depending on the memory-heavy release lint-vital task; run
  lint separately when needed.
- Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle-wrapper.jar`) is included for
  Gradle 8.11.1.
- New unit tests: `MemoryCommandTest`, `AppTipsTest` (plus existing
  `CommandRouterTest`, `RedactorTest`, `PolicyTest`).
- There are no app-specific native libraries in the APK; the only `.so` is AndroidX's ~10 KB `libandroidx.graphics.path.so`, verified 16 KB-page aligned (ELF `p_align = 16384`, stored uncompressed at a 16 KB-aligned APK offset), so no `pageSizeCompat` opt-in is needed.

## Verification

All checks below were run locally on the final source tree (Termux aarch64, OpenJDK 17,
Gradle 8.11.1, Android SDK Platform 36, Build-Tools 35.0.0; `aapt2` from the Termux
package was used via `-Pandroid.aapt2FromMavenOverride` because the host cannot execute
the x86-64 Build-Tools binary).

- **Tests:** `:app:testDebugUnitTest` — **34 tests, 0 failures, 0 errors, 0 skipped**
  across 5 suites: `CommandRouterTest` (14), `MemoryCommandTest` (6), `RedactorTest` (8),
  `AppTipsTest` (2), `PolicyTest` (4).
- **Final build command:** `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`
  → `BUILD SUCCESSFUL` (90 tasks: 17 executed, 73 up-to-date).
- **Debug APK:** `app/build/outputs/apk/debug/app-debug.apk`, 32,827,521 bytes; package
  `com.anyaagent.app.debug` (debug suffix), `versionCode 6`, `versionName 5.0`,
  `minSdk 30`, `targetSdk 36`, `compileSdk 36`, `native-code: arm64-v8a`; verified
  with `apksigner` using APK Signature Scheme v2 (Android Debug certificate).
- **Release APK:** `app/build/outputs/apk/release/app-release-unsigned.apk`, 24,975,454
  bytes; package `com.anyaagent.app`, same version/SDK values, not debuggable,
  **unsigned** as expected (`apksigner` reports missing signature).
- **Integrity:** `unzip -t` passed for both APKs; `aapt2 dump badging` parsed both.
- **16 KB pages:** both APKs contain only `lib/arm64-v8a/libandroidx.graphics.path.so`,
  stored uncompressed with ELF `PT_LOAD p_align = 16384` and APK data offsets
  divisible by 16384 (debug 31293440, release 23904256).
- **Gradle wrapper:** `gradle wrapper --gradle-version 8.11.1` generated
  `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` and
  `gradle-wrapper.properties` pointing at Gradle 8.11.1.
- **Provider endpoints:** curl checks against Kilo AI Gateway and GrexLabs confirmed
  keyless responses and `response_format={"type":"json_object"}` support (Kilo default
  `nvidia/nemotron-3.5-super-vl:free`, GrexLabs `deepseek/deepseek-v4:free` on the
  `www.` host).
- **Not tested here:** no emulator or physical-device run of the UI/accessibility
  flow; the 10-task manual checklist in `docs/EVAL.md` is still pending on a phone.
  No signed release APK was produced (signing needs your own keystore; CI workflow
  supports optional signing secrets).
