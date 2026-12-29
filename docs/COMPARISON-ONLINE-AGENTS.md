# AnyaAgent 5.1 vs online phone / computer-use agents

Snapshot: December 2026. Sources are the public READMEs and descriptions of each project
plus Anya's own source tree in this repository.

## Mobile agents (run on the phone, no PC or root)

| Project | Runs on phone? | Models / providers | Notable extras |
|---|---|---|---|
| **AnyaAgent 5.1** | Android 8–16, all ABIs (screenshots need Android 11+) | **Default free keys:** Gemini, Groq, OpenRouter, DeepSeek, Cloudflare Workers AI. **Opt-in keyless trial:** Kilo AI Gateway, GrexLabs | Accessibility-tree screen control, on-device OCR fallback, optional screenshot, Hinglish/Devanagari commands, WhatsApp/SMS/call actions, Bluetooth headsets, task recipes, user memory, per-app tips, no server/account |
| OpenPhoneUse | Android 11+ | ChatGPT, Claude, Gemini, Grok, OpenRouter, Ollama | Trigger-based routines ("when I get to work, go silent") |
| Droid (Zfinix/droid) | Android 8+ | Many providers, local Ollama/LM Studio | Screen mirroring (`/mirror`), chat-app control (Telegram/WhatsApp/iMessage), MCP-style control |
| Jarvis (judejulius/jarvis) | Android 8+ | Claude, OpenAI, Gemini, Groq, OpenRouter, local endpoints | On-device wake word + offline STT/TTS, personal routines, per-app layout tips, guided "show me how" tutorials, multi-language UI, crash reports |
| Coati Agent | Android 11+ | Gemini (configurable) | Research-oriented accessibility agent |
| MobileClaw | Android | Cloud providers or on-device Gemma | On-device model option |
| Artemis On-Device | Android 11+ | OpenAI-compatible / Anthropic endpoint | On-device agent harness |
| ClosePaw | Android | Configurable | Virtual display via Shizuku as an accessibility alternative |
| oh-matilda | Android (Tauri) | Ollama Cloud / LangGraph | Desktop-class tool orchestration |

## Desktop / computer-use agents

| Project | Platform | Control approach | What Anya can borrow |
|---|---|---|---|
| trycua/cua | macOS, Windows, Linux | Native GUI + browser automation; CLI, MCP, SDK | MCP/SDK surface, isolated evaluation runs |
| vercel-labs/agent-desktop | Desktop OSes | Accessibility tree with stable refs | Stable element refs, external agent protocol |
| Browser Use / Skyvern | Browser | CDP/Playwright browser automation | Deep in-browser actions (not applicable to ordinary Android apps) |
| Open Interpreter | Desktop | Local command sandbox | Free-form local tool use |
| UI-TARS Desktop | Windows, macOS | Desktop + browser | End-to-end GUI grounding models |
| Bytebot | Containerized Linux | VM desktop automation | Sandboxed parallel runs |

## What Anya 5.1 now matches or beats

- **No PC, no root, no ADB, no account, no AnyaAgent server** — everything runs in one
  Android app.
- **One free API key is enough** — Gemini, Groq, OpenRouter, DeepSeek and Cloudflare
  Workers AI are supported with automatic failover, rate limiting and a circuit breaker.
  Keyless Kilo AI Gateway and GrexLabs remain available as an explicit opt-in trial, off
  by default so no prompt is sent to a third-party keyless endpoint without consent.
- **Android 11–16 hardening** — edge-to-edge, predictive back, API-gated permissions,
  MediaStore/scoped-storage sharing, foreground-service type fallback, Quick Settings
  tile with activity fallback.
- **Task memory + user memory** — successful task plans are reused as recipes and
  templates; "About you" facts are injected into every prompt; new `yaad rakho ...` /
  `remember ...`, `mujhe kya yaad hai?` and `sab bhool jao` commands manage memory
  without a model call.
- **Per-app layout tips** — WhatsApp, YouTube, Instagram, Telegram, Gmail, Chrome,
  Maps, Settings, Spotify and Play Store get short layout hints for the current app.
- **Privacy by design** — banking/UPI/wallet/password apps blocked, payments refused,
  password/OTP fields and sensitive outgoing text blocked, OTP/card/email/phone numbers
  redacted before any network call, screenshots optional and never written to disk, API
  keys in Android Keystore, no analytics/ads.
- **Hinglish and Devanagari native** — fixed commands ("7 baje ka alarm lagao",
  "torch on karo", "neeche scroll karo") are handled on-device with zero tokens.
- **Phone-native features for Indian users** — WhatsApp send/reply, SMS/call actions,
  Bluetooth classic SCO + LE Audio headsets, DND/ringtone control.
- **Much smaller download** — no bundled voice model and no app-specific native libraries; the old ~350 MB sherpa-onnx download was removed (the only `.so` left is AndroidX's ~10 KB graphics helper).

## Remaining gaps (honest list)

1. **Offline wake word + offline STT/TTS** — intentionally absent. The 350 MB
   sherpa-onnx bundle understood only English and was removed at the user's request.
   Anya uses Android's `SpeechRecognizer` (online) and Android TTS; removing the bundle
   keeps the APK far smaller and it works with any Android voice engine. The call-style
   **Live call** screen gives continuous listening and spoken replies without a wake word.
2. **Trigger-based routines** (time / place / notification / calendar) — recipes and
   skills exist, but nothing auto-starts a task at a scheduled time or place.
3. **Screen mirroring / remote control from a computer** — not implemented.
4. **Chat-app control (Telegram/WhatsApp bot)** — not implemented.
5. **MCP / ACP server or SDK for desktop agents** — not implemented.
6. **"Show me how" guided tutorials** — Dry run already plans without tapping, but
   there is no step-by-step tutorial overlay for sensitive settings.
7. **Browser automation via CDP/Playwright** — Anya drives Chrome through
   accessibility like any other app.
8. **User-facing crash reporting** — `DebugDump` collects masked diagnostics and can
   be shared from Settings → Permissions, but there is no automatic next-launch crash
   prompt.

## Why these gaps were left

The project goal is one small, private Android agent. Items 2–8 each add a
new attack surface or background privilege (exact alarms/boot receiver, a listening
socket, a bot token, an MCP server) and significant code. The 5.0 work focused on a
reliably compiling base, removing the 350 MB voice dependency and z.ai, and adding
low-risk quality improvements. The 5.1 work focused on call assistant safety (off by
default, explicit audio-takeover opt-in), voice/TTS reliability, model-output/prompt
injection hardening, redaction, and truthful docs. The remaining gaps are listed here
for future versions.
