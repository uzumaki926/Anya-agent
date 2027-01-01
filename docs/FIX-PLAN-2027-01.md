# Anya Reliability, Quota & Fluency Overhaul — Jan 2027

Branch: `fix/anya-reliability-fluency` (from `02c969a`).
Method: read-only audits (voice/conversation, agent-loop/quota, safety gates) + Rox/Andee/Bhavishya research, then delegated implementation waves with CI as the compiler/test gate (no JDK locally; `gh` is authenticated, CI runs on push).

## Owner decisions (locked)
1. Banking/UPI/card/payment apps stay FULLY blocked — no entry, no taps; warm Hinglish refusal telling the user to do it themselves.
2. OTP/password/PIN/CVV/card secrets never typed/sent; unsafe + host-mismatched links stay blocked.
3. Anya's OWN artificial caps removed/generous: Gemini local `rpd=20` hard-stop off; keep rpm/tpm pacing; fix quota accounting/failover; raise step/time/vision/output caps; expose settings.
4. Goal-Lock/Policy "you didn't ask me" refusals relaxed for ordinary actions; only payment/secrets/unsafe-link guards remain.
5. All work inside the repo; nothing installed/run on the phone.

## Verified high-impact defects (evidence)
- `Nlu.extractSelfCorrection` (`core/Nlu.kt:103-106`) rewrites `<word> nahi <word>` to the post-`nahi` token: "message nahi bhejo" -> "bhejo" (negation inversion). Fix: plain `X nahi Y` rewrite only for numeric/time tokens; explicit markers (`nahi nahi`, `no wait`, `i mean`, `sorry`) otherwise.
- `ModelRouter` limiter catch (`ModelRouter.kt:99-103`) `break`s only the inner model while-loop; the outer provider for-loop DOES continue (earlier audit's "aborts failover" claim was wrong). Real issues: 90s cooldown for local daily cap; success-only request counting; non-atomic rpm slot.
- `RateLimiter`: local-TZ day key; attempts not counted; rpm check-then-set race.
- `SmartChatEngine` bypasses RateLimiter/ModelRouter/retry/counters entirely (direct Gemini HTTP, 200 output tokens, 3 tool rounds, 10 history).
- `ActionParser` (`AgentAction.kt:200-255`): say-only/broken JSON -> terminal `Done(done=true)` ignoring model `done`; parse catch speaks exception class; first-brace extraction fragile; unknown op terminal.
- `CompletionVerifier.canSucceedWithoutVisibleChange` is `else -> true` for every action, so no-op taps reset failure counters; failure escalation (vision/DECISION/stop) is dead and loops burn requests.
- Resume resets `spentTokens/visionShots/failures/deadline`; step cap not counted across resumed checkpoint -> "continue" resets caps.
- Conversation history only sent on narrow back-reference words; common Hinglish continuations (`yeh/ye/wo/usme/isme/phir/kyun`) miss; chat route omits earlierSummary; canned English greetings run before the LLM.
- ASR: primary language = device locale; Hinglish misrecognition never retried; silence permanently disables on-device recognizer; in-app VoiceChatController fixed `en-IN`; TTS language fixed at init (English voice reads Hindi).
- Router false positives: `ask()` keyword, `report()` substring "summary/kya hua tha", `listTabs()` "tasks"; chit-chat route precedes user Skills.
- Forced JSON mime on plain CHAT calls; temperature 0.2 flat; prompts cap replies to 1-2 short / <=10-word narration.
- Settings: budget slider max 60k vs pref 200k; maxSteps/timeLimit not exposed though stop messages tell users to change them.
- `BuildConfig.GEMINI_API_KEY` compiled into APK.

## Wave plan & file ownership (avoid parallel-edit conflicts)
- Wave 1 (parallel):
  - A quota/core: `llm/*`, `ai/SmartChatEngine.kt`, `ai/PhoneTools.kt`, SmartChatEngineTest, MainActivity ctor wiring only.
  - D safety/copy: `core/Policy.kt`, `core/GoalLock.kt`, `agent/WebUrlPolicy.kt`, `agent/Redactor.kt` (minimal), refusal branches in `AgentController.kt`/`AssistantBrain.kt`/`ScreenAgentService.kt`, safety tests.
- Wave 2 (parallel, disjoint):
  - C conversation/voice: `voice/*`, `core/Conversation.kt`, `core/Nlu.kt`, `core/CommandRouter.kt`, `agent/DeviceActions.kt`, `agent/Prompts.kt`, `agent/AssistantBrain.kt` (non-refusal), `MainActivity.kt`, conversation tests.
  - B loop/limits: `agent/AgentController.kt` (logic; preserve D copy), `AgentAction.kt`, `CompletionVerifier.kt`, `LoopGuard.kt`, `data/TaskStore.kt` (+ run-counter persistence via Prefs, no Room migration), `AgentForegroundService.kt`, `core/Prefs.kt`, `ui/SettingsScreen.kt`, loop tests.
- Wave 3: integration diff review, push branch, CI green loop via `gh run` + fix agents, adversarial/code review, docs/changelog, final report. Merge to main only after user approval.

## Verification
- No local JDK/Gradle. After each wave: static grep/import sanity by orchestrator; commit per wave; push branch; `gh run watch`/`gh run view`; feed compile/test failures to a build-resolver agent.
- Unit tests are the safety net: Policy/GoalLock/Redactor/Nlu/Conversation/CommandRouter/ActionParser/CompletionVerifier/LoopGuard/SmartChatEngine.

## Reference research
- Rox v1.0.5/1.0.6: hybrid WebView + remote React, Gemini Live-style WS via own proxy (key sent to server — anti-pattern), Vosk offline wake + pre-roll, settle-and-verify + versioned taps, native SensitiveAppBlocklist + payment regex + OTP masking, failure messages written for the model, resumeHandle + backoff [1,2,4,8,10s], keyword-gated grounding.
- Andee (kuafuai/andee, Apache-2.0): accessibility outline + labelled 8x12 grid, screenshot fallback, per-action permission denials, private notebook/scenes, stops before final payment/send.
- Bhavishya/Momo: learned-task replay to cut tokens; off in banking/UPI; asks before pay.

## Wave 3 — final polish brief (after voice + loop waves land)
Files: `llm/LlmTypes.kt`, `llm/GeminiProvider.kt`, `llm/OpenAiCompatProvider.kt`, `llm/ModelRouter.kt`, `agent/Prompts.kt`, `MainActivity.kt`, `app/build.gradle.kts`, optionally `agent/MemoryCommand.kt`.

1. **JSON-mode transport flag (F14):** add `json: Boolean = true` to `LlmProvider.chat` and `ModelRouter.chat` (default keeps all structured callers). Gemini: only put `responseMimeType=application/json` when json=true. OpenAI-compat: only put `response_format` when json=true. Plain-text callers pass `json=false`: AgentController CHAT route (~1023/1046), busy chit-chat in AgentForegroundService (~438), SmartChatEngine.routerTextFallback (~233), DECISION YES/NO call (~968), LINK_READER if it uses router.chat. BRAIN/SYSTEM/PLANNER/action calls stay json=true.
2. **Prompt naturalness (F18/F33/F37):** CHAT/BRAIN reply allowance 2-4 natural sentences (not hard 1-2); SYSTEM `say`/`why` limits raised to complete spoken sentences (~20-25 words); keep JSON envelope for BRAIN/SYSTEM only; reinforce Hinglish matching and warm tone; safety lines already aligned (do not weaken).
3. **BuildConfig key removal (M8):** delete `buildConfigField("String","GEMINI_API_KEY",...)` and the localProps/env key embedding in `app/build.gradle.kts` (keep comments about runtime key); simplify `MainActivity.resolveGeminiKey()` to SecureStore only; grep no other `BuildConfig.GEMINI` refs.
4. **MemoryCommand refusal (~102):** warm Hinglish copy only.
5. **Release:** after final CI green, bump versionName 5.6 -> 5.7 and versionCode 12 -> 13 (only if user wants a new APK), generate CHANGELOG entry, update README status if needed. Merge to main only after explicit user approval.

## CI evidence
- Run 53106903440 (safety commit 264130e): SUCCESS — :app:testDebugUnitTest + assembleDebug/Release.
- Run 53107415921 (safety+quota b1e79a5): SUCCESS — same gates.

### Wave 2/3 CI log (all runs on branch head, workflow_dispatch)
- Run 53155363114 (cfe270c+c557cb7, 213 tests): 1 failure — `CompletionVerifierTest.terminalMetaActionsAreNeverAcceptedAsDone` (Invalid was still accepted as Done). Fixed in `AgentAction.isTerminal()` (Invalid is terminal); shipped in 1c41ffb.
- Run 53155835595 (1c41ffb, Wave 3 polish): compile+test compilation OK, build died with `java.lang.OutOfMemoryError: Metaspace` during `:app:compileDebugUnitTestKotlin` — too many test sources for the old `-Xmx1024m -XX:MaxMetaspaceSize=384m`. Fixed in 1e935f8 (3 GiB heap / 1 GiB metaspace in `gradle.properties`; daemon off, workers.max=1 unchanged).
- Run 53156744441 (1e935f8): see final result below.
- Run 53156744441 (1e935f8, heap/metaspace fix): SUCCESS — `:app:testDebugUnitTest` green (1m46s) and debug+release APK assembled (2m55s).
- Run 53157478322 (e7bdf3a, v5.7 / versionCode 13): SUCCESS — unit tests green, debug+release APK built; artifacts `AnyaAgent-v5.7-apks` downloaded.

### Release v5.7
- `anyaagent-v5.7` published on GitHub targeting `e7bdf3a` with `AnyaAgent-v5.7-release.apk` (11.85 MB) and `AnyaAgent-v5.7-debug.apk` (23.47 MB). Branch still unmerged; merge to `main` awaits user approval.

## Wave 4 — research adoption (v5.8, own implementation, no copying)

Source list: `docs/COMPARISON-AGENTS-ROX-BHAVISHYA-ANDEE-2027.md` §6. Everything below is Anya's
own code, strings and step lines; only the behaviour idea was adopted.

### Grounding loop
- `agent/AimCoach.kt` (new): tap-kind check + a way-out hint after 2+ taps that changed nothing
  (grid/coordinate tap vs element-id tap get different hints; label tap / `scroll_to_text` /
  `look_at_screen`).
- `agent/ContextManager.kt`: `buildPrompt(..., coach)` renders one `HINT:` line (capped 220,
  sanitized) and nothing when null — one-shot, cleared after the prompt is sent.
- `agent/AgentController.kt`:
  - `coachMemo` + `noChangeTapStreak`; hint also appended to `steps`.
  - stale node-number guard: `Tap`/`LongPress` on an index outside the current snapshot never
    executes (note, failures++, full UI dump next, queued batch cleared, 150 ms, re-read).
    `TapListItem` is a 1-based row position, not a node id, so it is deliberately not checked.
  - `ScreenHealth` wiring: readable tree notes the package; empty tree diagnoses
    `SELF_DRAWN` (screenshot/grid coach) vs `STALE_CONNECTION` (coach + at 3 in a row a warm
    Hinglish line telling the user to switch Anya off/on in Accessibility, then finish).
- `agent/ScreenHealth.kt` (new): in-memory package -> last readable time, 30 min window,
  testable via injected `now`.

### Recipe replay without the model
- `core/RecipeStore.kt`: `Recipe.sig` (starting-screen fingerprint, saved with the recipe on
  "haan, chal gaya"); `agent/RecipeReplay.kt` (new) builds the signature and decodes saved action
  codes (`click:3`, `type:2:text`, `grid:B2`, ...); links must be plain http(s), unknown codes
  return null.
- `AgentController.runInner`: when a saved ok recipe matches the current starting screen and
  every code decodes, its actions are queued and run round by round with **zero model calls**;
  a failed/stale step clears the queue and the normal model loop continues with the saved plan.
- `FeedbackPrompt.sig` carries the run's starting signature from the service to the feedback
  dialog; backup JSON stores it too.

### Chat + command understanding
- `agent/Prompts.kt`: BRAIN rules for mixed chat+task in one reply, mid-chat corrections applied
  to the same task, follow-ups resolved from EARLIER history, clarify only when guessing wrong
  has a real cost, phone facts answerable from NOW/CURRENT_SCREEN; CHAT prompt asks for varied
  phrasing (no greeting every turn, no question every turn, never claim an action that did not
  run).
- `core/Conversation.kt`: newest two turns keep 600 chars, older turns become a 160-char stub.
- `ai/SmartChatEngine.kt`: same 160-char stub for older history lines (voice chat).
- `core/Nlu.kt`: more Hinglish command follow-ups (`unko`, `inko`, `woh number`, `uska number`,
  `upar wale`, `is wale`, ...) and continuation openers (`achha`, `ab`, `theek hai`, `ok`).

### Tests added
- `AimCoachTest` (4), `ScreenHealthTest` (5), `RecipeReplayTest` (3),
  `ContextManagerTest.coachHintIsRenderedOnlyWhenPresent`,
  `ConversationTest.olderTurnsAreStubbedWhileNewestStayFull`,
  `NluTest.hinglishCommandFollowUpsAreBackReferences`.

### CI evidence (wave 4)
- Run 53160271605 (6d5e710): FAILED — 1 test: `RecipeReplayTest.unknownOrUnsafeCodesAreRejected`
  (open_url code was split at the `https:` colon). Fixed in 6864be2 (read `open_url:` before the
  generic split).
- Run 53160697695 (6864be2): compile FAILED — not from this wave: a cancelled subagent's
  half-done voice edits (`Speaker.kt` `const val` in a class, `VoiceListener.kt`
  `kotlin.math.minOf`) had been swept in by `git add -A`. Reverted in 7c457b3
  (`Speaker.kt`, `VoiceListener.kt`, `VoiceChatController.kt` back to 6d5e710).
- Run 53161104494 (7c457b3): SUCCESS — unit tests green (all wave-4 tests included), debug +
  release APK assembled.
- Version bump 5.7 -> 5.8 (versionCode 14) + docs: next run.

### CI evidence (v5.8 release)
- Run 53162049975 (47b14ff, version bump + docs): FAILED compile — the cancelled voice subagent's
  half-done `VoiceListener.kt` / `VoiceChatController.kt` edits had been swept in again by
  `git add -A`. Reverted in a0d9128 (`VoiceListener.kt`, `VoiceChatController.kt`, `Speaker.kt`
  back to 6d5e710).
- Run 53162362045 (a0d9128): SUCCESS — unit tests green, debug + release APK assembled.
- Release `anyaagent-v5.8` published from that run (target a0d9128,
  `AnyaAgent-v5.8-release.apk` 11.8 MB / `AnyaAgent-v5.8-debug.apk` 23.5 MB).
- Working rule adopted after two repeat incidents: never `git add -A` from the orchestrator. When
  subagents are idle/cancelled, add explicit file paths only and check `git status` first.

### v5.9 — voice polish, command coverage, one-shot screen spotter
- `voice/Speaker.kt`: spoken text cleanup (extracts the spoken field from JSON, strips markdown /
  code fences, caps long replies around 900 chars).
- `voice/VoiceListener.kt`: AtomicBoolean `starting` guard, error backoff that keeps continuous
  mode alive, one `onFinal` flush per utterance, blank-result retry, `start()` rebuilds languages.
- `ai/VoiceChatController.kt`: ASR language candidates with advance + `EXTRA_MAX_RESULTS=3`.
- `agent/CommandRouter.kt`: Devanagari/Hinglish coverage (alarms, timers, reminders, dial/SMS,
  Wi‑Fi/Bluetooth toggles, connect device, settings display/storage, navigate, camera, screenshot,
  media `lagao`, volume full, time/battery) plus conversation guards so capability/opinion
  questions, generic recaps and no-subject questions fall through to chat/model (`ABOUT_ANYA`,
  `hasConcreteInformationSubject`, `isChitChat` Devanagari, weather cue in `ask()`).
- `agent/ScreenSpotter.kt` (new): pure `systemPrompt` / `userPrompt` / `parse` / `shouldSpot`
  (no org.json — tolerant balanced-JSON scan, grid A1–D6, label fallback), wired into
  `AgentController.runInner` as a per-goal one-shot after a 2+ no-change-tap streak.
- Tests: `ScreenSpotterTest` (21), `CommandCoverageTest` (15), `CommandRouterTest` conversational
  helper + guard cases, `NluTest` exact negation-safe cleanup.
- Local JVM check (repo `.toolchains/`, untracked, not committed): kotlinc 2.1.21 + JUnit on
  CommandRouter/Nlu/LastResult/ScreenSpotter with a check-only ReminderStore stub — 74/74 pass.
- CI run 53166245623 (831ffd4): SUCCESS — unit tests green, debug + release APK assembled.
- Release `anyaagent-v5.9` published from that run, then re-cut at 47adc0f after the spotter
  gating fix (CI run 53171994336 green): target 47adc0f;
  `AnyaAgent-v5.9-release.apk` 11.9 MB / `AnyaAgent-v5.9-debug.apk` 23.5 MB).
- Version bump 5.8 -> 5.9 (versionCode 15) + `SettingsTogglesTest` about label.
