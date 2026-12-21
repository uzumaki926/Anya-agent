package com.turbospork.agent.service.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.turbospork.agent.data.security.PrivacySanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Free, zero-API-cost voice manager using Android built-in SpeechRecognizer (prefers on-device
 * recognition when supported on Android 12+) and TextToSpeech.
 *
 * Supports English, Hindi (hi-IN), and Hinglish (en-IN).
 * Continuous loop pauses automatically while TTS speaks so the agent never hears itself.
 */
class VoiceManager(
    private val context: Context,
    private val onTranscript: (String) -> Unit,
    private val onVoiceError: (String) -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile
    private var continuousEnabled = false

    @Volatile
    private var isPausedForSpeechOrTask = false

    @Volatile
    private var isCurrentlyListening = false

    @Volatile
    private var currentLanguageTag = "en-IN"

    private var consecutiveErrors = 0
    private var usingOnDevice = false
    private var onSpeechDoneCallback: (() -> Unit)? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        mainHandler.post {
            try {
                tts = TextToSpeech(context.applicationContext, this)
            } catch (_: Exception) {
                ttsReady = false
            }
        }
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                }

                override fun onDone(utteranceId: String?) {
                    _isSpeaking.value = false
                    val cb = onSpeechDoneCallback
                    onSpeechDoneCallback = null
                    mainHandler.post {
                        cb?.invoke()
                        if (continuousEnabled && !isPausedForSpeechOrTask) {
                            scheduleRestart(300L)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isSpeaking.value = false
                    val cb = onSpeechDoneCallback
                    onSpeechDoneCallback = null
                    mainHandler.post {
                        cb?.invoke()
                        if (continuousEnabled && !isPausedForSpeechOrTask) {
                            scheduleRestart(400L)
                        }
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    _isSpeaking.value = false
                    val cb = onSpeechDoneCallback
                    onSpeechDoneCallback = null
                    mainHandler.post {
                        cb?.invoke()
                        if (continuousEnabled && !isPausedForSpeechOrTask) {
                            scheduleRestart(400L)
                        }
                    }
                }
            })
            applyTtsLocale(currentLanguageTag)
        }
    }

    fun setLanguage(langTag: String) {
        currentLanguageTag = langTag.ifBlank { "en-IN" }
        if (ttsReady) {
            mainHandler.post { applyTtsLocale(currentLanguageTag) }
        }
    }

    fun startContinuousListening() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            continuousEnabled = true
            isPausedForSpeechOrTask = false
            consecutiveErrors = 0
            startSingleListenSession()
        }
    }

    fun stopContinuousListening() {
        mainHandler.post {
            continuousEnabled = false
            isPausedForSpeechOrTask = false
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerInternal()
        }
    }

    fun pauseListeningTemporarily() {
        mainHandler.post {
            isPausedForSpeechOrTask = true
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerInternal()
        }
    }

    fun resumeListeningIfEnabled() {
        mainHandler.post {
            isPausedForSpeechOrTask = false
            if (continuousEnabled && !_isSpeaking.value && hasMicPermission()) {
                scheduleRestart(250L)
            }
        }
    }

    fun speak(message: String, onDone: (() -> Unit)? = null) {
        // Strip accidental sensitive patterns even from TTS output
        val safeMessage = PrivacySanitizer.sanitizeText(message, maskCurrencyAmounts = false).trim()
        if (safeMessage.isEmpty()) {
            onDone?.invoke()
            return
        }

        mainHandler.post {
            if (!ttsReady || tts == null) {
                onDone?.invoke()
                return@post
            }
            // Pause mic so TTS voice never loops back into SpeechRecognizer
            mainHandler.removeCallbacks(restartRunnable)
            if (isCurrentlyListening) {
                stopRecognizerInternal()
            }

            // Pick Hindi voice automatically if output contains Devanagari characters
            val containsDevanagari = safeMessage.any { it in '\u0900'..'\u097F' }
            applyTtsLocale(if (containsDevanagari) "hi-IN" else currentLanguageTag)

            onSpeechDoneCallback = onDone
            _isSpeaking.value = true
            val utteranceId = UUID.randomUUID().toString()
            tts?.speak(safeMessage, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            onSpeechDoneCallback = null
            _isSpeaking.value = false
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        mainHandler.post {
            continuousEnabled = false
            mainHandler.removeCallbacksAndMessages(null)
            destroyRecognizer()
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
            ttsReady = false
            _isListening.value = false
            _isSpeaking.value = false
        }
    }

    private val restartRunnable = Runnable {
        if (continuousEnabled && !isPausedForSpeechOrTask && !_isSpeaking.value) {
            startSingleListenSession()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (continuousEnabled && !isPausedForSpeechOrTask) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun startSingleListenSession() {
        if (!hasMicPermission() || isCurrentlyListening) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onVoiceError("No speech recognition engine available on this phone.")
            continuousEnabled = false
            return
        }

        if (speechRecognizer == null) {
            createRecognizer()
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLanguageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, currentLanguageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDevice)
            // Generous silence timeout for Hindi/English mixed sentences
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }

        try {
            isCurrentlyListening = true
            _isListening.value = true
            _partialText.value = ""
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            isCurrentlyListening = false
            _isListening.value = false
            destroyRecognizer()
            if (consecutiveErrors < 4) {
                consecutiveErrors++
                scheduleRestart(1200L)
            } else {
                onVoiceError("Speech listener could not start: ${e.message}")
            }
        }
    }

    private fun createRecognizer() {
        try {
            val useOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            usingOnDevice = useOnDevice
            speechRecognizer = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (_: Exception) {
            // Fallback for OEM ROMs (Vivo/Tecno/Redmi) where on-device factory throws
            usingOnDevice = false
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _isListening.value = true
            }

            override fun onBeginningOfSpeech() {
                consecutiveErrors = 0
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isCurrentlyListening = false
                _isListening.value = false
            }

            override fun onError(error: Int) {
                isCurrentlyListening = false
                _isListening.value = false
                _partialText.value = ""

                // If on-device recognizer lacks hi-IN/en-IN pack, fall back cleanly to standard recognizer
                if (usingOnDevice && (
                        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_NETWORK
                        )
                ) {
                    usingOnDevice = false
                    destroyRecognizer()
                    scheduleRestart(500L)
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Normal silence; restart gently while user keeps continuous mode ON
                        scheduleRestart(450L)
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveErrors++
                        destroyRecognizer()
                        scheduleRestart((1200L * consecutiveErrors.coerceAtMost(4)))
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        continuousEnabled = false
                        onVoiceError("Microphone permission required for voice commands.")
                    }
                    SpeechRecognizer.ERROR_AUDIO -> {
                        consecutiveErrors++
                        if (consecutiveErrors >= 5) {
                            continuousEnabled = false
                            onVoiceError("Microphone is busy or blocked by another app.")
                        } else {
                            destroyRecognizer()
                            scheduleRestart(1500L)
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT -> {
                        scheduleRestart(700L)
                    }
                    else -> {
                        consecutiveErrors++
                        val backoff = (800L * consecutiveErrors.coerceAtMost(5))
                        if (consecutiveErrors <= 6) {
                            scheduleRestart(backoff)
                        } else {
                            continuousEnabled = false
                            onVoiceError("Voice listener paused after repeated errors (code $error).")
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                isCurrentlyListening = false
                _isListening.value = false
                _partialText.value = ""
                consecutiveErrors = 0

                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val transcript = matches?.firstOrNull()?.trim().orEmpty()
                if (transcript.isNotEmpty()) {
                    onTranscript(transcript)
                }
                if (continuousEnabled && !isPausedForSpeechOrTask && !_isSpeaking.value) {
                    scheduleRestart(500L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                _partialText.value = partial
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    }

    private fun stopRecognizerInternal() {
        isCurrentlyListening = false
        _isListening.value = false
        _partialText.value = ""
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun destroyRecognizer() {
        stopRecognizerInternal()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun applyTtsLocale(tag: String) {
        val locale = Locale.forLanguageTag(tag)
        val res = tts?.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            val fallback = if (tag.startsWith("hi", ignoreCase = true)) {
                Locale("en", "IN")
            } else {
                Locale.US
            }
            val fbRes = tts?.setLanguage(fallback)
            if (fbRes == TextToSpeech.LANG_MISSING_DATA || fbRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.US)
            }
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }
}
