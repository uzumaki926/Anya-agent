package com.anyaagent.app.core

import com.anyaagent.app.AnyaApp
import com.anyaagent.app.llm.LlmTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Turns the pending old chat into the rolling summary, using the app's model router.
 *
 * - Runs in the background (IO), never on the UI thread.
 * - One run at a time. A run that fails leaves the pending messages in place; the next
 *   [kick] retries them.
 * - If the pending queue is too big ([ConversationSummary.PENDING_CAP]), the messages are
 *   folded without the model, so the queue never grows without limit.
 */
object ConversationSummarizer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var running = false

    fun kick() {
        synchronized(lock) {
            if (running) return
            running = true
        }
        scope.launch {
            try {
                summarisePending()
            } finally {
                synchronized(lock) { running = false }
            }
        }
    }

    private suspend fun summarisePending() {
        val log = AnyaApp.sessionLog
        val pending = log.loadPending()
        if (pending.isEmpty()) return

        if (pending.size > ConversationSummary.PENDING_CAP) {
            val folded = ConversationSummary.fold(log.loadSummary(), pending)
            log.commitSummary(pending.size, folded)
            return
        }

        val note = runCatching {
            AnyaApp.router.chat(
                system = ConversationSummary.SYSTEM_PROMPT,
                turns = listOf(
                    LlmTurn(
                        fromUser = true,
                        text = ConversationSummary.buildInput(log.loadSummary(), pending)
                    )
                ),
                image = null
            ).text
        }.getOrNull()?.let { ConversationSummary.clean(it) } ?: return

        log.commitSummary(pending.size, note)
    }
}
