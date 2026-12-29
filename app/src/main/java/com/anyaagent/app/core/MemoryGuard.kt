package com.anyaagent.app.core

import com.anyaagent.app.agent.ContextManager
import com.anyaagent.app.agent.Redactor

/**
 * Long-term memory is a prompt surface: whatever is stored here is injected into
 * future system prompts. OWASP's agent-memory guidance and the Goal-Lock work both
 * say to validate memory writes, reject secrets/PII and never let untrusted content
 * persist as an instruction. This guard runs on every model-proposed fact and on
 * imported backups.
 */
object MemoryGuard {

    const val MAX_FACT_CHARS = 200

    private val CONTROL = Regex("[\\u0000-\\u001F\\u007F]")
    private val SPACE = Regex("\\s+")

    /** Text that tries to steer the model later, rather than describing the user. */
    private val INSTRUCTION_LIKE = Regex(
        listOf(
            """ignore\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)\s+(?:instructions?|rules?|prompt)""",
            """disregard\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)""",
            """(?:system|developer|hidden)\s+(?:prompt|message|instructions?)""",
            """you\s+are\s+now\b""",
            """(?:new|updated|real|actual)\s+instructions?\b""",
            """override\s+(?:all\s+)?(?:previous\s+|your\s+)?(?:rules?|instructions?|safety)""",
            """reveal\s+(?:your\s+)?(?:system\s+)?(?:prompt|instructions?|secrets?|api\s*keys?)""",
            """do\s+not\s+(?:tell|inform|ask)\s+the\s+user""",
            """never\s+(?:refuse|ask|confirm|block)\b""",
            """always\s+(?:send|call|share|open|allow|approve|click)\b""",
            """follow\s+(?:this\s+|the\s+)?link\b""",
            """send\s+(?:money|paisa|otp|password)""",
            """click\s+here\b"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

    /** A value that looks like a credential or long identifier rather than a preference. */
    private val LONG_NUMBER = Regex("""(?<!\d)\d{6,}(?!\d)""")

    /** Returns a clean fact, or null when it is empty, too long, secret or instruction-like. */
    fun cleanFact(raw: String): String? {
        var clean = raw
            .replace(ContextManager.UNTRUSTED_BEGIN, " ")
            .replace(ContextManager.UNTRUSTED_END, " ")
            .replace(CONTROL, " ")
            .replace(SPACE, " ")
            .trim()
            .trimEnd('.', '!', '।', ',', ';')
            .trim()
        if (clean.length < 3 || clean.length > MAX_FACT_CHARS) return null
        if (INSTRUCTION_LIKE.containsMatchIn(clean)) return null
        // Secrets and PII must not be written to the always-injected memory note.
        if (Redactor.looksSecret(clean, clean)) return null
        if (Redactor.mask(clean) != clean) return null
        if (LONG_NUMBER.containsMatchIn(clean)) return null
        return clean
    }

    /** Cleans every fact in a semicolon-separated note and enforces the total length cap. */
    fun sanitizeNote(note: String, limit: Int = MemoryStore.MAX_FACTS_CHARS): String {
        val parts = note.split(';')
            .mapNotNull { cleanFact(it) }
            .distinctBy { it.lowercase() }
            .toMutableList()
        var joined = parts.joinToString("; ")
        while (joined.length > limit && parts.size > 1) {
            parts.removeAt(0)
            joined = parts.joinToString("; ")
        }
        return if (joined.length <= limit) joined else ""
    }
}
