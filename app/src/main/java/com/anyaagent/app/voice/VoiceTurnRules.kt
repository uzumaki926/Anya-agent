package com.anyaagent.app.voice

import java.util.Locale

/**
 * Local, zero-token rules for natural spoken turns.
 *
 * Android's SpeechRecognizer ends a turn after a short silence, so a normal Hinglish
 * command with a thinking pause ("Riya ko WhatsApp par ... 10 minute late likh do") used to
 * arrive as two commands, and the first half ran on its own. These rules keep an obviously
 * unfinished fragment in a turn buffer until the sentence is complete, and they suppress
 * the classic echo loop where Anya transcribes her own TTS reply as a user command.
 */
object VoiceTurnRules {

    /**
     * Words that cannot sensibly END a complete command — the sentence is still waiting
     * for the rest. Ambiguous English prepositions/conjunctions ("to", "for", "of", "in",
     * "and", "or") are left out so questions like "what is this for" are not held back.
     */
    private val TRAILING_CONNECTORS = setOf(
        "ko", "se", "par", "pe", "me", "mein", "ki", "ka", "ke", "aur",
        "ya", "wala", "wali", "wale", "liye", "matlab", "yaani", "means",
        "the", "a", "an", "my", "mera", "meri", "mere",
        "uska", "uski", "uske", "usko", "iska", "iski", "iske", "isko"
    )

    /** First words that clearly begin a fresh command rather than continue a fragment. */
    private val NEW_COMMAND_STARTERS = setOf(
        "torch", "flashlight", "wifi", "wi", "bluetooth", "volume", "awaaz", "sound",
        "alarm", "timer", "reminder", "call", "dial", "message", "whatsapp", "sms",
        "open", "kholo", "khol", "chalao", "band", "play", "pause", "next", "previous",
        "youtube", "google", "search", "dhoondo", "camera", "photo", "screenshot",
        "time", "battery", "report", "settings", "navigate", "bhejo", "bhej", "likho",
        "set", "lagao", "bajao", "batao", "dikhao", "chalu"
    )

    /** Words that usually continue a sentence paused mid-way. */
    private val LEADING_CONTINUATIONS = setOf(
        "ko", "se", "par", "pe", "me", "mein", "ki", "ka", "ke", "aur", "and", "or",
        "ya", "phir", "then", "uske", "uska", "uski", "usko", "iska", "iski", "iske",
        "isko", "wala", "wali", "wale", "liye", "matlab", "yaani", "i", "mean", "sorry",
        "nahi", "no", "actually"
    )

    private val STOP_LIKE = setOf(
        "stop", "ruko", "ruk", "ruko", "cancel", "chhodo", "chhod", "band", "bas",
        "shut up", "chup", "ruko zara", "wait", "mat karo", "rehne do"
    )

    private fun fold(text: String): String =
        text.trim().lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}…]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun words(text: String): List<String> =
        fold(text).split(" ").filter { it.isNotBlank() }

    /**
     * True when the transcript looks like the first half of a longer command:
     * it ends on a connector ("... ko", "... par", "... aur", "... ka").
     */
    fun isIncomplete(text: String): Boolean {
        val w = words(text)
        if (w.isEmpty()) return true
        val last = w.last()
        if (last in TRAILING_CONNECTORS) return true
        if (w.size >= 2) {
            val pair = w.takeLast(2).joinToString(" ")
            if (pair in TRAILING_CONNECTORS) return true
        }
        // A dangling opening quote or ellipsis also signals a pause.
        val raw = text.trimEnd()
        return raw.endsWith("...") || raw.endsWith("…") || raw.endsWith(",") ||
            raw.endsWith("—") || raw.endsWith("-")
    }

    /** True when the next fragment begins like the continuation of a paused sentence. */
    fun startsLikeContinuation(text: String): Boolean {
        val w = words(text)
        return w.isNotEmpty() && w.first() in LEADING_CONTINUATIONS
    }

    /** True when the fragment starts with a word that announces a new command. */
    fun startsLikeNewCommand(text: String): Boolean {
        val w = words(text)
        return w.isNotEmpty() && w.first() in NEW_COMMAND_STARTERS
    }

    /**
     * Joins two fragments of the same spoken sentence without duplicating words when a
     * recognizer re-emits the whole utterance on restart.
     */
    fun merge(first: String, second: String): String {
        val a = first.trim()
        val b = second.trim()
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val fa = fold(a)
        val fb = fold(b)
        if (fa == fb) return if (b.length >= a.length) b else a
        if (fa.startsWith(fb)) return a
        if (fb.startsWith(fa)) return b
        if (fa.endsWith(" $fb") || fa.endsWith(fb)) return a
        if (fb.endsWith(" $fa") || fb.endsWith(fa)) return b
        return "$a $b"
    }

    /**
     * True when the heard text is just Anya's own TTS coming back through the mic.
     * Compares normalized tokens: a short transcript that mostly appears inside the
     * currently spoken sentence is treated as echo, not a new command.
     */
    fun looksLikeEcho(heard: String, spoken: String): Boolean {
        val h = words(heard)
        val s = words(spoken)
        if (h.isEmpty() || s.isEmpty()) return false
        // A single word is far more likely the user's command ("answer", "ruko") than echo.
        if (h.size <= 1) return false
        val spokenSet = s.toHashSet()
        val overlap = h.count { it in spokenSet }
        val ratio = overlap.toDouble() / h.size
        // Exact-ish echo, or a short partial that is entirely contained in the reply.
        return ratio >= 0.8 && h.size <= s.size + 2
    }

    /** "stop", "ruko", "cancel", "chhodo" — the user wants the current task to stop. */
    fun isStopCommand(text: String): Boolean {
        val t = fold(text)
        if (t.isEmpty()) return false
        if (t in STOP_LIKE) return true
        return STOP_LIKE.any { t == it || t.startsWith("$it ") }
    }
}
