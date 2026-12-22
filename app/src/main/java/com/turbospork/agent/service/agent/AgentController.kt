package com.turbospork.agent.service.agent

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import com.turbospork.agent.data.api.AgentAction
import com.turbospork.agent.data.api.AgentActionType
import com.turbospork.agent.data.api.AgentRequest
import com.turbospork.agent.data.api.LlmResult
import com.turbospork.agent.data.api.ModelRouter
import com.turbospork.agent.data.api.StepMemory
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService
import com.turbospork.agent.service.accessibility.TypingEngine
import com.turbospork.agent.service.media.CaptureMode
import com.turbospork.agent.service.media.ScreenCaptureManager
import com.turbospork.agent.service.notification.SmartNotificationListener
import com.turbospork.agent.service.voice.BtAudioDiagnostics
import com.turbospork.agent.service.voice.VoiceManager
import com.turbospork.agent.ui.FloatingOverlayService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Central v2 autonomous agent orchestrator (low-latency + Vivo capture cascade + true barge-in):
 * - Sliding-window RPM pacing (eliminates artificial 7.5s inter-step sleeps!)
 * - Compact diffed UI state (`UI_UNCHANGED` / `DIFF:` deltas) + cached 720px/60% vision frames
 * - Vivo/OriginOS capture cascade: UI tree -> MediaProjection -> A11y takeScreenshot -> UI-tree banner
 * - True Bluetooth-first barge-in: cancels active coroutine Job & in-flight OkHttp Call immediately,
 *   stops TTS, flushes stale UI diff/confirmation state, sets AgentStatus.INTERRUPTED, and listens
 * - Zero-API offline shortcuts: stop, pause, status, who messaged, test bt, volume, wifi/bt, time, home/back
 * - Non-blocking gesture pipeline with fast screen-hash transition polling & step timing telemetry
 */
class AgentController(
    private val context: Context,
    private val keystoreManager: KeystoreManager,
    val modelRouter: ModelRouter,
    val screenCaptureManager: ScreenCaptureManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val logIdCounter = AtomicLong(1L)
    private val requestTimestampsMs = ArrayDeque<Long>()

    @Volatile
    private var activeTaskJob: Job? = null

    @Volatile
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var voiceManager: VoiceManager? = null

    // Per-task delta state (flushed on new task or barge-in interrupt)
    private var prevSanitizedNodes: List<PrivacySanitizer.SanitizedUiNode>? = null
    private var prevPackageName: String? = null
    private var lastActionHash: Int = 0

    private val _uiState = MutableStateFlow(
        AgentUiState(
            maxSteps = keystoreManager.getMaxSteps(),
            continuousListenMode = keystoreManager.isContinuousListenMode(),
            dryRunPreviewEnabled = keystoreManager.isDryRunPreviewEnabled(),
            providerHealthList = modelRouter.healthSnapshots.value,
            activeRouteLabel = modelRouter.activeRouteLabel.value,
            captureModeLabel = screenCaptureManager.captureMode.value.label,
            captureBlockedBanner = screenCaptureManager.blockedBanner.value
        )
    )
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            modelRouter.healthSnapshots.collectLatest { list ->
                _uiState.update { it.copy(providerHealthList = list) }
            }
        }
        scope.launch {
            modelRouter.activeRouteLabel.collectLatest { label ->
                _uiState.update { it.copy(activeRouteLabel = redactSafe(label)) }
            }
        }
        // Lightweight 1-second tick ONLY refreshes cooldown countdowns when a provider is cooling
        scope.launch {
            while (true) {
                delay(1000L)
                val now = System.currentTimeMillis()
                val anyCooling = modelRouter.healthSnapshots.value.any { it.cooldownUntilMs > now }
                if (anyCooling) {
                    modelRouter.refreshHealthSnapshots()
                }
            }
        }
    }

    fun attachVoiceManager(manager: VoiceManager) {
        voiceManager = manager
        manager.setLanguage(keystoreManager.getSpeechLanguage())
        manager.setPreferBluetoothAudio(keystoreManager.isPreferBluetoothAudio())
        _uiState.update { it.copy(btDiagnostics = manager.refreshDiagnostics()) }
    }

    fun detachVoiceManager() {
        voiceManager = null
    }

    fun updateBtDiagnostics(diagnostics: BtAudioDiagnostics) {
        _uiState.update { it.copy(btDiagnostics = diagnostics) }
    }

    fun updateCaptureStatus(banner: String?, mode: CaptureMode) {
        _uiState.update {
            it.copy(
                captureBlockedBanner = banner,
                captureModeLabel = mode.label
            )
        }
    }

    fun refreshPreferencesSnapshot() {
        modelRouter.refreshHealthSnapshots()
        voiceManager?.setLanguage(keystoreManager.getSpeechLanguage())
        voiceManager?.setPreferBluetoothAudio(keystoreManager.isPreferBluetoothAudio())
        _uiState.update {
            it.copy(
                maxSteps = keystoreManager.getMaxSteps(),
                continuousListenMode = keystoreManager.isContinuousListenMode(),
                dryRunPreviewEnabled = keystoreManager.isDryRunPreviewEnabled(),
                btDiagnostics = voiceManager?.refreshDiagnostics() ?: it.btDiagnostics
            )
        }
    }

    fun toggleDryRunPreview() {
        val next = !keystoreManager.isDryRunPreviewEnabled()
        keystoreManager.setDryRunPreviewEnabled(next)
        _uiState.update { it.copy(dryRunPreviewEnabled = next) }
        addLog("Action Preview", if (next) "Safety preview enabled" else "Safety preview relaxed", AgentStatus.IDLE)
    }

    fun triggerPushToTalk() {
        val vm = voiceManager
        if (vm != null) {
            _uiState.update { it.copy(isPaused = false, status = AgentStatus.LISTENING) }
            vm.triggerSinglePushToTalk()
        } else {
            addLog("Mic", "Start Agent Service first to activate mic & Bluetooth routing.", AgentStatus.ERROR)
        }
    }

    fun runBluetoothTest() {
        val vm = voiceManager
        if (vm != null) {
            vm.runBluetoothAudioTest()
        } else {
            val tempMsg = "Start Agent Service first so Bluetooth SCO/A2DP audio routing is active."
            _uiState.update {
                it.copy(btDiagnostics = it.btDiagnostics.copy(lastTestResult = tempMsg))
            }
        }
    }

    fun refreshBtDiagnostics() {
        voiceManager?.let { vm ->
            _uiState.update { it.copy(btDiagnostics = vm.refreshDiagnostics()) }
        }
    }

    fun setServiceRunning(running: Boolean) {
        _uiState.update {
            it.copy(
                isServiceRunning = running,
                continuousListenMode = keystoreManager.isContinuousListenMode(),
                status = if (running) (if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE) else AgentStatus.IDLE,
                maxSteps = keystoreManager.getMaxSteps()
            )
        }
        if (!running) {
            emergencyStop()
        }
    }

    fun setListeningState(listening: Boolean, partial: String = "") {
        _uiState.update { state ->
            val nextStatus = when {
                state.status == AgentStatus.THINKING ||
                    state.status == AgentStatus.ACTING ||
                    state.status == AgentStatus.AWAITING_CONFIRMATION ||
                    state.status == AgentStatus.RATE_LIMITED ||
                    state.status == AgentStatus.SPEAKING ||
                    state.status == AgentStatus.INTERRUPTED -> state.status
                state.isPaused -> AgentStatus.PAUSED
                listening -> AgentStatus.LISTENING
                else -> AgentStatus.IDLE
            }
            state.copy(
                isListening = listening,
                partialTranscript = partial,
                status = nextStatus
            )
        }
    }

    /**
     * True barge-in handler triggered by VoiceManager when user speech / BT mic energy interrupts
     * TTS or an active autonomous multi-step loop.
     */
    fun handleBargeIn() {
        val wasActive = activeTaskJob?.isActive == true ||
            _uiState.value.status == AgentStatus.SPEAKING ||
            _uiState.value.status == AgentStatus.THINKING ||
            _uiState.value.status == AgentStatus.ACTING ||
            _uiState.value.pendingConfirmation != null
        if (!wasActive) return

        // Stop TTS, cancel coroutine job (aborts pending OkHttp call immediately!), flush stale state
        voiceManager?.stopSpeaking()
        cancelActiveLoopAndFlush()
        voiceManager?.setAgentBusy(false)

        _uiState.update {
            it.copy(
                status = AgentStatus.INTERRUPTED,
                currentThought = "Interrupted — listening for new command...",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        addLog("Interrupted", "Barge-in detected; cancelled active turn", AgentStatus.INTERRUPTED)

        // Transition smoothly into LISTENING so UI shows mic hot for the incoming utterance
        scope.launch {
            delay(280L)
            _uiState.update { state ->
                if (state.status == AgentStatus.INTERRUPTED && !state.isPaused) {
                    state.copy(status = if (state.isListening) AgentStatus.LISTENING else AgentStatus.IDLE)
                } else {
                    state
                }
            }
        }
    }

    fun togglePause() {
        val nextPaused = !_uiState.value.isPaused
        if (nextPaused) {
            cancelActiveLoopAndFlush()
            voiceManager?.setAgentBusy(false)
            voiceManager?.pauseListeningTemporarily()
            _uiState.update {
                it.copy(
                    isPaused = true,
                    status = AgentStatus.PAUSED,
                    currentThought = "Paused by user"
                )
            }
            addLog("Paused", "Listening and autonomous actions paused", AgentStatus.PAUSED)
        } else {
            _uiState.update {
                it.copy(
                    isPaused = false,
                    status = if (it.isServiceRunning && keystoreManager.isContinuousListenMode()) {
                        AgentStatus.LISTENING
                    } else {
                        AgentStatus.IDLE
                    },
                    currentThought = ""
                )
            }
            if (keystoreManager.isContinuousListenMode()) {
                voiceManager?.resumeListeningIfEnabled()
            }
            addLog("Resumed", "Auto-listening active", AgentStatus.IDLE)
        }
    }

    fun emergencyStop() {
        cancelActiveLoopAndFlush()
        voiceManager?.setAgentBusy(false)
        voiceManager?.stopSpeaking()
        _uiState.update {
            it.copy(
                status = if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE,
                currentThought = "Stopped",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        if (_uiState.value.isServiceRunning && !_uiState.value.isPaused && keystoreManager.isContinuousListenMode()) {
            voiceManager?.resumeListeningIfEnabled()
        }
        addLog("Emergency Stop", "Active task halted immediately", AgentStatus.IDLE)
    }

    private fun cancelActiveLoopAndFlush() {
        confirmationDeferred?.cancel()
        confirmationDeferred = null
        activeTaskJob?.cancel()
        activeTaskJob = null
        prevSanitizedNodes = null
        prevPackageName = null
        lastActionHash = 0
        FloatingOverlayService.hideConfirmDialog()
        FloatingOverlayService.hideTapIndicator()
    }

    fun resolveConfirmation(approved: Boolean) {
        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        confirmationDeferred?.complete(approved)
        confirmationDeferred = null
    }

    fun handleVoiceError(message: String) {
        val safe = redactSafe(message)
        _uiState.update { it.copy(lastError = safe, status = AgentStatus.ERROR) }
        addLog("Voice Error", safe, AgentStatus.ERROR)
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList(), lastError = null) }
    }

    fun handleUserCommand(rawCommand: String) {
        val command = rawCommand.trim()
        if (command.isEmpty()) return

        val lower = command.lowercase(Locale.ROOT)

        if (_uiState.value.pendingConfirmation != null) {
            if (isAffirmative(lower)) {
                resolveConfirmation(true)
                return
            } else if (isNegative(lower)) {
                resolveConfirmation(false)
                return
            }
        }

        // Instant zero-latency offline fast-path controls (no API call!)
        if (lower in setOf("stop", "ruko", "band karo", "cancel", "stop agent", "emergency stop")) {
            emergencyStop()
            speakQuietly("Stopped.")
            return
        }

        if (lower in setOf("pause", "pause agent", "hold", "thamo")) {
            if (!_uiState.value.isPaused) togglePause()
            speakQuietly("Paused.")
            return
        }

        if (_uiState.value.isPaused) {
            addLog("Ignored (Paused)", redactSafe(command), AgentStatus.PAUSED)
            return
        }

        val cleanDisplay = redactSafe(PrivacySanitizer.sanitizeText(command, maskCurrencyAmounts = true))
        _uiState.update { it.copy(lastTranscript = cleanDisplay, lastError = null) }
        addLog("Command", cleanDisplay, AgentStatus.THINKING)

        // Cancel any previous task cleanly, keep VoiceManager HOT for barge-in!
        cancelActiveLoopAndFlush()
        voiceManager?.stopSpeaking()
        voiceManager?.setAgentBusy(true)

        activeTaskJob = scope.launch {
            try {
                if (tryHandleOfflineShortcut(lower)) {
                    return@launch
                }
                runAutonomousLoop(command)
            } catch (_: CancellationException) {
                // Cancelled cleanly by barge-in or emergencyStop
            } catch (e: Exception) {
                val msg = redactSafe(e.message ?: "Unexpected agent error")
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
                addLog("Error", msg, AgentStatus.ERROR)
                speakAndResume("Error: ${msg.take(100)}")
            } finally {
                voiceManager?.setAgentBusy(false)
            }
        }
    }

    /**
     * Zero-API offline shortcuts: instant (<5ms) local execution with zero token spend.
     */
    private suspend fun tryHandleOfflineShortcut(lower: String): Boolean {
        val a11y = ScreenControlAccessibilityService.instance

        // 0. Status check
        if (lower == "status" || lower.contains("agent status") || lower.contains("kya chal raha") ||
            lower.contains("what's your status") || lower.contains("what is your status")
        ) {
            val s = _uiState.value
            val bt = if (s.btDiagnostics.btMicRouteActive) "Bluetooth mic active" else "Fallback mic"
            val mode = s.captureModeLabel
            val route = s.activeRouteLabel
            finishWithSpeech("Ready. $bt, $mode mode. Route: $route.")
            return true
        }

        // 1. Test Bluetooth mic & speaker
        if (lower == "test bt" || lower.contains("bluetooth test") || lower.contains("test bluetooth") ||
            lower.contains("bt test")
        ) {
            if (voiceManager == null) {
                finishWithSpeech("Start Agent Service first to run Bluetooth audio test.")
            } else {
                addLog("BT Test", "Running Bluetooth mic & speaker test", AgentStatus.SPEAKING)
                voiceManager?.runBluetoothAudioTest()
            }
            return true
        }

        // 2. Volume up / down
        if (lower.contains("volume up") || lower.contains("awaaz badhao") || lower.contains("awaj badhao") ||
            lower.contains("sound badhao")
        ) {
            adjustVolume(AudioManager.ADJUST_RAISE)
            finishWithSpeech("Volume badha diya.")
            return true
        }
        if (lower.contains("volume down") || lower.contains("awaaz kam") || lower.contains("awaj kam") ||
            lower.contains("sound kam")
        ) {
            adjustVolume(AudioManager.ADJUST_LOWER)
            finishWithSpeech("Volume kam kar diya.")
            return true
        }

        // 3. Wi-Fi / Bluetooth settings shortcuts
        if (lower.contains("wifi setting") || lower.contains("wi-fi setting") || lower == "wifi" || lower == "wi-fi") {
            openSettingsSafe(Settings.ACTION_WIFI_SETTINGS)
            finishWithSpeech("Wi-Fi settings khol di.")
            return true
        }
        if (lower.contains("bluetooth setting") || lower == "bluetooth") {
            openSettingsSafe(Settings.ACTION_BLUETOOTH_SETTINGS)
            finishWithSpeech("Bluetooth settings khol di.")
            return true
        }

        // 4. Time query (works on lock screen!)
        if (lower.contains("time kya") || lower.contains("what time") || lower == "time" ||
            lower.contains("kitne baje") || lower.contains("samay kya")
        ) {
            val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            finishWithSpeech("Abhi $timeStr hua hai.")
            return true
        }

        // 5. Home / Back shortcuts
        if (lower in setOf("go home", "home jao", "home screen", "home")) {
            if (isDeviceLocked()) {
                finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                return true
            }
            if (a11y != null) {
                a11y.performHome()
                finishWithSpeech("Home screen par aa gaye.")
                return true
            }
        }
        if (lower in setOf("go back", "back jao", "peeche jao", "back")) {
            if (isDeviceLocked()) {
                finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                return true
            }
            if (a11y != null) {
                a11y.performBack()
                finishWithSpeech("Back kar diya.")
                return true
            }
        }

        // 6. On-demand Notification / SMS Reader (RAM-only local cache -> BT TTS)
        if (isNotificationQuery(lower)) {
            if (!keystoreManager.isAllowReadMessages()) {
                finishWithSpeech("Privacy Shield on hai. Messages padhne ke liye Privacy Settings mein Allow Reading Messages on kijiye.")
                return true
            }
            if (!SmartNotificationListener.isNotificationAccessEnabled(context)) {
                finishWithSpeech("Notification Access enable nahi hai. Setup tab se ise on kijiye.")
                return true
            }
            val filterSms = lower.contains("sms") || lower.contains("otp")
            finishWithSpeech(SmartNotificationListener.formatSpokenSummary(limit = 4, filterSmsOnly = filterSms))
            return true
        }

        return false
    }

    private suspend fun runAutonomousLoop(userCommand: String) {
        if (keystoreManager.getConfiguredProvidersInPriorityOrder().isEmpty()) {
            val msg = "Koi API key configured nahi hai. API tab mein Gemini, Groq, ya OpenRouter ki key add kijiye."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
            addLog("Missing Key", msg, AgentStatus.ERROR)
            speakAndResume(msg)
            return
        }

        val maxSteps = keystoreManager.getMaxSteps().coerceIn(1, 15)
        val history = mutableListOf<StepMemory>()
        val lowerCmd = userCommand.lowercase(Locale.ROOT)
        val isVisualQuestion = isVisualQuery(lowerCmd)
        val includeNotifContext = isNotificationQuery(lowerCmd) && keystoreManager.isAllowReadMessages()

        var step = 1
        while (step <= maxSteps) {
            val stepStartMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    currentStep = step,
                    maxSteps = maxSteps,
                    rateLimitCountdownSec = 0L,
                    currentThought = "Step $step/$maxSteps..."
                )
            }

            enforceSlidingWindowRpm(keystoreManager.getMaxRequestsPerMinute())

            val locked = isDeviceLocked()
            val a11y = ScreenControlAccessibilityService.instance
            val snapshot = a11y?.extractUiSnapshot(
                strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                allowMessages = keystoreManager.isAllowReadMessages(),
                customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
                overriddenPackages = keystoreManager.getOverriddenPackages()
            )

            val screenW = snapshot?.screenWidth ?: context.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val screenH = snapshot?.screenHeight ?: context.resources.displayMetrics.heightPixels.coerceAtLeast(1)

            // Compact Diffed State: send full JSON only on step 1 or package change; otherwise send delta
            val uiPayload = when {
                snapshot == null -> "[]"
                snapshot.privacyBlockedReason != null -> "[]"
                step == 1 || snapshot.packageName != prevPackageName -> snapshot.sanitizedUiJson
                else -> PrivacySanitizer.diffUiNodesJson(prevSanitizedNodes, snapshot.sanitizedNodes, maxChars = 3000)
            }
            if (snapshot != null && snapshot.privacyBlockedReason == null) {
                prevSanitizedNodes = snapshot.sanitizedNodes
                prevPackageName = snapshot.packageName
            } else if (snapshot?.privacyBlockedReason != null) {
                prevSanitizedNodes = null
                prevPackageName = null
            }

            // Tiered Vision Guard: UI-tree fast path first; 720px/60% cached capture cascade only when needed
            val needScreenshot = keystoreManager.isVisualFallbackEnabled() &&
                snapshot?.privacyBlockedReason == null &&
                !locked &&
                (isVisualQuestion || (snapshot?.meaningfulNodeCount ?: 0) <= 3)

            val screenshotBase64 = if (needScreenshot && snapshot != null) {
                val cap = screenCaptureManager.captureWithCascade(
                    screenHash = snapshot.uiHash,
                    sensitiveBounds = snapshot.sensitiveBounds,
                    screenWidth = screenW,
                    screenHeight = screenH
                )
                updateCaptureStatus(screenCaptureManager.blockedBanner.value, cap.modeUsed)
                if (cap.blockedNotice != null) {
                    addLog("Capture Fallback", cap.blockedNotice, AgentStatus.IDLE)
                    // Non-blocking one-time notice; never stalls the task loop!
                    speakQuietly(cap.blockedNotice)
                }
                cap.jpegBase64
            } else {
                null
            }

            val notificationsText = if (includeNotifContext && SmartNotificationListener.isNotificationAccessEnabled(context)) {
                SmartNotificationListener.formatForPrompt(limit = 6)
            } else {
                null
            }

            val request = AgentRequest(
                userCommand = PrivacySanitizer.sanitizeText(userCommand, maskCurrencyAmounts = true),
                sanitizedUiJson = uiPayload,
                screenshotJpegBase64 = screenshotBase64,
                screenWidth = screenW,
                screenHeight = screenH,
                currentPackage = snapshot?.packageName,
                isLocked = locked,
                notificationsSummary = notificationsText,
                history = history.toList(),
                privacyBlockedReason = snapshot?.privacyBlockedReason,
                stepNumber = step,
                maxSteps = maxSteps,
                preferredLanguage = keystoreManager.getSpeechLanguage()
            )

            recordApiTimestamp()
            val result = modelRouter.executeWithFailover(
                request = request,
                requireVision = screenshotBase64 != null,
                onRouteAttempt = { routeLabel ->
                    _uiState.update { it.copy(currentThought = "Step $step via $routeLabel...") }
                }
            )

            when (result) {
                is LlmResult.RateLimited -> {
                    val msg = redactSafe(result.message)
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.RATE_LIMITED,
                            rateLimitCountdownSec = result.retryAfterSeconds,
                            lastError = msg,
                            currentThought = msg
                        )
                    }
                    addLog("Cooldown", msg, AgentStatus.RATE_LIMITED)
                    speakAndResume("Saare providers par rate limit hai. ${result.retryAfterSeconds} second baad try kijiye.")
                    return
                }
                is LlmResult.AuthError, is LlmResult.ModelUnavailable, is LlmResult.ServerSpike, is LlmResult.Error -> {
                    val rawMsg = when (result) {
                        is LlmResult.AuthError -> result.message
                        is LlmResult.ModelUnavailable -> result.message
                        is LlmResult.ServerSpike -> result.message
                        is LlmResult.Error -> result.message
                        else -> "Unknown provider error"
                    }
                    val safeMsg = redactSafe(rawMsg)
                    _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = safeMsg, currentThought = safeMsg) }
                    addLog("AI Error", safeMsg, AgentStatus.ERROR)
                    speakAndResume(safeMsg.take(120))
                    return
                }
                is LlmResult.Success -> {
                    val action = result.action
                    val stepMs = System.currentTimeMillis() - stepStartMs
                    val viaTag = if (result.usedProvider != null) " (${result.usedProvider.shortName}, ${stepMs}ms)" else " (${stepMs}ms)"
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.ACTING,
                            rateLimitCountdownSec = 0L,
                            lastStepLatencyMs = stepMs,
                            currentThought = action.thought.ifBlank { action.action.name }
                        )
                    }
                    addLog(
                        "Step $step: ${action.action.name}$viaTag",
                        redactSafe(action.thought.ifBlank { action.speakMessage ?: action.text ?: "" }),
                        AgentStatus.ACTING
                    )

                    lastActionHash = snapshot?.uiHash ?: 0
                    val continueLoop = executeAction(action, locked, step, history)
                    if (!continueLoop) return

                    // Fast perception tick: poll screen hash change instead of hardcoded 900ms sleep!
                    val settleMs = if (action.action == AgentActionType.OPEN_APP || action.action == AgentActionType.SEARCH_GOOGLE) 750L else 420L
                    waitForScreenTransition(lastActionHash, maxWaitMs = settleMs)
                }
            }
            step++
        }

        val limitMsg = "Max step limit ($maxSteps) reached. Task paused for safety."
        _uiState.update { it.copy(status = AgentStatus.IDLE, currentThought = limitMsg, currentStep = 0) }
        addLog("Step Limit", limitMsg, AgentStatus.IDLE)
        speakAndResume("Safety step limit poora ho gaya.")
    }

    /**
     * Sliding-window RPM limiter: allows fast back-to-back steps (~180ms gap) while still
     * guaranteeing we never exceed the user's configured RPM quota over any 60-second window.
     */
    private suspend fun enforceSlidingWindowRpm(maxRpm: Int) {
        val cap = maxRpm.coerceIn(2, 30)
        val now = System.currentTimeMillis()
        while (requestTimestampsMs.isNotEmpty() && now - requestTimestampsMs.first() > 60_000L) {
            requestTimestampsMs.removeFirst()
        }
        if (requestTimestampsMs.size >= cap) {
            val oldest = requestTimestampsMs.first()
            val waitMs = (60_000L - (now - oldest)).coerceAtLeast(150L)
            delay(waitMs)
        } else if (requestTimestampsMs.isNotEmpty()) {
            val sinceLast = now - requestTimestampsMs.last()
            if (sinceLast < 180L) {
                delay(180L - sinceLast)
            }
        }
    }

    private fun recordApiTimestamp() {
        requestTimestampsMs.addLast(System.currentTimeMillis())
        while (requestTimestampsMs.size > 60) {
            requestTimestampsMs.removeFirst()
        }
    }

    private suspend fun waitForScreenTransition(previousHash: Int, maxWaitMs: Long) {
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y == null) {
            delay(minOf(maxWaitMs, 250L))
            return
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        delay(80L)
        while (System.currentTimeMillis() < deadline) {
            val currentHash = a11y.peekScreenHash()
            if (previousHash != 0 && currentHash != 0 && currentHash != previousHash) {
                return
            }
            delay(70L)
        }
    }

    private suspend fun executeAction(
        action: AgentAction,
        isLocked: Boolean,
        step: Int,
        history: MutableList<StepMemory>
    ): Boolean {
        val a11y = ScreenControlAccessibilityService.instance

        val requiresUnlock = action.action in setOf(
            AgentActionType.TAP,
            AgentActionType.LONG_PRESS,
            AgentActionType.SWIPE,
            AgentActionType.TYPE,
            AgentActionType.PRESS_BACK,
            AgentActionType.PRESS_HOME,
            AgentActionType.OPEN_APP
        )
        if (isLocked && requiresUnlock) {
            finishWithSpeech("Phone lock hai. Is action ke liye pehle screen unlock kijiye.")
            return false
        }

        return when (action.action) {
            AgentActionType.DONE -> {
                finishWithSpeech(action.speakMessage?.takeIf { it.isNotBlank() } ?: action.thought.ifBlank { "Done." })
                false
            }
            AgentActionType.SPEAK -> {
                finishWithSpeech(action.speakMessage ?: action.text ?: "Okay.")
                false
            }
            AgentActionType.READ_NOTIFICATIONS -> {
                if (!keystoreManager.isAllowReadMessages()) {
                    finishWithSpeech("Messages read karna Privacy Settings mein band hai.")
                } else if (!SmartNotificationListener.isNotificationAccessEnabled(context)) {
                    finishWithSpeech("Notification Access enable nahi hai.")
                } else {
                    finishWithSpeech(SmartNotificationListener.formatSpokenSummary(limit = 5))
                }
                false
            }
            AgentActionType.SEARCH_GOOGLE -> {
                val query = TypingEngine.extractSmartQuery(action.text?.trim().orEmpty())
                if (query.isEmpty()) {
                    finishWithSpeech("Search query empty thi.")
                    return false
                }
                launchGoogleSearch(query)
                history.add(StepMemory(step, "SEARCH_GOOGLE($query)", "Opened search results"))
                true
            }
            AgentActionType.OPEN_APP -> {
                val launched = launchApp(action.packageName, action.text)
                if (!launched) {
                    val target = action.packageName ?: action.text ?: "app"
                    history.add(StepMemory(step, "OPEN_APP($target)", "Failed - not found"))
                    finishWithSpeech("$target app nahi mila.")
                    false
                } else {
                    history.add(StepMemory(step, "OPEN_APP(${action.packageName ?: action.text})", "Launched"))
                    true
                }
            }
            AgentActionType.PRESS_BACK -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val ok = a11y.performBack()
                history.add(StepMemory(step, "PRESS_BACK", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.PRESS_HOME -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val ok = a11y.performHome()
                history.add(StepMemory(step, "PRESS_HOME", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.TAP, AgentActionType.LONG_PRESS -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai. Setup tab se enable kijiye.")
                    return false
                }
                val x = action.x ?: return false
                val y = action.y ?: return false

                // Destructive-action / dry-run preview gate (always enforced on critical actions)
                val targetLabel = a11y.inspectLabelAt(x, y)
                val keyword = AppBlocklist.findDestructiveKeyword(targetLabel)
                    ?: AppBlocklist.findDestructiveKeyword(action.thought)
                if (keyword != null) {
                    val approved = requestUserConfirmation(action, targetLabel.ifBlank { action.thought }, keyword)
                    if (!approved) {
                        finishWithSpeech("Action cancel kar diya gaya.")
                        return false
                    }
                }

                // Fast tap-guard indicator (~180ms) before immediate dispatchGesture
                FloatingOverlayService.showTapIndicator(x, y)
                delay(180L)
                val ok = if (action.action == AgentActionType.LONG_PRESS) {
                    a11y.performLongPress(x, y)
                } else {
                    a11y.performTap(x, y)
                }
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "${action.action.name}($x,$y)", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.SWIPE -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val x1 = action.x ?: return false
                val y1 = action.y ?: return false
                val x2 = action.endX ?: return false
                val y2 = action.endY ?: return false
                FloatingOverlayService.showTapIndicator(x1, y1)
                delay(120L)
                val ok = a11y.performSwipe(x1, y1, x2, y2)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "SWIPE($x1,$y1->$x2,$y2)", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.TYPE -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val res = a11y.performSmartType(
                    text = action.text.orEmpty(),
                    submit = action.submit ?: true,
                    strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                    clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                )
                val logDetail = if (res.success) {
                    "\"${res.finalText.take(30)}\" via ${res.strategyUsed}${if (res.submitted) " + submit" else ""}"
                } else {
                    res.blockedReason ?: "failed"
                }
                history.add(StepMemory(step, "TYPE(${res.finalText.take(20)})", logDetail))
                if (!res.success) {
                    finishWithSpeech(res.blockedReason ?: "Text box focused nahi mila.")
                    return false
                }
                true
            }
        }
    }

    private suspend fun requestUserConfirmation(
        action: AgentAction,
        targetLabel: String,
        matchedKeyword: String
    ): Boolean {
        val cleanLabel = redactSafe(PrivacySanitizer.sanitizeText(targetLabel.take(60), maskCurrencyAmounts = false))
        val summary = "Safety Check: Allow tapping \"$cleanLabel\"? (Detected: $matchedKeyword)"
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred

        _uiState.update {
            it.copy(
                status = AgentStatus.AWAITING_CONFIRMATION,
                pendingConfirmation = PendingConfirmation(action, cleanLabel, matchedKeyword, summary),
                currentThought = summary
            )
        }
        addLog("Safety Gate", summary, AgentStatus.AWAITING_CONFIRMATION)
        FloatingOverlayService.showConfirmDialog(summary)
        speakQuietly("Savdhan! Kya main $cleanLabel par tap karoon? Haan ya Nahi boliye.")

        val result = withTimeoutOrNull(30_000L) { deferred.await() } ?: false
        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        return result
    }

    private fun adjustVolume(direction: Int) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        } catch (_: Exception) {
        }
    }

    private fun openSettingsSafe(action: String) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    private fun launchGoogleSearch(query: String) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val browserIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=$encoded")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra("query", query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            if (searchIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(searchIntent)
            } else {
                context.startActivity(browserIntent)
            }
        } catch (_: Exception) {
            try {
                context.startActivity(browserIntent)
            } catch (_: Exception) {
            }
        }
    }

    private fun launchApp(packageName: String?, appNameHint: String?): Boolean {
        val pm = context.packageManager

        if (!packageName.isNullOrBlank()) {
            val intent = pm.getLaunchIntentForPackage(packageName.trim())
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    context.startActivity(intent)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }

        val query = (appNameHint ?: packageName).orEmpty().trim().lowercase(Locale.ROOT)
        if (query.isBlank()) return false

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT) == query
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(query) ||
                it.activityInfo.packageName.lowercase(Locale.ROOT).contains(query)
        } ?: return false

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun finishWithSpeech(message: String) {
        val clean = redactSafe(PrivacySanitizer.sanitizeText(message, maskCurrencyAmounts = false))
        _uiState.update { it.copy(status = AgentStatus.SPEAKING, currentThought = clean, currentStep = 0) }
        addLog("Assistant", clean, AgentStatus.SPEAKING)
        speakAndResume(clean)
    }

    private fun speakAndResume(message: String) {
        val vm = voiceManager
        val idleStatus = when {
            _uiState.value.isPaused -> AgentStatus.PAUSED
            _uiState.value.isServiceRunning && keystoreManager.isContinuousListenMode() -> AgentStatus.LISTENING
            else -> AgentStatus.IDLE
        }
        if (vm != null && keystoreManager.isSpeakThoughtEnabled()) {
            vm.speak(redactSafe(message)) {
                _uiState.update { state ->
                    if (state.status == AgentStatus.SPEAKING) state.copy(status = idleStatus) else state
                }
            }
        } else {
            _uiState.update { it.copy(status = idleStatus) }
            if (keystoreManager.isContinuousListenMode()) {
                vm?.resumeListeningIfEnabled()
            }
        }
    }

    private fun speakQuietly(message: String) {
        voiceManager?.speak(redactSafe(message))
    }

    private fun isDeviceLocked(): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    private fun isVisualQuery(lower: String): Boolean {
        return lower.contains("screen par") ||
            lower.contains("screen pe") ||
            lower.contains("kya dikh raha") ||
            lower.contains("what is on screen") ||
            lower.contains("what's on screen") ||
            lower.contains("describe screen") ||
            lower.contains("describe this") ||
            lower.contains("read this image") ||
            lower.contains("look at screen")
    }

    private fun isNotificationQuery(lower: String): Boolean {
        return lower.contains("kiska message") ||
            lower.contains("message aya") ||
            lower.contains("message aaya") ||
            lower.contains("who messaged") ||
            lower.contains("last sms") ||
            lower.contains("latest sms") ||
            lower.contains("mera sms") ||
            lower.contains("notification") ||
            lower.contains("read messages")
    }

    private fun isAffirmative(lower: String): Boolean {
        return lower in setOf("yes", "haan", "ha", "han", "ok", "okay", "confirm", "kar do", "proceed")
    }

    private fun isNegative(lower: String): Boolean {
        return lower in setOf("no", "nahi", "na", "cancel", "stop", "mat karo", "ruko")
    }

    private fun redactSafe(raw: String): String {
        return SecretRedactor.redact(raw, keystoreManager.getAllConfiguredKeysForRedaction())
    }

    private fun addLog(title: String, detail: String, status: AgentStatus) {
        val entry = CommandLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            title = redactSafe(title),
            detail = redactSafe(PrivacySanitizer.sanitizeText(detail, maskCurrencyAmounts = true)),
            status = status
        )
        // Compact local run log strictly capped at last 20 redacted entries
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(20))
        }
    }
}
