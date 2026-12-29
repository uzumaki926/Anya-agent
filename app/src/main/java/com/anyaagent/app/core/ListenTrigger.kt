package com.anyaagent.app.core

import android.content.Context
import android.content.Intent
import java.security.SecureRandom

/**
 * The launcher activity is exported (it must be), so an intent extra by itself is not
 * proof that the user asked Anya to listen. The Quick Settings tile attaches a short-lived
 * single-use nonce that is persisted in app-private preferences, so a process kill between
 * the tile tap and MainActivity launch does not silently break listening, while another app
 * still cannot forge the extra.
 */
object ListenTrigger {
    const val EXTRA_START_LISTENING = "com.anyaagent.app.START_LISTENING"
    const val EXTRA_TOKEN = "com.anyaagent.app.LISTEN_TOKEN"

    private const val PREFS = "anya_listen_trigger"
    private const val KEY_TOKEN = "nonce"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val TTL_MS = 90_000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun randomToken(): String =
        ByteArray(24).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }

    /** Issues a fresh single-use nonce valid for a short window, even across process death. */
    @Synchronized
    fun issue(context: Context): String {
        val token = randomToken()
        prefs(context).edit()
            .putString(KEY_TOKEN, token)
            .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + TTL_MS)
            .commit()
        return token
    }

    fun attach(context: Context, intent: Intent): Intent =
        intent.putExtra(EXTRA_TOKEN, issue(context))

    fun isRequested(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_START_LISTENING, false) == true

    /**
     * Validates and consumes the persisted nonce. Forged intents, expired tokens and
     * tokens already used once are rejected.
     */
    @Synchronized
    fun isValid(context: Context, intent: Intent?): Boolean {
        if (!isRequested(intent)) return false
        val supplied = intent?.getStringExtra(EXTRA_TOKEN) ?: return false
        val sp = prefs(context)
        val stored = sp.getString(KEY_TOKEN, null) ?: return false
        val expiresAt = sp.getLong(KEY_EXPIRES_AT, 0L)
        val valid = expiresAt >= System.currentTimeMillis() && constantTimeEquals(stored, supplied)
        if (valid) {
            sp.edit().remove(KEY_TOKEN).remove(KEY_EXPIRES_AT).commit()
        }
        return valid
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }
}
