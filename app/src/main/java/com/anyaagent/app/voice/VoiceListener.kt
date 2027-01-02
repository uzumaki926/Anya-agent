package com.anyaagent.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wraps Android's own speech recogniser. No audio ever leaves the phone through
 * this app: the recogniser belongs to the system and its own settings decide
 * whether it works on-device.
 *
 * Hinglish is heard badly by an en-IN-only recogniser and Hindi-only is worse for app names,
 * so the phone's own locale comes first and the other Indian language is tried for the same
 * utterance before giving up. All mutable state stays on the main thread.
 */
class VoiceListener(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String, List<String>) -> Unit,
    private val onError: (String) -> Unit
) {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var languageAttempt = 0
    /** Retries after the speech server drops the connection (error 11 on many phones). */
    private var recoverTries = 0
    private var destroyed = false
    private var restartRunnable: Runnable? = null
    /** True while the current recogniser is the API 31+ on-device one. */
    private var usingOnDevice = false
    /** Set after an on-device recogniser fails so the rest of the session uses the system one. */
    private var forceSystemRecognizer = false

    /**
     * Hands-free: after every result or error the listener starts again by itself, so the
     * user talks once, Anya works, and then she is already listening for the next sentence.
     */
    var continuous: Boolean = false

    /** Consecutive failures; after three the hands-free loop stops instead of spinning. */
    private var errorStreak = 0

    /**
     * Turn buffer: a fragment that clearly stopped mid-sentence ("Riya ko WhatsApp par…")
     * is held for a short moment and joined with the next fragment instead of being run as
     * a half command. Timed flush means a user who simply stops talking is still answered.
     */
    private var pendingTurn: String = ""
    private var pendingAlternatives: List<String> = emptyList()
    private var turnFlush: Runnable? = null

    /** Language last used to decode a real utterance; preferred on the next start. */
    private var lastGoodLanguage: String? = null

    /** Language of the attempt in progress (reported back into [lastGoodLanguage] on success). */
    private var currentLanguage: String = AsrLanguages.EN_IN

    /** Guards [start]/[startWith] so overlapping callers cannot open two recognition sessions. */
    private val starting = AtomicBoolean(false)

    /**
     * Ordered recognition languages: Indian English first for Hinglish, Hindi next, and the
     * device tag when it differs — see [AsrLanguages.candidates].
     */
    private var languages: List<String> = buildLanguages()

    private fun buildLanguages(): List<String> =
        AsrLanguages.candidates(preferredLanguage(), lastGoodLanguage)

    private fun cancelRestart() {
        restartRunnable?.let { main.removeCallbacks(it) }
        restartRunnable = null
    }

    /**
     * Real error recovery: bind a fresh recogniser after a short backoff. Silence
     * (NO_MATCH / SPEECH_TIMEOUT) is NOT an error and must never consume this budget.
     *
     * Repeated real errors no longer kill hands-free mode permanently: continuous stays
     * true and the listener restarts with an increasing backoff capped at ~8s
     * (400 ms * 2^min(streak, 4)). One onError note is surfaced the first time the streak
     * reaches 4 so the UI can show "voice restarting".
     */
    private fun restartSoon(delayOverrideMs: Long? = null) {
        if (destroyed) return
        errorStreak++
        if (errorStreak == 4) {
            onError("Voice input restarting after repeated errors.")
        }
        cancelRestart()
        val streakCap = if (errorStreak < 4) errorStreak else 4
        val delay = delayOverrideMs ?: (400L * (1L shl streakCap).coerceAtMost(8000))
        val runnable = Runnable {
            restartRunnable = null
            if (continuous && !listening && !destroyed) {
                languageAttempt = 0
                startWith(languages.first())
            }
        }
        restartRunnable = runnable
        if (delay <= 0L) main.post(runnable) else main.postDelayed(runnable, delay)
    }

    /** A normal result/silence: restart at once and keep the turn buffer alive. */
    private fun restartQuietly(delayMs: Long = 40L) {
        if (destroyed) return
        errorStreak = 0
        recoverTries = 0
        cancelRestart()
        val runnable = Runnable {
            restartRunnable = null
            if (continuous && !listening && !destroyed) {
                languageAttempt = 0
                startWith(languages.first())
            }
        }
        restartRunnable = runnable
        if (delayMs <= 0L) main.post(runnable) else main.postDelayed(runnable, delayMs)
    }

    fun start() {
        main.post {
            if (destroyed) return@post
            // Rebuild the candidate list so the last successful language leads on the next
            // start (language memory across utterances).
            languages = buildLanguages()
            cancelRestart()
            cancelTurnFlush()
            pendingTurn = ""
            pendingAlternatives = emptyList()
            languageAttempt = 0
            recoverTries = 0
            errorStreak = 0
            startWith(languages.first())
        }
    }

    /**
     * Continues an already-open hands-free session without cancelling the utterance that
     * is in progress. Used after a task ends: the mic was never closed, so no new
     * permission prompt or listen-restart happens.
     */
    fun ensureListening() {
        main.post {
            if (destroyed) return@post
            if (!listening && restartRunnable == null) {
                cancelRestart()
                languageAttempt = 0
                errorStreak = 0
                startWith(languages.first())
            }
        }
    }

    private fun startWith(language: String) {
        // No-op if we are already listening for the same language — prevents two sessions.
        // The check runs before currentLanguage is updated, otherwise a language switch while
        // listening would be recorded and then skipped.
        if (listening && currentLanguage == language) return
        if (starting.getAndSet(true)) return
        currentLanguage = language
        main.post {
            if (destroyed) { starting.set(false); return@post }
            val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }
                    .getOrDefault(false)
            if (!SpeechRecognizer.isRecognitionAvailable(context) && !onDeviceAvailable) {
                listening = false
                starting.set(false)
                onError("This phone has no speech recogniser.")
                return@post
            }
            if (recognizer == null) recognizer = build()
            // A previous utterance might still be open: cancel it so the new language takes effect.
            if (listening) runCatching { recognizer?.cancel() }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                // Three alternatives let us pick the one that actually looks like a command.
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredLanguage())
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                // Prefer on-device recognition when the API 31+ recogniser is in use.
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDevice)
            }
            listening = true
            val started = try {
                recognizer?.startListening(intent)
                true
            } catch (e: SecurityException) {
                // Missing mic permission: terminal, report once and do not restart.
                continuous = false
                listening = false
                onError(errorText(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
                starting.set(false)
                return@post
            }
            starting.set(false)
            if (!started) {
                listening = false
                onError("Mic did not start.")
                if (continuous) restartSoon()
            }
        }
    }

    private fun cancelTurnFlush() {
        turnFlush?.let { main.removeCallbacks(it) }
        turnFlush = null
    }

    private fun scheduleTurnFlush() {
        cancelTurnFlush()
        val runnable = Runnable {
            turnFlush = null
            if (destroyed) return@Runnable
            val text = pendingTurn
            if (text.isNotBlank()) {
                val alts = pendingAlternatives
                pendingTurn = ""
                pendingAlternatives = emptyList()
                onFinal(text, alts)
            }
        }
        turnFlush = runnable
        main.postDelayed(runnable, TURN_HOLD_MS)
    }

    /**
     * Turn assembly: merge a fragment that ended on a connector with whatever follows,
     * drop an abandoned dangling fragment when a fresh command starts, and emit complete
     * sentences immediately (no extra delay for ordinary commands).
     */
    private fun handleFinal(text: String, candidates: List<String>) {
        cancelTurnFlush()
        var combined = text.trim()
        var alternatives = candidates
        if (combined.isEmpty()) return

        if (pendingTurn.isNotBlank()) {
            val pendingIncomplete = VoiceTurnRules.isIncomplete(pendingTurn)
            val continues = VoiceTurnRules.startsLikeContinuation(combined) ||
                (pendingIncomplete && !VoiceTurnRules.startsLikeNewCommand(combined))
            if (continues) {
                combined = VoiceTurnRules.merge(pendingTurn, combined)
                alternatives = (pendingAlternatives + alternatives).distinct().take(4)
                pendingTurn = ""
                pendingAlternatives = emptyList()
            } else if (pendingIncomplete) {
                // User abandoned a half sentence and started a new command: drop the fragment.
                pendingTurn = ""
                pendingAlternatives = emptyList()
            } else {
                // Pending turn is complete: flush it once and hold the new text as the next
                // pending fragment, so one handleFinal never emits two onFinal callbacks.
                val old = pendingTurn
                val oldAlts = pendingAlternatives
                pendingTurn = combined
                pendingAlternatives = alternatives
                onFinal(old, oldAlts)
                scheduleTurnFlush()
                return
            }
        }

        if (VoiceTurnRules.isIncomplete(combined)) {
            pendingTurn = combined
            pendingAlternatives = alternatives
            onPartial("$combined…")
            scheduleTurnFlush()
            return
        }
        onFinal(combined, alternatives)
    }

    fun stop() {
        main.post {
            listening = false
            cancelRestart()
            cancelTurnFlush()
            pendingTurn = ""
            pendingAlternatives = emptyList()
            runCatching { recognizer?.stopListening() }
        }
    }

    fun destroy() {
        main.post {
            destroyed = true
            listening = false
            cancelRestart()
            cancelTurnFlush()
            pendingTurn = ""
            pendingAlternatives = emptyList()
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    private fun build(): SpeechRecognizer {
        val onDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !forceSystemRecognizer) {
            runCatching {
                if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else null
            }.getOrNull()
        } else null
        usingOnDevice = onDevice != null
        return (onDevice ?: SpeechRecognizer.createSpeechRecognizer(context)).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    if (destroyed) return
                    listening = false
                    // Only a genuine recogniser failure justifies switching away from
                    // on-device recognition; silence (NO_MATCH / SPEECH_TIMEOUT) and a busy
                    // engine must never permanently disable it.
                    if (usingOnDevice && AsrLanguages.isRecognizerUnavailable(error)) {
                        forceSystemRecognizer = true
                        usingOnDevice = false
                        runCatching { recognizer?.destroy() }
                        recognizer = null
                    }
                    // 11 = ERROR_SERVER_DISCONNECTED, 14 = ERROR_SERVER_BUSY, 4 = ERROR_SERVER,
                    // 5 = ERROR_CLIENT, 8 = ERROR_RECOGNIZER_BUSY, 1/2 = network.
                    val dropped = error == 11 || error == 14 || error == 4 || error == 5 ||
                        error == 8 || error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                    if (dropped && recoverTries < 2) {
                        recoverTries++
                        main.postDelayed({
                            if (destroyed) return@postDelayed
                            runCatching { recognizer?.destroy() }
                            recognizer = null
                            if (!listening) startWith(languages[languageAttempt.coerceIn(0, languages.lastIndex)])
                        }, 450L)
                        return
                    }
                    val retryable = AsrLanguages.isSilenceOrNoMatch(error)
                    if (retryable) {
                        if (languageAttempt < languages.lastIndex) {
                            // Same words, other language: this is the cheapest accuracy win there is.
                            languageAttempt++
                            startWith(languages[languageAttempt])
                            return
                        }
                        // Silence is normal in a continuous session. Never count it as an error
                        // or the hands-free loop used to stop after three quiet moments.
                        if (continuous) {
                            errorStreak = 0
                            languageAttempt = 0
                            restartQuietly(120L)
                        } else {
                            onError(errorText(error))
                        }
                        return
                    }
                    if (isMicPermissionError(error)) {
                        // Missing mic permission cannot be fixed by retrying: report once
                        // and stop the continuous loop.
                        continuous = false
                    }
                    onError(errorText(error))
                    if (continuous) restartSoon()
                }

                override fun onResults(results: Bundle?) {
                    if (destroyed) return
                    listening = false
                    recoverTries = 0
                    errorStreak = 0
                    val candidates = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                        .filter { it.isNotBlank() }
                    val text = candidates.maxByOrNull { score(it) }.orEmpty()
                    if (text.isBlank()) {
                        // Blank result in continuous mode: try the next language once before
                        // returning to idle, since a Hinglish utterance may decode as blank
                        // under the wrong acoustic model.
                        if (continuous && languageAttempt < languages.lastIndex) {
                            languageAttempt++
                            startWith(languages[languageAttempt])
                        } else if (!continuous) {
                            onError("Heard nothing.")
                        } else {
                            restartQuietly(80L)
                        }
                    } else {
                        languageAttempt = 0
                        if (currentLanguage != lastGoodLanguage) {
                            lastGoodLanguage = currentLanguage
                            languages = buildLanguages()
                        }
                        handleFinal(text, candidates.take(3))
                        if (continuous) restartQuietly(40L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (destroyed || !listening) return
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isNotBlank()) onPartial(text)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun preferredLanguage(): String {
        val tag = Locale.getDefault().toLanguageTag()
        return when {
            tag.startsWith("hi", true) -> "hi-IN"
            tag.startsWith("en", true) -> tag
            else -> tag
        }
    }

    /** Picks the transcript that looks most like a real command, not the first one offered. */
    private fun score(text: String): Int {
        val lower = text.lowercase(Locale.ROOT)
        val hits = COMMAND_WORDS.count { word ->
            containsWord(lower, word)
        }
        return hits * 10 + lower.length.coerceAtMost(40)
    }

    private fun containsWord(haystack: String, word: String): Boolean {
        if (word.isEmpty()) return false
        val nonLatin = word.any { it.code > 127 }
        return if (nonLatin) haystack.contains(word) else {
            Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])")
                .containsMatchIn(haystack)
        }
    }

    private companion object {
        /** How long an incomplete fragment waits for the rest of the sentence. */
        const val TURN_HOLD_MS = 1200L

        val COMMAND_WORDS = listOf(
            "kholo", "khol", "chalao", "chala", "bhejo", "bhej", "search", "dhoondo",
            "dhundo", "band", "volume", "alarm", "timer", "torch", "wifi", "bluetooth",
            "settings", "youtube", "whatsapp", "telegram", "instagram", "gaana", "gana",
            "video", "message", "call", "photo", "camera", "battery", "time", "batao",
            "ruko", "stop", "aage", "karo", "खोलो", "चलाओ", "भेजो", "बंद", "समय",
            "बजे", "टॉर्च", "सेट", "कॉल", "मैसेज"
        )
    }

    /** True for recogniser errors that mean the mic permission is missing (terminal). */
    private fun isMicPermissionError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS

    private fun errorText(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio problem."
        SpeechRecognizer.ERROR_CLIENT -> "Mic stopped."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing."
        SpeechRecognizer.ERROR_NETWORK -> "No network for the speech service."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service timed out."
        SpeechRecognizer.ERROR_NO_MATCH -> "Heard nothing."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recogniser is busy."
        SpeechRecognizer.ERROR_SERVER -> "Speech service error."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Heard nothing."
        else -> "Speech error $code"
    }
}
