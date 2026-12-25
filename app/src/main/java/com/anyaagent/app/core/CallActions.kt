package com.anyaagent.app.core

import android.content.Context

/** What to do when the user taps Answer/Decline on a call notification. */
object CallActions {

    /** Handles an answer or decline command spoken during an incoming call. */
    fun handle(context: Context, said: String): String? {
        val lower = said.lowercase()
        return if (lower.contains("answer") || lower.contains("uthao") || lower.contains("uth")) {
            // Android does not let a third-party app answer calls directly on most versions;
            // the notification buttons are the supported path.
            "Answer button is on the notification — tap it, or say 'Hey Anya answer'."
        } else if (lower.contains("decline") || lower.contains("kate") || lower.contains("reject")) {
            "Decline button is on the notification — tap it, or say 'Hey Anya decline'."
        } else {
            null
        }
    }
}
