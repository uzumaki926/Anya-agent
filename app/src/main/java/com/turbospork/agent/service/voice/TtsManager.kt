package com.turbospork.agent.service.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Bluetooth-aware TextToSpeech manager.
 *
 * - Automatically routes spoken output to connected Bluetooth SCO / BLE Headset / A2DP devices
 * - Switches AudioAttributes dynamically (USAGE_VOICE_COMMUNICATION during active SCO/call route,
 *   USAGE_ASSISTANCE_ACCESSIBILITY for A2DP or speaker fallback)
 * - Detects Devanagari script to speak Hindi (hi-IN) vs Hinglish/English (en-IN)
 * - Redacts sensitive patterns & API keys before speaking aloud
 */
class TtsManager(
    context: Context,
    private val onSpeechFinished: () -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var currentLanguageTag = "en-IN"
    private var onSpeechDoneCallback: (() -> Unit)? = null

    @Volatile
    private var preferBluetooth: Boolean = true

    @Volatile
    private var scoRouteActive: Boolean = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        mainHandler.post {
            try {
                tts = TextToSpeech(appContext, this)
            } catch (_: Exception) {
                ttsReady = false
            }
        }
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (!ttsReady) return

        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                handleUtteranceEnd()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleUtteranceEnd()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleUtteranceEnd()
            }
        })
        applyAudioAttributes()
        applyLocale(currentLanguageTag)
    }

    private fun handleUtteranceEnd() {
        _isSpeaking.value = false
        val cb = onSpeechDoneCallback
        onSpeechDoneCallback = null
        mainHandler.post {
            cb?.invoke()
            onSpeechFinished()
        }
    }

    fun setLanguage(langTag: String) {
        currentLanguageTag = langTag.ifBlank { "en-IN" }
        if (ttsReady) {
            mainHandler.post { applyLocale(currentLanguageTag) }
        }
    }

    fun setBluetoothRoutingState(preferBt: Boolean, isScoActive: Boolean) {
        preferBluetooth = preferBt
        scoRouteActive = isScoActive
        if (ttsReady) {
            mainHandler.post { applyAudioAttributes() }
        }
    }

    fun speak(message: String, onDone: (() -> Unit)? = null) {
        val safeMessage = SecretRedactor.redact(
            PrivacySanitizer.sanitizeText(message, maskCurrencyAmounts = false)
        ).trim()
        if (safeMessage.isEmpty()) {
            onDone?.invoke()
            onSpeechFinished()
            return
        }

        mainHandler.post {
            if (!ttsReady || tts == null) {
                onDone?.invoke()
                onSpeechFinished()
                return@post
            }

            applyAudioAttributes()
            val containsDevanagari = safeMessage.any { it in '\u0900'..'\u097F' }
            applyLocale(if (containsDevanagari) "hi-IN" else currentLanguageTag)

            onSpeechDoneCallback = onDone
            _isSpeaking.value = true
            val utteranceId = UUID.randomUUID().toString()
            val res = tts?.speak(safeMessage, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (res == TextToSpeech.ERROR) {
                handleUtteranceEnd()
            }
        }
    }

    fun stop() {
        mainHandler.post {
            onSpeechDoneCallback = null
            _isSpeaking.value = false
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
        }
    }

    fun getOutputRouteSummary(): String {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btSco = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val btA2dp = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

        return when {
            !preferBluetooth -> "Internal Speaker (BT routing OFF)"
            scoRouteActive && btSco != null -> "BT Headset (SCO): ${btSco.productName ?: "Headset"}"
            btA2dp != null -> "BT Speaker (A2DP): ${btA2dp.productName ?: "BT Audio"}"
            btSco != null -> "BT Headset Ready: ${btSco.productName ?: "Headset"}"
            else -> "Internal Speaker (fallback — no BT)"
        }
    }

    fun release() {
        mainHandler.post {
            onSpeechDoneCallback = null
            mainHandler.removeCallbacksAndMessages(null)
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
            ttsReady = false
            _isSpeaking.value = false
        }
    }

    private fun applyAudioAttributes() {
        val usage = if (preferBluetooth && scoRouteActive) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        try {
            tts?.setAudioAttributes(attrs)
        } catch (_: Exception) {
        }
    }

    private fun applyLocale(tag: String) {
        val locale = Locale.forLanguageTag(tag)
        val res = tts?.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            val fallback = if (tag.startsWith("hi", ignoreCase = true)) {
                Locale.forLanguageTag("en-IN")
            } else {
                Locale.US
            }
            val fbRes = tts?.setLanguage(fallback)
            if (fbRes == TextToSpeech.LANG_MISSING_DATA || fbRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.US)
            }
        }
    }
}
