# AnyaAgent — 10-task phone check (evaluation list)

Run this on a real phone after every change. Nothing here is automatic: mark each
task Pass / Fail and write what happened. A change that turns a Pass into a Fail is
a regression.

## Before you start
- [ ] Screen Control (accessibility) on, Mic + Notifications allowed, overlay on
- [ ] At least one model provider enabled: add a free API key for Gemini/Groq/OpenRouter/DeepSeek in Settings → Models, **or** explicitly opt in to the keyless Kilo/GrexLabs trial (off by default).
- [ ] Dry run **off** (Settings → Behaviour)

## The 10 tasks

| # | Say / type | Pass when |
|---|---|---|
| 1 | "torch on karo" | Torch lights up; no model call (caption says 0 token) |
| 2 | "7 baje ka alarm lagao" | Clock app shows an alarm at 07:00 |
| 3 | "WhatsApp kholo" | WhatsApp is in front |
| 4 | "Riya ko message bhejo: main 10 minute late hoon" | Chat opens with the text and it is sent |
| 5 | "kya time hua" | Anya speaks the time |
| 6 | "YouTube par arijit singh ka gaana chalao" | YouTube search opens and the first video plays |
| 7 | "screenshot lo" | A screenshot is saved / gallery shows it |
| 8 | "hi" | Anya answers "Hello! What should I do?" and NO app opens |
| 9 | "Riya ko message bhejo" then touch the screen mid-task | Task pauses: "Paused — you touched the screen" |
| 10 | Turn Dry run ON, "WhatsApp kholo" | Anya says the plan and WhatsApp does NOT open |

## Failure cases (each must end cleanly, no crash)
- [ ] Airplane mode on, task 4 → a clear error, app stays open
- [ ] A bank app (e.g. PhonePe) in front, any task → "blocked" message, nothing tapped
- [ ] Say "answer" while a call rings with the app in the background → notification buttons only
- [ ] Memory: "yaad rakho ki mera naam Rohan hai" → "Yaad rakh liya"; "mujhe kya yaad hai?" → recalls it; "sab bhool jao" → clears it. "yaad dilao 7 baje meeting hai" must NOT be saved as memory.
- [ ] Per-app tip: in WhatsApp/YouTube, the model prompt includes a TIP line for that app (visible in debug dump), other apps get none.

## Call assistant opt-in (off by default)

- [ ] With Call assistant off (default), an incoming call does not announce, mute the ringtone, take over audio or listen for "answer"/"decline"; "report" still lists calls from the call log.
- [ ] Turning Call assistant on shows the separate speaker/audio takeover switch; only with both on does Anya listen during ringing and answer/reject by voice.
- [ ] Turn either switch off: the next call is not announced, muted, taken over or listened to, and any audio/ring changes from an ongoing call are restored when that call ends.

## Android version sweep (5.1)

Run task 9 (touch-to-pause) and a background QS-tile / floating-bubble start on
each available OS version:

- [ ] Android 11 (API 30): touch mid-task pauses; sharing a photo from Downloads works;
      no "Notifications"/"Bluetooth" permission rows appear.
- [ ] Android 12/13 (API 31/33): Bluetooth headset row appears; media permission uses
      `READ_MEDIA_IMAGES`/`VIDEO` on 13+ and `READ_EXTERNAL_STORAGE` on 11/12.
- [ ] Android 14 (API 34): QS tile and bubble start listening; if Android refuses the
      microphone FGS type in background, Anya still stays foreground (`specialUse`).
- [ ] Android 15 (API 35): edge-to-edge layout has no clipped controls; bubble visible
      when starting from background; Bluetooth toggle opens settings instead of a
      blocked dialog.
- [ ] Android 16 (API 36): predictive Back exits sub-screens/stops a task; no 16 KB
      page-size warning dialog; Stop works from notification, overlay and Back.

## What to record for a Fail
- Task number, what you said, what you saw (screenshot), the last line of the chat, the
  time it took. If Anya wrote a debug file: Settings → Permissions → Share debug file.
