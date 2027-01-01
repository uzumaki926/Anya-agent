# Research note — Telegram TinyASR (on-device speech-to-text)

Date: 2027-01-01 · Status: research only (nothing integrated yet)

## What it is
- Telegram's on-device ASR library + model collection: GitHub `dkaraush/tinyasr`, models on
  Hugging Face org `TelegramMessenger/TinyASR`.
- License: **Apache 2.0** (code and quantized models). It was GPL-3.0 until 29 Dec 2026, so the
  Apache relicence is recent — check the LICENSE file on the exact commit/tag before bundling.
- 75 languages; per-language packs are ~30–38 MiB gzipped (INT4 Zipformer), roughly 100–120 MiB
  in RAM. Hindi lives in the `hi-mr-ur` pack (~31.8 MB, Hindi + Marathi + Urdu).
- Fully offline: no cloud key. Bundled helpers: Silero VAD, `tinylid` (78-language detect,
  ~4 MiB), `tinypar` (paragraph splitting, ~0.7 MiB).
- Output: punctuation, capitalisation, word timestamps, end-of-turn, streaming partials plus a
  second accuracy pass.
- Android path: Rust C API (`tinyasr.h`, `tinylid.h`) -> JNI -> Kotlin; target
  `aarch64-linux-android` (armeabi-v7a also listed). Reference user: Telegram Android
  (dictation + video captions). Third-party Android sample: `ampl0/tinyasr`.
- Reported accuracy (research claim, not checked by us): Hindi FLEURS WER ~10.4%, better than
  ML Kit, slightly behind Apple.

## Where Anya stands today
- `ai/VoiceChatController.kt` uses Android's built-in `SpeechRecognizer` /
  `RecognizerIntent` (system service, needs a recognizer installed on the phone; quality and
  offline behaviour depend on the phone's vendor).
- No native (Rust/C/JNI) code in the app yet; `abiFilters` already cover arm64-v8a and
  armeabi-v7a, x86_64 for debug.

## How it could fit Anya (if adopted)
1. Native layer: cross-compile tinyasr Rust lib to `aarch64-linux-android`, write a small JNI
   wrapper (`loadModel`, `startSession(lang)`, `pushPCM`, `pollEvents`, `end`).
2. Models: download the `hi-mr-ur` pack + VAD + `tinylid` once into app storage (no key).
3. Voice flow: mic PCM (16 kHz mono float) -> streaming partials -> end-of-turn -> send text to
   the existing agent / chat pipeline; `tinylid` for auto language, or `hi` when the user sets
   Hindi.
4. Would replace or sit beside `SpeechRecognizer`, fixing the "no recognizer / vendor ASR is
   weak offline" problem and giving end-of-turn detection for hands-free use.

## Not verified (needs a real build)
- Exact APK size delta and RAM use on Anya's target devices.
- Real-world streaming latency on a mid-range phone.
- Code-mixed Hinglish (Hindi + English in one sentence) accuracy — the model is trained per
  language; the research found no Hinglish benchmark.
- Whether the Rust cross-compile fits our CI (needs an Android NDK + cargo in `build.yml`,
  which would be a new, heavier CI job).

## Caveats
- Apache 2.0 requires keeping the license/NOTICE when bundling.
- Adding native code + model downloads is a big step for the current 100% Kotlin app; a bundle
  size of ~35–40 MB extra (model + native lib) is likely.
