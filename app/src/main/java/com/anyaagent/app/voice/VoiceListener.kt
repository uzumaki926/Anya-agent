package com.anyaagent.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Wraps Android's own speech recogniser. No audio ever leaves the phone through
 * this app: the recogniser belongs to the system and its own settings decide
 * whether it works on-device.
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
    private var offlineSpeech: OfflineSpeech? = null
    private var languageAttempt = 0
    /** Retries after the speech server drops the connection (error 11 on many phones). */
    private var recoverTries = 0

    /**
     * Hands-free: after every result or error the listener starts again by itself, so the
     * user talks once, Anya works, and then she is already listening for the next sentence.
     */
    var continuous: Boolean = false

    private fun restartSoon() {
        main.postDelayed({
            if (continuous && !listening) {
                languageAttempt = 0
                startWith(languages.first())
            }
        }, 350L)
    }

    /**
     * Hinglish is heard badly by an en-IN-only recogniser and Hindi-only is worse for app names,
     * so we try en-IN first and retry the same utterance once in hi-IN before giving up.
     */
    private val languages = listOf("en-IN", "hi-IN")

    fun start() {
        // Offline model downloaded? Then use it: it hears Hinglish better and stops by itself
        // at the end of a sentence (endpoint), so the mic does not flip on and off.
        if (OfflineAsr.isReady(context)) {
            listening = true
            offlineSpeech?.destroy()
            offlineSpeech = OfflineSpeech(
                context,
                onPartial = { onPartial(it) },
                onFinal = { text, alts -> onFinal(text, alts) },
                onError = { onError(it) }
            )
            offlineSpeech?.start()
            return
        }
        languageAttempt = 0
        startWith(languages.first())
    }

    private fun startWith(language: String) {
        main.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("This phone has no speech recogniser.")
                return@post
            }
            if (recognizer == null) recognizer = build()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                // Three alternatives let us pick the one that actually looks like a command.
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            listening = true
            runCatching { recognizer?.startListening(intent) }
                .onFailure { onError("Mic did not start: ${it.message}") }
        }
    }

    fun stop() {
        main.post {
            listening = false
            runCatching { recognizer?.stopListening() }
            offlineSpeech?.stop()
        }
    }

    fun destroy() {
        main.post {
            listening = false
            runCatching { recognizer?.destroy() }
            recognizer = null
            offlineSpeech?.destroy()
            offlineSpeech = null
        }
    }

    private fun build(): SpeechRecognizer =
        SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    listening = false
                    // 11 = ERROR_SERVER_DISCONNECTED, 14 = ERROR_SERVER_BUSY, 4 = ERROR_SERVER,
                    // 5 = ERROR_CLIENT, 8 = ERROR_RECOGNIZER_BUSY, 1/2 = network.
                    val dropped = error == 11 || error == 14 || error == 4 || error == 5 ||
                        error == 8 || error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                    if (dropped && recoverTries < 2) {
                        recoverTries++
                        main.postDelayed({
                            runCatching { recognizer?.destroy() }
                            recognizer = null
                            if (!listening) startWith(languages[languageAttempt])
                        }, 450L)
                        return
                    }
                    val retryable = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    if (retryable && languageAttempt < languages.lastIndex) {
                        // Same words, other language: this is the cheapest accuracy win there is.
                        languageAttempt++
                        startWith(languages[languageAttempt])
                        return
                    }
                    onError(errorText(error))
                    if (continuous) restartSoon()
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    recoverTries = 0
                    val candidates = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                        .filter { it.isNotBlank() }
                    val text = candidates.maxByOrNull { score(it) }.orEmpty()
                    if (text.isBlank()) {
                        onError("Heard nothing.")
                        if (continuous) restartSoon()
                    } else {
                        onFinal(text, candidates.take(3))
                        if (continuous) restartSoon()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isNotBlank()) onPartial(text)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }

    private fun preferredLanguage(): String {
        val tag = Locale.getDefault().toLanguageTag()
        return when {
            tag.startsWith("hi") -> "en-IN"
            tag.startsWith("en") -> tag
            else -> tag
        }
    }

    /** Picks the transcript that looks most like a real command, not the first one offered. */
    private fun score(text: String): Int {
        val lower = text.lowercase(Locale.ROOT)
        val hits = COMMAND_WORDS.count { lower.contains(it) }
        return hits * 10 + lower.length.coerceAtMost(40)
    }

    private companion object {
        val COMMAND_WORDS = listOf(
            "kholo", "khol", "chalao", "chala", "bhejo", "bhej", "search", "dhoondo",
            "dhundo", "band", "volume", "alarm", "timer", "torch", "wifi", "bluetooth",
            "settings", "youtube", "whatsapp", "telegram", "instagram", "gaana", "gana",
            "video", "message", "call", "photo", "camera", "battery", "time", "batao",
            "ruko", "stop", "aage", "karo"
        )
    }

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

