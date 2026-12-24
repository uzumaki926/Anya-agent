# AnyaAgent — Privacy Policy

Last updated: 24 December 2026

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
- **About you** — the optional line you type in Settings → Session ("About you"). Empty by
  default.
- **API keys** — encrypted with a key held in the Android Keystore (AES-GCM). Never written
  in plain text, never included in logs or debug files.
- **Offline speech model** — a 305 MB voice-recognition model that you download once from
  Settings → Voice. Speech is recognised on the phone; no audio is uploaded.
- **Debug dump** — only created when an error happens or when you tap "Share debug file".
  It contains the error, the prompt, the screen text (phone numbers, emails, card numbers
  and API keys are masked) and is shared only when you choose to share it.

The app has no analytics, no advertising SDK, no crash reporter and no tracking.

## 3. Data sent off the phone

- **AI provider you chose in Settings** (Z.ai, Google Gemini, Groq, OpenRouter, or a server
  address you type yourself): the task text, the current screen's text and — only when
  needed — a screenshot. That provider processes it under its own privacy policy.
- **Tavily** (only if you save a Tavily key in Settings → Search): the search question
  itself, e.g. "cricket match score 24 December 2026". Used to answer questions; the answer
  is cached for 6 hours.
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
| Notification access | Read notifications locally; announce an incoming call and ask whether to answer. |
| Contacts | Turn a spoken name ("call Satyam") into a phone number, and a number into a name. |
| Phone state / Answer calls | Detect an incoming call, announce it, and answer or reject it when you say so. |
| Call log (read) | Answer "report": which calls came, were answered or missed. |
| SMS (read) | Answer "what message came?" |
| Bluetooth | Use a Bluetooth headset's microphone and speaker when connected; otherwise the phone's own mic and speaker. |
| Ignore battery optimisation | Keep a task running to the end in the background. |

Every permission is optional except the accessibility service, which is the app's core
function. You can revoke any of them in Android Settings at any time.

## 5. Security

- API keys are stored encrypted in the Android Keystore.
- All network traffic uses HTTPS; cleartext traffic is disabled.
- App data is not included in Android backups (`allowBackup=false`).
- Money: a payment step is never done without your tap on the approve button. Messages,
  calls, app opens and scrolling run without asking.

## 6. Deleting your data

- Settings → Session → "Clear chat" deletes the chat history.
- Settings → Permissions lets you revoke any permission.
- Uninstalling the app deletes everything: chat, memory, tabs, logs, cache, keys and the
  downloaded speech model.

## 7. Children

The app is not directed at children under 13.

## 8. Changes

If this policy changes, the "Last updated" date above changes with it.

## 9. Contact

AnyaAgent developer

