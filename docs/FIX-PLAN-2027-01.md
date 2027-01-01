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
