package com.turbospork.agent.service.agent

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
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
 * Central v2 autonomous agent orchestrator with persistent TaskSession & strict MicState lock:
 * - Persistent TaskSession(goal, subgoals, stepCount, maxSteps=12, lastPackage, stagnationCount)
 *   survives OPEN_APP and package changes; cleared ONLY on verified DONE, explicit stop/ruko,
 *   maxSteps hit, or a brand-new barge-in command.
 * - IntentNormalizer cleans Hinglish/ASR typos ("vid mate" -> VidMate, "diffrential equation" ->
 *   "differential equation") while preserving PrivacySanitizer redaction.
 * - Post-OPEN_APP settling (1500-2500ms) polls active root package + dismisses safe non-ad/non-payment
 *   popups before reading the fresh UI tree and planning the next step toward the goal.
 * - Stagnation Guard detects repeated identical UI hashes after tap/type and automatically switches
 *   strategy (safe popup dismiss, top search icon, focus editable, SWIPE, forced screenshot fallback).
 * - Compound action sequences (steps[]), WAIT, IME_SEARCH, and premature-DONE rejection.
 * - Strict MicState.EXECUTING_TASK lock during gestures, typing, WAIT & HTTP calls (no restart storm).
 * - BT SCO routing held cleanly across the task; live overlay pill shows Goal | Step | Mic state.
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
    private var taskSession: TaskSession? = null

    @Volatile
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var voiceManager: VoiceManager? = null

    private val appDirectory = AppDirectory(context)
    private val sessionLogStore = SessionLogStore(context)
    private val recentTurns = ArrayDeque<TurnMemory>()
    private var lastLocalFastAction: LocalFastAction? = null
    private var pendingAltTranscripts: List<String> = emptyList()
    private var lastVisibleNodes: List<PrivacySanitizer.SanitizedUiNode> = emptyList()
    private var lastVisibleScreenHeight: Int = 1920
    private var openAppFailedInSession: Boolean = false

    // Per-task delta state (flushed ONLY on clearTaskSession() or privacy block)
    private var prevSanitizedNodes: List<PrivacySanitizer.SanitizedUiNode>? = null
    private var prevPackageName: String? = null
    private var lastActionHash: Int = 0
    private var forceFullUiDumpNextStep: Boolean = false
    private var forceScreenshotNextStep: Boolean = false

    private val _uiState = MutableStateFlow(
        AgentUiState(
            maxSteps = keystoreManager.getMaxSteps().coerceAtLeast(12),
            continuousListenMode = keystoreManager.isContinuousListenMode(),
            dryRunPreviewEnabled = keystoreManager.isDryRunPreviewEnabled(),
            providerHealthList = modelRouter.healthSnapshots.value,
            activeRouteLabel = modelRouter.activeRouteLabel.value,
            captureModeLabel = screenCaptureManager.captureMode.value.label,
            captureBlockedBanner = screenCaptureManager.blockedBanner.value,
            persistedSessionsCount = sessionLogStore.count(),
            recentSessions = sessionLogStore.loadRecent(10)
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
        manager.setPreferOnlineSpeech(keystoreManager.isPreferOnlineSpeech())
        _uiState.update {
            it.copy(
                btDiagnostics = manager.refreshDiagnostics(),
                micState = manager.micState.value
            )
        }
    }

    fun detachVoiceManager() {
        voiceManager = null
    }

    fun updateMicState(micState: MicState) {
        _uiState.update { state ->
            val pill = taskSession?.formatPillText(micState) ?: ""
            state.copy(micState = micState, taskPillText = pill)
        }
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
        voiceManager?.setPreferOnlineSpeech(keystoreManager.isPreferOnlineSpeech())
        syncTokenStats()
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
     * Explicit barge-in handler (only invoked on confirmed speech during TTS or explicit BT/overlay button).
     */
    fun handleBargeIn() {
        val wasActive = activeTaskJob?.isActive == true ||
            taskSession != null ||
            _uiState.value.status == AgentStatus.SPEAKING ||
            _uiState.value.status == AgentStatus.THINKING ||
            _uiState.value.status == AgentStatus.ACTING ||
            _uiState.value.pendingConfirmation != null
        if (!wasActive) return

        voiceManager?.stopSpeaking()
        cancelActiveLoopAndClearSession("barge_in")
        unlockMicAfterTask()

        _uiState.update {
            it.copy(
                status = AgentStatus.INTERRUPTED,
                currentThought = "Interrupted — listening for new command...",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        addLog("Interrupted", "Task cancelled; listening for new command", AgentStatus.INTERRUPTED)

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
            cancelActiveLoopAndClearSession("user_pause")
            voiceManager?.pauseListeningTemporarily()
            _uiState.update {
                it.copy(
                    isPaused = true,
                    micState = MicState.PAUSED,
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
        cancelActiveLoopAndClearSession("explicit_stop")
        recentTurns.clear()
        lastLocalFastAction = null
        lastVisibleNodes = emptyList()
        pendingAltTranscripts = emptyList()
        voiceManager?.stopSpeaking()
        unlockMicAfterTask()
        _uiState.update {
            it.copy(
                status = if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE,
                currentThought = "Stopped",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        addLog("Emergency Stop", "Active task halted immediately", AgentStatus.IDLE)
    }

    private fun clearSessionOnly(reason: String) {
        if (taskSession != null) {
            safeLogTask("CLEAR reason=$reason step=${taskSession?.stepCount} goal=${taskSession?.normalizedGoal}")
        }
        confirmationDeferred?.cancel()
        confirmationDeferred = null
        taskSession = null
        prevSanitizedNodes = null
        prevPackageName = null
        lastActionHash = 0
        forceFullUiDumpNextStep = false
        forceScreenshotNextStep = false
        openAppFailedInSession = false
        FloatingOverlayService.hideConfirmDialog()
        FloatingOverlayService.hideTapIndicator()
        _uiState.update {
            it.copy(
                activeTaskGoal = "",
                activeSubgoals = emptyList(),
                taskPillText = "",
                stagnationCount = 0
            )
        }
    }

    private fun cancelActiveLoopAndClearSession(reason: String) {
        clearSessionOnly(reason)
        activeTaskJob?.cancel()
        activeTaskJob = null
    }

    private fun unlockMicAfterTask() {
        val vm = voiceManager ?: return
        val next = when {
            _uiState.value.isPaused -> MicState.PAUSED
            _uiState.value.isServiceRunning && keystoreManager.isContinuousListenMode() ->
                MicState.LISTENING_FOR_COMMAND
            else -> MicState.PAUSED
        }
        vm.setMicState(next)
    }

    private fun syncSessionToUi(session: TaskSession, micState: MicState = _uiState.value.micState) {
        taskSession = session
        _uiState.update {
            it.copy(
                activeTaskGoal = session.normalizedGoal,
                activeSubgoals = session.subgoals,
                currentStep = session.stepCount,
                maxSteps = session.maxSteps,
                stagnationCount = session.stagnationCount,
                micState = micState,
                taskPillText = session.formatPillText(micState)
            )
        }
    }

    // Ephemeral local-only phone digits for Android `smsto:` Intent — NEVER logged or sent to any LLM
    @Volatile
    private var localOnlySmsDigits: String? = null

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
        sessionLogStore.clear()
        _uiState.update {
            it.copy(
                logs = emptyList(),
                lastError = null,
                persistedSessionsCount = 0,
                recentSessions = emptyList()
            )
        }
    }

    fun handleUserCommandAlternatives(rawAlternatives: List<String>) {
        val sanitizedAlts = rawAlternatives.map {
            PrivacySanitizer.sanitizeText(it.trim(), maskCurrencyAmounts = false)
        }.filter { it.isNotBlank() }
        if (sanitizedAlts.isEmpty()) return

        val (best, alts) = IntentNormalizer.pickBestTranscript(sanitizedAlts) { candidate ->
            appDirectory.matchTopApps(candidate, limit = 1).isNotEmpty()
        }
        pendingAltTranscripts = alts
        handleUserCommand(best)
    }

    fun handleUserCommand(rawCommand: String) {
        val rawTrimmed = rawCommand.trim()
        if (rawTrimmed.isEmpty()) return

        // Preserve user-spoken prices like "₹500 ke under shoes" while STILL redacting OTPs,
        // passwords, API keys, cards, CVV, PIN, UPI IDs, PAN, IFSC, Aadhaar, accounts & phones!
        localOnlySmsDigits = extractLocalSmsDigitsOnly(rawTrimmed)
        val sanitizedRaw = PrivacySanitizer.sanitizeText(rawTrimmed, maskCurrencyAmounts = false)
        val normalized = IntentNormalizer.normalizeTranscript(sanitizedRaw)
        val lower = normalized.lowercase(Locale.ROOT)
        val capturedAlts = pendingAltTranscripts
        pendingAltTranscripts = emptyList()

        if (_uiState.value.pendingConfirmation != null) {
            if (isAffirmative(lower)) {
                resolveConfirmation(true)
                return
            } else if (isNegative(lower)) {
                resolveConfirmation(false)
                return
            }
        }

        // Instant zero-API stop/pause controls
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
            addLog("Ignored (Paused)", redactSafe(normalized), AgentStatus.PAUSED)
            return
        }

        val cleanDisplay = redactSafe(normalized)
        _uiState.update { it.copy(lastTranscript = cleanDisplay, lastError = null) }
        addLog("Goal", cleanDisplay, AgentStatus.THINKING)

        // Brand-new command replaces active TaskSession & HARD-LOCKS mic during execution
        cancelActiveLoopAndClearSession("new_command")
        voiceManager?.stopSpeaking()
        voiceManager?.setMicState(MicState.EXECUTING_TASK)

        val maxSteps = keystoreManager.getMaxSteps().coerceIn(4, 15).let { maxOf(it, 12) }
        val newSession = TaskSession(
            goal = sanitizedRaw,
            normalizedGoal = normalized,
            subgoals = IntentNormalizer.inferSubgoals(normalized),
            stepCount = 0,
            maxSteps = maxSteps
        )
        syncSessionToUi(newSession, MicState.EXECUTING_TASK)
        safeLogTask("START goal=\"$normalized\" subgoals=${newSession.subgoals} maxSteps=$maxSteps")

        activeTaskJob = scope.launch {
            var speakingFinalReply = false
            try {
                if (tryHandleOfflineShortcut(normalized, lower)) {
                    speakingFinalReply = true
                    return@launch
                }
                speakingFinalReply = runAutonomousLoop(newSession, capturedAlts)
            } catch (_: CancellationException) {
                safeLogTask("CANCELLED goal=\"$normalized\"")
            } catch (e: Exception) {
                val msg = redactSafe(e.message ?: "Unexpected agent error")
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
                addLog("Error", msg, AgentStatus.ERROR)
                persistSession(newSession, "ERROR", 0, 0, "", "", msg)
                speakingFinalReply = true
                speakAndResume("Error: ${msg.take(100)}")
            } finally {
                syncTokenStats()
                if (!speakingFinalReply) {
                    unlockMicAfterTask()
                }
            }
        }
    }

    /**
     * Zero-API, zero-token chained local fast-path (<150ms):
     * Handles single & chained (`then` / `aur phir`) commands, scrolling, follow-ups (`thoda aur`),
     * settings sections, numbered taps (`tap 7`), ordinals (`doosra wala`), and pure app launches.
     */
    private suspend fun tryHandleOfflineShortcut(normalized: String, lower: String): Boolean {
        val actions = LocalCommandRouter.parseChained(normalized, lastLocalFastAction)
        if (actions.isEmpty()) return false

        // Validate pure OpenAppByName & OpenAppAndSearch matches locally before claiming fast-path
        if (actions.any {
                (it is LocalFastAction.OpenAppByName && appDirectory.findConfidentMatch(it.appName) == null) ||
                    (it is LocalFastAction.OpenAppAndSearch && appDirectory.findConfidentMatch(it.appName) == null)
            }
        ) {
            return false
        }

        val a11y = ScreenControlAccessibilityService.instance
        val spokenSummaries = mutableListOf<String>()

        for ((idx, act) in actions.withIndex()) {
            when (act) {
                is LocalFastAction.Status -> {
                    val s = _uiState.value
                    val bt = if (s.btDiagnostics.btMicRouteActive) "Bluetooth mic active" else "Fallback mic"
                    spokenSummaries.add("Ready. $bt, ${s.captureModeLabel}. Route: ${s.activeRouteLabel}.")
                }
                is LocalFastAction.TestBluetooth -> {
                    clearSessionOnly("bt_test")
                    activeTaskJob = null
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(1)
                    if (voiceManager == null) {
                        finishWithSpeech("Start Agent Service first to run Bluetooth audio test.")
                    } else {
                        addLog("BT Test", "Running Bluetooth mic & speaker test", AgentStatus.SPEAKING)
                        voiceManager?.runBluetoothAudioTest()
                    }
                    return true
                }
                is LocalFastAction.Time -> {
                    val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                    spokenSummaries.add("Abhi $timeStr hua hai.")
                }
                is LocalFastAction.AdjustVolume -> {
                    val amDir = when {
                        act.direction > 0 -> AudioManager.ADJUST_RAISE
                        act.direction < 0 -> AudioManager.ADJUST_LOWER
                        else -> AudioManager.ADJUST_TOGGLE_MUTE
                    }
                    adjustVolume(amDir)
                    spokenSummaries.add(
                        when {
                            act.direction > 0 -> "Volume badha diya."
                            act.direction < 0 -> "Volume kam kar diya."
                            else -> "Mute toggle kar diya."
                        }
                    )
                }
                is LocalFastAction.OpenSettings -> {
                    openSettingsSection(act.section)
                    spokenSummaries.add("${act.section.replaceFirstChar { it.uppercase() }} settings khol di.")
                }
                is LocalFastAction.GoHome -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                        return true
                    }
                    if (a11y == null) return false
                    a11y.performHome()
                    spokenSummaries.add("Home screen par aa gaye.")
                }
                is LocalFastAction.GoBack -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                        return true
                    }
                    if (a11y == null) return false
                    a11y.performBack()
                    spokenSummaries.add("Back kar diya.")
                }
                is LocalFastAction.Scroll -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                        return true
                    }
                    if (a11y == null) return false
                    val ok = a11y.performScroll(act.direction)
                    if (!ok) return false
                    spokenSummaries.add("Scroll ${act.direction.lowercase(Locale.ROOT)} kar diya.")
                }
                is LocalFastAction.OpenAppByName -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                        return true
                    }
                    val entry = appDirectory.findConfidentMatch(act.appName) ?: return false
                    val launched = launchApp(entry.packageName, entry.label)
                    if (!launched) return false
                    spokenSummaries.add("${entry.label} khol diya.")
                }
                is LocalFastAction.OpenAppAndSearch -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                        return true
                    }
                    if (a11y == null) return false
                    val entry = appDirectory.findConfidentMatch(act.appName) ?: return false
                    val launched = launchApp(entry.packageName, entry.label)
                    if (!launched) return false
                    delay(1750L)
                    a11y.dismissSafePopupIfPresent()?.let {
                        addLog("Popup Skipped", it, AgentStatus.EXECUTING)
                        delay(450L)
                    }
                    val cleanQ = TypingEngine.extractSmartQuery(act.query)
                    if (cleanQ.isBlank()) return false
                    var typeRes = a11y.performSmartType(
                        text = cleanQ,
                        submit = true,
                        strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                        clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                    )
                    if (!typeRes.success) {
                        val icon = a11y.findTopSearchIcon()
                        if (icon != null) {
                            FloatingOverlayService.showTapIndicator(icon.first, icon.second)
                            delay(140L)
                            a11y.performTap(icon.first, icon.second)
                            FloatingOverlayService.hideTapIndicator()
                            delay(700L)
                            typeRes = a11y.performSmartType(
                                text = cleanQ,
                                submit = true,
                                strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                                clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                            )
                        }
                    }
                    if (typeRes.success && !typeRes.submitted) {
                        a11y.performImeSearch()
                    }
                    if (!typeRes.success) {
                        return false
                    }
                    if (act.wantsPlayAfter) {
                        delay(1500L)
                        modelRouter.tokenBudgetTracker.recordLocalCallSaved(2)
                        return false
                    }
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(3)
                    spokenSummaries.add("${entry.label} par \"$cleanQ\" search kar diya.")
                }
                is LocalFastAction.ReadScreen -> {
                    if (isDeviceLocked()) {
                        clearSessionOnly("locked")
                        activeTaskJob = null
                        finishWithSpeech("Phone lock hai. Screen padhne ke liye pehle unlock kijiye.")
                        return true
                    }
                    if (a11y == null) {
                        clearSessionOnly("no_a11y")
                        activeTaskJob = null
                        finishWithSpeech("Accessibility Service band hai. Setup tab se on kijiye.")
                        return true
                    }
                    val snap = a11y.extractUiSnapshot(
                        strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                        allowMessages = keystoreManager.isAllowReadMessages(),
                        customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
                        overriddenPackages = keystoreManager.getOverriddenPackages()
                    )
                    if (snap.privacyBlockedReason != null) {
                        clearSessionOnly("privacy_blocked")
                        activeTaskJob = null
                        finishWithSpeech("Privacy Shield: ${snap.privacyBlockedReason}")
                        return true
                    }
                    val readable = PrivacySanitizer.extractReadableScreenText(snap.sanitizedNodes, maxChars = 750)
                    if (readable.length < 15) {
                        return false
                    }
                    lastVisibleNodes = snap.sanitizedNodes
                    lastVisibleScreenHeight = snap.screenHeight
                    clearSessionOnly("read_screen_local")
                    activeTaskJob = null
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(1)
                    addLog("Screen Read (0 tokens)", readable.take(140), AgentStatus.SPEAKING)
                    finishWithSpeech("Screen par likha hai: $readable")
                    return true
                }
                is LocalFastAction.SendMessage -> {
                    val smsDigits = localOnlySmsDigits
                    localOnlySmsDigits = null
                    val handledMsg = performSafeSendMessage(act.appHint, act.recipient, act.body, smsDigits)
                    clearSessionOnly("send_message")
                    activeTaskJob = null
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(3)
                    finishWithSpeech(handledMsg)
                    return true
                }
                is LocalFastAction.TapNodeIndex -> {
                    if (isDeviceLocked() || a11y == null) return false
                    val target = lastVisibleNodes.firstOrNull { it.index == act.nodeIndex }
                    if (target == null) {
                        clearSessionOnly("node_missing")
                        activeTaskJob = null
                        finishWithSpeech("Item number ${act.nodeIndex} ab screen par nahi mila.")
                        return true
                    }
                    val label = listOfNotNull(target.text, target.desc, target.viewId).joinToString(" ")
                    val keyword = AppBlocklist.findDestructiveKeyword(label)
                    if (keyword != null) {
                        val dummy = AgentAction("Tap #${act.nodeIndex}", AgentActionType.TAP_NODE, nodeIndex = act.nodeIndex)
                        if (!requestUserConfirmation(dummy, label, keyword)) {
                            clearSessionOnly("cancelled")
                            activeTaskJob = null
                            finishWithSpeech("Action cancel kar diya gaya.")
                            return true
                        }
                    }
                    FloatingOverlayService.showTapIndicator(target.centerX, target.centerY)
                    delay(140L)
                    a11y.performNodeClick(target, longPress = false)
                    FloatingOverlayService.hideTapIndicator()
                    spokenSummaries.add("Item ${act.nodeIndex} tap kar diya.")
                }
                is LocalFastAction.TapOrdinal -> {
                    if (isDeviceLocked() || a11y == null) return false
                    if (lastVisibleNodes.isEmpty()) {
                        val snap = a11y.extractUiSnapshot(
                            keystoreManager.isStrictPrivacyMode(),
                            keystoreManager.isAllowReadMessages(),
                            keystoreManager.getCustomBlockedPackages(),
                            keystoreManager.getOverriddenPackages()
                        )
                        if (snap.privacyBlockedReason == null) {
                            lastVisibleNodes = snap.sanitizedNodes
                            lastVisibleScreenHeight = snap.screenHeight
                        }
                    }
                    val target = LocalCommandRouter.pickOrdinalNode(lastVisibleNodes, act.ordinalIndex, lastVisibleScreenHeight)
                        ?: return false
                    val label = listOfNotNull(target.text, target.desc, target.viewId).joinToString(" ")
                    val keyword = AppBlocklist.findDestructiveKeyword(label)
                    if (keyword != null) {
                        val dummy = AgentAction("Tap item ${act.ordinalIndex + 1}", AgentActionType.TAP_NODE, nodeIndex = target.index)
                        if (!requestUserConfirmation(dummy, label, keyword)) {
                            clearSessionOnly("cancelled")
                            activeTaskJob = null
                            finishWithSpeech("Action cancel kar diya gaya.")
                            return true
                        }
                    }
                    FloatingOverlayService.showTapIndicator(target.centerX, target.centerY)
                    delay(140L)
                    a11y.performNodeClick(target, longPress = false)
                    FloatingOverlayService.hideTapIndicator()
                    spokenSummaries.add("${(target.text ?: target.desc ?: "Item").take(28)} khol diya.")
                }
                is LocalFastAction.ReadNotifications -> {
                    clearSessionOnly("offline_done")
                    activeTaskJob = null
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(1)
                    if (!keystoreManager.isAllowReadMessages()) {
                        finishWithSpeech("Privacy Shield on hai. Messages padhne ke liye Privacy Settings mein Allow Reading Messages on kijiye.")
                        return true
                    }
                    val notifOk = SmartNotificationListener.isNotificationAccessEnabled(context)
                    val summary = if (notifOk) {
                        SmartNotificationListener.formatSpokenSummary(limit = 4, filterSmsOnly = act.smsOnly)
                    } else ""
                    // If notification cache empty/disabled, fall back to reading visible chat screen locally!
                    if ((summary.isBlank() || summary.contains("koi naya message nahi", ignoreCase = true) ||
                            summary.contains("No recent", ignoreCase = true) || !notifOk) &&
                        !isDeviceLocked() && a11y != null
                    ) {
                        val snap = a11y.extractUiSnapshot(
                            strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                            allowMessages = keystoreManager.isAllowReadMessages(),
                            customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
                            overriddenPackages = keystoreManager.getOverriddenPackages()
                        )
                        val pkg = snap.packageName.orEmpty().lowercase(Locale.ROOT)
                        val inChatApp = pkg.contains("whatsapp") || pkg.contains("messaging") ||
                            pkg.contains("mms") || pkg.contains("telegram") || pkg.contains("signal")
                        if (inChatApp && snap.privacyBlockedReason == null) {
                            val chatText = PrivacySanitizer.extractReadableScreenText(snap.sanitizedNodes, maxChars = 700)
                            if (chatText.length >= 15) {
                                addLog("Chat Read (0 tokens)", chatText.take(140), AgentStatus.SPEAKING)
                                finishWithSpeech("Khuli hui chat mein likha hai: $chatText")
                                return true
                            }
                        }
                    }
                    if (!notifOk) {
                        finishWithSpeech("Notification Access enable nahi hai. Setup tab se ise on kijiye, ya WhatsApp/Messages chat khol kar Read Screen boliye.")
                        return true
                    }
                    finishWithSpeech(summary)
                    return true
                }
            }
            lastLocalFastAction = act
            if (idx < actions.lastIndex) delay(450L)
        }

        modelRouter.tokenBudgetTracker.recordLocalCallSaved(actions.size)
        recordTurnMemory(normalized, actions.last().javaClass.simpleName, a11y?.getCurrentRootPackage())
        clearSessionOnly("offline_done")
        activeTaskJob = null
        val reply = spokenSummaries.lastOrNull() ?: "Done."
        addLog("Local Fast-Path (0 tokens)", "${actions.size} step(s): $reply", AgentStatus.SPEAKING)
        finishWithSpeech(reply)
        return true
    }

    /**
     * Persistent multi-step autonomous loop. Returns true if final TTS reply is now speaking
     * (so VoiceManager transitions SPEAKING_TTS -> LISTENING_FOR_COMMAND on finish).
     */
    private suspend fun runAutonomousLoop(
        initialSession: TaskSession,
        altTranscripts: List<String> = emptyList()
    ): Boolean {
        if (keystoreManager.getConfiguredProvidersInPriorityOrder().isEmpty()) {
            val msg = "Koi API key configured nahi hai. API tab mein Gemini, Groq, ya OpenRouter ki key add kijiye."
            clearSessionOnly("no_api_key")
            activeTaskJob = null
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
            addLog("Missing Key", msg, AgentStatus.ERROR)
            persistSession(initialSession, "NO_KEY", 0, 0, "", "", msg)
            speakAndResume(msg)
            return true
        }

        var session = initialSession
        val history = mutableListOf<StepMemory>()
        val lowerCmd = session.normalizedGoal.lowercase(Locale.ROOT)
        val isVisualQuestion = isVisualQuery(lowerCmd)
        val includeNotifContext = isNotificationQuery(lowerCmd) && keystoreManager.isAllowReadMessages()
        val startTotals = modelRouter.tokenBudgetTracker.sessionTotals()
        var lastUsedProviderLabel = ""
        val altSttHint = if (altTranscripts.isNotEmpty()) {
            altTranscripts.take(2).joinToString(" | ") { it.take(60) }
        } else {
            null
        }
        val includeRecentCtx = LocalCommandRouter.isLikelyFollowUp(session.normalizedGoal) ||
            (recentTurns.lastOrNull()?.let { System.currentTimeMillis() - it.timestampMs <= LocalCommandRouter.FOLLOW_UP_WINDOW_MS } == true)
        val recentCtxHint = if (includeRecentCtx) {
            LocalCommandRouter.formatRecentContextHint(recentTurns.toList())
        } else {
            null
        }

        var step = 1
        while (step <= session.maxSteps) {
            // Re-lock mic explicitly on every step (defensive against external state drift)
            voiceManager?.setMicState(MicState.EXECUTING_TASK)

            session = session.copy(stepCount = step)
            syncSessionToUi(session, MicState.EXECUTING_TASK)

            val stepStartMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    rateLimitCountdownSec = 0L,
                    currentThought = "Step $step/${session.maxSteps} · Goal: ${IntentNormalizer.compactGoalLabel(session.normalizedGoal, 24)}"
                )
            }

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

            // Keep latest sanitized nodes for fast-path `tap 7` / `doosra wala` and `TAP_NODE`
            if (snapshot != null && snapshot.privacyBlockedReason == null) {
                lastVisibleNodes = snapshot.sanitizedNodes
                lastVisibleScreenHeight = screenH
            } else if (snapshot?.privacyBlockedReason != null) {
                lastVisibleNodes = emptyList()
            }

            // Update lastPackage WITHOUT clearing TaskSession!
            val pkgChanged = snapshot?.packageName != null && snapshot.packageName != session.lastPackage
            if (pkgChanged) {
                safeLogTask("PKG_CHANGE step=$step ${session.lastPackage} -> ${snapshot?.packageName} (goal KEPT: \"${session.normalizedGoal}\")")
                session = session.copy(lastPackage = snapshot?.packageName)
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
            }

            // Drain any queued action from a compound `steps[]` sequence before spending an API call
            val queuedAction: AgentAction? = if (session.pendingSteps.isNotEmpty()) {
                val next = session.pendingSteps.first()
                session = session.copy(pendingSteps = session.pendingSteps.drop(1))
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                next
            } else {
                null
            }

            val actionToRun: AgentAction
            val viaLabel: String
            if (queuedAction != null) {
                actionToRun = queuedAction
                viaLabel = "queued"
                modelRouter.tokenBudgetTracker.recordLocalCallSaved(1)
            } else {
                enforceSlidingWindowRpm(keystoreManager.getMaxRequestsPerMinute())

                // Adaptive Screenshot Gating (576px, q55):
                // Visual question OR genuinely empty/canvas UI (<=3 nodes) OR stagnation >= 2.
                // Never spam screenshots for decorative unlabeled RecyclerView icon wrappers!
                val needScreenshot = keystoreManager.isVisualFallbackEnabled() &&
                    snapshot?.privacyBlockedReason == null &&
                    !locked &&
                    (forceScreenshotNextStep || isVisualQuestion ||
                        (snapshot?.meaningfulNodeCount ?: 0) <= 3 ||
                        session.stagnationCount >= 2)
                forceScreenshotNextStep = false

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
                        speakQuietly(cap.blockedNotice)
                    }
                    cap.jpegBase64
                } else {
                    null
                }

                // Action-first compact line UI format (~380 tokens vs ~650 before).
                // Append @cx,cy ONLY when a screenshot is attached (for visual coordinate grounding).
                val includeCenters = screenshotBase64 != null
                val uiPayload = when {
                    snapshot == null -> "EMPTY"
                    snapshot.privacyBlockedReason != null -> "BLOCKED"
                    step == 1 || forceFullUiDumpNextStep || includeCenters || snapshot.packageName != prevPackageName ->
                        PrivacySanitizer.toCompactScreenLines(snapshot.sanitizedNodes, includeBounds = includeCenters, maxChars = 1600)
                    else ->
                        PrivacySanitizer.diffUiNodesLines(prevSanitizedNodes, snapshot.sanitizedNodes, includeBounds = false, maxChars = 1600)
                }
                if (uiPayload == "UI_UNCHANGED") {
                    modelRouter.tokenBudgetTracker.recordLocalCallSaved(0)
                }
                forceFullUiDumpNextStep = false

                if (snapshot != null && snapshot.privacyBlockedReason == null) {
                    prevSanitizedNodes = snapshot.sanitizedNodes
                    prevPackageName = snapshot.packageName
                } else if (snapshot?.privacyBlockedReason != null) {
                    prevSanitizedNodes = null
                    prevPackageName = null
                }

                val notificationsText = if (includeNotifContext && SmartNotificationListener.isNotificationAccessEnabled(context)) {
                    SmartNotificationListener.formatForPrompt(limit = 5)
                } else {
                    null
                }

                // On-demand local app match (~30 tokens instead of dumping 100+ installed apps!)
                val matchedAppsHint = if (step == 1 || openAppFailedInSession) {
                    val limit = if (openAppFailedInSession) 8 else 5
                    appDirectory.formatCompactHint(appDirectory.matchTopApps(session.normalizedGoal, limit = limit))
                } else {
                    null
                }

                val request = AgentRequest(
                    userCommand = session.normalizedGoal,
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
                    maxSteps = session.maxSteps,
                    preferredLanguage = keystoreManager.getSpeechLanguage(),
                    activeGoal = session.normalizedGoal,
                    subgoals = session.subgoals,
                    stagnationCount = session.stagnationCount,
                    matchedAppsHint = matchedAppsHint,
                    recentContextHint = if (step == 1) recentCtxHint else null,
                    altTranscriptsHint = if (step == 1) altSttHint else null,
                    compactFormat = true
                )

                recordApiTimestamp()
                val result = modelRouter.executeWithFailover(
                    request = request,
                    requireVision = screenshotBase64 != null,
                    onRouteAttempt = { routeLabel ->
                        _uiState.update { it.copy(currentThought = "Step $step via $routeLabel...") }
                    }
                )
                syncTokenStats()

                when (result) {
                    is LlmResult.RateLimited -> {
                        val msg = redactSafe(result.message)
                        val endTotals = modelRouter.tokenBudgetTracker.sessionTotals()
                        persistSession(
                            session, "RATE_LIMITED",
                            endTotals.totalTokens - startTotals.totalTokens,
                            endTotals.cachedTokens - startTotals.cachedTokens,
                            lastUsedProviderLabel, snapshot?.packageName.orEmpty(), msg
                        )
                        clearSessionOnly("rate_limited")
                        activeTaskJob = null
                        _uiState.update {
                            it.copy(
                                status = AgentStatus.RATE_LIMITED,
                                rateLimitCountdownSec = result.retryAfterSeconds,
                                lastError = msg,
                                currentThought = msg
                            )
                        }
                        addLog("Cooldown", msg, AgentStatus.RATE_LIMITED)
                        val spokenLimit = if (result.isDailyQuota || result.retryAfterSeconds >= 300L) {
                            "Saare providers ki aaj ki free limit khatam ho gayi hai. Doosri API key add kijiye ya kuch ghante baad try kijiye."
                        } else {
                            "Saare providers par rate limit hai. ${result.retryAfterSeconds} second baad try kijiye."
                        }
                        speakAndResume(spokenLimit)
                        return true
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
                        val endTotals = modelRouter.tokenBudgetTracker.sessionTotals()
                        persistSession(
                            session, "ERROR",
                            endTotals.totalTokens - startTotals.totalTokens,
                            endTotals.cachedTokens - startTotals.cachedTokens,
                            lastUsedProviderLabel, snapshot?.packageName.orEmpty(), safeMsg
                        )
                        clearSessionOnly("llm_error")
                        activeTaskJob = null
                        _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = safeMsg, currentThought = safeMsg) }
                        addLog("AI Error", safeMsg, AgentStatus.ERROR)
                        speakAndResume(safeMsg.take(120))
                        return true
                    }
                    is LlmResult.Success -> {
                        actionToRun = result.action
                        viaLabel = result.usedProvider?.shortName ?: "AI"
                        lastUsedProviderLabel = "${result.usedProvider?.shortName ?: "AI"}/${result.usedModel.orEmpty()}"
                        if (actionToRun.subgoals.isNotEmpty()) {
                            session = session.copy(subgoals = actionToRun.subgoals)
                        }
                        if (actionToRun.nextSteps.isNotEmpty()) {
                            session = session.copy(pendingSteps = actionToRun.nextSteps)
                            safeLogTask("QUEUED ${actionToRun.nextSteps.size} follow-up steps after ${actionToRun.action}")
                        }
                        syncSessionToUi(session, MicState.EXECUTING_TASK)
                    }
                }
            }

            val stepMs = System.currentTimeMillis() - stepStartMs
            _uiState.update {
                it.copy(
                    status = AgentStatus.ACTING,
                    lastStepLatencyMs = stepMs,
                    currentThought = actionToRun.thought.ifBlank { actionToRun.action.name }
                )
            }
            addLog(
                "Step $step/${session.maxSteps}: ${actionToRun.action.name} ($viaLabel, ${stepMs}ms)",
                redactSafe(actionToRun.thought.ifBlank { actionToRun.speakMessage ?: actionToRun.text ?: "" }),
                AgentStatus.ACTING
            )
            safeLogTask("STEP $step/${session.maxSteps} action=${actionToRun.action} pkg=${snapshot?.packageName} stag=${session.stagnationCount} goal=\"${session.normalizedGoal}\"")

            // Guard against premature DONE right after OPEN_APP before target screen is observed
            if (actionToRun.action == AgentActionType.DONE &&
                session.openedTargetApp &&
                !session.searchSubmitted &&
                IntentNormalizer.requiresPostOpenAction(session.normalizedGoal) &&
                (a11y?.hasSearchResultsOrPlaybackHint() != true) &&
                session.prematureDoneRejects < 2
            ) {
                session = session.copy(
                    prematureDoneRejects = session.prematureDoneRejects + 1,
                    pendingSteps = emptyList()
                )
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
                forceScreenshotNextStep = true
                history.add(
                    StepMemory(
                        step,
                        "DONE(rejected)",
                        "App opened but goal not finished yet — find search icon/box and search/play!"
                    )
                )
                safeLogTask("REJECT_PREMATURE_DONE step=$step rejectCount=${session.prematureDoneRejects}")
                addLog("Continuing Goal", "Target screen not ready yet — searching next step", AgentStatus.THINKING)
                step++
                continue
            }

            lastActionHash = snapshot?.uiHash ?: 0
            val execOutcome = executeAction(actionToRun, locked, step, history, session)
            session = execOutcome.updatedSession
            syncSessionToUi(session, MicState.EXECUTING_TASK)

            if (execOutcome.finishedWithSpeech != null) {
                val endTotals = modelRouter.tokenBudgetTracker.sessionTotals()
                recordTurnMemory(session.normalizedGoal, actionToRun.action.name, snapshot?.packageName)
                persistSession(
                    session,
                    if (execOutcome.stepSucceeded) "DONE" else "HALTED",
                    endTotals.totalTokens - startTotals.totalTokens,
                    endTotals.cachedTokens - startTotals.cachedTokens,
                    lastUsedProviderLabel,
                    snapshot?.packageName.orEmpty()
                )
                clearSessionOnly("done")
                activeTaskJob = null
                finishWithSpeech(execOutcome.finishedWithSpeech)
                return true
            }
            if (!execOutcome.continueLoop) {
                val endTotals = modelRouter.tokenBudgetTracker.sessionTotals()
                persistSession(
                    session, "HALTED",
                    endTotals.totalTokens - startTotals.totalTokens,
                    endTotals.cachedTokens - startTotals.cachedTokens,
                    lastUsedProviderLabel,
                    snapshot?.packageName.orEmpty()
                )
                clearSessionOnly("halted")
                activeTaskJob = null
                return false
            }

            // If a compound action step failed, flush remaining queued actions and re-plan from live screen
            if (!execOutcome.stepSucceeded && session.pendingSteps.isNotEmpty()) {
                session = session.copy(pendingSteps = emptyList())
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
            }

            // Post-action settling: OPEN_APP waits 1500-2500ms + safe popup dismiss!
            when (actionToRun.action) {
                AgentActionType.OPEN_APP -> {
                    val settledPkg = waitAfterAppLaunch(
                        previousPkg = snapshot?.packageName,
                        minSettleMs = 1600L,
                        maxWaitMs = 2500L
                    )
                    if (settledPkg != null) {
                        session = session.copy(lastPackage = settledPkg)
                        syncSessionToUi(session, MicState.EXECUTING_TASK)
                    }
                    val dismissed = a11y?.dismissSafePopupIfPresent()
                    if (dismissed != null) {
                        safeLogTask("DISMISSED safe popup \"$dismissed\" after OPEN_APP")
                        addLog("Popup Dismissed", "Closed safe \"$dismissed\" dialog", AgentStatus.ACTING)
                        delay(450L)
                    }
                    forceFullUiDumpNextStep = true
                    step++
                    continue
                }
                AgentActionType.SEARCH_GOOGLE -> {
                    waitForScreenTransition(lastActionHash, maxWaitMs = 1800L)
                    forceFullUiDumpNextStep = true
                }
                AgentActionType.WAIT -> {
                    // Already slept inside executeAction
                    forceFullUiDumpNextStep = true
                }
                AgentActionType.TAP, AgentActionType.TAP_NODE,
                AgentActionType.LONG_PRESS, AgentActionType.LONG_PRESS_NODE,
                AgentActionType.TYPE, AgentActionType.IME_SEARCH,
                AgentActionType.SWIPE, AgentActionType.SCROLL -> {
                    val changed = waitForScreenTransition(lastActionHash, maxWaitMs = 650L)
                    if (!changed && lastActionHash != 0) {
                        session = session.copy(stagnationCount = session.stagnationCount + 1)
                        safeLogTask("STAGNATION count=${session.stagnationCount} after ${actionToRun.action}")
                        if (session.stagnationCount == 1) {
                            forceFullUiDumpNextStep = true
                        } else if (session.stagnationCount >= 2) {
                            // Automatic strategy switch when UI hash stays identical for 2 steps!
                            val recovered = applyStagnationRecovery(a11y, session, screenW, screenH, step, history)
                            session = recovered
                            forceFullUiDumpNextStep = true
                            forceScreenshotNextStep = true
                        }
                    } else if (changed) {
                        session = session.copy(stagnationCount = 0)
                    }
                    syncSessionToUi(session, MicState.EXECUTING_TASK)
                }
                else -> Unit
            }

            step++
        }

        val limitMsg = "Max step limit (${session.maxSteps}) reached for \"${IntentNormalizer.compactGoalLabel(session.normalizedGoal, 30)}\"."
        val endTotals = modelRouter.tokenBudgetTracker.sessionTotals()
        persistSession(
            session, "MAX_STEPS",
            endTotals.totalTokens - startTotals.totalTokens,
            endTotals.cachedTokens - startTotals.cachedTokens,
            lastUsedProviderLabel,
            session.lastPackage.orEmpty(),
            limitMsg
        )
        clearSessionOnly("max_steps")
        activeTaskJob = null
        _uiState.update { it.copy(status = AgentStatus.IDLE, currentThought = limitMsg, currentStep = 0) }
        addLog("Step Limit", limitMsg, AgentStatus.IDLE)
        speakAndResume("Safety step limit poora ho gaya. Kya main aage try karoon?")
        return true
    }

    /**
     * Automatic strategy pivot when UI hash stays identical for 2+ steps after tap/type.
     */
    private suspend fun applyStagnationRecovery(
        a11y: ScreenControlAccessibilityService?,
        session: TaskSession,
        screenW: Int,
        screenH: Int,
        step: Int,
        history: MutableList<StepMemory>
    ): TaskSession {
        if (a11y == null) return session.copy(stagnationCount = 0)
        var s = session

        // 1. Safe popup blocking the screen?
        val dismissed = a11y.dismissSafePopupIfPresent()
        if (dismissed != null) {
            history.add(StepMemory(step, "RECOVERY_DISMISS($dismissed)", "closed popup"))
            delay(400L)
            return s.copy(stagnationCount = 0)
        }

        // 2. Try focusing editable input directly if search hasn't been submitted yet
        if (!s.searchSubmitted && a11y.focusFirstEditableField()) {
            history.add(StepMemory(step, "RECOVERY_FOCUS_INPUT", "focused editable field"))
            delay(300L)
            return s.copy(stagnationCount = 0)
        }

        // 3. Try top search icon coordinates from UI tree (VidMate/YouTube home screen)
        if (!s.searchSubmitted) {
            val icon = a11y.findTopSearchIcon()
            if (icon != null) {
                FloatingOverlayService.showTapIndicator(icon.first, icon.second)
                delay(160L)
                a11y.performTap(icon.first, icon.second)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "RECOVERY_TAP_SEARCH(${icon.first},${icon.second})", "tapped search icon"))
                delay(500L)
                return s.copy(stagnationCount = 0)
            }
        }

        // 4. One-time PRESS_BACK to dismiss an opaque splash/overlay banner
        if (s.openedTargetApp && !s.backTriedForOverlay) {
            a11y.performBack()
            history.add(StepMemory(step, "RECOVERY_BACK", "dismissed possible overlay"))
            delay(500L)
            return s.copy(backTriedForOverlay = true, stagnationCount = 0)
        }

        // 5. Fallback swipe + next step forced screenshot capture
        val ok = a11y.performSwipe(screenW / 2, (screenH * 0.72f).toInt(), screenW / 2, (screenH * 0.30f).toInt())
        history.add(StepMemory(step, "RECOVERY_SWIPE", if (ok) "scrolled + screenshot queued" else "failed"))
        return s.copy(stagnationCount = 0, pendingSteps = emptyList())
    }

    private suspend fun waitAfterAppLaunch(
        previousPkg: String?,
        minSettleMs: Long,
        maxWaitMs: Long
    ): String? {
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y == null) {
            delay(minSettleMs)
            return null
        }
        val start = System.currentTimeMillis()
        val deadline = start + maxWaitMs
        var detectedPkg: String? = null
        while (System.currentTimeMillis() < deadline) {
            val curr = a11y.getCurrentRootPackage()
            if (curr != null && curr != previousPkg && curr != context.packageName) {
                detectedPkg = curr
                break
            }
            delay(150L)
        }
        // Let splash/activity transition settle (1500-2500ms total window)
        val elapsed = System.currentTimeMillis() - start
        val remaining = (minSettleMs - elapsed).coerceAtLeast(if (detectedPkg != null) 1100L else 0L)
        if (remaining > 0L) {
            val capped = remaining.coerceAtMost((deadline - System.currentTimeMillis()).coerceAtLeast(0L))
            if (capped > 0L) delay(capped)
        }
        return a11y.getCurrentRootPackage() ?: detectedPkg
    }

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

    private suspend fun waitForScreenTransition(previousHash: Int, maxWaitMs: Long): Boolean {
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y == null) {
            delay(minOf(maxWaitMs, 300L))
            return true
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        delay(110L)
        while (System.currentTimeMillis() < deadline) {
            val currentHash = a11y.peekScreenHash()
            if (previousHash != 0 && currentHash != 0 && currentHash != previousHash) {
                return true
            }
            delay(80L)
        }
        return false
    }

    private data class ExecOutcome(
        val continueLoop: Boolean,
        val stepSucceeded: Boolean,
        val updatedSession: TaskSession,
        val finishedWithSpeech: String? = null
    )

    private suspend fun executeAction(
        action: AgentAction,
        isLocked: Boolean,
        step: Int,
        history: MutableList<StepMemory>,
        session: TaskSession
    ): ExecOutcome {
        val a11y = ScreenControlAccessibilityService.instance

        val requiresUnlock = action.action in setOf(
            AgentActionType.TAP,
            AgentActionType.TAP_NODE,
            AgentActionType.LONG_PRESS,
            AgentActionType.LONG_PRESS_NODE,
            AgentActionType.SWIPE,
            AgentActionType.SCROLL,
            AgentActionType.TYPE,
            AgentActionType.IME_SEARCH,
            AgentActionType.PRESS_BACK,
            AgentActionType.PRESS_HOME,
            AgentActionType.OPEN_APP,
            AgentActionType.OPEN_SETTINGS
        )
        if (isLocked && requiresUnlock) {
            return ExecOutcome(false, false, session, "Phone lock hai. Is action ke liye pehle screen unlock kijiye.")
        }

        return when (action.action) {
            AgentActionType.DONE -> {
                val msg = action.speakMessage?.takeIf { it.isNotBlank() } ?: action.thought.ifBlank { "Done." }
                ExecOutcome(false, true, session, msg)
            }
            AgentActionType.SPEAK -> {
                ExecOutcome(false, true, session, action.speakMessage ?: action.text ?: "Okay.")
            }
            AgentActionType.WAIT -> {
                val ms = (action.waitMs ?: 1500L).coerceIn(300L, 4000L)
                delay(ms)
                history.add(StepMemory(step, "WAIT(${ms}ms)", "waited"))
                ExecOutcome(true, true, session)
            }
            AgentActionType.READ_SCREEN -> {
                if (isLocked) return ExecOutcome(false, false, session, "Phone lock hai. Pehle unlock kijiye.")
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val snap = a11y.extractUiSnapshot(
                    strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                    allowMessages = keystoreManager.isAllowReadMessages(),
                    customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
                    overriddenPackages = keystoreManager.getOverriddenPackages()
                )
                if (snap.privacyBlockedReason != null) {
                    return ExecOutcome(false, false, session, "Privacy Shield: ${snap.privacyBlockedReason}")
                }
                val readable = PrivacySanitizer.extractReadableScreenText(snap.sanitizedNodes, maxChars = 750)
                if (readable.isBlank()) {
                    forceScreenshotNextStep = true
                    return ExecOutcome(true, false, session)
                }
                ExecOutcome(false, true, session, "Screen par likha hai: $readable")
            }
            AgentActionType.SEND_MESSAGE -> {
                val appHint = action.packageName?.takeIf { it.isNotBlank() } ?: "whatsapp"
                val recipient = action.speakMessage?.takeIf { it.isNotBlank() } ?: "contact"
                val body = action.text.orEmpty()
                val smsDigits = localOnlySmsDigits
                localOnlySmsDigits = null
                val resultMsg = performSafeSendMessage(appHint, recipient, body, smsDigits)
                ExecOutcome(false, true, session, resultMsg)
            }
            AgentActionType.READ_NOTIFICATIONS -> {
                val msg = when {
                    !keystoreManager.isAllowReadMessages() ->
                        "Messages read karna Privacy Settings mein band hai."
                    !SmartNotificationListener.isNotificationAccessEnabled(context) ->
                        "Notification Access enable nahi hai."
                    else -> SmartNotificationListener.formatSpokenSummary(limit = 5)
                }
                ExecOutcome(false, true, session, msg)
            }
            AgentActionType.SEARCH_GOOGLE -> {
                val query = TypingEngine.extractSmartQuery(
                    IntentNormalizer.normalizeTranscript(action.text?.trim().orEmpty())
                )
                if (query.isEmpty()) {
                    return ExecOutcome(false, false, session, "Search query empty thi.")
                }
                launchGoogleSearch(query)
                history.add(StepMemory(step, "SEARCH_GOOGLE($query)", "Opened search results"))
                ExecOutcome(true, true, session.copy(searchSubmitted = true))
            }
            AgentActionType.OPEN_APP -> {
                val targetName = IntentNormalizer.normalizeTranscript(action.text.orEmpty()).ifBlank { action.packageName.orEmpty() }
                val launched = launchApp(action.packageName, targetName)
                if (!launched) {
                    openAppFailedInSession = true
                    val target = action.packageName ?: targetName.ifBlank { "app" }
                    history.add(StepMemory(step, "OPEN_APP($target)", "Failed - not found"))
                    ExecOutcome(true, false, session)
                } else {
                    openAppFailedInSession = false
                    history.add(StepMemory(step, "OPEN_APP(${action.packageName ?: targetName})", "Launched — continue toward goal!"))
                    ExecOutcome(
                        continueLoop = true,
                        stepSucceeded = true,
                        updatedSession = session.copy(openedTargetApp = true, backTriedForOverlay = false)
                    )
                }
            }
            AgentActionType.OPEN_SETTINGS -> {
                val section = action.text?.trim().orEmpty().ifBlank { "main" }
                openSettingsSection(section)
                history.add(StepMemory(step, "OPEN_SETTINGS($section)", "opened"))
                ExecOutcome(true, true, session)
            }
            AgentActionType.TAP_NODE, AgentActionType.LONG_PRESS_NODE -> {
                if (a11y == null) {
                    return ExecOutcome(false, false, session, "Accessibility Service band hai. Setup tab se enable kijiye.")
                }
                val idx = action.nodeIndex ?: return ExecOutcome(true, false, session)
                val targetSpec = lastVisibleNodes.firstOrNull { it.index == idx }
                if (targetSpec == null) {
                    history.add(StepMemory(step, "${action.action.name}($idx)", "node not found"))
                    forceFullUiDumpNextStep = true
                    return ExecOutcome(true, false, session)
                }
                val targetLabel = listOfNotNull(targetSpec.text, targetSpec.desc, targetSpec.viewId)
                    .joinToString(" ")
                val keyword = AppBlocklist.findDestructiveKeyword(targetLabel)
                    ?: AppBlocklist.findDestructiveKeyword(action.thought)
                if (keyword != null) {
                    val approved = requestUserConfirmation(action, targetLabel.ifBlank { action.thought }, keyword)
                    if (!approved) {
                        return ExecOutcome(false, false, session, "Action cancel kar diya gaya.")
                    }
                }
                val longPress = action.action == AgentActionType.LONG_PRESS_NODE
                FloatingOverlayService.showTapIndicator(targetSpec.centerX, targetSpec.centerY)
                delay(150L)
                val ok = a11y.performNodeClick(targetSpec, longPress = longPress)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "${action.action.name}($idx)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.SCROLL -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val dir = action.direction?.ifBlank { "DOWN" } ?: "DOWN"
                val ok = a11y.performScroll(dir)
                history.add(StepMemory(step, "SCROLL($dir)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.PRESS_BACK -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performBack()
                history.add(StepMemory(step, "PRESS_BACK", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.PRESS_HOME -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performHome()
                history.add(StepMemory(step, "PRESS_HOME", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.IME_SEARCH -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performImeSearch()
                history.add(StepMemory(step, "IME_SEARCH", if (ok) "submitted" else "failed"))
                ExecOutcome(true, ok, if (ok) session.copy(searchSubmitted = true) else session)
            }
            AgentActionType.TAP, AgentActionType.LONG_PRESS -> {
                if (a11y == null) {
                    return ExecOutcome(false, false, session, "Accessibility Service band hai. Setup tab se enable kijiye.")
                }
                val x = action.x ?: return ExecOutcome(false, false, session)
                val y = action.y ?: return ExecOutcome(false, false, session)

                val targetLabel = a11y.inspectLabelAt(x, y)
                val keyword = AppBlocklist.findDestructiveKeyword(targetLabel)
                    ?: AppBlocklist.findDestructiveKeyword(action.thought)
                if (keyword != null) {
                    val approved = requestUserConfirmation(action, targetLabel.ifBlank { action.thought }, keyword)
                    if (!approved) {
                        return ExecOutcome(false, false, session, "Action cancel kar diya gaya.")
                    }
                }

                FloatingOverlayService.showTapIndicator(x, y)
                delay(180L)
                val ok = if (action.action == AgentActionType.LONG_PRESS) {
                    a11y.performLongPress(x, y)
                } else {
                    a11y.performTap(x, y)
                }
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "${action.action.name}($x,$y)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.SWIPE -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val x1 = action.x ?: return ExecOutcome(false, false, session)
                val y1 = action.y ?: return ExecOutcome(false, false, session)
                val x2 = action.endX ?: return ExecOutcome(false, false, session)
                val y2 = action.endY ?: return ExecOutcome(false, false, session)
                FloatingOverlayService.showTapIndicator(x1, y1)
                delay(120L)
                val ok = a11y.performSwipe(x1, y1, x2, y2)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "SWIPE($x1,$y1->$x2,$y2)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.TYPE -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val normalizedText = IntentNormalizer.normalizeTranscript(action.text.orEmpty())
                val shouldSubmit = action.submit ?: true
                val res = a11y.performSmartType(
                    text = normalizedText,
                    submit = shouldSubmit,
                    strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                    clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                )
                val submitted = if (res.success && shouldSubmit && !res.submitted) {
                    a11y.performImeSearch()
                } else {
                    res.submitted
                }
                val logDetail = if (res.success) {
                    "\"${res.finalText.take(30)}\" via ${res.strategyUsed}${if (submitted) " + IME_SEARCH" else ""}"
                } else {
                    res.blockedReason ?: "failed"
                }
                history.add(StepMemory(step, "TYPE(${res.finalText.take(20)})", logDetail))
                if (!res.success) {
                    // Don't terminate the whole task if search box just wasn't open yet; let stagnation/model tap search icon!
                    if (res.strategyUsed == "blocked") {
                        return ExecOutcome(false, false, session, res.blockedReason ?: "Blocked by Privacy Shield.")
                    }
                    val icon = a11y.findTopSearchIcon()
                    if (icon != null) {
                        FloatingOverlayService.showTapIndicator(icon.first, icon.second)
                        delay(160L)
                        a11y.performTap(icon.first, icon.second)
                        FloatingOverlayService.hideTapIndicator()
                        delay(450L)
                        history.add(StepMemory(step, "AUTO_TAP_SEARCH(${icon.first},${icon.second})", "opening search box"))
                    }
                    return ExecOutcome(true, false, session)
                }
                ExecOutcome(
                    continueLoop = true,
                    stepSucceeded = true,
                    updatedSession = if (submitted) session.copy(searchSubmitted = true) else session
                )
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

    private fun openSettingsSection(section: String) {
        val action = when (section.lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "audio" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps", "app" -> Settings.ACTION_APPLICATION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        openSettingsSafe(action)
    }

    private fun recordTurnMemory(goal: String, lastAction: String, pkg: String?) {
        val now = System.currentTimeMillis()
        while (recentTurns.isNotEmpty() && now - recentTurns.first().timestampMs > LocalCommandRouter.FOLLOW_UP_WINDOW_MS) {
            recentTurns.removeFirst()
        }
        recentTurns.addLast(TurnMemory(goal.take(60), lastAction.take(36), pkg, now))
        while (recentTurns.size > 3) {
            recentTurns.removeFirst()
        }
    }

    private fun syncTokenStats() {
        val totals = modelRouter.tokenBudgetTracker.sessionTotals()
        _uiState.update {
            it.copy(
                sessionTokensUsed = totals.totalTokens,
                sessionCachedTokens = totals.cachedTokens,
                sessionCallsSaved = totals.localCallsSaved
            )
        }
    }

    private fun persistSession(
        session: TaskSession,
        status: String,
        tokensUsed: Int,
        cachedTokens: Int,
        providerLabel: String,
        lastPackage: String,
        errorSummary: String = ""
    ) {
        val totals = modelRouter.tokenBudgetTracker.sessionTotals()
        sessionLogStore.append(
            PersistedSessionRecord(
                id = System.currentTimeMillis(),
                startedAtMs = session.startedAtMs,
                goal = session.normalizedGoal,
                status = status,
                steps = session.stepCount,
                totalTokens = tokensUsed.coerceAtLeast(0),
                cachedTokens = cachedTokens.coerceAtLeast(0),
                localCallsSaved = totals.localCallsSaved,
                provider = providerLabel,
                lastPackage = lastPackage,
                errorSummary = errorSummary
            ),
            knownSecrets = keystoreManager.getAllConfiguredKeysForRedaction()
        )
        _uiState.update {
            it.copy(
                persistedSessionsCount = sessionLogStore.count(),
                recentSessions = sessionLogStore.loadRecent(10)
            )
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
        val compactQuery = IntentNormalizer.compactAppKey(query)
        if (query.isBlank()) return false

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT) == query
        } ?: apps.firstOrNull {
            IntentNormalizer.compactAppKey(it.loadLabel(pm).toString()) == compactQuery && compactQuery.isNotEmpty()
        } ?: apps.firstOrNull {
            val labelLower = it.loadLabel(pm).toString().lowercase(Locale.ROOT)
            val labelCompact = IntentNormalizer.compactAppKey(labelLower)
            val pkgLower = it.activityInfo.packageName.lowercase(Locale.ROOT)
            labelLower.contains(query) ||
                (compactQuery.length >= 3 && labelCompact.contains(compactQuery)) ||
                pkgLower.contains(compactQuery.ifEmpty { query })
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
            unlockMicAfterTask()
        }
    }

    private fun speakQuietly(message: String) {
        voiceManager?.speak(redactSafe(message))
    }

    private fun isDeviceLocked(): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    /**
     * Extracts phone digits purely locally for Android `smsto:` Intent launching.
     * NEVER sent to any LLM provider, NEVER written to logs or persisted session history.
     */
    private fun extractLocalSmsDigitsOnly(rawCommand: String): String? {
        val m = Regex("""(?<!\d)(\+?\d[\d\s\-]{7,14}\d)(?!\d)""").find(rawCommand) ?: return null
        val cleaned = m.groupValues[1].filter { it.isDigit() || it == '+' }
        val digitCount = cleaned.count { it.isDigit() }
        return cleaned.takeIf { digitCount in 7..13 }
    }

    /**
     * Safe confirmation-gated messaging flow for SMS, WhatsApp, Telegram & Signal.
     * Always redacts sensitive content and requires explicit user approval before tapping Send.
     */
    private suspend fun performSafeSendMessage(
        appHint: String,
        recipient: String,
        body: String,
        localSmsDigits: String?
    ): String {
        if (isDeviceLocked()) {
            return "Phone lock hai. Message bhejne ke liye pehle screen unlock kijiye."
        }
        val safeBody = PrivacySanitizer.sanitizeText(body.trim(), maskCurrencyAmounts = false).take(320)
        if (safeBody.isBlank()) {
            return "Message text khali tha."
        }
        val lowerApp = appHint.lowercase(Locale.ROOT)

        // Direct SMS composer intent when a phone number is given locally (zero extra permissions!)
        if ((lowerApp == "sms" || localSmsDigits != null) && !localSmsDigits.isNullOrBlank()) {
            return try {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$localSmsDigits")).apply {
                    putExtra("sms_body", safeBody)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                addLog("SMS Drafted", "Opened SMS composer (confirmation required before Send)", AgentStatus.SPEAKING)
                "SMS ready hai. Check karke Send dabaiye."
            } catch (_: Exception) {
                "SMS app nahi khul paya."
            }
        }

        // Chat-app sending requires explicit Privacy Shield opt-in ("Allow Reading Messages")
        if (keystoreManager.isStrictPrivacyMode() && !keystoreManager.isAllowReadMessages()) {
            return "Privacy Shield on hai. WhatsApp ya Messages par bhejne ke liye Privacy Settings mein Allow Reading Messages on kijiye."
        }

        val a11y = ScreenControlAccessibilityService.instance
            ?: return "Accessibility Service band hai. Setup tab se ise on kijiye."

        val targetPkg = when {
            lowerApp.contains("telegram") -> "org.telegram.messenger"
            lowerApp.contains("signal") -> "org.thoughtcrime.securesms"
            lowerApp.contains("sms") -> "messages"
            else -> "com.whatsapp"
        }
        val launched = if (targetPkg == "messages") {
            launchApp(null, "Messages")
        } else {
            launchApp(targetPkg, appHint)
        }
        if (!launched) {
            return try {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, safeBody)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(share, "Send message via").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "App nahi mila, isliye share menu khol diya hai. Contact choose karke send kijiye."
            } catch (_: Exception) {
                "$appHint app nahi khul paya."
            }
        }

        delay(1600L)
        var searched = a11y.performSmartType(
            text = recipient,
            submit = true,
            strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
            clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
        )
        if (!searched.success) {
            a11y.findTopSearchIcon()?.let { (sx, sy) ->
                FloatingOverlayService.showTapIndicator(sx, sy)
                delay(140L)
                a11y.performTap(sx, sy)
                FloatingOverlayService.hideTapIndicator()
                delay(700L)
                searched = a11y.performSmartType(
                    text = recipient,
                    submit = true,
                    strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                    clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                )
            }
        }
        if (!searched.success) {
            return "$appHint khul gaya hai. Contact \"$recipient\" ko tap karke boliye."
        }
        delay(1100L)

        val snap = a11y.extractUiSnapshot(
            strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
            allowMessages = keystoreManager.isAllowReadMessages(),
            customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
            overriddenPackages = keystoreManager.getOverriddenPackages()
        )
        val recLower = recipient.lowercase(Locale.ROOT)
        val chatRow = snap.sanitizedNodes.firstOrNull { n ->
            !n.editable &&
                n.top > (snap.screenHeight * 0.14f).toInt() &&
                ((n.text?.lowercase(Locale.ROOT)?.contains(recLower) == true) ||
                    (n.desc?.lowercase(Locale.ROOT)?.contains(recLower) == true))
        } ?: return "$recipient ki chat screen par dikh rahi hai? Chat khol kar batayein."

        FloatingOverlayService.showTapIndicator(chatRow.centerX, chatRow.centerY)
        delay(140L)
        a11y.performNodeClick(chatRow, longPress = false)
        FloatingOverlayService.hideTapIndicator()
        delay(1000L)

        val draftRes = a11y.performSmartType(
            text = safeBody,
            submit = false,
            strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
            clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
        )
        if (!draftRes.success) {
            return "$recipient ki chat khul gayi hai, par message box nahi mila."
        }

        val dummyAction = AgentAction(
            thought = "Send message to $recipient",
            action = AgentActionType.SEND_MESSAGE,
            text = safeBody,
            speakMessage = recipient
        )
        val approved = requestUserConfirmation(dummyAction, "$recipient: \"$safeBody\"", "send")
        if (!approved) {
            return "Message bhejna cancel kar diya gaya. Draft box mein save hai."
        }
        val sendBtn = a11y.findSendButton()
        if (sendBtn != null) {
            FloatingOverlayService.showTapIndicator(sendBtn.first, sendBtn.second)
            delay(140L)
            a11y.performTap(sendBtn.first, sendBtn.second)
            FloatingOverlayService.hideTapIndicator()
            addLog("Message Sent", "To $recipient via $appHint (confirmed)", AgentStatus.SPEAKING)
            return "$recipient ko message bhej diya."
        }
        return "Draft type ho gaya hai. Send button tap kijiye."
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
            lower.contains("read messages") ||
            lower.contains("message padho") ||
            lower.contains("whatsapp message")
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

    private fun safeLogTask(msg: String) {
        try {
            Log.i("SporkTask", redactSafe(msg))
        } catch (_: Exception) {
        }
    }

    private fun addLog(title: String, detail: String, status: AgentStatus) {
        val entry = CommandLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            title = redactSafe(title),
            detail = redactSafe(PrivacySanitizer.sanitizeText(detail, maskCurrencyAmounts = true)),
            status = status
        )
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(20))
        }
    }
}
