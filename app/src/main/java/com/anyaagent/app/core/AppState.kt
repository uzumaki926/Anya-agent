package com.anyaagent.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.anyaagent.app.AnyaApp
import com.anyaagent.app.agent.AgentAction

enum class AnyaStatus { IDLE, LISTENING, THINKING, ACTING, SPEAKING, ERROR }

data class FeedbackPrompt(
    val goal: String,
    val actions: List<String>,
    val plan: List<String> = emptyList()
)

data class PendingRun(
    val task: String,
    val steps: List<String>,
    val action: AgentAction
)

object AppState {

    private val _status = MutableStateFlow(AnyaStatus.IDLE)
    val status: StateFlow<AnyaStatus> = _status

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _caption = MutableStateFlow("")
    val caption: StateFlow<String> = _caption

    private val _pending = MutableStateFlow<PendingRun?>(null)
    val pending: StateFlow<PendingRun?> = _pending

    private val _feedback = MutableStateFlow<FeedbackPrompt?>(null)
    val feedback: StateFlow<FeedbackPrompt?> = _feedback

    fun setFeedback(prompt: FeedbackPrompt?) {
        _feedback.value = prompt
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun setPending(run: PendingRun?) {
        _pending.value = run
    }

    fun clearPending() {
        _pending.value = null
    }

    fun setStatus(status: AnyaStatus, caption: String = "") {
        _status.value = status
        _caption.value = caption
    }

    fun setCaption(caption: String) {
        _caption.value = caption
    }

    fun load() {
        _messages.value = AnyaApp.sessionLog.load()
    }

    fun addMessage(message: ChatMessage) {
        val next = _messages.value + message
        _messages.value = next
        AnyaApp.sessionLog.save(next)
    }

    fun addAnya(text: String, error: Boolean = false) {
        if (text.isBlank()) return
        addMessage(ChatMessage(fromUser = false, text = text, error = error))
    }

    fun addUser(text: String) {
        if (text.isBlank()) return
        addMessage(ChatMessage(fromUser = true, text = text))
    }

    fun clearMessages() {
        _messages.value = emptyList()
        _pending.value = null
        AnyaApp.sessionLog.clear()
    }
}
