# AnyaAgent 5.1 — what changed

Version: `versionCode = 7`, `versionName = "5.1"`. Everything here is verified in-repo
(unit/Robolectric tests and Gradle builds); nothing is installed on a phone by CI.

## Call assistant safety (off by default)

- **Call assistant** and the separate **speaker/audio takeover** opt-in are both off by
  default. With Call assistant off there is no caller announcement, ringtone muting,
  audio takeover or call voice listening; the `report` command still reads the call log.
  Ringtone muting and audio takeover happen only when both switches are explicitly
  enabled, and the previous audio/ring settings are restored when the call ends.
- Incoming-call announcements, voice `answer`/`decline` listening and call actions are
  gated at every entry point (intent, listener creation, callback, voice handle); the
  separate audio-takeover switch is also required for voice listening and audio routing.
- `CallActions` uses exact normalized phrase matching with fillers, checks call state
  and permissions, verifies the call really went off-hook/ended (not just ringing), and
  marks outcomes in the call log. Verification runs off the main thread and never blocks
  the dialer broadcast.
- Call handling pauses a running task instead of cancelling it.

## Voice & TTS reliability

- `Speaker` serializes TTS and online playback on the main thread, requests/abandons
  audio focus, falls back across locales (`Locale.getDefault`, `en-IN`, English, `hi-IN`,
  `en-US`), keeps pending text while TTS initializes, retries after init failure, stops
  stale online playback with a generation counter, and falls back to system TTS when an
  online clip fails to prepare or play.
- `VoiceListener` tries locale-aware languages with a Hinglish fallback, bounds
  recognition errors/restarts, and guards destroy/cancel paths.

## Security & truthfulness

- **Keyless providers are opt-in.** Kilo AI Gateway and GrexLabs stay off unless the
  user turns on the keyless consent switch (or an individual provider switch). The
  default path is a single free key-based provider; docs/comments now say so. Existing
  v5.0 users who had explicitly switched a keyless provider on keep exactly that choice
  on upgrade (recorded as consent, with the other provider left off).
- **Model output is untrusted.** Coordinate taps (`tap_xy`/`tap_at`) are rejected — the
  model must use a screen element id. Unknown actions parse to `Stop`. URLs are limited
  to safe http(s) URLs without credentials/control characters. Label resolution no
  longer falls back to a wrong-label node, and long-press never uses a stale coordinate.
- **Policy/permission checks apply before zero-token actions.** Added a call action
  policy kind, secret-target checks for typed secrets, and stricter permission/label
  matching.
- **Prompt-injection fencing.** Screen text, search results, links and task steps are
  wrapped with untrusted-data markers and sanitized before reaching the model.
- **Redaction** expanded: more blocked packages (payments/banks/authenticators/system
  settings), more key patterns, API-key field masking, Aadhaar masking with secret
  context, and phrase-boundary secret detection including Hindi.
- **Auto reply** waits 3 minutes, and skips empty messages, groups and active calls.
- **Web search** caps page length, requires http(s), adds sanitization/fencing and a
  shared `answer` API with keyless fallback.

## UI, settings & docs

- Onboarding has an explicit keyless-trial consent checkbox and truthful default-key
  text.
- Settings adds a **Call assistant** section with the dependent audio-takeover toggle,
  keyless consent toggle, updated Voice/Auto reply/Doctor copy, and disabled-toggle
  support.
- Privacy screen and `docs/privacy-policy.md` reflect call/keyless defaults; README,
  EVAL checklist and comparison doc updated for 5.1.

## Build & CI

- Unit tests run as a **blocking** CI step before building Debug/Release APKs.
- CI reads `versionName` from `app/build.gradle.kts`; APK/artifact names follow it
  instead of hardcoded `v5.0`, and every produced APK is checked with `aapt2 dump
  badging`. Removed hardcoded proxy system properties that broke Robolectric artifact
  downloads.
