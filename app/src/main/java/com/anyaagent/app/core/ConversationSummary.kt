package com.anyaagent.app.core

import com.anyaagent.app.agent.Redactor

/**
 * Rolling, short memory of the older part of the chat.
 *
 * The last [KEEP_VERBATIM] messages go to the model word for word. When the chat grows past
 * [MAX_VERBATIM], the oldest messages leave the screen and wait in the pending queue. The
 * ConversationSummarizer asks the model to merge them into one short note (the summary).
 * If the model is not reachable, [fold] makes a plain one-line-per-message note instead.
 *
 * Pure Kotlin on purpose: no Android types, so it can be unit tested.
 */
object ConversationSummary {

    const val MAX_VERBATIM = 80
    const val KEEP_VERBATIM = 60
    /** Pending messages above this are folded without the model (fallback). */
    const val PENDING_CAP = 60
    const val MAX_CHARS = 1200
    private const val LINE_CHARS = 80

    const val SYSTEM_PROMPT = """You write a short memory note about an older chat between a user and their phone assistant, Anya.
Output plain text only, at most 600 characters, in the same language mix the chat uses (Hinglish is fine).
Keep: the user's name and preferences, people and apps they mention, unfinished or pending tasks, decisions, and facts the user told Anya.
Drop: greetings, small talk and tool details.
Never write passwords, OTPs, card or account numbers, or other secrets.
Output only the note."""

    /** Adds [dropped] (oldest first) to [previous] and returns the new summary (no model). */
    fun fold(previous: String, dropped: List<ChatMessage>): String {
        val all = previous.lines().filter { it.isNotBlank() } + format(dropped)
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

    /** The user message sent to the model: previous note plus the new messages. */
    fun buildInput(previous: String, pending: List<ChatMessage>): String = buildString {
        append("PREVIOUS NOTE:\n")
        append(previous.ifBlank { "none" }.take(MAX_CHARS))
        append("\n\nNEW MESSAGES (oldest first):\n")
        append(format(pending).joinToString("\n"))
    }

    /** Checks and cleans the model's note. Null when it is not usable. */
    fun clean(modelText: String): String? {
        val text = Redactor.mask(modelText.trim()).take(MAX_CHARS).trim()
        return text.ifBlank { null }
    }

    /** One short, masked line per message: "U: ..." or "A: ...". Errors and blanks are skipped. */
    fun format(messages: List<ChatMessage>): List<String> = messages
        .filter { !it.error && it.text.isNotBlank() }
        .map { m ->
            val body = Redactor.mask(squash(m.text)).take(LINE_CHARS)
            (if (m.fromUser) "U: " else "A: ") + body
        }

    /** Keeps the list at [KEEP_VERBATIM] when it has grown past [MAX_VERBATIM]. */
    fun split(messages: List<ChatMessage>): Pair<List<ChatMessage>, List<ChatMessage>> {
        if (messages.size <= MAX_VERBATIM) return Pair(emptyList(), messages)
        val cut = messages.size - KEEP_VERBATIM
        return Pair(messages.take(cut), messages.drop(cut))
    }

    private fun squash(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}
