package com.anyaagent.app.core

import android.content.Intent
import java.security.SecureRandom

/**
 * The launcher activity is exported (it must be), so an intent extra by itself is not
 * proof that the user asked Anya to listen. The Quick Settings tile runs in the same
 * app process and attaches a per-process random token; anything else that launches
 * MainActivity with EXTRA_START_LISTENING is ignored instead of opening the microphone.
 */
object ListenTrigger {
    const val EXTRA_START_LISTENING = "com.anyaagent.app.START_LISTENING"
    const val EXTRA_TOKEN = "com.anyaagent.app.LISTEN_TOKEN"

    val token: String = ByteArray(24).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    fun attach(intent: Intent): Intent = intent.putExtra(EXTRA_TOKEN, token)

    fun isValid(intent: Intent?): Boolean {
        if (intent == null) return false
        if (!intent.getBooleanExtra(EXTRA_START_LISTENING, false)) return false
        val supplied = intent.getStringExtra(EXTRA_TOKEN) ?: return false
        if (supplied.length != token.length) return false
        var same = true
        for (i in token.indices) {
            if (supplied[i] != token[i]) same = false
        }
        return same
    }
}
