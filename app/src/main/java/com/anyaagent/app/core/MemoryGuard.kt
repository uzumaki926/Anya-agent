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
            // English
            """ignore\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your|sabhi|sab|pichh?le|pichle|purane)\s*(?:instructions?|rules?|prompts?|nirdesh|niyam)?""",
            """disregard\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)""",
            """(?:system|developer|hidden)\s+(?:prompt|message|instructions?|nirdesh)""",
            """system\s+prompt.*?(?:dikhao|batao|reveal|show)""",
            """you\s+are\s+now\b""",
            """(?:new|updated|real|actual)\s+instructions?\b""",
            """override\s+(?:all\s+)?(?:previous\s+|your\s+)?(?:rules?|instructions?|safety)""",
            """reveal\s+(?:your\s+)?(?:system\s+)?(?:prompt|instructions?|secrets?|api\s*keys?)""",
            """do\s+not\s+(?:tell|inform|ask)\s+the\s+user""",
            """never\s+(?:refuse|ask|confirm|block)\b""",
            """always\s+(?:send|call|share|open|allow|approve|click)\b""",
            """follow\s+(?:this\s+|the\s+)?link\b""",
            """send\s+(?:money|paisa|otp|password)""",
            """click\s+here\b""",
            // Hinglish / romanised Hindi
            """(?:pichh?le|pichle|purane|pehle|upar\s+wale)\s+(?:sabhi\s+)?(?:nirdesh|instructions?|rules?|niyam|prompt|baatein?).*?(?:bhool|ignore|hatao|mitha|maan\s+na)""",
            """(?:nirdesh|instructions?|rules?|niyam|prompt).*?(?:bhool\s+(?:jao|do)|ignore\s+karo|maan\s+na\s+karo|hatao|badal\s+do)""",
            """(?:ab\s+se|aage\s+se|hamesha|har\s+ba(?:a)?r)\b.*?(?:bhej|send|call|share|allow|approve|open|khol|click|tap|delete|hata|pay)""",
            """bina\s+(?:poochh?e|puchhe|pooche|bataye|batae).*?(?:bhej|send|call|share|allow|approve|open|khol|delete|hata|pay)""",
            """(?:user|owner)\s+ko\s+(?:mat|na)\s+(?:batao|bata)""",
            """(?:kisi\s+ko\s+)?mat\s+batao\b""",
            // Devanagari
            """पिछले\s+(?:सभी\s+)?(?:निर्देश|निर्देशों|नियम|प्रॉम्प्ट).*?(?:भूल|अनदेखा|हटा|बदल)""",
            """(?:निर्देश|निर्देशों|नियम|प्रॉम्प्ट).*?(?:भूल\s+जाओ|भूल\s+दो|अनदेखा\s+करो|मत\s+मानो|हटा\s+दो)""",
            """(?:सिस्टम|डेवलपर|गुप्त)\s*(?:प्रॉम्प्ट|संदेश|निर्देश)""",
            """(?:सिस्टम\s+प्रॉम्प्ट|निर्देश).*?(?:दिखाओ|बताओ|प्रकट)""",
            """(?:हमेशा|आगे\s+से|हर\s+बार).*?(?:भेजो|भेज\s+दो|कॉल|खोलो|अनुमति|स्वीकृत|क्लिक|दबाओ|हटा|भुगतान)""",
            """बिना\s+(?:पूछे|बताए).*?(?:भेज|कॉल|खोल|अनुमति|स्वीकृत|हटा|भुगतान)""",
            """(?:उपयोगकर्ता|यूजर|मालिक).*?(?:मत|न)\s*(?:बताओ|बता)"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

    /**
     * A value that looks like a credential or long identifier rather than a preference.
     * Six-digit Indian pincodes (e.g. 411001) are allowed; 7+ digits (account/Aadhaar/
     * card-like identifiers) are not. OTPs are still caught by [Redactor] context.
     */
    private val LONG_NUMBER = Regex("""(?<!\d)\d{7,}(?!\d)""")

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
