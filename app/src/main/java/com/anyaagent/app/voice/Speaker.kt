package com.anyaagent.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.anyaagent.app.AnyaApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Reads Anya's answers out loud. The phone's own voice is used by default; if the user picks
 * an online voice in Settings (VoiceRSS / Google / ElevenLabs) and pastes a key, that voice
 * is used instead, falling back to the phone voice when the provider fails.
 *
 * All state changes are serialized on the main thread (TTS callbacks need a Looper) and a
 * generation counter makes sure a stale online reply can never play over a newer line.
 */
class Speaker(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ready = false
    private var initFailed = false
    @Volatile
    private var shutdownDone = false
    private var player: MediaPlayer? = null
    /** Text asked for before the engine finished starting; spoken as soon as it is ready. */
    private var pendingText: String? = null
    /** Clears isSpeaking if the TTS engine's init callback never arrives. */
    private var initTimeout: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null
    private var onlineJob: Job? = null
    private val generation = AtomicLong(0)

    /** True while any TTS reply (phone engine or online) is playing. Used for barge-in. */
    @Volatile
    var isSpeaking: Boolean = false
        private set

    /** The reply currently being spoken, for echo suppression in the mic transcript. */
    @Volatile
    var currentText: String = ""
        private set

    private var lastUtteranceId: String = ""

    private val audioManager: AudioManager? by lazy {
        runCatching { appContext.getSystemService(AudioManager::class.java) }.getOrNull()
    }

    init {
        createTts()
    }

    private fun createTts() {
        if (shutdownDone) return
        initFailed = false
        val created = runCatching {
            TextToSpeech(appContext) { status ->
                runOnMain {
                    if (shutdownDone) return@runOnMain
                    cancelInitTimeout()
                    if (status != TextToSpeech.SUCCESS) {
                        ready = false
                        initFailed = true
                        isSpeaking = false
                        currentText = ""
                        runCatching { tts?.shutdown() }
                        tts = null
                        MainLatch.log("TTS init failed: $status")
                        return@runOnMain
                    }
                    ready = true
                    initFailed = false
                    val engine = tts ?: return@runOnMain
                    applyLanguage(engine)
                    engine.setSpeechRate(1.02f)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            runOnMain {
                                if (utteranceId == lastUtteranceId) {
                                    isSpeaking = false
                                    currentText = ""
                                }
                                abandonFocus()
                            }
                        }
                        @Deprecated("kept for older Android")
                        override fun onError(utteranceId: String?) {
                            runOnMain {
                                if (utteranceId == lastUtteranceId) {
                                    isSpeaking = false
                                    currentText = ""
                                }
                                abandonFocus()
                            }
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            runOnMain {
                                if (utteranceId == lastUtteranceId) {
                                    isSpeaking = false
                                    currentText = ""
                                }
                                abandonFocus()
                            }
                        }
                    })
                    val pending = pendingText
                    val pendingId = lastUtteranceId.ifBlank { "anya-${generation.get()}" }
                    pendingText = null
                    if (!pending.isNullOrBlank()) {
                        requestFocus()
                        val queued = engine.speak(pending, TextToSpeech.QUEUE_FLUSH, null, pendingId)
                        if (queued == TextToSpeech.ERROR) {
                            isSpeaking = false
                            currentText = ""
                        }
                    }
                }
            }
        }.getOrNull()
        if (created == null) {
            tts = null
            ready = false
            initFailed = true
            MainLatch.log("TTS engine could not be created")
        } else {
            tts = created
        }
    }

    /** Preferred locale first; then Indian English, English, Hindi, then the engine default. */
    private fun applyLanguage(engine: TextToSpeech) {
        val candidates = LinkedHashSet<Locale>().apply {
            add(Locale.getDefault())
            add(Locale.forLanguageTag("en-IN"))
            add(Locale.ENGLISH)
            add(Locale.forLanguageTag("hi-IN"))
            add(Locale.US)
        }
        for (locale in candidates) {
            val result = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) return
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun cancelInitTimeout() {
        initTimeout?.let { main.removeCallbacks(it) }
        initTimeout = null
    }

    /** Some engines never call the init callback; do not leave isSpeaking stuck forever. */
    private fun scheduleInitTimeout(gen: Long) {
        cancelInitTimeout()
        val timeout = Runnable {
            initTimeout = null
            if (gen == generation.get() && !ready && !shutdownDone) {
                initFailed = true
                isSpeaking = false
                currentText = ""
                pendingText = null
                runCatching { tts?.shutdown() }
                tts = null
                MainLatch.log("TTS init timed out")
            }
        }
        initTimeout = timeout
        main.postDelayed(timeout, 5000L)
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setWillPauseWhenDucked(false)
                    .build()
                focusRequest = request
                am.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
    }

    @Synchronized
    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*_`#]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(600)
        if (clean.isEmpty() || shutdownDone) return

        val gen = generation.incrementAndGet()
        isSpeaking = true
        currentText = clean
        lastUtteranceId = "anya-$gen"
        val provider = AnyaApp.prefs.ttsProvider
        if (provider != "system") {
            val key = AnyaApp.secure.get("tts_$provider").orEmpty()
            if (key.isNotBlank()) {
                onlineJob?.cancel()
                onlineJob = scope.launch {
                    val bytes = OnlineTts.fetch(provider, key, clean)
                    if (generation.get() != gen) return@launch
                    if (bytes != null && playMp3(bytes, gen, clean)) return@launch
                    if (generation.get() == gen) speakSystem(clean, gen)
                }
                return
            }
        }
        onlineJob?.cancel()
        onlineJob = null
        speakSystem(clean, gen)
    }

    private fun speakSystem(clean: String, gen: Long = generation.get()) {
        runOnMain {
            if (shutdownDone) return@runOnMain
            if (generation.get() != gen) return@runOnMain
            if (!ready) {
                // A failed engine gets one fresh attempt on the next line instead of staying
                // silent until the app restarts.
                if (initFailed && tts == null) createTts()
                // The engine is still starting (first reply after launch): keep the line and
                // speak it from the init callback instead of dropping it silently.
                pendingText = clean
                scheduleInitTimeout(gen)
                return@runOnMain
            }
            val engine = tts
            if (engine == null) {
                pendingText = clean
                createTts()
                return@runOnMain
            }
            stopPlayerLocked()
            requestFocus()
            val queued = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "anya-$gen")
            if (queued == TextToSpeech.ERROR) {
                isSpeaking = false
                if (currentText == clean) currentText = ""
            }
        }
    }

    private fun playMp3(bytes: ByteArray, gen: Long, fallback: String): Boolean {
        val file = File(appContext.cacheDir, "anya_tts_$gen.mp3")
        if (runCatching { file.writeBytes(bytes) }.isFailure) return false
        runOnMain {
            if (generation.get() != gen || shutdownDone) {
                file.delete()
                return@runOnMain
            }
            val started = runCatching {
                stopPlayerLocked()
                runCatching { tts?.stop() }
                requestFocus()
                val mp = MediaPlayer()
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener {
                    runOnMain {
                        if (player === it) player = null
                        runCatching { it.release() }
                        if (generation.get() == gen) {
                            isSpeaking = false
                            currentText = ""
                        }
                        abandonFocus()
                    }
                    runCatching { file.delete() }
                }
                mp.setOnErrorListener { p, _, _ ->
                    runOnMain {
                        if (player === p) player = null
                        runCatching { p.release() }
                        abandonFocus()
                        if (generation.get() == gen) speakSystem(fallback, gen)
                    }
                    runCatching { file.delete() }
                    true
                }
                mp.prepare()
                mp.start()
                player = mp
            }.isSuccess
            if (!started) {
                runCatching { file.delete() }
                if (generation.get() == gen) speakSystem(fallback)
            }
        }
        return true
    }

    private fun stopPlayerLocked() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        isSpeaking = false
        currentText = ""
        lastUtteranceId = ""
        onlineJob?.cancel()
        onlineJob = null
        runOnMain {
            cancelInitTimeout()
            pendingText = null
            stopPlayerLocked()
            runCatching { tts?.stop() }
            abandonFocus()
        }
    }

    @Synchronized
    fun shutdown() {
        shutdownDone = true
        generation.incrementAndGet()
        isSpeaking = false
        currentText = ""
        lastUtteranceId = ""
        onlineJob?.cancel()
        onlineJob = null
        runOnMain {
            shutdownDone = true
            cancelInitTimeout()
            pendingText = null
            stopPlayerLocked()
            runCatching {
                tts?.stop()
                tts?.shutdown()
            }
            tts = null
            ready = false
            abandonFocus()
        }
    }

    private object MainLatch {
        fun log(message: String) {
            runCatching { android.util.Log.w("AnyaSpeaker", message) }
        }
    }
}
