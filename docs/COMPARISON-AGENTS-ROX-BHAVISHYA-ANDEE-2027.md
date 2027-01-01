# AnyaAgent vs Rox, Bhavishya (Momo), Andee — tool use & command understanding

Snapshot: January 2027. Sources: Rox v1.0.5/1.0.6 APK + web bundle (decompiled), `kuafuai/andee`
(Apache-2.0, cloned sources), bhavishya.site + /momo (product pages only — closed source), and
AnyaAgent 5.7 source in this repo.

## 1. At a glance

| | **AnyaAgent 5.7** | **Rox (v1.0.6)** | **Bhavishya / Momo** | **Andee (kuafuai/andee)** |
|---|---|---|---|---|
| Packaging | Native Kotlin, on-device prompt + tools | Hybrid: WebView React UI + native `AndroidBridge` (~150 methods) | Native app, closed source | Kotlin core + Android/macOS body; hub optional |
| Brain | Bring-your-own free key (Gemini/Groq/OpenRouter/DeepSeek/CF Workers/Kilo/GrexLabs) | Server-side (Gemini Live-style WS through their proxy; user key sent to server) | Cloud, token plans (750K–16M tokens) | Any model; **on-device brain** default since 2026-09-29; cloud hub optional |
| Tools | ~30 accessibility actions (tap label / tap list item / grid cell / type / scroll / wait_for_text / open_app / SMS / call / web / memory) | ~90 phone + ~35 `desktop_*`; `read_screen`, `find_on_screen`, `tap_text`, `scroll_to_text`, `wait_for_text`, `screen_history` | Not disclosed | **112 tools**: `get_screen_element`, `tap_screen_element`, `tap_target`, `tap_by_coordinates` (0–1000 + 8×12 grid + 15-part cell), `zoom_screen_region`, `swipe_by_coordinates`, `type_text`, `submit_input`, `wait_for_screen`, `take_screenshot`, `system_action`, vault, camera, ask/alert user, flows, scenes, notebook, wiki, diary, scheduler |
| Screen model | Accessibility tree + ranked label match, grid fallback, optional screenshot, OCR fallback | Accessibility (flags 82, events 2080), `RawSnapshotData` → `CandidateNode` → `RankedSnapshotMatch`, node cap, screen history | Accessibility-based (stated) | Accessibility outline with **indentation = semantics**, e-number ids, `nodes_useful` vs `nodes_total`, `elements_dropped`, auto-screenshot only when the tree is empty |
| Grounding | Label → ranked match → settle-and-verify; grid fallback | Versioned snapshot taps (`screenTapVersioned`, stale node rejected), settle + verify, verification shot returned to model | "Live step display" reported; mechanics undisclosed | Planner/grounder split: `Locator.kt` sends **one** no-tools, no-thinking vision question per tap when the brain's own aim misses; zoom-verify with magenta crosshair before tapping |
| Learned flows | Task recipes (`RecipeStore`) | `rox_routines` (`create_routine`/`list_routines`) | **Learned tasks**: remembers steps, replays with almost no tokens (headline feature) | `flow.record_start/stop`, `save_flow`, `run_flow`, `resume_flow`, `refit_flow` + `flow_status`; `scenes` = learned ways of working |
| Safety | Native blocklist (banking/UPI/cards), OTP/PIN/CVV redaction, link policy, warm Hinglish refusals | `SensitiveAppBlocklist` + `SENSITIVE_AUTH_FIELD_RE` + `PAYMENT_ACTION_RE` + OTP masking on screen + notifications + scrub | "Stops before you pay", off in banking apps, "only acts when you ask" | Vault for secrets; `TurnGuards` (untrusted turns cannot write flows/scenes); user-written guard paragraph the model cannot edit; "stops before final pay/send" |
| Language | Hinglish/Hindi/English natural, script-aware TTS, Hindi-first ASR | Prompt rules for Hindi/Hinglish replies; English-ish Vosk wake | 14 languages incl. Hinglish, Marathi, Bengali, Tamil… | §9 rule: answer in the user's last sentence language; one borrowed English word is not a switch |
| Cost strategy | Local rate limiter shared across chat/agent, provider failover, per-key accounting | Keyword-gated web search, 8-turn history, 100-min `resumeHandle`, pre-warmed WebView | Token plans + streak bonuses; learned tasks cut tokens | Prefix-cache-stable English prompt (no timestamps in system prompt), `ContextPruner` (no model call), local notebook not sent to hub |

## 2. Why Andee's tool use is so good

1. **Element ids, not coordinates.** `get_screen_element` returns `e17*|TextView|好友3|[181,509]` outlines
   with indentation = containment. Hard rule in the schema: if an e-number exists, never compute
   coordinates. `tap_screen_element` rejects stale e-numbers loudly ("unknown element") → tells the model
   to re-dump instead of guessing.
2. **Planner / grounder split.** Measured on their own traces: e-number taps ~80%, zoom-aimed coordinate
   taps ~43%, unaimed <10%. So the brain says *what*, a separate one-shot vision call (`Locator.kt`) says
   *where* — no tools, thinking off, cheapest model.
3. **Device-side hints the model cannot know.** `AimHints` watches "2 coordinate taps in a row changed
   nothing" and injects exactly the way out ("use tap_target, describe the element"). After a
   `screen_changed: false` on an id tap it explains the web-page overlay case. `TreeHelper` explains the
   MIUI blank-tree problem (accessibility connection stale) and asks the user to re-toggle.
4. **Evidence-based loop control.** Wait escalation 3→5→10→20s, never the same wait twice, ~90s turn
   budget; "tool said pressed" ≠ done (verify `type_text` and `request_permissions` result); retry the
   same goal at most twice; `screen_changed: false` is evidence, not a verdict; popup-closing order;
   "scrolling is for browsing, not for locating — use search".
5. **Context discipline without model calls.** `ContextPruner` stubs old tool results (name, size,
   "call it again") and trims old user messages to clock+words; system prompt is cache-stable English
   (timestamps live in the user message so the prefix cache survives).
6. **Tools a person would actually use.** Notebook (`remember`/`recall`) with a sharp "would not knowing
   this make me get it wrong next time?" test, real scheduler (`task`, `notify_rule`), scenes, flows,
   vault (`fill_secret` so the model never sees the password).

## 3. Why Rox understands commands well

- Server-side system prompt + streaming function-call protocol (`toolCall.functionCalls` /
  `toolResponse.functionResponses`), so prompts and tool descriptions change without an APK update.
- Name-normalisation map (`openanyapp/launch_app → open_app`, `flashlight → torch`) collapses model
  vocabulary drift into one real tool.
- Clarification is written as model-facing failure text: "Multiple matching apps found: X, Y. Ask the
  user which one to open."
- Continuity: last 8 turns restored + `resumeHandle` (100 min TTL) + client reconnect backoff
  `[1,2,4,8,10s]`, `isToolCallRunning` guard so tool calls never overlap.
- Safety is regex+list on-device, never prompt-only: blocklist, auth-field regex, payment-action regex,
  OTP masking on both screen text and notifications.
- Weak spot: the user's Gemini key is sent to their server in `init{apiKey}` — "key stays on phone" is
  not true. And 429 is a hard stop ("API quota exceeded").

## 4. Why Bhavishya Momo feels token-light

- Learned-task replay is the whole pitch: record steps once by watching, replay with almost no model
  tokens; asks only when the screen differs.
- Everything else (14 languages, payment pause, banking off) is table-stakes for Indian users, not a
  technical moat.
- Token-plan pricing + streaks monetise the replay; details of the agent loop are not public.

## 5. What AnyaAgent 5.7 already matches

- Native accessibility pipeline with label → ranked match, grid fallback (`TapGrid` + 8×12 grid cells),
  `wait_for_text`, settle-and-verify, optional screenshot, OCR fallback, per-action result messages
  written for the model.
- Native safety: banking/UPI/card blocklist, OTP/PIN/CVV redaction, payment-action refusal, link policy
  with private-IP and named-host checks, warm Hinglish refusals.
- Shared quota: one rate limiter across chat and agent, provider failover, accurate per-key accounting.
- Flows: task recipes + GoalLock resume; JSON-mode only where structured output is needed; key never in
  the APK.
- Language: Hinglish-first prompts, script-aware TTS, Hindi-first ASR order.

## 6. Concrete gaps worth adopting (cheapest first)

> Status (v5.9, branch `fix/anya-reliability-fluency`): items 1–6 are implemented in Anya's own
> code and wording. Nothing was copied from Rox/Andee/Bhavishya — only the behaviour, re-built on
> Anya's own action names and step lines.
> - 1 -> `agent/AimCoach.kt` + `ContextManager.buildPrompt(coach=)` (HINT line, one-shot)
> - 2 -> stale node-number guard in `AgentController.runInner` (Tap/LongPress index outside the
>   live snapshot never executes; queued batch/recipe steps cleared; screen re-read)
> - 3 -> `agent/ScreenHealth.kt` (self-drawn pane vs stale accessibility connection; 3 empty
>   rounds in a row ask the user to toggle Anya once)
> - 4 -> `Conversation` and `SmartChatEngine` stub older turns to 160 chars (newest two stay full)
> - 5 -> `Recipe.sig` + `agent/RecipeReplay.kt`: same starting screen -> saved steps run from the
>   action queue with zero model calls; any miss drops the queue and the model takes over
> - 6 -> `agent/ScreenSpotter.kt` + one-shot block in `AgentController.runInner`: after 2+ taps
>   that change nothing, one screenshot -> JSON grid cell (A1–D6) or visible label, once per goal,
>   only inside the existing vision-shot budget

1. **Device-side aim hint** (Andee `AimHints`): after 2 coordinate/grid taps with no screen change,
   append "the grid keeps landing beside it — try tap_label with the visible text or zoom" to the tool
   result. Pure string work, no new model call.
2. **Stale-id / stale-screen lock**: reject an element index captured before a page change instead of
   tapping a shifted node; return "screen changed, re-read" like Andee's "unknown element".
3. **Empty-tree diagnostics**: distinguish "self-drawn pane" (screenshot attached automatically) from
   "accessibility connection stale" (ask the user to re-toggle accessibility) — today both surface as
   "no elements".
4. **Pruner**: stub tool results older than the newest turn and >600 chars to one line ("tool X, N
   chars, call again") before touching history — saves tokens without a model call.
5. **Learned-flow replay hot path**: Bhavishya's token saving comes from replay without LLM calls when the
   screen signature matches; Anya's recipes re-plan every step.
6. **One-shot vision locator**: only when aim misses twice, a single no-tools "where is X" call; the
   planner/grounder split is the single biggest accuracy jump in Andee's numbers (~43% → ~80% on taps
   where ids exist, and much better than grid on custom-drawn UI).

## 7. What NOT to copy

- Sending the API key to a proxy (Rox) — Anya keeps keys on-device.
- Huge 112-tool surface with English-only descriptions and a 50 KB system prompt — costs tokens on a
  free key and dilutes tool choice; Anya's smaller action set is the right trade-off for one free key.
- Learned flows that can be written by untrusted turns (Andee guards this with `TurnGuards`); any flow
  writer in Anya must be user-only.
