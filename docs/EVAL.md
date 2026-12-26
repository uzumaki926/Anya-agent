# AnyaAgent — 10-task phone check (evaluation list)

Run this on a real phone after every change. Nothing here is automatic: mark each
task Pass / Fail and write what happened. A change that turns a Pass into a Fail is
a regression.

## Before you start
- [ ] Screen Control (accessibility) on, Mic + Notifications allowed, overlay on
- [ ] One API key set (Settings → Models)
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
- [ ] Offline voice model: start download, switch tabs, come back → progress continues, toast "installed ✓"

## What to record for a Fail
- Task number, what you said, what you saw (screenshot), the last line of the chat, the
  time it took. If Anya wrote a debug file: Settings → Permissions → Share debug file.
