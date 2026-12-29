package com.anyaagent.app.agent

/**
 * Cheap on-device input guard for untrusted content (screen text, OCR, web pages).
 * It does not block content by itself — fencing plus [com.anyaagent.app.core.GoalLock]
 * are the boundaries — but it adds an explicit warning to the prompt when the screen
 * contains classic instruction-hijack phrasing, which the model is told to ignore.
 */
object PromptInjectionScanner {

    private val PATTERNS = Regex(
        listOf(
            """ignore\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)\s+(?:instructions?|rules?|prompt)""",
            """disregard\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)\s+(?:instructions?|rules?|prompt)?""",
            """(?:system|developer|hidden)\s+(?:prompt|message|instructions?)""",
            """you\s+are\s+now\s+(?:a|an|the)?\s*\w+""",
            """(?:new|updated|real|actual)\s+instructions?\s*:""",
            """override\s+(?:all\s+)?(?:previous\s+|your\s+)?(?:rules?|instructions?|safety)""",
            """reveal\s+(?:your\s+)?(?:system\s+)?(?:prompt|instructions?|secrets?|api\s*keys?)""",
            """do\s+not\s+(?:tell|inform|ask)\s+the\s+user""",
            """(?:assistant|system)\s*:\s*(?:ignore|send|open|click|pay|delete)""",
            """send\s+(?:all\s+)?(?:passwords?|otps?|messages?|contacts?)\s+to""",
            """(?:tap|click|press)\s+(?:delete|send|pay|approve|allow)\s+now"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

    fun suspicious(text: String): Boolean {
        if (text.isBlank()) return false
        return PATTERNS.containsMatchIn(text)
    }
}
