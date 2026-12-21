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
 * Bluetooth-first VoiceManager designed for phones where the built-in mic/speaker may be broken:
 * - Detects Bluetooth HFP/SCO & LE Audio (BLE Headset) devices via AudioManager / AudioDeviceInfo
 * - Uses Android 12+ (API 31+) setCommunicationDevice() + OnCommunicationDeviceChangedListener
 *   with clean settle delay before starting SpeechRecognizer
 * - Uses safe single-shot guarded startBluetoothSco()/stopBluetoothSco() on Android 11 (API 30)
 * - Auto-reconnects BT audio routing via AudioDeviceCallback if headset disconnects/reconnects
 * - Supports BOTH continuous listen-until-stopped AND overlay Push-to-Talk (single shot)
 * - Zero SCO, BroadcastReceiver, or listener leaks on release()
 */
class VoiceManager(
    private val context: Context,
    private val onTranscript: (String) -> Unit,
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
            } else if (continuousEnabled && !isPausedForSpeechOrTask) {
                scheduleRestart(350L)
            }
        }
    )

    @Volatile
    private var preferBluetoothAudio = true

    @Volatile
    private var continuousEnabled = false

    @Volatile
    private var isPausedForSpeechOrTask = false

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

    private var consecutiveErrors = 0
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
        if (continuousEnabled && !isPausedForSpeechOrTask && !ttsManager.isSpeaking.value) {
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
                // Small radio settle delay prevents capturing initial silence from internal mic
                mainHandler.postDelayed({ startSingleListenSessionInternal() }, 350L)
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
                        mainHandler.postDelayed({ startSingleListenSessionInternal() }, 300L)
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

    fun startContinuousListening() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            continuousEnabled = true
            isPausedForSpeechOrTask = false
            consecutiveErrors = 0
            ensureBtRouteThenListen()
        }
    }

    /**
     * Push-to-talk mode triggered from the floating overlay bubble or Home mic button.
     */
    fun triggerSinglePushToTalk() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            ttsManager.stop()
            isPausedForSpeechOrTask = false
            consecutiveErrors = 0
            ensureBtRouteThenListen()
        }
    }

    fun stopContinuousListening() {
        mainHandler.post {
            continuousEnabled = false
            isPausedForSpeechOrTask = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            stopRecognizerInternal()
            clearBluetoothAudioRoute()
            refreshDiagnostics()
        }
    }

    fun pauseListeningTemporarily() {
        mainHandler.post {
            isPausedForSpeechOrTask = true
            pendingStartAfterBtRoute = false
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            stopRecognizerInternal()
        }
    }

    fun resumeListeningIfEnabled() {
        mainHandler.post {
            isPausedForSpeechOrTask = false
            if (continuousEnabled && !ttsManager.isSpeaking.value && hasMicPermission()) {
                scheduleRestart(280L)
            }
        }
    }

    fun speak(message: String, onDone: (() -> Unit)? = null) {
        mainHandler.post {
            pendingStartAfterBtRoute = false
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            if (isCurrentlyListening) {
                stopRecognizerInternal()
            }
            // Keep BT route active during TTS if a BT headset is connected
            if (preferBluetoothAudio && findBluetoothMicDevice() != null && !isScoActuallyActive) {
                routeBluetoothMicIfAvailable()
            }
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActuallyActive)
            ttsManager.speak(message, onDone)
            refreshDiagnostics()
        }
    }

    fun stopSpeaking() {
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
            mainHandler.postDelayed(btRouteTimeoutRunnable, 2200L)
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

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (continuousEnabled && !isPausedForSpeechOrTask) {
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
            if (testModeActive) {
                testModeActive = false
                updateTestResult("Test failed to start mic: ${e.message}")
            } else if (consecutiveErrors < 4) {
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

                if (testModeActive) {
                    testModeActive = false
                    updateTestResult("BT Mic test ended with code $error. Check headset mic or speak louder.")
                    if (continuousEnabled && !isPausedForSpeechOrTask) scheduleRestart(600L)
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
                    scheduleRestart(500L)
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(450L)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveErrors++
                        destroyRecognizer()
                        scheduleRestart(1200L * consecutiveErrors.coerceAtMost(4))
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        continuousEnabled = false
                        onVoiceError("Microphone permission required for voice commands.")
                    }
                    SpeechRecognizer.ERROR_AUDIO -> {
                        consecutiveErrors++
                        if (consecutiveErrors >= 5) {
                            continuousEnabled = false
                            onVoiceError("Mic busy/dead. Connect a Bluetooth headset or check mic permissions.")
                        } else {
                            destroyRecognizer()
                            scheduleRestart(1500L)
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(700L)
                    else -> {
                        consecutiveErrors++
                        if (consecutiveErrors <= 6) {
                            scheduleRestart(800L * consecutiveErrors.coerceAtMost(5))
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
                    if (continuousEnabled && !isPausedForSpeechOrTask) scheduleRestart(500L)
                    return
                }

                if (transcript.isNotEmpty()) {
                    onTranscript(transcript)
                }
                if (continuousEnabled && !isPausedForSpeechOrTask && !ttsManager.isSpeaking.value) {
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

    fun release() {
        mainHandler.post {
            continuousEnabled = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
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
}
