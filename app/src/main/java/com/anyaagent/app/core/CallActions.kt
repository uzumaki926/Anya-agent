package com.anyaagent.app.core

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import com.anyaagent.app.service.RecentEvents
import java.util.Locale

/**
 * One place that answers or declines a ringing call. Called from the call-announce voice
 * listener (inside AgentForegroundService) and from the Answer / Decline buttons on the
 * call notification, so both paths behave the same.
 *
 * Matching is whole-phrase based: a loose `contains("ha")` / `contains("no")` check used to
 * answer or reject calls when the user only said something like "wait" or "nahi, baad me".
 * Every action is also verified against the real call state before success is reported.
 */
object CallActions {

    /** Whole utterances that mean "pick up". Kept exact so ordinary speech cannot match. */
    private val ANSWER_PHRASES = setOf(
        "answer", "answer the call", "answer call", "answer it", "answer karo",
        "answer the phone", "call answer karo", "phone attend karo", "attend the phone",
        "attend", "attend the call", "attend call",
        "utha", "uthao", "utha lo", "utha le", "utha do", "uthao isko", "phone uthao",
        "call uthao", "call utha lo", "phone utha lo", "utha lo call",
        "utha lo phone", "haan uthao", "haan utha lo",
        "haan answer", "haan answer karo", "haan attend", "yes answer", "yes answer it",
        "le lo", "le lo call", "pick", "pick up", "pick up the call", "pick up call",
        "receive", "receive call", "receive the call", "accept", "accept call", "accept the call",
        "ji haan", "haan ji", "haan", "ha", "ji", "yes", "yes please", "ok answer",
        "हाँ", "हां", "जी हाँ", "उठाओ", "कॉल उठाओ", "फोन उठाओ"
    )

    /** Whole utterances that mean "hang up / reject". Checked before ANSWER_PHRASES. */
    private val REJECT_PHRASES = setOf(
        "reject", "reject the call", "reject call", "reject it",
        "decline", "decline the call", "decline call", "decline it",
        "cut", "cut the call", "cut call", "cut it", "end", "end call", "end the call",
        "kato", "kaat", "kaato", "kaat do", "kaat de", "kato na", "call kato",
        "nahi", "nahi uthao", "nahi uthana", "mat uthao", "mat uthana", "call mat uthao",
        "phone mat uthao", "na", "no", "no thanks", "not now", "cancel", "cancel call",
        "band karo", "band kar do", "band", "no answer", "do not answer", "dont answer",
        "don't answer", "don't pick up", "dont pick up",
        "नहीं", "ना", "काटो", "मत उठाओ", "रिजेक्ट", "कॉल काटो"
    )

    private val LEADING_FILLERS = listOf(
        "hey anya", "anya", "please", "plz", "zara", "jaldi", "abhi", "sun", "suno", "hey"
    )

    private fun normalize(said: String): String {
        var t = said.lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        var changed = true
        while (changed) {
            changed = false
            for (f in LEADING_FILLERS) {
                if (t == f) {
                    t = ""
                    changed = true
                } else if (t.startsWith("$f ")) {
                    t = t.removePrefix("$f ").trim()
                    changed = true
                }
            }
        }
        // "answer please" / "uthao zara" -> strip trailing politeness too.
        for (suffix in listOf(" please", " plz", " zara", " jaldi")) {
            if (t.endsWith(suffix)) t = t.removeSuffix(suffix).trim()
        }
        return t
    }

    private fun hasPermission(context: Context, permission: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun callState(context: Context, telecom: TelecomManager?): Int {
        if (hasPermission(context, android.Manifest.permission.READ_PHONE_STATE)) {
            val tm = context.getSystemService(TelephonyManager::class.java)
            val state = runCatching { tm?.callState }.getOrNull()
            if (state != null) return state
        }
        val inCall = runCatching { telecom?.isInCall == true }.getOrDefault(false)
        return if (inCall) TelephonyManager.CALL_STATE_OFFHOOK else TelephonyManager.CALL_STATE_IDLE
    }

    private fun answeredSignal(context: Context, telecom: TelecomManager?): Boolean {
        // With READ_PHONE_STATE, only OFFHOOK proves the call was answered (RINGING is not).
        if (hasPermission(context, android.Manifest.permission.READ_PHONE_STATE)) {
            return callState(context, telecom) == TelephonyManager.CALL_STATE_OFFHOOK
        }
        // Without it, Telecom's isInCall() is also true while ringing, so check the audio
        // mode instead: it becomes MODE_IN_CALL only after the call is actually answered.
        // (CallAudio takeover sets MODE_IN_COMMUNICATION while ringing, not MODE_IN_CALL.)
        val audio = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
        return audio?.mode == AudioManager.MODE_IN_CALL
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val onMain = runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            if (runCatching { condition() }.getOrDefault(false)) return true
            // Never block the main thread (dialer broadcast/voice callback): callers that
            // need full verification run this on a background thread.
            if (onMain || SystemClock.uptimeMillis() >= end) return false
            try {
                Thread.sleep(60L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return runCatching { condition() }.getOrDefault(false)
            }
        }
    }

    /** "answer"/"reject" when the utterance is a whole call command, else null. */
    fun commandFor(said: String): String? {
        val t = normalize(said)
        if (t.isEmpty()) return null
        return when {
            t in REJECT_PHRASES -> "reject"
            t in ANSWER_PHRASES -> "answer"
            else -> null
        }
    }

    /** Returns the sentence to speak, or null when the words were not a call command. */
    fun handle(context: Context, said: String): String? {
        val wish = commandFor(said) ?: return null
        val telecom = runCatching { context.getSystemService(TelecomManager::class.java) }.getOrNull()
        val canAnswer = hasPermission(context, android.Manifest.permission.ANSWER_PHONE_CALLS)
        val state = callState(context, telecom)
        if (state == TelephonyManager.CALL_STATE_IDLE) {
            return if (wish == "reject") "No call is ringing right now." else "No call is ringing to answer."
        }
        if (!canAnswer) {
            return if (wish == "answer") {
                "I do not have permission to answer calls — pick it up on screen."
            } else {
                "I do not have permission to end calls — decline it on screen."
            }
        }
        return if (wish == "reject") {
            val ended = runCatching {
                telecom?.endCall()
                true
            }.getOrDefault(false)
            val verified = ended && waitUntil(800L) {
                callState(context, telecom) == TelephonyManager.CALL_STATE_IDLE &&
                    runCatching { telecom?.isInCall != true }.getOrDefault(true)
            }
            if (verified) {
                RecentEvents.markCallOutcome("declined")
                "Call declined."
            } else {
                "Could not decline the call — do it on screen."
            }
        } else {
            val requested = runCatching {
                telecom?.acceptRingingCall()
                true
            }.getOrDefault(false)
            val verified = requested && waitUntil(900L) { answeredSignal(context, telecom) }
            if (verified) {
                RecentEvents.markCallOutcome("answered")
                "Answering the call."
            } else {
                "Could not answer the call — pick it up on screen."
            }
        }
    }
}
