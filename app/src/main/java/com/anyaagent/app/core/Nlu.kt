package com.anyaagent.app.core

/**
 * Natural-language front end that runs before the router and the model.
 *
 * It does four jobs:
 *  1. normalise what was said (case, punctuation, filler words, common Hinglish spellings),
 *  2. clean spoken fumbles, hesitations, stutters and self-corrections ("uh... X nahi Y"),
 *  3. rewrite the handful of phrasings the local router understands into a known shape,
 *  4. say whether the sentence points back at the previous turn ("iska", "usko", "wahi",
 *     "phir se", "aur bhi") — if it does, the conversation history must go with the prompt.
 */
object Nlu {

    private val FILLERS = listOf(
        "please", "plz", "zara", "bhai", "yaar", "yar", "suno", "dekho", "hey", "arre",
        "actually", "bas", "thoda", "just", "kindly"
    )

    private val SPOKEN_HESITATIONS = Regex(
        "\\b(?:uh+|um+|uhh+|umm+|erm+|hmm+|ah+|matlab|basically|like|you know|kya bolte hain|kya bolte hai|wo kya|suno na|ek second|ek minute|wait a second|acha suno|accha suno|arre yaar)\\b",
        RegexOption.IGNORE_CASE
    )

    /** Spellings people actually type/say, mapped to the word the router knows. */
    private val SPELLINGS = listOf(
        "khol do" to "kholo", "kholna" to "kholo", "open karo" to "kholo",
        "chala do" to "chalao", "baja do" to "bajao", "band kar do" to "band karo",
        "kar do" to "karo", "de do" to "do", "bhej do" to "bhejo",
        "dikha do" to "dikhao", "bata do" to "batao", "laga do" to "lagao",
        "bandh karo" to "band karo", "khole" to "kholo", "chalu karo" to "chalu karo",
        "chalu kar do" to "chalu karo", "on kar do" to "on karo", "off kar do" to "off karo",
        // Common English/Hinglish ASR splits and spellings for app names.
        "what's app" to "whatsapp", "whats app" to "whatsapp", "what'sapp" to "whatsapp",
        "you tube" to "youtube", "you-tube" to "youtube", "insta gram" to "instagram",
        "flash light" to "flashlight", "wi fi" to "wifi", "blue tooth" to "bluetooth",
        "कर दो" to "karo", "खोल दो" to "kholo", "भेज दो" to "bhejo"
    )

    private val BACK_REFERENCES = listOf(
        "iska", "iski", "iske", "isko", "uska", "uski", "uske", "usko", "inka", "unki",
        "usi", "isi", "us number", "is number", "usi number", "isi number",
        "wahi", "wahi wala", "vahi", "yehi", "ye wala", "wo wala", "yeh wala", "woh wala",
        "phir se", "fir se",
        "dobara", "aur bhi", "aur zyada", "isko bhi", "waha", "wahan", "upar wala",
        "neeche wala", "pehla wala", "agla", "pichla", "same", "again", "that one",
        "this one", "it", "that", "those", "them"
    )

    /** Questions about the conversation itself ("what did I say?", "maine kya kaha tha?"). */
    private val EARLIER_TURN_REFERENCES = listOf(
        "maine kya kaha", "maine kya bola", "maine kya likha", "maine kya pucha",
        "maine kya poocha", "kya kaha tha", "kya bola tha", "kya pucha tha", "kya poocha tha",
        "what did i say", "what did i ask", "what did i tell", "what was my last",
        "what did we talk", "what were we talking", "what did you say",
        "tumne kya kaha", "aapne kya kaha", "kya baat kar rahe", "abhi kya baat", "ab tak kya",
        "pichhli baat", "pichli baat", "pehle kya kaha", "pehle kya bola",
        "last message", "last question", "repeat that", "repeat what"
    )

    /** Lowercase, no punctuation, no filler words, one space between words. */
    fun normalize(raw: String): String {
        var t = raw.lowercase().trim()
        t = t.replace(Regex("[?!।,;]+"), " ")
        t = t.replace(Regex("\\s+"), " ").trim()
        for ((from, to) in SPELLINGS) {
            if (t.contains(from)) t = t.replace(from, to)
        }
        val words = t.split(" ").filter { it.isNotBlank() && it !in FILLERS }
        return if (words.isEmpty()) t else words.joinToString(" ")
    }

    /**
     * Cleans real human speech fumbles while keeping names, numbers and intent intact:
     *  - removes hesitation sounds ("uh", "umm", "matlab", "kya bolte hain")
     *  - collapses accidental word stutters ("call call Ratan" -> "call Ratan")
     *  - resolves simple inline self-corrections ("Satyam nahi Ratan", "7 nahi 8 baje")
     */
    fun cleanSpokenFumbles(raw: String): String {
        var t = raw.trim()
        if (t.isEmpty()) return ""
        t = SPOKEN_HESITATIONS.replace(t, " ")
        t = t.replace(Regex("\\.{2,}|…+"), " ")
        // Collapse immediate consecutive duplicate words from speech stutter ("open open", "ko ko").
        t = t.replace(Regex("\\b([\\p{L}\\d]+)\\s+\\1\\b", RegexOption.IGNORE_CASE), "$1")
        t = extractSelfCorrection(t)
        return t.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Resolves simple inline speech corrections:
     *  - "satyam ko nahi ratan ko call karo" -> "ratan ko call karo"
     *  - "no wait 8 am" / "i mean Ratan" -> drops the retracted token right before the marker.
     */
    fun extractSelfCorrection(text: String): String {
        var t = text
        // Pattern: "<wrong> ko nahi <right> ko" -> "<right> ko"
        t = t.replace(
            Regex("\\b[\\p{L}\\d]+\\s+(ko|se|par|pe|baje)\\s+(?:nahi|nai|na)\\s+([\\p{L}\\d]+\\s+\\1)\\b", RegexOption.IGNORE_CASE),
            "$2"
        )
        // Pattern: "<wrong> nahi <right>" (single-token slip like "7 nahi 8 baje")
        t = t.replace(
            Regex("\\b[\\p{L}\\d]+\\s+(?:nahi\\s+nahi|nahi|no\\s+wait|i\\s+mean|sorry)\\s+([\\p{L}\\d]+)\\b", RegexOption.IGNORE_CASE),
            "$1"
        )
        return t.replace(Regex("\\s+"), " ").trim()
    }

    /** True when the sentence only makes sense with the previous turn. */
    fun refersBack(raw: String): Boolean {
        val t = " " + normalize(raw) + " "
        return BACK_REFERENCES.any { ref -> t.contains(" $ref ") }
    }

    /** "aur" / "and" at the start: the user is adding to the last task. */
    fun isContinuation(raw: String): Boolean {
        val t = normalize(raw)
        return t.startsWith("aur ") || t.startsWith("and ") || t.startsWith("also ")
    }

    /** True when the sentence asks what was said earlier, so it needs the chat history. */
    fun asksAboutEarlierTurn(raw: String): Boolean {
        val t = normalize(raw)
        return EARLIER_TURN_REFERENCES.any { t.contains(it) }
    }
}
