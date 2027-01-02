package com.anyaagent.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.anyaagent.app.AnyaApp
import com.anyaagent.app.agent.AgentAction

enum class AnyaStatus { IDLE, LISTENING, THINKING, ACTING, SPEAKING, ERROR }

/** Asks the user "did this work?" right after a task ends, so Anya can learn from it. */
data class FeedbackPrompt(
    val goal: String,
    val actions: List<String>,
    val plan: List<String> = emptyList(),
    /** Signature of the screen the task started on, for zero-token replay next time. */
    val sig: String = ""
)

/** A step that waits for the user's yes before it runs. */
data class PendingRun(
    val task: String,
    val steps: List<String>,
    val action: AgentAction,
    /** Original user request carried across confirmation (never a model rewrite). */
    val originalRequest: String? = null,
    /** User-authored scene/skill/recipe authority lines. */
    val trustedAuthority: List<String> = emptyList()
)

/**
 * The one place the UI and the services agree on what Anya is doing right now.
 */
object AppState {

    private val _status = MutableStateFlow(AnyaStatus.IDLE)
    val status: StateFlow<AnyaStatus> = _status

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    /** What Anya is doing at this second, shown under the avatar. */
    private val _caption = MutableStateFlow("")
    val caption: StateFlow<String> = _caption

    /** Step progress shown in the floating panel: "2/5 done · 40%" + the current step. */
    data class Progress(val total: Int, val done: Int, val step: String)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    fun setProgress(progress: Progress?) {
        _progress.value = progress
    }

    /** A step waiting for the user's confirmation. */
    private val _pending = MutableStateFlow<PendingRun?>(null)
    val pending: StateFlow<PendingRun?> = _pending

    /** Set when a task ends and the user has not said yet whether it worked. */
    private val _feedback = MutableStateFlow<FeedbackPrompt?>(null)
    val feedback: StateFlow<FeedbackPrompt?> = _feedback

    /** True while the full-screen call-style live voice session is active. */
    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall

    /** Epoch millis when the live voice call started, for the call timer. */
    private val _callStartedAt = MutableStateFlow(0L)
    val callStartedAt: StateFlow<Long> = _callStartedAt

    /** True while the live call microphone is muted. */
    private val _callMuted = MutableStateFlow(false)
    val callMuted: StateFlow<Boolean> = _callMuted

    fun startCall() {
        if (!_inCall.value) {
            _callStartedAt.value = System.currentTimeMillis()
        }
        _inCall.value = true
        _callMuted.value = false
    }

    fun endCall() {
        _inCall.value = false
        _callStartedAt.value = 0L
        _callMuted.value = false
    }

    fun setCallMuted(muted: Boolean) {
        _callMuted.value = muted
    }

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

    @Synchronized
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
