# AnyaAgent — Privacy Policy

Last updated: 24 December 2026

AnyaAgent ("the app", "we") is an Android on-phone assistant.
This policy explains what data the app touches, why, and where it goes.

## 1. What the app does

You say or type a task. The app reads the current screen, decides the next action with an
AI model, and performs it (tap, type, scroll, open an app, call, message). It reports back
when the task is done.

## 2. Data kept on your phone only

- **Chat history** — your messages and Anya's replies. Stored in the app's private storage,
  capped at the last 200 messages. Cleared by Settings → "Chat saaf karo".
- **Task plans and feedback memory** — the goal, the action sequence and whether you said it
  worked. Used to do the same task better next time.
- **API keys** — encrypted with a key held in the Android Keystore (AES-GCM). Never written
  in plain text, never included in logs or debug files.
- **Recent notifications** — kept in memory only (last 30), not written to disk.
- **Debug dump** — only created when an error happens or when you tap "Debug file bhejo".
  It contains the error, the prompt, the screen text (phone numbers, emails, card numbers
  and API keys are masked) and is shared only when you choose to share it.

The app has no analytics, no advertising SDK, no crash reporter and no tracking.

## 3. Data sent off the phone

When you give the app a task, **the task text, the current screen's text and — only when
needed — a screenshot** are sent to the AI provider you selected in Settings (Z.ai,
Google Gemini, Groq, OpenRouter, or a server address you type yourself). That provider
processes the request under its own privacy policy. No other server receives your data.

Never sent: text from password/OTP fields, screens flagged as sensitive, your API keys,
your contacts list, your SMS inbox, your notification list.

## 4. Permissions and why each is needed

| Permission | Why |
|---|---|
| Accessibility service ("Screen Control") | Read the screen and tap/type/scroll on your behalf. Used only while a task is running. |
| Display over other apps | Show the floating Anya bubble. |
| Microphone | Take commands by voice. |
| Notifications | Show the running task's status and Stop control. |
| Notification access | Read notifications locally; announce an incoming call and ask whether to answer. |
| Contacts | Turn a spoken name ("call Satyam") into a phone number. |
| Phone state / Answer calls | Detect an incoming call, announce it, and answer or reject it when you say so. |
| SMS (read) | Answer "what message came?" |
| Bluetooth | Use a Bluetooth headset's microphone and speaker when connected. |
| Ignore battery optimisation | Keep a task running to the end in the background. |

Every permission is optional except the accessibility service, which is the app's core
function. You can revoke any of them in Android Settings at any time.

## 5. Security

- API keys are stored encrypted in the Android Keystore.
- All network traffic uses HTTPS; cleartext traffic is disabled.
- Android backup is disabled, so app data is not copied to cloud backups.
- Personal data is masked before it is written to any file or log.

## 6. Retention and deletion

- Chat history: last 200 messages, until you clear it or uninstall the app.
- Feedback memory: last 50 tasks, until you clear the app's data or uninstall it.
- Uninstalling the app deletes everything the app stored on the phone.

To request deletion or ask any privacy question, write to the address below.

## 7. Children

The app is not directed at children under 13.

## 8. Changes

If this policy changes, the new version appears in the app (Settings → Privacy Policy) with
a new "last updated" date.

## 9. Contact

AnyaAgent developer — contact details are listed on the app's Play Store listing.
