package com.turbospork.agent.service.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class BtAudioDiagnostics(
    val hasBluetoothConnectPermission: Boolean = true,
    val preferBluetooth: Boolean = true,
    val connectedBtDeviceName: String? = null,
    val btMicRouteActive: Boolean = false,
    val scoConnected: Boolean = false,
    val micRouteStatus: String = "Checking audio...",
    val speakerRouteStatus: String = "Checking audio...",
    val lastTestResult: String? = null
)

/**
 * Bluetooth-first VoiceManager with continuous auto-listen & true barge-in interrupt:
 * - Detects Bluetooth HFP/SCO & LE Audio (BLE Headset) devices via AudioManager / AudioDeviceInfo
 * - Android 12+ (API 31+) setCommunicationDevice() + OnCommunicationDeviceChangedListener
 * - Android 11 (API 30) guarded startBluetoothSco()/stopBluetoothSco()
 * - Auto-listens with fast VAD/silence cutoff & exponential backoff restarts (no manual mic tap!)
 * - Instant barge-in: stays listening during TTS & active multi-step loops; detects user speech
 *   or BT mic RMS energy (with echo-guard), stops TTS, notifies AgentController to cancel jobs/HTTP,
 *   and switches immediately to capturing the new command
 * - Zero SCO, BroadcastReceiver, or listener leaks on release()
 */
class VoiceManager(
    private val context: Context,
    private val onTranscript: (String) -> Unit,
    private val onBargeIn: () -> Unit = {},
    private val onVoiceError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val originalAudioMode = audioManager.mode
    private val scoRequested = AtomicBoolean(false)
    private val audioDeviceCallbackRegistered = AtomicBoolean(false)
    private val commListenerRegistered = AtomicBoolean(false)
    private val scoReceiverRegistered = AtomicBoolean(false)

    private var speechRecognizer: SpeechRecognizer? = null
    private val ttsManager = TtsManager(
        context = appContext,
        onSpeechFinished = {
            if (testAwaitingListen) {
                testAwaitingListen = false
                triggerSinglePushToTalk()
            } else if (continuousEnabled && !isPausedByUser && !isCurrentlyListening) {
                scheduleRestart(220L)
            }
        }
    )

    @Volatile
    private var preferBluetoothAudio = true

    @Volatile
    private var continuousEnabled = false

    @Volatile
    private var isPausedByUser = false

    @Volatile
    private var isAgentBusy = false

    @Volatile
    private var isCurrentlyListening = false

    @Volatile
    private var isScoActuallyActive = false

    @Volatile
    private var currentLanguageTag = "en-IN"

    @Volatile
    private var pendingStartAfterBtRoute = false

    @Volatile
    private var testModeActive = false

    @Volatile
    private var testAwaitingListen = false

    // Barge-in & echo-guard state
    @Volatile
    private var lastTtsStartedAtMs = 0L

    @Volatile
    private var lastSpokenTextLower = ""

    @Volatile
    private var lastBargeInAtMs = 0L

    private var consecutiveHighRmsFrames = 0
    private var consecutiveErrors = 0
    private var restartBackoffStep = 0
    private var usingOnDevice = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    val isSpeaking: StateFlow<Boolean> = ttsManager.isSpeaking

    private val _btDiagnostics = MutableStateFlow(BtAudioDiagnostics())
    val btDiagnostics: StateFlow<BtAudioDiagnostics> = _btDiagnostics.asStateFlow()

    private val btRouteTimeoutRunnable = Runnable {
        if (pendingStartAfterBtRoute) {
            pendingStartAfterBtRoute = false
            refreshDiagnostics()
            startSingleListenSessionInternal()
        }
    }

    private val restartRunnable = Runnable {
        if (continuousEnabled && !isPausedByUser && !isCurrentlyListening) {
            ensureBtRouteThenListen()
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (preferBluetoothAudio && (continuousEnabled || isCurrentlyListening)) {
                routeBluetoothMicIfAvailable()
            }
            refreshDiagnostics()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val stillConnected = findBluetoothMicDevice() != null
            if (!stillConnected) {
                isScoActuallyActive = false
                ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
            }
            refreshDiagnostics()
        }
    }

    private val commDeviceListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AudioManager.OnCommunicationDeviceChangedListener { device ->
            val isBt = device != null && (
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                )
            isScoActuallyActive = isBt
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = isBt)
            refreshDiagnostics()

            if (pendingStartAfterBtRoute && isBt) {
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                // Brief settle delay prevents capturing initial silence from internal mic
                mainHandler.postDelayed({ startSingleListenSessionInternal() }, 300L)
            }
        }
    } else {
        null
    }

    private val scoStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
            val state = intent.getIntExtra(
                AudioManager.EXTRA_SCO_AUDIO_STATE,
                AudioManager.SCO_AUDIO_STATE_ERROR
            )
            when (state) {
                AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                    isScoActuallyActive = true
                    ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = true)
                    refreshDiagnostics()
                    if (pendingStartAfterBtRoute) {
                        pendingStartAfterBtRoute = false
                        mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                        mainHandler.postDelayed({ startSingleListenSessionInternal() }, 250L)
                    }
                }
                AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                AudioManager.SCO_AUDIO_STATE_ERROR -> {
                    isScoActuallyActive = false
                    scoRequested.set(false)
                    ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
                    refreshDiagnostics()
                }
            }
        }
    }

    init {
        registerAudioListeners()
        refreshDiagnostics()
    }

    private fun registerAudioListeners() {
        try {
            if (audioDeviceCallbackRegistered.compareAndSet(false, true)) {
                audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
            }
        } catch (_: Exception) {
            audioDeviceCallbackRegistered.set(false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener
                if (listener != null && commListenerRegistered.compareAndSet(false, true)) {
                    audioManager.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
                }
            } catch (_: Exception) {
                commListenerRegistered.set(false)
            }
        } else {
            try {
                if (scoReceiverRegistered.compareAndSet(false, true)) {
                    appContext.registerReceiver(
                        scoStateReceiver,
                        IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    )
                }
            } catch (_: Exception) {
                scoReceiverRegistered.set(false)
            }
        }
    }

    fun setLanguage(langTag: String) {
        currentLanguageTag = langTag.ifBlank { "en-IN" }
        ttsManager.setLanguage(currentLanguageTag)
    }

    fun setPreferBluetoothAudio(enabled: Boolean) {
        preferBluetoothAudio = enabled
        if (!enabled) {
            clearBluetoothAudioRoute()
        } else if (continuousEnabled || isCurrentlyListening) {
            routeBluetoothMicIfAvailable()
        }
        ttsManager.setBluetoothRoutingState(enabled, isScoActuallyActive)
        refreshDiagnostics()
    }

    /**
     * Tells VoiceManager whether an autonomous action loop is actively executing so
     * barge-in detection remains hot even when TTS is silent.
     */
    fun setAgentBusy(busy: Boolean) {
        isAgentBusy = busy
        if (!busy) {
            consecutiveHighRmsFrames = 0
        }
        if (continuousEnabled && !isPausedByUser && !isCurrentlyListening) {
            scheduleRestart(200L)
        }
    }

    fun startContinuousListening() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            continuousEnabled = true
            isPausedByUser = false
            consecutiveErrors = 0
            restartBackoffStep = 0
            ensureBtRouteThenListen()
        }
    }

    /**
     * Push-to-talk trigger (also performs explicit barge-in if TTS or an action loop is active).
     */
    fun triggerSinglePushToTalk() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            if (ttsManager.isSpeaking.value || isAgentBusy) {
                triggerBargeInInternal(notifyController = true)
            } else {
                ttsManager.stop()
            }
            isPausedByUser = false
            consecutiveErrors = 0
            restartBackoffStep = 0
            ensureBtRouteThenListen()
        }
    }

    fun triggerExplicitBargeIn() {
        mainHandler.post {
            triggerBargeInInternal(notifyController = true)
            isPausedByUser = false
            if (hasMicPermission() && !isCurrentlyListening) {
                ensureBtRouteThenListen()
            }
        }
    }

    fun stopContinuousListening() {
        mainHandler.post {
            continuousEnabled = false
            isPausedByUser = false
            isAgentBusy = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
            consecutiveHighRmsFrames = 0
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            stopRecognizerInternal()
            clearBluetoothAudioRoute()
            refreshDiagnostics()
        }
    }

    fun pauseListeningTemporarily() {
        mainHandler.post {
            isPausedByUser = true
            pendingStartAfterBtRoute = false
            consecutiveHighRmsFrames = 0
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            stopRecognizerInternal()
        }
    }

    fun resumeListeningIfEnabled() {
        mainHandler.post {
            isPausedByUser = false
            if (continuousEnabled && hasMicPermission() && !isCurrentlyListening) {
                scheduleRestart(220L)
            }
        }
    }

    /**
     * Speaks a reply over BT/speaker while keeping continuous auto-listen active for instant
     * barge-in (echo-guarded on non-BT speakerphone).
     */
    fun speak(message: String, onDone: (() -> Unit)? = null) {
        mainHandler.post {
            // Keep BT SCO/BLE route hot when headset is attached
            if (preferBluetoothAudio && findBluetoothMicDevice() != null && !isScoActuallyActive) {
                routeBluetoothMicIfAvailable()
            }
            lastTtsStartedAtMs = System.currentTimeMillis()
            lastSpokenTextLower = message.trim().lowercase(Locale.ROOT)
            consecutiveHighRmsFrames = 0

            // Only pause recognizer during BT audio self-test prompt; otherwise keep listening for barge-in!
            if (testAwaitingListen && isCurrentlyListening) {
                stopRecognizerInternal()
            }

            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActuallyActive)
            ttsManager.speak(message, onDone)
            refreshDiagnostics()

            if (!testAwaitingListen && continuousEnabled && !isPausedByUser && !isCurrentlyListening && hasMicPermission()) {
                scheduleRestart(280L)
            }
        }
    }

    fun stopSpeaking() {
        lastSpokenTextLower = ""
        consecutiveHighRmsFrames = 0
        ttsManager.stop()
    }

    /**
     * Runs an interactive Bluetooth Mic & Speaker test: speaks a prompt through BT speaker/headset,
     * then listens once via BT mic and reports the result inside BtAudioDiagnostics.
     */
    fun runBluetoothAudioTest() {
        mainHandler.post {
            refreshDiagnostics()
            if (!hasMicPermission()) {
                updateTestResult("Microphone permission missing. Grant RECORD_AUDIO first.")
                return@post
            }
            if (preferBluetoothAudio && findBluetoothMicDevice() != null) {
                routeBluetoothMicIfAvailable()
            }
            testModeActive = true
            testAwaitingListen = true
            updateTestResult("Speaking test phrase via ${ttsManager.getOutputRouteSummary()}...")
            speak("Bluetooth audio test active. Speak something now.")
        }
    }

    fun refreshDiagnostics(): BtAudioDiagnostics {
        val hasBtPerm = hasBluetoothConnectPermission()
        val btMic = if (hasBtPerm) findBluetoothMicDevice() else null
        val devName = btMic?.productName?.toString()?.takeIf { it.isNotBlank() }

        val micStatus = when {
            !hasBtPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                "Missing BLUETOOTH_CONNECT permission (internal mic fallback)"
            !preferBluetoothAudio -> "Internal Mic (BT routing OFF)"
            btMic != null && isScoActuallyActive -> {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    btMic.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                ) "LE Audio" else "SCO"
                "BT Mic Active ($mode): ${devName ?: "Headset"}"
            }
            btMic != null -> "BT Mic Connected (idle): ${devName ?: "Headset"}"
            else -> "Internal Mic (fallback — no BT headset)"
        }

        val current = _btDiagnostics.value
        val snapshot = BtAudioDiagnostics(
            hasBluetoothConnectPermission = hasBtPerm,
            preferBluetooth = preferBluetoothAudio,
            connectedBtDeviceName = devName,
            btMicRouteActive = btMic != null && isScoActuallyActive,
            scoConnected = isScoActuallyActive,
            micRouteStatus = micStatus,
            speakerRouteStatus = ttsManager.getOutputRouteSummary(),
            lastTestResult = current.lastTestResult
        )
        _btDiagnostics.value = snapshot
        return snapshot
    }

    private fun triggerBargeInInternal(notifyController: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastBargeInAtMs < 450L) return
        lastBargeInAtMs = now
        consecutiveHighRmsFrames = 0
        lastSpokenTextLower = ""
        ttsManager.stop()
        if (notifyController) {
            onBargeIn()
        }
    }

    private fun looksLikeTtsEcho(candidate: String): Boolean {
        val spoken = lastSpokenTextLower
        if (spoken.isEmpty() || !ttsManager.isSpeaking.value) return false
        val clean = candidate.trim().lowercase(Locale.ROOT)
        if (clean.length < 3) return true
        // Explicit interrupt commands always break through echo guard
        if (clean in INTERRUPT_WORDS || clean.startsWith("stop") || clean.startsWith("ruko")) {
            return false
        }
        return spoken.contains(clean) && !isScoActuallyActive
    }

    private fun updateTestResult(msg: String) {
        _btDiagnostics.value = _btDiagnostics.value.copy(lastTestResult = msg)
    }

    private fun ensureBtRouteThenListen() {
        if (!preferBluetoothAudio || !hasBluetoothConnectPermission()) {
            startSingleListenSessionInternal()
            return
        }
        val btMic = findBluetoothMicDevice()
        if (btMic == null) {
            isScoActuallyActive = false
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
            refreshDiagnostics()
            startSingleListenSessionInternal()
            return
        }

        if (isScoActuallyActive) {
            startSingleListenSessionInternal()
            return
        }

        pendingStartAfterBtRoute = true
        val initiated = routeBluetoothMicIfAvailable()
        if (!initiated) {
            pendingStartAfterBtRoute = false
            startSingleListenSessionInternal()
        } else {
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            mainHandler.postDelayed(btRouteTimeoutRunnable, 2000L)
        }
    }

    private fun routeBluetoothMicIfAvailable(): Boolean {
        if (!preferBluetoothAudio || !hasBluetoothConnectPermission()) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevices = audioManager.availableCommunicationDevices
                val target = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                    ?: commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                    ?: return false

                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                val ok = audioManager.setCommunicationDevice(target)
                if (ok) {
                    refreshDiagnostics()
                }
                ok
            } else {
                @Suppress("DEPRECATION")
                if (!audioManager.isBluetoothScoAvailableOffCall) return false
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (scoRequested.compareAndSet(false, true)) {
                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = true
                }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun clearBluetoothAudioRoute() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                if (scoRequested.compareAndSet(true, false)) {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = false
                    @Suppress("DEPRECATION")
                    audioManager.stopBluetoothSco()
                }
            }
            audioManager.mode = originalAudioMode
        } catch (_: Exception) {
        } finally {
            isScoActuallyActive = false
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
        }
    }

    private fun findBluetoothMicDevice(): AudioDeviceInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            } else {
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun nextBackoffDelayMs(): Long {
        val base = when (restartBackoffStep.coerceIn(0, 4)) {
            0 -> 220L
            1 -> 450L
            2 -> 900L
            3 -> 1500L
            else -> 2000L
        }
        restartBackoffStep = (restartBackoffStep + 1).coerceAtMost(4)
        return base
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (continuousEnabled && !isPausedByUser) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun startSingleListenSessionInternal() {
        if (!hasMicPermission() || isCurrentlyListening) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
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
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDevice)
            // Tighter VAD / silence cutoff cuts turn-taking latency noticeably
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
        }

        try {
            isCurrentlyListening = true
            consecutiveHighRmsFrames = 0
            _isListening.value = true
            _partialText.value = ""
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            isCurrentlyListening = false
            _isListening.value = false
            destroyRecognizer()
            if (testModeActive) {
                testModeActive = false
                updateTestResult("Test failed to start mic: ${e.message}")
            } else if (consecutiveErrors < 5) {
                consecutiveErrors++
                scheduleRestart(nextBackoffDelayMs())
            } else {
                onVoiceError("Speech listener could not start: ${e.message}")
            }
        }
    }

    private fun createRecognizer() {
        try {
            val useOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
            usingOnDevice = useOnDevice
            speechRecognizer = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (_: Exception) {
            usingOnDevice = false
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _isListening.value = true
                if (testModeActive) {
                    updateTestResult("Listening via ${_btDiagnostics.value.micRouteStatus}...")
                }
            }

            override fun onBeginningOfSpeech() {
                consecutiveErrors = 0
                restartBackoffStep = 0
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (testModeActive || isPausedByUser) return
                val speakingOrBusy = ttsManager.isSpeaking.value || isAgentBusy
                if (!speakingOrBusy) {
                    consecutiveHighRmsFrames = 0
                    return
                }
                val elapsedSinceTts = System.currentTimeMillis() - lastTtsStartedAtMs
                val echoGuardMs = if (isScoActuallyActive) 250L else 600L
                if (ttsManager.isSpeaking.value && elapsedSinceTts < echoGuardMs) return

                // Bluetooth headsets have hardware AEC, so lower energy threshold reacts faster
                val rmsThreshold = if (isScoActuallyActive) 4.8f else 8.2f
                val requiredFrames = if (isScoActuallyActive) 2 else 4

                if (rmsdB >= rmsThreshold) {
                    consecutiveHighRmsFrames++
                    if (consecutiveHighRmsFrames >= requiredFrames) {
                        triggerBargeInInternal(notifyController = true)
                    }
                } else {
                    consecutiveHighRmsFrames = 0
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isCurrentlyListening = false
                _isListening.value = false
            }

            override fun onError(error: Int) {
                isCurrentlyListening = false
                _isListening.value = false
                _partialText.value = ""
                consecutiveHighRmsFrames = 0

                if (testModeActive) {
                    testModeActive = false
                    updateTestResult("BT Mic test ended with code $error. Check headset mic or speak louder.")
                    if (continuousEnabled && !isPausedByUser) scheduleRestart(400L)
                    return
                }

                if (usingOnDevice && (
                        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_NETWORK
                        )
                ) {
                    usingOnDevice = false
                    destroyRecognizer()
                    scheduleRestart(350L)
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Fast seamless auto-listen restart with mild backoff
                        restartBackoffStep = 0
                        scheduleRestart(240L)
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveErrors++
                        destroyRecognizer()
                        scheduleRestart(nextBackoffDelayMs())
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        continuousEnabled = false
                        onVoiceError("Microphone permission required for voice commands.")
                    }
                    SpeechRecognizer.ERROR_AUDIO -> {
                        consecutiveErrors++
                        if (consecutiveErrors >= 6) {
                            continuousEnabled = false
                            onVoiceError("Mic busy/dead. Connect a Bluetooth headset or check mic permissions.")
                        } else {
                            destroyRecognizer()
                            scheduleRestart(nextBackoffDelayMs())
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(nextBackoffDelayMs())
                    else -> {
                        consecutiveErrors++
                        if (consecutiveErrors <= 8) {
                            scheduleRestart(nextBackoffDelayMs())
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
                restartBackoffStep = 0
                consecutiveHighRmsFrames = 0

                val transcript = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()

                if (testModeActive) {
                    testModeActive = false
                    val route = _btDiagnostics.value.micRouteStatus
                    updateTestResult(
                        if (transcript.isNotEmpty()) "PASS! Heard \"$transcript\" via $route"
                        else "Heard empty audio via $route"
                    )
                    if (continuousEnabled && !isPausedByUser) scheduleRestart(350L)
                    return
                }

                if (transcript.isNotEmpty() && !looksLikeTtsEcho(transcript)) {
                    if (ttsManager.isSpeaking.value || isAgentBusy) {
                        triggerBargeInInternal(notifyController = true)
                    }
                    onTranscript(transcript)
                }
                if (continuousEnabled && !isPausedByUser) {
                    scheduleRestart(240L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                _partialText.value = partial

                if (!testModeActive && !isPausedByUser &&
                    (ttsManager.isSpeaking.value || isAgentBusy) &&
                    partial.length >= 2 &&
                    !looksLikeTtsEcho(partial)
                ) {
                    val elapsedSinceTts = System.currentTimeMillis() - lastTtsStartedAtMs
                    val echoGuardMs = if (isScoActuallyActive) 200L else 500L
                    if (!ttsManager.isSpeaking.value || elapsedSinceTts >= echoGuardMs) {
                        triggerBargeInInternal(notifyController = true)
                    }
                }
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

    fun release() {
        mainHandler.post {
            continuousEnabled = false
            isPausedByUser = false
            isAgentBusy = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
            consecutiveHighRmsFrames = 0
            lastSpokenTextLower = ""
            mainHandler.removeCallbacksAndMessages(null)
            destroyRecognizer()
            ttsManager.release()

            if (audioDeviceCallbackRegistered.compareAndSet(true, false)) {
                try {
                    audioManager.unregisterAudioDeviceCallback(deviceCallback)
                } catch (_: Exception) {
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener
                if (listener != null && commListenerRegistered.compareAndSet(true, false)) {
                    try {
                        audioManager.removeOnCommunicationDeviceChangedListener(listener)
                    } catch (_: Exception) {
                    }
                }
            } else if (scoReceiverRegistered.compareAndSet(true, false)) {
                try {
                    appContext.unregisterReceiver(scoStateReceiver)
                } catch (_: Exception) {
                }
            }

            clearBluetoothAudioRoute()
            _isListening.value = false
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        private val INTERRUPT_WORDS = setOf(
            "stop", "ruko", "pause", "wait", "cancel", "band karo", "bas", "sun", "hey"
        )
    }
}
