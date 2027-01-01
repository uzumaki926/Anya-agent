package com.anyaagent.app.agent

import com.anyaagent.app.core.MemoryStore
import com.anyaagent.app.core.Prefs

/**
 * Natural-language control of the "About you" memory line, so the user can teach Anya
 * facts by voice/text instead of digging into Settings:
 *
 *   "yaad rakho ki mera naam Rohan hai" / "remember that my name is Rohan"
 *   "mujhe kya yaad hai?"                / "what do you remember?"
 *   "sab bhool jao"                      / "clear memory"
 *
 * The stored note is already injected into every task prompt ([ContextManager]) and into
 * the chat prompts, so remembered facts carry across sessions without a model call.
 */
object MemoryCommand {

    sealed class Command {
        data class Remember(val fact: String) : Command()
        object Forget : Command()
        object Recall : Command()
    }

    private const val MAX_NOTE_CHARS = MemoryStore.MAX_FACTS_CHARS

    private val REMEMBER_HI = Regex(
        "^(?:please\\s+)?(?:(?:mujhe|isko|ise|is\\s+ko)\\s+)?yaad\\s+rakh(?:o|na)" +
            "(?:\\s+(?:ki|ke\\s+liye))?[\\s,:-]*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val REMEMBER_EN = Regex(
        "^(?:please\\s+)?(?:remember|keep\\s+in\\s+mind)(?:\\s+that)?[\\s,:-]*(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val FORGET = Regex(
        "^(?:please\\s+)?(?:" +
            "sab(?:\\s+kuch)?\\s+bhool\\s+jao|" +
            "bhool\\s+jao\\s+sab(?:\\s+kuch)?|" +
            "memory\\s+(?:clear|saaf|delete)\\s+karo|" +
            "(?:clear|wipe|forget)\\s+(?:your\\s+)?memory|" +
            "forget\\s+everything" +
            ")[.!\\s]*$",
        RegexOption.IGNORE_CASE
    )

    private val RECALL = Regex(
        "^(?:" +
            "(?:mujhe|tumhe|tujhe|aapko|tum\\s+ko)\\s+kya\\s+yaad\\s+hai|" +
            "tum\\s+kya\\s+yaad\\s+rakhte\\s+ho|" +
            "what\\s+do\\s+you\\s+remember|" +
            "what\\s+do\\s+you\\s+know\\s+about\\s+me|" +
            "show\\s+(?:me\\s+)?(?:your\\s+)?memory" +
            ")[?\\s]*$",
        RegexOption.IGNORE_CASE
    )

    /**
     * Recognises a memory instruction without touching any storage. Returns null for
     * every ordinary task, so normal requests are never swallowed.
     */
    fun parse(text: String): Command? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (FORGET.matches(t)) return Command.Forget
        if (RECALL.matches(t)) return Command.Recall
        val hi = REMEMBER_HI.matchEntire(t)
        val en = if (hi == null) REMEMBER_EN.matchEntire(t) else null
        // "remember to call mom" is a reminder task, not a fact about the user.
        if (en != null && en.groupValues[1].trimStart().startsWith("to ", ignoreCase = true)) return null
        val match = hi ?: en ?: return null
        val fact = match.groupValues[1]
            .trim()
            .trimEnd('.', '!', '|', '।')
            .replace(Regex("\\s+"), " ")
            .trim()
        return Command.Remember(fact)
    }

    /** Applies a parsed command to [prefs]. Returns the spoken reply, or null if not a memory command. */
    fun handle(text: String, prefs: Prefs): String? {
        parseForgetTopic(text)?.let { topic ->
            val current = prefs.userNote
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val kept = current.filterNot { it.lowercase().contains(topic.lowercase()) }
            return if (kept.size == current.size) {
                "\"$topic\" ke bare mein mujhe kuch yaad nahi tha."
            } else {
                prefs.userNote = kept.joinToString("; ")
                "Theek hai, \"$topic\" maine bhool diya."
            }
        }
        return when (val command = parse(text)) {
            is Command.Remember -> {
                val safe = com.anyaagent.app.core.MemoryGuard.cleanFact(command.fact)
                if (safe == null) {
                    if (command.fact.length < 3) "Kya yaad rakhna hai? Bolo: yaad rakho ki ..."
                    else "Yeh main yaad nahi rakh sakti — password, OTP jaise secrets ya koi instruction main memory mein save nahi karti."
                } else {
                    prefs.userNote = merge(prefs.userNote, safe)
                    "Theek hai, yaad rakh liya."
                }
            }
            Command.Forget -> {
                prefs.userNote = ""
                "Theek hai, maine sab bhool diya."
            }
            Command.Recall -> {
                val note = prefs.userNote.trim()
                if (note.isBlank()) "Abhi mujhe tumhare bare mein kuch yaad nahi hai."
                else "Yaad hai mujhe: $note"
            }
            null -> null
        }
    }

    private fun parseForgetTopic(text: String): String? {
        val t = text.trim()
        val en = Regex("^(?:please\\s+)?forget\\s+(?:about\\s+)?(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(t)?.groupValues?.get(1)?.trim()
        val hi = Regex("^(?:please\\s+)?(.+?)\\s+bhool\\s+jao[.!\\s]*$", RegexOption.IGNORE_CASE)
            .matchEntire(t)?.groupValues?.get(1)?.trim()
        val raw = en ?: hi ?: return null
        val lower = raw.lowercase().trimEnd('.', '!', '?')
        if (lower in setOf("everything", "all", "sab", "sab kuch", "your memory", "memory")) return null
        return raw.trimEnd('.', '!', '?').takeIf { it.length >= 2 }
    }

    /**
     * Adds [fact] to the existing note, de-duplicating and dropping the oldest facts first
     * when the 200-character prompt budget is exceeded.
     */
    fun merge(existing: String, fact: String, limit: Int = MAX_NOTE_CHARS): String {
        val clean = fact.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty() || limit <= 0) return existing.trim().take(limit.coerceAtLeast(0))
        val parts = existing.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(clean, ignoreCase = true) }
            .toMutableList()
        parts.add(clean)
        var joined = parts.joinToString("; ")
        while (joined.length > limit && parts.size > 1) {
            parts.removeAt(0)
            joined = parts.joinToString("; ")
        }
        return if (joined.length > limit) joined.takeLast(limit).trimStart(' ', ';') else joined
    }
}
