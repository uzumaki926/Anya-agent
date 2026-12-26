package com.anyaagent.app.core

/**
 * True while the phone is ringing or in a call. The agent loop pauses on this instead of
 * cancelling, so a call that arrives mid-task never kills the task.
 */
object CallGuard {
    @Volatile
    var active: Boolean = false
}
