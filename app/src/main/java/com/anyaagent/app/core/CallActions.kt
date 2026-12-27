package com.anyaagent.app.core

import android.content.Context
import android.telecom.TelecomManager
import com.anyaagent.app.service.RecentEvents

/**
 * One place that answers or declines a ringing call. Called from the call-announce voice
 * listener (inside AgentForegroundService) and from the Answer / Decline buttons on the
 * call notification, so both paths behave the same.
 */
object CallActions {

    private val ANSWER = listOf(
        "answer", "attend", "utha", "uthao", "haan", "ha", "le lo", "pick", "receive", "ji", "yes"
    )
    private val REJECT = listOf(
        "reject", "kato", "kaat", "cut", "nahi", "na", "decline", "band", "no"
    )

    /** Returns the sentence to speak, or null when the words were not a call command. */
    fun handle(context: Context, said: String): String? {
        val t = said.lowercase().trim()
        if (t.isEmpty()) return null
        val telecom = context.getSystemService(TelecomManager::class.java)
        // ANSWER_PHONE_CALLS is a runtime permission: only call the telecom API when it
        // is actually granted (lint MissingPermission, and no SecurityException at run time).
        val canAnswer = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.ANSWER_PHONE_CALLS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return when {
            REJECT.any { t.contains(it) } -> {
                if (canAnswer) runCatching { telecom?.endCall() }
                RecentEvents.markCallOutcome("declined")
                "Call declined."
            }
            ANSWER.any { t.contains(it) } -> {
                val ok = canAnswer && runCatching { telecom?.acceptRingingCall() }.isSuccess
                RecentEvents.markCallOutcome(if (ok) "answered" else "missed")
                if (ok) "Answering the call." else "Could not answer the call — pick it up on screen."
            }
            else -> null
        }
    }
}
