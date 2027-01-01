package com.anyaagent.app.core

import com.anyaagent.app.llm.LlmTurn

/**
 * The last few turns of the chat, ready to send with the next prompt so Anya keeps the
 * thread: "iska matlab kya hai?", "wahi wala lagao", "phir se bolo".
 *
 * The history lives in AppState.messages (the same list the chat shows), so it survives
 * until the user clears the chat.
 */
object Conversation {

    /** How many messages (user + Anya) can go with a prompt for a follow-up/short turn. */
    const val KEEP = 8

    /**
     * Cap per message in the history. Old task results and long replies used to be
     * resent word for word with every call — the main reason a free-tier key ran out.
     */
    const val MAX_TURN_CHARS = 600

    /**
     * Cheap continuity floor: even a self-contained command carries this many most recent
     * turns, so "yeh kya hai" / "kyun" / "phir kya hua" still have the immediate thread.
     */
    private const val ALWAYS_RECENT_TURNS = 2

    /** Utterances at or below this word count are treated as short and get the full window. */
    private const val SHORT_UTTERANCE_WORDS = 6

    /** History turns, oldest first, not including the message being handled now. */
    fun turns(limit: Int = KEEP): List<LlmTurn> {
        val all = AppState.messages.value
        if (all.size <= 1) return emptyList()
        // Drop the last message when it is the user's current line (it is added before the
        // prompt is built), so it is not sent twice.
        val list = if (all.last().fromUser) all.dropLast(1) else all
        return list.takeLast(limit).map { m ->
            val flat = m.text.replace("\n", " ").trim()
            val text = if (flat.length <= MAX_TURN_CHARS) flat
            else flat.take(MAX_TURN_CHARS - 1) + "…"
            LlmTurn(fromUser = m.fromUser, text = text)
        }
    }

    /**
     * History selection for the next prompt.
     *
     * Continuity fix: the two most recent turns are ALWAYS included when any history exists,
     * because short follow-ups such as "yeh kya hai", "kyun" or "phir kya hua" do not always
     * contain a recognised back-reference. The full [KEEP]-turn window is sent when the
     * sentence points back, continues, is a one-word reply, asks about an earlier turn, or is
     * simply short (<= [SHORT_UTTERANCE_WORDS] words). Long, self-contained commands only pay
     * for the cheap two-turn floor.
     */
    fun turnsFor(rawUtterance: String, limit: Int = KEEP): List<LlmTurn> {
        val text = rawUtterance.trim()
        if (text.isEmpty()) return emptyList()
        val normalized = Nlu.normalize(text)
        val wordCount = normalized.split(" ").count { it.isNotBlank() }
        val oneWord = wordCount <= 1
        val short = wordCount <= SHORT_UTTERANCE_WORDS
        val needsHistory = Nlu.refersBack(text) || Nlu.isContinuation(text) || oneWord ||
            Nlu.asksAboutEarlierTurn(text)
        val recent = turns(limit)
        if (recent.isEmpty()) return emptyList()
        return if (needsHistory || short) recent else recent.takeLast(ALWAYS_RECENT_TURNS)
    }

    /** Older conversation lines outside the active [KEEP] window, compressed into one brief line. */
    fun earlierSummary(limit: Int = KEEP): String {
        val all = AppState.messages.value
        val list = if (all.isNotEmpty() && all.last().fromUser) all.dropLast(1) else all
        if (list.size <= limit) return ""
        val older = list.dropLast(limit).takeLast(8)
        val summary = older.joinToString(" | ") { m ->
            (if (m.fromUser) "U" else "A") + ": " + m.text.replace("\n", " ").take(120)
        }
        return summary.take(400)
    }

    /** The last thing the user said that is not the current message. */
    fun lastUserLine(): String =
        AppState.messages.value.lastOrNull { it.fromUser && it.text.isNotBlank() }?.text.orEmpty()

    /**
     * The get_context tool's answer: one short block with the conversation so far, the result
     * list that is on screen and the remembered facts. Kept small on purpose — it goes
     * into the prompt.
     */
    fun contextBlock(userNote: String = "", limit: Int = 6): String = buildString {
        val recent = AppState.messages.value.takeLast(limit)
        if (recent.isNotEmpty()) {
            append("conversation: ")
            append(
                recent.joinToString(" | ") { m ->
                    (if (m.fromUser) "user" else "anya") + ": " + m.text.replace("\n", " ").take(140)
                }
            )
            append(". ")
        }
        if (userNote.isNotBlank()) append("about the user: ").append(userNote.take(360)).append(". ")
        val earlier = earlierSummary()
        if (earlier.isNotBlank()) append("earlier: ").append(earlier.take(220)).append(". ")
        if (LastResult.hasList()) {
            append("result list on screen: yes, last tapped row ").append(LastResult.lastTapped() + 1)
            append(". ")
        }
        if (isEmpty()) "no context yet"
    }
}
