package com.anyaagent.app.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Lightweight voice loop around Android's own SpeechRecognizer and TextToSpeech.
 *
 * It is deliberately small: no SDKs, no network speech service of its own. It also
 * guards against the common echo loop: the recognizer is cancelled while TTS talks,
 * and the mic is stopped whenever the user taps to start listening again.
 */
class VoiceChatController(
    context: Context,
    private val onListening: () -> Unit = {},
    private val onPartialText: (String) -> Unit = {},
    private val onUserText: (String) -> Unit = {},
    private val onThinking: () -> Unit = {},
    private val onAiReply: (String) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeak: String? = null
    private var listening = false
    private var released = false
    private var languageTag = "en-IN"
    private var isHandsFreeMode = false
    private var utteranceSeq = 0L
    private var lastUtteranceId = ""
    private var ignoreErrorsUntil = 0L

    init {
        main.post {
            if (!released) ensureRecognizer()
        }
    }

    /** Starts one listening turn. Any current TTS reply is stopped first (barge-in). */
    fun startListening() {
        main.post { startListeningInternal() }
    }

    private fun startListeningInternal() {
        if (released) return
        pendingSpeak = null
        lastUtteranceId = ""
        runCatching { tts?.stop() }
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError("Is phone me speech recognizer nahi hai.")
            return
        }
        ensureRecognizer()
        val speech = recognizer ?: run {
            onError("Speech recognizer start nahi hua.")
            return
        }

        cancelRecognitionSilently(speech)
        listening = false
        val language = languageCandidates[languageAttempt.coerceIn(0, languageCandidates.lastIndex)]
        currentLanguageTag = language
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Three alternatives let us pick the one that actually looks like a command.
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RESULTS)
        }
        val started = runCatching { speech.startListening(intent) }.isSuccess
        if (!started) {
            onError("Mic start nahi hua. Permission aur mic check karo.")
            return
        }
        listening = true
        onListening()
    }

    /** Stops mic and TTS and turns off hands-free auto-listen. */
    fun stopAll() {
        main.post {
            isHandsFreeMode = false
            listening = false
            pendingSpeak = null
            lastUtteranceId = ""
            recognizer?.let { cancelRecognitionSilently(it) }
            runCatching { tts?.stop() }
        }
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        main.post {
            if (released) return@post
            onAiReply(clean)
            ensureTts()
            if (!ttsReady) {
                pendingSpeak = clean
                return@post
            }
            speakNow(clean)
        }
    }

    fun setHandsFree(enabled: Boolean) {
        isHandsFreeMode = enabled
    }

    /** Switches recognition language, e.g. "en-IN" or "hi-IN". */
    fun setLanguage(tag: String) {
        languageTag = tag.ifBlank { "en-IN" }
        languageCandidates = AsrLanguages.candidates(languageTag).toList()
        languageAttempt = 0
        main.post {
            if (released) return@post
            if (ttsReady) {
                runCatching { tts?.language = Locale.forLanguageTag(languageTag) }
            }
        }
    }

    /** Device/locale tag used as EXTRA_LANGUAGE_PREFERENCE; falls back to the primary candidate. */
    private fun preferredLanguageTag(): String {
        val tag = Locale.getDefault().toLanguageTag()
        return when {
            tag.startsWith("hi", true) -> AsrLanguages.HI_IN
            else -> languageCandidates.firstOrNull() ?: AsrLanguages.EN_IN
        }
    }

    fun release() {
        main.post {
            if (released) return@post
            released = true
            isHandsFreeMode = false
            listening = false
            pendingSpeak = null
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
        }
    }

    private fun ensureRecognizer() {
        if (released || recognizer != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return
        runCatching {
            val created = SpeechRecognizer.createSpeechRecognizer(appContext)
            created.setRecognitionListener(recognitionListener)
            recognizer = created
        }
    }

    private fun ensureTts() {
        if (released || tts != null) return
        val created = runCatching {
            TextToSpeech(appContext) { status ->
                main.post { handleTtsInit(status) }
            }
        }.getOrNull()
        if (created == null) {
            onError("Phone ka TTS engine start nahi hua.")
            return
        }
        tts = created
    }

    private fun handleTtsInit(status: Int) {
        if (released) return
        if (status != TextToSpeech.SUCCESS) {
            ttsReady = false
            pendingSpeak = null
            runCatching { tts?.shutdown() }
            tts = null
            onError("Phone ka TTS engine start nahi hua.")
            return
        }
        val engine = tts ?: return
        pickLocale(engine)
        runCatching {
            engine.setSpeechRate(1.05f)
            engine.setPitch(1.0f)
            engine.setOnUtteranceProgressListener(ttsListener)
        }
        ttsReady = true
        val pending = pendingSpeak
        pendingSpeak = null
        if (!pending.isNullOrBlank()) speakNow(pending)
    }

    /** Locale("en", "IN") first, then Hindi, then the phone default. */
    private fun pickLocale(engine: TextToSpeech) {
        val candidates = listOf(
            Locale("en", "IN"),
            Locale.forLanguageTag("hi-IN"),
            Locale.getDefault()
        )
        for (locale in candidates) {
            val result = runCatching { engine.setLanguage(locale) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (result >= TextToSpeech.LANG_AVAILABLE) return
        }
    }

    private fun speakNow(text: String) {
        val engine = tts ?: return
        val id = "anya-voice-${++utteranceSeq}"
        lastUtteranceId = id
        recognizer?.let { cancelRecognitionSilently(it) }
        listening = false
        val result = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            onError("Reply bol nahi payi.")
        }
    }

    private fun cancelRecognitionSilently(speech: SpeechRecognizer) {
        ignoreErrorsUntil = SystemClock.uptimeMillis() + 400L
        runCatching { speech.cancel() }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (text.isNotEmpty()) {
                main.post {
                    if (!released && listening) onPartialText(text)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            main.post {
                listening = false
                if (released) return@post
                // If TTS is already talking, never treat its echo as the user's words.
                if (tts?.isSpeaking == true) return@post
                if (text.isEmpty()) {
                    onError("Kuch sunai nahi diya. Phir se boliye.")
                } else {
                    onUserText(text)
                    onThinking()
                }
            }
        }

        override fun onError(error: Int) {
            main.post {
                listening = false
                if (released) return@post
                if (SystemClock.uptimeMillis() < ignoreErrorsUntil) return@post
                // Advance to the next ASR language on silence/no-match or language unavailable,
                // then restart listening once/twice before surfacing the error to the UI.
                val shouldAdvance = AsrLanguages.isSilenceOrNoMatch(error) ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                if (shouldAdvance && languageAttempt < languageCandidates.lastIndex) {
                    languageAttempt++
                    startListeningInternal()
                    return@post
                }
                // No more languages to try: reset for next session and report the error.
                languageAttempt = 0
                onError(errorMessage(error))
            }
        }
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission chahiye."
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "Kuch samajh nahi aaya. Phir se boliye."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Speech recognition ke liye internet chahiye."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
            "Mic abhi busy hai. Thodi der baad try karo."
        SpeechRecognizer.ERROR_AUDIO ->
            "Mic me problem aayi. Phir se try karo."
        SpeechRecognizer.ERROR_CLIENT ->
            "Mic band ho gaya. Phir se try karo."
        else -> "Voice input me error aaya."
    }

    private val ttsListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post {
                // Never let the recognizer listen to Anya's own speaker output.
                recognizer?.let { cancelRecognitionSilently(it) }
                listening = false
            }
        }

        override fun onDone(utteranceId: String?) {
            main.post {
                if (released) return@post
                if (utteranceId != null && utteranceId != lastUtteranceId) return@post
                if (isHandsFreeMode && !listening) startListeningInternal()
            }
        }

        @Deprecated("Kept for older Android versions")
        override fun onError(utteranceId: String?) {
            onTtsError(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            onTtsError(utteranceId)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) = Unit

        private fun onTtsError(utteranceId: String?) {
            main.post {
                if (released) return@post
                if (utteranceId != null && utteranceId != lastUtteranceId) return@post
                onError("Voice reply play nahi hui.")
                if (isHandsFreeMode && !listening) startListeningInternal()
            }
        }
    }
}
