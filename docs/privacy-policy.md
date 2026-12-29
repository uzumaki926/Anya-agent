# AnyaAgent — Privacy Policy

Last updated: 29 December 2026

AnyaAgent ("the app", "we") is an Android on-phone assistant.
This policy explains what data the app touches, why, and where it goes.

## 1. What the app does

You say or type a task. The app reads the current screen, decides the next action with an
AI model, and performs it (tap, type, scroll, open an app, call, message, search). It
reports back when the task is done — and says why when it is not.

## 2. Data kept on your phone only

- **Chat history** — your messages and Anya's replies. App-private storage, capped at the
  last 200 messages. Cleared by Settings → Session → "Clear chat".
- **Task memory (recipes)** — the goal, the planner's steps and the actions of a task you
  marked as working, so the same task can be repeated with fewer AI calls. Also the reason
  you gave when a task did not work.
- **Task tabs** — the last 10 tasks: goal, the app they were running in, status
  (running / done / not done) and a short note.
- **Call and message log** — the last 40 calls and messages seen by the app (name or
  number, text, time, outcome). Used only for the "report" command.
- **Search answer cache** — a question and its answer, kept for 6 hours and then deleted
  automatically.
- **About you / memory** — the optional line you type in Settings → Session ("About you"),
  or facts you teach Anya with "yaad rakho ..." / "remember ...". You can ask what she
  remembers ("mujhe kya yaad hai?") or clear it ("sab bhool jao"). Empty by default.
- **API keys** — encrypted with a key held in the Android Keystore (AES-GCM). Never written
  in plain text, never included in logs or debug files.
- **Voice** — Anya has no bundled wake-word or offline speech model. Voice input uses
  Android's own system speech recogniser (which may send audio to Google's speech
  service under Google's privacy policy) and replies use Android's system text-to-speech
  engine or an online voice provider you choose. **Live call** keeps this recogniser and
  voice active continuously until you tap Mute or End call.
- **Debug dump** — only created when an error happens or when you tap "Share debug file".
  It contains the error, the prompt, the screen text (phone numbers, emails, card numbers
  and API keys are masked) and is shared only when you choose to share it.

The app has no analytics, no advertising SDK, no crash reporter and no tracking.

## 3. Data sent off the phone

- **AI provider you chose in Settings** (Google Gemini, Groq, OpenRouter, DeepSeek,
  Cloudflare Workers AI — and Kilo AI Gateway or GrexLabs only if you switch them on):
  the task text, the current screen's text and — only when needed — a screenshot. That
  provider processes it under its own privacy policy. A provider you have not enabled
  receives nothing.
- **Kilo AI Gateway and GrexLabs** work without an API key, so they are **off by default**
  and require an explicit opt-in in Settings → Models (the keyless consent switch or the
  individual provider switch; consent is never assumed). Their free models may keep the
  prompts they receive (Kilo's NVIDIA free endpoints state: trial use only, do not send
  personal or confidential data). Anya still masks phone numbers, emails, card numbers,
  UPI ids, Aadhaar numbers and keys before anything is sent. Use them only if you are
  comfortable with that.
- **Tavily** (only if you save a Tavily key in Settings → Search): the search question
  itself, e.g. "cricket match score 24 December 2026". Used to answer questions; the answer
  is cached for 6 hours.
- **DuckDuckGo Instant Answer API** (keyless fallback when no Tavily key is saved or Tavily
  fails): the search question itself, e.g. a factual question or a task used as a fallback
  when the AI provider fails. It is sent to `api.duckduckgo.com` with no API key or account;
  the answer is cached for 6 hours.
- **Online voice provider** (only if you pick VoiceRSS, Google Cloud TTS or ElevenLabs in
  Settings → Voice): the reply text that is spoken aloud.

Nothing else leaves the phone. Never sent: text from password/OTP fields, screens flagged
as sensitive, your API keys, your contacts list, your SMS inbox, your call log, your
notification list.

## 4. Permissions and why each is needed

| Permission | Why |
|---|---|
| Accessibility service ("Screen Control") | Read the screen and tap/type/scroll on your behalf. Used only while a task is running. |
| Display over other apps | Show the floating Anya bubble. |
| Microphone | Take commands by voice. |
| Notifications | Show the running task's status, Stop, Mic off and the "Did Anya do it right?" question. |
| Notification access | Read notifications locally; when Call assistant is on, announce an incoming call and ask whether to answer. |
| Contacts | Turn a spoken name ("call Satyam") into a phone number, and a number into a name. |
| Phone state / Answer calls | When Call assistant is on, detect an incoming call, announce it, and answer or reject it when you say so. |
| Call log (read) | Answer "report": which calls came, were answered or missed. |
| SMS (read) | Answer "what message came?". Anya never sends SMS herself. |
| Photos and videos | Attach a photo or video when you ask her to share one. |
| Bluetooth | Use a Bluetooth headset's microphone and speaker (classic SCO or LE Audio) when connected; otherwise the phone's own mic and speaker. |
| Ignore battery optimisation | Keep a task running to the end in the background. |

All of these are asked on one screen — Settings → Permissions — and each one has its
reason written next to it. Nothing is requested at first launch except the microphone and
notifications, which the setup screen explains.

Every permission is optional except the accessibility service, which is the app's core
function. You can revoke any of them in Android Settings at any time.

## 5. Security

- API keys are stored encrypted in the Android Keystore.
- All network traffic uses HTTPS; cleartext traffic is disabled.
- App data is not included in Android backups (`allowBackup=false`).
- Money and secrets: payment steps, UPI/banking actions, password/OTP/PIN/CVV fields and
  OTP/password/card-like outgoing message text are refused. Messages, calls, app opens,
  links named in your request, sharing and scrolling run without asking.

## 6. Deleting your data

- Settings → Session → "Clear chat" deletes the chat history.
- Settings → Permissions lets you revoke any permission.
- Settings → Session → "Clear chat" and the Tasks screen let you remove saved chat,
  task memory and tabs. Uninstalling the app deletes everything: chat, memory, tabs,
  logs, cache and keys.

## 7. Children

The app is not directed at children under 13.

## 8. Changes

If this policy changes, the "Last updated" date above changes with it.


## 9. What Anya does on your behalf

- **Auto reply (off by default).** You pick the people in Settings → Auto reply. If one of
  them writes a one-to-one message and you have not replied for 3 minutes, Anya sends:
  "Main Anya hoon, inki assistant. Boss abhi busy hain, thodi der me aapko reply karenge."
  Groups, empty messages and active calls are never answered, and nobody outside your list
  is ever written to.
- **Links you share.** A link you send ("ye repo dekho …") is read (public GitHub README or
  the page text) so Anya can tell you what it is.
- **Phone with no lock.** If your phone has no PIN, pattern or password, Anya may wake the
  screen, open the app, type the message, send it, close the app and note it in the report.
  With a secure lock this is not possible and Anya does not try.
- **Money and secrets are never touched.** Anya refuses every payment/UPI/banking step, in
  every app, for everyone, and never types or sends OTP, password, PIN, CVV or card secrets.
  You pay and enter secrets yourself.
- **Live call.** Tapping the phone button on Home opens a call-style session: Anya keeps
  listening for your voice, answers out loud, shows the latest transcript, and stops when
  you tap Mute or End call. Only payments/UPI/banking and OTP/password/card secrets are
  refused.
- **Calls (Call assistant off by default).** With Call assistant off, Anya does not touch
  calls: it does not announce them, does not mute the ringtone, does not listen, and does
  not read the telephony callback. The `report` command still reads your call log locally.
  With Call assistant on, Anya announces a ringing caller (name from your contacts, else
  the number), repeating while it rings, and records missed/answered calls. Ringtone
  muting, answer/reject by voice and speaker audio takeover require **both** the Call
  assistant switch and the separate speaker/audio takeover opt-in in Settings (both off
  by default), and your audio settings are restored when the call ends. A task running
  when a call arrives is paused, not cancelled.

## 10. Contact

AnyaAgent developer
