package com.anyaagent.app.core

/**
 * True while the phone is ringing or in a call. The agent loop pauses on this instead of
 * cancelling, so a call that arrives mid-task never kills the task.
 *
 * [ringing] and [inRealCall] are updated from the telephony callback even when the call
 * assistant is off, so the live-call voice session can still answer an incoming real call
 * and immediately stop listening.
 */
object CallGuard {
    @Volatile
    var active: Boolean = false

    /** A real incoming call is ringing right now. */
    @Volatile
    var ringing: Boolean = false

    /** A real call has been answered (OFFHOOK) and is still running. */
    @Volatile
    var inRealCall: Boolean = false

    fun setRinging() {
        ringing = true
        inRealCall = false
        active = true
    }

    fun setOffhook() {
        ringing = false
        inRealCall = true
        active = true
    }

    fun setIdle() {
        ringing = false
        inRealCall = false
        active = false
    }
}
