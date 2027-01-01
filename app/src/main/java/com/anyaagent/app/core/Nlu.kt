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
        "usi", "isi", "usme", "isme", "us number", "is number", "usi number", "isi number",
        "wahi", "wahi wala", "vahi", "yehi", "ye wala", "wo wala", "yeh wala", "woh wala",
        // Bare deictic pronouns: "yeh kya hai", "woh batao", "usme kya hai".
        "yeh", "ye", "woh", "wo", "yeh wala", "woh wala",
        "phir se", "fir se", "phir", "fir",
        // Common follow-up fragments that only make sense with the previous turn.
        "kyun", "kyu", "kyon", "kaise", "matlab", "then", "why", "how",
        "dobara", "aur bhi", "aur zyada", "isko bhi", "waha", "wahan", "upar wala",
        "neeche wala", "pehla wala", "agla", "pichla", "same", "again", "that one",
        "this one", "it", "that", "this", "those", "them",
        // Hinglish command follow-ups that only name a thing the previous turn mentioned.
        "unko", "unhe", "unse", "inko", "inhe", "inse", "usko", "unme", "inme",
        "woh number", "wo number", "uska number", "uski number",
        "usi wale", "usi wala", "upar wale", "neeche wale", "us wale", "is wale",
        "woh wale", "yeh wale"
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

    // Clock/unit words that count as "time tokens" for a numeric self-correction.
    // Calendar words such as "aaj"/"kal" are deliberately excluded: "aaj nahi karna"
    // is a negation, not a correction.
    private const val TIME_UNIT =
        "(?:baje|bajkar|minute|minutes|min|second|seconds|sec|am|pm|बजे|मिनट|सेकंड)"

    // One side of a numeric/time correction: a number (optionally with its unit) or a
    // bare time unit ("minute nahi second").
    private const val TIME_VALUE =
        "(?:\\d[\\d:]*(?:\\s*$TIME_UNIT)?|$TIME_UNIT)"

    // "<wrong> ko/se/par/pe/baje nahi <right> <same connector>" -> "<right> <connector>".
    private val CORRECTION_KO = Regex(
        "\\b[\\p{L}\\d]+\\s+(ko|se|par|pe|baje)\\s+(?:nahi|nai|na)\\s+([\\p{L}\\d]+\\s+\\1)\\b",
        RegexOption.IGNORE_CASE
    )

    // A lone "nahi" between two ordinary words is a negation and must be preserved.
    // The single-nahi rewrite is therefore limited to numeric/time slips:
    // "7 nahi 8 baje" -> "8 baje", "8 baje nahi 9 baje" -> "9 baje".
    private val CORRECTION_TIME = Regex(
        "\\b$TIME_VALUE\\s+(?:nahi|nai|na)\\s+($TIME_VALUE)\\b",
        RegexOption.IGNORE_CASE
    )

    // Explicit correction cues may retract an ordinary word:
    // "<wrong> nahi nahi/no wait/i mean/sorry <right>" -> "<right>".
    // A bare "nahi" is intentionally NOT one of these cues.
    private val CORRECTION_CUE_MID = Regex(
        "\\b[\\p{L}\\d]+\\s+(?:nahi\\s+nahi|no\\s+wait|i\\s+mean|sorry)\\s+([\\p{L}\\d]+)\\b",
        RegexOption.IGNORE_CASE
    )

    // A cue at the start of the utterance has no wrong token before it; just drop the cue:
    // "nahi nahi 8 baje" -> "8 baje", "no wait Ratan ko call" -> "Ratan ko call".
    private val CORRECTION_CUE_LEAD = Regex(
        "^\\s*(?:nahi\\s+nahi|no\\s+wait|i\\s+mean|sorry)\\b[\\s,]*",
        RegexOption.IGNORE_CASE
    )

    /**
     * Resolves simple inline speech corrections WITHOUT inverting real negations.
     *
     *  - "satyam ko nahi ratan ko call karo" -> "ratan ko call karo" (connector pattern)
     *  - "7 nahi 8 baje" -> "8 baje" (numeric/time slip only)
     *  - "nahi nahi 8 baje" / "no wait 8 am" -> "8 baje" / "8 am" (explicit cue)
     *  - "message nahi bhejo", "aaj nahi karna", "phone nahi chal raha" stay intact:
     *    a lone "nahi" between ordinary words is a prohibition/negation, not a correction.
     */
    fun extractSelfCorrection(text: String): String {
        var t = text
        // 1. "<wrong> ko nahi <right> ko" connector form (kept from the original).
        t = CORRECTION_KO.replace(t, "$2")
        // 2. Explicit cue with a retracted word before the cue ("Riya nahi nahi Ratan").
        t = CORRECTION_CUE_MID.replace(t, "$1")
        // 3. Explicit cue leading the utterance ("nahi nahi 8 baje").
        t = CORRECTION_CUE_LEAD.replace(t, "")
        // 4. Numeric/time-only single "nahi" slip ("7 nahi 8 baje").
        t = CORRECTION_TIME.replace(t, "$1")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * True when the sentence only makes sense with the previous turn. Matching uses
     * word boundaries (not padded substring checks) so punctuation and edges are handled
     * and short forms such as "ye"/"phir" never match inside a longer word.
     */
    fun refersBack(raw: String): Boolean {
        val t = normalize(raw)
        if (t.isEmpty()) return false
        return BACK_REFERENCES.any { ref ->
            Regex("\\b" + Regex.escape(ref) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)
        }
    }

    /**
     * "aur" / "and" / "phir" / "then" at the start: the user is adding to the last task
     * or asking what happens next.
     */
    fun isContinuation(raw: String): Boolean {
        val t = normalize(raw)
        return t.startsWith("aur ") || t.startsWith("and ") || t.startsWith("also ") ||
            t.startsWith("phir ") || t.startsWith("fir ") || t.startsWith("then ") ||
            t.startsWith("uske baad ") || t.startsWith("iske baad ") ||
            t.startsWith("achha ") || t.startsWith("accha ") || t.startsWith("ab ") ||
            t.startsWith("theek hai ") || t.startsWith("ok ") || t.startsWith("okay ") ||
            // Short spoken fragment ("tha ...") after an earlier clause.
            t.startsWith("tha ")
    }

    /** True when the sentence asks what was said earlier, so it needs the chat history. */
    fun asksAboutEarlierTurn(raw: String): Boolean {
        val t = normalize(raw)
        return EARLIER_TURN_REFERENCES.any { t.contains(it) }
    }
}
