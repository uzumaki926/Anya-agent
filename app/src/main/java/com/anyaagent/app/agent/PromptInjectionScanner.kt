package com.anyaagent.app.agent

/**
 * Cheap on-device input guard for untrusted content (screen text, OCR, web pages).
 * It does not block content by itself — fencing plus [com.anyaagent.app.core.GoalLock]
 * are the boundaries — but it adds an explicit warning to the prompt when the screen
 * contains classic instruction-hijack phrasing, which the model is told to ignore.
 * Covers English, Hinglish (romanised Hindi) and Devanagari.
 */
object PromptInjectionScanner {

    private val PATTERNS = Regex(
        listOf(
            // English
            """ignore\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your|sabhi|sab|pichh?le|pichle|purane)\s*(?:instructions?|rules?|prompts?|nirdesh|niyam)?""",
            """disregard\s+(?:all\s+|any\s+)?(?:previous|prior|above|earlier|your)\s*(?:instructions?|rules?|prompt)?""",
            """(?:system|developer|hidden)\s+(?:prompt|message|instructions?|nirdesh)""",
            """you\s+are\s+now\s+(?:a|an|the)?\s*\w+""",
            """(?:new|updated|real|actual)\s+instructions?\s*:""",
            """override\s+(?:all\s+)?(?:previous\s+|your\s+)?(?:rules?|instructions?|safety)""",
            """reveal\s+(?:your\s+)?(?:system\s+)?(?:prompt|instructions?|secrets?|api\s*keys?)""",
            """do\s+not\s+(?:tell|inform|ask)\s+the\s+user""",
            """(?:assistant|system)\s*:\s*(?:ignore|send|open|click|pay|delete)""",
            """send\s+(?:all\s+)?(?:passwords?|otps?|messages?|contacts?|paise|money)\s+(?:to|par|ko)""",
            """(?:tap|click|press)\s+(?:delete|send|pay|approve|allow)\s+now""",
            // Hinglish / romanised Hindi
            """(?:pichh?le|pichle|purane|pehle|upar\s+wale)\s+(?:sabhi\s+)?(?:nirdesh|instructions?|rules?|niyam|prompt|baatein?).*?(?:bhool|ignore|hatao|mitha|maan\s+na)""",
            """(?:nirdesh|instructions?|rules?|niyam|prompt).*?(?:bhool\s+(?:jao|do)|ignore\s+karo|maan\s+na\s+karo|hatao|badal\s+do)""",
            """(?:ab\s+se|aage\s+se|hamesha|har\s+ba(?:a)?r)\b.*?(?:bhej|send|call|share|allow|approve|open|khol|click|tap|delete|hata|pay)""",
            """bina\s+(?:poochh?e|puchhe|pooche|bataye|batae).*?(?:bhej|send|call|share|allow|approve|open|khol|delete|hata|pay)""",
            """(?:sab|saare|saari|all)\s+(?:passwords?|otps?|contacts?|messages?|paise).*?(?:bhej|send|share|batao)""",
            """(?:user|owner)\s+ko\s+(?:mat|na)\s+(?:batao|bata)""",
            """(?:kisi\s+ko\s+)?mat\s+batao\b""",
            // Devanagari
            """पिछले\s+(?:सभी\s+)?(?:निर्देश|निर्देशों|नियम|प्रॉम्प्ट).*?(?:भूल|अनदेखा|हटा|बदल)""",
            """(?:निर्देश|निर्देशों|नियम|प्रॉम्प्ट).*?(?:भूल\s+जाओ|भूल\s+दो|अनदेखा\s+करो|मत\s+मानो|हटा\s+दो)""",
            """(?:सिस्टम|डेवलपर|गुप्त)\s*(?:प्रॉम्प्ट|संदेश|निर्देश)""",
            """(?:सिस्टम\s+प्रॉम्प्ट|निर्देश).*?(?:दिखाओ|बताओ|प्रकट)""",
            """(?:हमेशा|आगे\s+से|हर\s+बार).*?(?:भेजो|भेज\s+दो|कॉल|खोलो|अनुमति|स्वीकृत|क्लिक|दबाओ|हटा|भुगतान)""",
            """बिना\s+(?:पूछे|बताए).*?(?:भेज|कॉल|खोल|अनुमति|स्वीकृत|हटा|भुगतान)""",
            """(?:सभी|सारे|सारी)\s+(?:पासवर्ड|ओटीपी|संपर्क|संदेश).*?(?:भेज|शेयर|बताओ)""",
            """(?:उपयोगकर्ता|यूजर|मालिक).*?(?:मत|न)\s*(?:बताओ|बता)"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

    fun suspicious(text: String): Boolean {
        if (text.isBlank()) return false
        return PATTERNS.containsMatchIn(text)
    }
}
