# AnyaAgent 5.2 — natural assistant + live call

- **Limits relaxed to payment/secrets only.** Ordinary requests (messages, calls, sharing,
  opening apps, deleting, media and device controls) no longer need request-authority
  approval. Payment/UPI/banking, OTP/password/PIN/CVV/card secrets, secret fields,
  sensitive outgoing text, unsafe URLs, payment apps and system dialogs stay blocked.
- **Natural conversation prompts.** Unified Brain, screen loop and chat prompts now speak
  warmly in English/Hinglish/Hindi, avoid robotic refusals and only refuse payments and
  secrets.
- **Call-style live voice.** New full-screen **Live call** screen (phone button on Home)
  runs on the existing foreground voice service: continuous listening, spoken replies
  even when "Speak replies aloud" is off, transcript, type-instead input, Mute and End
  call, plus notification End call action and Back-button handling.
- **Privacy cleanup.** Settings, Amazon, Flipkart and Myntra are no longer blocked as
  apps; sensitive outgoing text is checked separately. Removed copied brand references
  and renamed the context tool to `get_context`.
- **Tests and docs.** Updated `GoalLockTest`, `DirectOpGuardTest`, `RedactorSafetyTest`,
  `RedactorTest`, `ActionParserToolTest`, `ScreenRenderTest` and documentation.
