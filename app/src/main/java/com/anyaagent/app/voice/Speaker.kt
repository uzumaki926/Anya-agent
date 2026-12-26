package com.anyaagent.app.voice

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.anyaagent.app.AnyaApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Reads Anya's answers out loud. The phone's own voice is used by default; if the user picks
 * an online voice in Settings (VoiceRSS / Google / ElevenLabs) and pastes a key, that voice
 * is used instead, falling back to the phone voice when the provider fails.
 */
class Speaker(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tts: TextToSpeech? = null
    private var ready = false
    private var player: MediaPlayer? = null
    /** Text asked for before the engine finished starting; spoken as soon as it is ready. */
    private var pendingText: String? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                val language = Locale.getDefault()
                val result = tts?.setLanguage(language)
                if (result == TextToSpeech.LANG_MISSING_DATA ||
                    result == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    tts?.setLanguage(Locale.ENGLISH)
                }
                tts?.setSpeechRate(1.02f)
                pendingText?.let { text ->
                    pendingText = null
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "anya")
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = Unit
                    @Deprecated("kept for older Android")
                    override fun onError(utteranceId: String?) = Unit
                })
            }
        }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*_`#]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(600)
        if (clean.isEmpty()) return

        val provider = AnyaApp.prefs.ttsProvider
        if (provider != "system") {
            val key = AnyaApp.secure.get("tts_$provider").orEmpty()
            if (key.isNotBlank()) {
                scope.launch {
                    val bytes = OnlineTts.fetch(provider, key, clean)
                    if (bytes != null && playMp3(bytes)) Unit else speakSystem(clean)
                }
                return
            }
        }
        speakSystem(clean)
    }

    private fun speakSystem(clean: String) {
        if (!ready) {
            // The engine is still starting (first reply after launch): keep the line and
            // speak it from the init callback instead of dropping it silently.
            pendingText = clean
            return
        }
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "anya")
    }

    private fun playMp3(bytes: ByteArray): Boolean = runCatching {
        val file = File(appContext.cacheDir, "anya_tts.mp3")
        file.writeBytes(bytes)
        stopPlayer()
        val mp = MediaPlayer()
        mp.setDataSource(file.absolutePath)
        mp.setOnCompletionListener { it.release() }
        mp.prepare()
        mp.start()
        player = mp
        true
    }.getOrDefault(false)

    private fun stopPlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    fun stop() {
        stopPlayer()
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        stopPlayer()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }
}
