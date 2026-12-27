package com.anyaagent.app.core

/**
 * Small natural-language front end that runs before the router and the model.
 *
 * It does three jobs:
 *  1. normalise what was said (case, punctuation, filler words, common Hinglish spellings),
 *  2. rewrite the handful of phrasings the local router understands into a known shape,
 *  3. say whether the sentence points back at the previous turn ("iska", "usko", "wahi",
 *     "phir se", "aur bhi") — if it does, the conversation history must go with the prompt.
 */
object Nlu {

    private val FILLERS = listOf(
        "please", "plz", "zara", "bhai", "yaar", "yar", "suno", "dekho", "hey", "arre",
        "actually", "bas", "thoda", "just", "kindly"
    )

    /** Spellings people actually type, mapped to the word the router knows. */
    private val SPELLINGS = listOf(
        "khol do" to "kholo", "kholna" to "kholo", "open karo" to "kholo",
        "chala do" to "chalao", "baja do" to "bajao", "band kar do" to "band karo",
        "kar do" to "karo", "de do" to "do", "bhej do" to "bhejo",
        "dikha do" to "dikhao", "bata do" to "batao", "laga do" to "lagao",
        "bandh karo" to "band karo", "khole" to "kholo", "chalu karo" to "chalu karo"
    )

    private val BACK_REFERENCES = listOf(
        "iska", "iski", "iske", "isko", "uska", "uski", "uske", "usko", "inka", "unki",
        "wahi", "wahi wala", "vahi", "yehi", "ye wala", "wo wala", "phir se", "fir se",
        "dobara", "aur bhi", "aur zyada", "isko bhi", "waha", "wahan", "upar wala",
        "neeche wala", "pehla wala", "agla", "pichla", "same", "again", "that one",
        "this one", "it", "that", "those", "them"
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
}
