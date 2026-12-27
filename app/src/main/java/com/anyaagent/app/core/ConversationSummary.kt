package com.anyaagent.app.core

import com.anyaagent.app.agent.Redactor

/**
 * Rolling, short memory of the older part of the chat.
 *
 * The last [KEEP_VERBATIM] messages go to the model word for word. When the chat grows past
 * [MAX_VERBATIM], the oldest messages are folded into this summary: one short line each
 * ("U: ..." for the user, "A: ..." for Anya). The summary is capped at [MAX_CHARS]; the oldest
 * lines are dropped first. Folding is deterministic (no extra model call), so it costs no tokens.
 *
 * Pure Kotlin on purpose: no Android types, so it can be unit tested.
 */
object ConversationSummary {

    const val MAX_VERBATIM = 80
    const val KEEP_VERBATIM = 60
    const val MAX_CHARS = 1200
    private const val LINE_CHARS = 80

    /** Adds [dropped] (oldest first) to [previous] and returns the new summary text. */
    fun fold(previous: String, dropped: List<ChatMessage>): String {
        val newLines = dropped
            .filter { !it.error && it.text.isNotBlank() }
            .map { m ->
                val body = Redactor.mask(squash(m.text)).take(LINE_CHARS)
                (if (m.fromUser) "U: " else "A: ") + body
            }
        val all = previous.lines().filter { it.isNotBlank() } + newLines
        // Keep the newest lines that fit in MAX_CHARS.
        val kept = ArrayDeque<String>()
        var total = 0
        for (line in all.asReversed()) {
            if (total + line.length + 1 > MAX_CHARS) break
            kept.addFirst(line)
            total += line.length + 1
        }
        return kept.joinToString("\n")
    }

    /** Keeps the list at [KEEP_VERBATIM] when it has grown past [MAX_VERBATIM]. */
    fun split(messages: List<ChatMessage>): Pair<List<ChatMessage>, List<ChatMessage>> {
        if (messages.size <= MAX_VERBATIM) return Pair(emptyList(), messages)
        val cut = messages.size - KEEP_VERBATIM
        return Pair(messages.take(cut), messages.drop(cut))
    }

    private fun squash(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}
