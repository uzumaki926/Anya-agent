package com.anyaagent.app.core

import com.anyaagent.app.AnyaApp
import com.anyaagent.app.llm.LlmTurn

/**
 * The last few turns of the chat, ready to send with the next prompt so Anya keeps the
 * thread: "iska matlab kya hai?", "wahi wala lagao", "phir se bolo".
 *
 * The history lives in AppState.messages (the same list the chat shows), so it survives
 * until the user clears the chat.
 */
object Conversation {

    /** How many messages (user + Anya) go with a prompt. */
    const val KEEP = 8

    /** History turns, oldest first, not including the message being handled now. */
    fun turns(limit: Int = KEEP): List<LlmTurn> {
        val all = AppState.messages.value
        if (all.size <= 1) return emptyList()
        // Drop the last message when it is the user's current line (it is added before the
        // prompt is built), so it is not sent twice.
        val list = if (all.last().fromUser) all.dropLast(1) else all
        return list.takeLast(limit).map { m -> LlmTurn(fromUser = m.fromUser, text = m.text) }
    }

    /**
     * Older chat as a short note (see ConversationSummarizer). Empty when there is none.
     * Goes into the system prompt so Anya remembers the thread beyond the last few turns.
     */
    fun summaryBlock(): String {
        val log = AnyaApp.sessionLog
        val pending = log.loadPending()
        // Not summarised yet: show those lines too, so the newest old messages are not lost.
        val note = if (pending.isEmpty()) log.loadSummary()
        else ConversationSummary.fold(log.loadSummary(), pending)
        return note
    }

    /** The last thing the user said that is not the current message. */
    fun lastUserLine(): String =
        AppState.messages.value.lastOrNull { it.fromUser && it.text.isNotBlank() }?.text.orEmpty()

    /**
     * The getrox tool's answer: one short block with the conversation so far, the result
     * list that is on screen and the remembered facts. Kept small on purpose — it goes
     * into the prompt.
     */
    fun contextBlock(userNote: String = "", limit: Int = 6): String = buildString {
        val older = summaryBlock()
        if (older.isNotBlank()) append("earlier chat: ").append(older.replace("\n", " | ")).append(". ")
        val recent = AppState.messages.value.takeLast(limit)
        if (recent.isNotEmpty()) {
            append("conversation: ")
            append(
                recent.joinToString(" | ") { m ->
                    (if (m.fromUser) "user" else "anya") + ": " + m.text.replace("\n", " ").take(90)
                }
            )
            append(". ")
        }
        if (userNote.isNotBlank()) append("about the user: ").append(userNote.take(120)).append(". ")
        if (LastResult.hasList()) {
            append("result list on screen: yes, last tapped row ").append(LastResult.lastTapped() + 1)
            append(". ")
        }
        if (isEmpty()) "no context yet"
    }
}
