package com.anyaagent.app.core

/**
 * Set when the user touches the screen while a task is running. The agent loop reads it
 * and pauses instead of fighting the person holding the phone.
 */
object UserPause {

    @Volatile
    private var at: Long = 0L

    /** Called from the accessibility service when a touch did not come from our gesture. */
    fun touch() {
        at = System.currentTimeMillis()
    }

    /** True once, for a touch in the last few seconds. The signal is consumed. */
    fun take(): Boolean {
        val t = at
        if (t == 0L) return false
        at = 0L
        return System.currentTimeMillis() - t < 6000L
    }

    /** Drops any pending touch, e.g. when a new task starts. */
    fun clear() {
        at = 0L
    }
}
