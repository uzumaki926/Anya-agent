# Autonomous agent reliability & safety in AnyaAgent

Research notes and the concrete guards implemented on-device (no new services or
dependencies). Sources: production agentic-architecture guidance (AWS Builder Center,
Dec 2026 — reflection/iteration caps, six guardrail layers), mobile GUI-agent safety
benchmarks (MobileWorldSafety, arXiv:2608.17659; NebulaGuard, arXiv:2612.27884), and
OWASP agent-memory guidance (validate memory writes, never persist untrusted text as
instructions).

## What the research says

1. **A model saying "done" is not evidence.** Completion needs an observable result,
   and reflection loops need a hard iteration cap.
2. **Loops must be broken deterministically.** Prompt instructions alone do not stop
   a model repeating the same action on the same screen.
3. **The user's original intent is the authority boundary.** Screen text, OCR, web
   pages, notifications and model output are untrusted data; they can change *how*
   Anya works, never *what* she is allowed to do.
4. **Memory is a prompt surface.** Anything stored long-term is re-injected into
   future prompts, so memory writes need validation (secrets, PII, instructions).
5. **Runtime controls are cheaper than model controls:** step/token/time budgets,
   circuit breakers, URL/DNS validation and safe storage defaults.
6. **Mobile GUI agents are vulnerable to environmental prompt injection.** Fencing
   plus a warning flag on instruction-like screen text reduces hijack risk, while
   Goal-Lock blocks the consequential actions an injection would try to trigger.

## Implemented in Anya

| Module | Role |
| --- | --- |
| `core/GoalLock.kt` | Freezes the user's request before untrusted content is read; keeps link-opening authority for the user's own words and host. Ordinary actions run naturally; payment is always refused. |
| `agent/LoopGuard.kt` | Rolling `(screen, action)` fingerprint: warns on repeat #2, stops before repeat #3; reset on user correction. |
| `agent/CompletionVerifier.kt` | Rejects a model `done` claim unless the action succeeded and produced an observable screen change (or was a `wait`). |
| `agent/PromptInjectionScanner.kt` | Flags instruction-hijack phrasing in screen/earlier context and adds an explicit warning to the prompt. |
| `core/MemoryGuard.kt` | Validates model-proposed and imported memory facts: rejects secrets, PII, long numbers, fence markers and instruction-like text. |
| `agent/WebUrlPolicy.kt` + `WebSearch.fetchPage` | HTTPS-only page fetching, manual redirect re-validation (max 3 hops), blocks loopback/private/link-local/CGNAT/multicast hosts and DNS answers pointing there. |
| `core/Backup.kt` | Imported backups validate provider IDs/order/TTS choice, sanitize memory, clamp limits and bound recipe fields. |
| `core/DebugDump.kt` | Debug dumps moved from external to internal app storage; redaction still applied before writing. |
| `core/ListenTrigger.kt` | Exported launcher can only start listening when the Quick Settings tile supplies the per-process random token. |
| `core/Policy.kt` | Adds `Kind.OPEN` ("open link/website") to the user-request policy, gating model-proposed `open_url` against injected phishing links; `isHardBlocked` keeps only payment as a hard block. |

## Tests

`GoalLockTest`, `LoopGuardTest`, `CompletionVerifierTest`, `MemoryGuardTest`,
`PromptInjectionScannerTest`, `WebUrlPolicyTest`, `ListenTriggerTest`,
`BackupApplyTest`, plus the existing safety suites (`AgentActionSafetyTest`,
`DirectOpGuardTest`, `ContextManagerTest`, `MemoryCommandTest`).
