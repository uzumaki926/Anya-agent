package com.anyaagent.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import com.anyaagent.app.AnyaApp
import com.anyaagent.app.MainActivity
import com.anyaagent.app.R
import com.anyaagent.app.agent.AgentAction
import com.anyaagent.app.agent.AgentController
import com.anyaagent.app.agent.isInformationalTask
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.PendingRun
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.data.TaskStore
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.voice.BluetoothAudio
import com.anyaagent.app.voice.Speaker
import com.anyaagent.app.voice.VoiceListener
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps Anya alive while the user talks to her and while she works on a task.
 */
class AgentForegroundService : Service() {

    /**
     * Any stray exception in a coroutine used to take the whole process down, and Android
     * then turns the accessibility service off with "this app is malfunctioning". This
     * handler keeps Anya alive and just reports the problem in the chat.
     */
    private val crashGuard = CoroutineExceptionHandler { _, error ->
        AppState.setStatus(AnyaStatus.IDLE, "")
        AppState.addAnya("Something went wrong: ${error.message ?: "unknown error"}", error = true)
        busy = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + crashGuard)
    private lateinit var speaker: Speaker
    private lateinit var controller: AgentController
    private lateinit var bluetooth: BluetoothAudio
    private var voice: VoiceListener? = null
    private var busy = false
    private var taskJob: Job? = null
    /** Incremented per task run; a stale (cancelled) run's finally must not reset state. */
    private var taskRunSeq = 0
    private var lastGoal: String = ""
    /** The user's own words for the last task (not a model/plan rewrite). */
    private var lastOriginalRequest: String = ""
    private var lastTrustedAuthority: List<String> = emptyList()
    /** True while a hands-free listening session is running. */
    private var handsFree = false
    /** Incremented on every start/stop/mute so stale callbacks and delayed starts are ignored. */
    private var listenGen = 0
    /** True when this service muted the phone mic after a real call was answered. */
    private var realCallMutedAgent = false
    /** Other ways the recogniser heard the same sentence — sent to the planner. */
    private var voiceAlternatives: List<String> = emptyList()
    private lateinit var taskStore: TaskStore

    /** Id of the notification currently posted by startForeground (normal vs live call). */
    private var activeNotificationId = NOTIFICATION_ID

    override fun onCreate() {
        running = true
        super.onCreate()
        speaker = Speaker(this)
        bluetooth = BluetoothAudio(this)
        taskStore = TaskStore(this)
        controller = AgentController(
            context = this,
            router = AnyaApp.router,
            prefs = AnyaApp.prefs,
            speaker = speaker,
            taskStore = taskStore
        )
        startAsForeground(notification(getString(R.string.notification_title_idle)))

        // Keep the call-style notification live while a session is active: status text
        // (Listening / Thinking / Speaking / Muted) follows AppState, and the timer runs
        // from callStartedAt through the system chronometer.
        scope.launch {
            combine(
                AppState.inCall,
                AppState.status,
                AppState.callMuted
            ) { inCall, status, muted -> Triple(inCall, status, muted) }
                .distinctUntilChanged()
                .collect { (inCall, _, _) ->
                    if (inCall) {
                        runCatching {
                            updateNotification(getString(R.string.notification_title_live))
                        }
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LISTEN -> beginListening()
            ACTION_STOP -> stopEverything()
            ACTION_RUN -> intent.getStringExtra(EXTRA_TEXT)?.let {
                runTask(
                    it,
                    echoUser = intent.getBooleanExtra(EXTRA_ECHO_USER, true),
                    userRequest = intent.getStringExtra(EXTRA_ORIGINAL_REQUEST)
                )
            }
            ACTION_CONFIRM -> confirmPending()
            ACTION_MIC_OFF -> stopListeningOnly()
            ACTION_FB_YES -> answerFeedback(true)
            ACTION_FB_NO -> answerFeedback(false)
            ACTION_CALL_LISTEN -> if (callAssistantAllowed()) callListenFor() else callStopListening()
            ACTION_CALL_STOP -> callStopListening()
            ACTION_LIVE_START -> startLiveCall()
            ACTION_LIVE_END -> endLiveCall()
            ACTION_LIVE_MUTE -> toggleLiveMute()
            ACTION_REAL_CALL_ANSWERED -> onRealCallAnswered()
            ACTION_REAL_CALL_ENDED -> onRealCallEnded()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        listenGen++
        callVoice?.destroy()
        callVoice = null
        AppState.endCall()
        bluetooth.endSession()
        voice?.destroy()
        voice = null
        speaker.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------- listening

    private fun beginListening() {
        // Never open the mic while a real call is connected: the other side must not hear.
        if (com.anyaagent.app.core.CallGuard.inRealCall) {
            listenGen++
            handsFree = false
            val old = voice
            voice = null
            old?.destroy()
            AppState.setStatus(AnyaStatus.IDLE, "Real call active — mic muted")
            updateNotification(getString(R.string.notification_title_idle))
            return
        }
        // Listening stays open while a task runs, so the user can correct it mid-way.
        val gen = ++listenGen
        handsFree = true
        val old = voice
        voice = null
        old?.destroy()
        val listener = VoiceListener(
            context = this,
            onPartial = { text ->
                if (gen == listenGen && handsFree && !AppState.callMuted.value) {
                    AppState.setStatus(AnyaStatus.LISTENING, text)
                }
            },
            onFinal = { text, alternatives ->
                // A stale/destroyed listener result must never start a task after mute/stop.
                if (gen == listenGen && handsFree && !AppState.callMuted.value) {
                    // Echo guard + barge-in: while Anya is speaking, her own TTS coming back
                    // through the mic is ignored; any real user sentence stops the speech
                    // and is handled immediately instead of waiting for the reply to end.
                    val echo = speaker.isSpeaking &&
                        com.anyaagent.app.voice.VoiceTurnRules.looksLikeEcho(text, speaker.currentText)
                    if (echo) {
                        AppState.setStatus(AnyaStatus.LISTENING, "listening…")
                    } else {
                        if (speaker.isSpeaking) speaker.stop()
                        voiceAlternatives = alternatives
                        AppState.setStatus(AnyaStatus.LISTENING, text)
                        if (handleRealCallCommand(text)) {
                            // handled above (answer/decline real call)
                        } else if (isSleepPhrase(text)) {
                            // "sleep" / "so jao" closes the mic at once.
                            stopListeningOnly()
                        } else if (busy && screenReady() &&
                            com.anyaagent.app.voice.VoiceTurnRules.isStopCommand(text)
                        ) {
                            // Barge-in stop from the person holding the phone. A background voice
                            // behind a locked screen still cannot cancel a task.
                            AppState.addUser(text)
                            taskJob?.cancel()
                            taskJob = null
                            busy = false
                            speaker.stop()
                            AppState.clearPending()
                            AppState.setStatus(AnyaStatus.IDLE, "Stopped")
                            AppState.addAnya("Stopped.")
                        } else if (handsFree && !screenReady() && !AppState.inCall.value) {
                            // Only the person holding the phone: a locked screen means the voice is
                            // background noise (someone else talking, TV, pocket), so it is ignored.
                            // An explicit live call is different — the user is deliberately talking.
                            AppState.setStatus(AnyaStatus.LISTENING, "listening…")
                        } else {
                            runTask(text)
                        }
                    }
                }
            },
            onError = { message ->
                if (gen == listenGen) {
                    AppState.setStatus(AnyaStatus.IDLE, message)
                    if (message.contains("permission", true)) {
                        AppState.addAnya("Microphone permission is needed. Open the app and allow it.", error = true)
                    }
                }
            }
        )
        listener.continuous = true
        voice = listener
        AppState.setStatus(AnyaStatus.LISTENING, "listening…")
        updateNotification(getString(R.string.notification_title_listening))
        scope.launch {
            // Route audio to the headset first, then open the recogniser, so a
            // Bluetooth mic is actually used instead of the phone microphone.
            bluetooth.beginSession()
            bluetooth.awaitSco()
            // Muted/stopped/replaced while Bluetooth was connecting: never start a stale mic.
            if (gen != listenGen || !handsFree || AppState.callMuted.value || voice !== listener) {
                listener.destroy()
                if (voice === listener) voice = null
                return@launch
            }
            listener.start()
        }
    }

    // --------------------------------------------------------------- live call

    /** Full-screen call-style live voice: continuous listening + natural replies. */
    private fun startLiveCall() {
        AppState.startCall()
        if (com.anyaagent.app.core.CallGuard.inRealCall) {
            AppState.setCallMuted(true)
            AppState.setStatus(AnyaStatus.IDLE, "Real call active — mic muted")
        } else {
            beginListening()
        }
        updateNotification(getString(R.string.notification_title_live))
    }

    private fun endLiveCall() {
        AppState.endCall()
        stopEverything()
    }

    private fun toggleLiveMute() {
        val muted = !AppState.callMuted.value
        AppState.setCallMuted(muted)
        if (muted) {
            // Fully drop the recogniser so a pending last result cannot run a task while muted.
            cancelListening("Muted")
        } else if (com.anyaagent.app.core.CallGuard.inRealCall ||
            com.anyaagent.app.core.CallAudio.isMicMutedForCall()
        ) {
            // A real call is still connected: stay muted and silent.
            AppState.setCallMuted(true)
            AppState.setStatus(AnyaStatus.IDLE, "Real call active — mic muted")
        } else {
            beginListening()
        }
        updateNotification(getString(R.string.notification_title_live))
    }

    /** Stops any listener and invalidates pending callbacks/Bluetooth warm-up. */
    private fun cancelListening(statusText: String) {
        listenGen++
        handsFree = false
        val old = voice
        voice = null
        old?.destroy()
        AppState.setStatus(AnyaStatus.IDLE, statusText)
    }

    /**
     * Real incoming call answered during a live-call session: immediately mute the phone
     * call mic (so the other person hears nothing), stop the agent listener and stop TTS.
     */
    private fun muteAndStopForRealCall() {
        com.anyaagent.app.core.CallAudio.muteMic(this)
        realCallMutedAgent = true
        cancelListening("Real call — mic muted")
        if (AppState.inCall.value) AppState.setCallMuted(true)
        speaker.stop()
        updateNotification(
            getString(
                if (AppState.inCall.value) R.string.notification_title_live
                else R.string.notification_title_idle
            )
        )
    }

    private fun onRealCallAnswered() {
        muteAndStopForRealCall()
    }

    private fun onRealCallEnded() {
        com.anyaagent.app.core.CallAudio.restoreMic(this)
        if (realCallMutedAgent) {
            realCallMutedAgent = false
            // Stay muted until the user explicitly taps Unmute; never auto-resume listening
            // after a real call.
            if (AppState.inCall.value) {
                AppState.setCallMuted(true)
                AppState.setStatus(AnyaStatus.IDLE, "Real call ended — tap Unmute")
            }
        }
        updateNotification(
            getString(
                if (AppState.inCall.value) R.string.notification_title_live
                else R.string.notification_title_idle
            )
        )
    }

    /**
     * While a real call is ringing, a live-call phrase like "answer it"/"answer karo"
     * routes here instead of becoming a normal task. On answer we mute the call mic and
     * stop the agent listener immediately, before accepting the call.
     */
    private fun handleRealCallCommand(text: String): Boolean {
        if (!com.anyaagent.app.core.CallGuard.ringing) return false
        val wish = com.anyaagent.app.core.CallActions.commandFor(text) ?: return false
        if (wish == "answer") {
            muteAndStopForRealCall()
        }
        scope.launch {
            val line = withContext(Dispatchers.IO) {
                com.anyaagent.app.core.CallActions.handle(this@AgentForegroundService, text)
            }
            if (wish == "answer" && line != "Answering the call." &&
                !com.anyaagent.app.core.CallGuard.inRealCall
            ) {
                // Answer failed and no real call is active: restore mic and allow Unmute.
                com.anyaagent.app.core.CallAudio.restoreMic(this@AgentForegroundService)
                realCallMutedAgent = false
                if (AppState.inCall.value) {
                    AppState.setCallMuted(false)
                    AppState.setStatus(AnyaStatus.IDLE, "Call was not answered")
                    // The answer attempt had destroyed the mic listener; recreate it so
                    // the unmuted mic actually listens again.
                    beginListening()
                }
            }
            if (line != null) {
                AppState.addAnya(line)
                // Do not play TTS into an active real call: keep the line silent.
                if (!(wish == "answer" && line == "Answering the call.")) {
                    speaker.speak(line)
                }
            }
        }
        return true
    }

    private fun isResumePhrase(text: String): Boolean {
        val t = text.lowercase()
        return listOf(
            "aage badho", "aage chalo", "aage karo", "jahan ruka", "wahi se",
            "continue", "resume", "baaki karo"
        ).any { t.contains(it) }
    }

    /** "tum karo", "khud karo" — the user is telling Anya to finish the previous goal. */
    private fun isDoItYourself(text: String): Boolean {
        val t = text.lowercase()
        return listOf(
            "tum karo", "tum kar do", "aap karo", "khud karo", "khud kar do",
            "tum bhejo", "aap bhejo", "tum hi karo", "you do it"
        ).any { t.contains(it) }
    }

    // ------------------------------------------------------------------ task

    /**
     * Phone on, screen off, no password/PIN/pattern: Anya wakes the screen herself and can
     * work. With a secure lock she cannot — Android blocks accessibility there.
     */
    private fun wakeScreenIfUnlocked() {
        runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (power.isInteractive) return
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
            if (keyguard.isDeviceSecure) return
            val lock = power.newWakeLock(
                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    android.os.PowerManager.ON_AFTER_RELEASE,
                "anya:wake"
            )
            lock.acquire(12_000L)
        }
    }

    private fun runTask(text: String, echoUser: Boolean = true, userRequest: String? = null) {
        wakeScreenIfUnlocked()
        val alts = voiceAlternatives
        voiceAlternatives = emptyList()
        // A new instruction while a task is running ("let me ride ko thoda hatao") is a
        // correction to the goal, not a second task: stop the current run and carry on
        // with the updated goal from the screen that is open right now.
        // While a task is running the new text is handed to the loop, which folds it into
        // the goal at the next step. The task is never cancelled: a background voice must
        // not be able to stop Anya's work.
        if (busy) {
            // A friendly line while working is answered immediately via the shared
            // chat path (history + earlier summary), not treated as a new instruction.
            if (com.anyaagent.app.agent.CommandRouter.isChitChat(text) || isInformationalTask(text)) {
                if (echoUser) AppState.addUser(text)
                scope.launch {
                    val line = controller.answerChat(text).ifBlank { "Hello! What should I do?" }
                    if (line.isNotBlank()) {
                        AppState.addAnya(line)
                        // Respect the speak setting: no TTS while muted or in a real call.
                        if (AnyaApp.prefs.speakReplies || AppState.inCall.value) {
                            speaker.speak(line)
                        }
                    }
                }
                return
            }
            if (text.isNotBlank()) controller.addCorrection(text)
            if (echoUser) AppState.addUser(text)
            AppState.addAnya("Noted — I will apply that from the next step.")
            return
        }
        val incoming = text
        busy = true
        val taskRun = ++taskRunSeq
        taskJob = scope.launch {
            try {
                if (echoUser) AppState.addUser(text)
                AppState.setStatus(AnyaStatus.THINKING, "thinking…")
                updateNotification(getString(R.string.notification_title_working))

                // "aage badho" / "jahan ruka tha" — Room se adhura task uthao.
                var goal = incoming
                var carried: List<String> = emptyList()
                // Authority stays with the user's own words; a model-rewritten goal is plan only.
                var originalRequest: String? = userRequest?.takeIf { it.isNotBlank() }
                var trustedAuthority: List<String> = emptyList()
                if (isDoItYourself(text) && lastGoal.isNotBlank()) {
                    // "tum karo" is not a new task: it means "finish what I just asked".
                    goal = "$lastGoal — — finish it yourself, do not ask me again"
                    originalRequest = lastOriginalRequest.takeIf { it.isNotBlank() } ?: lastGoal
                    trustedAuthority = lastTrustedAuthority
                } else if (isResumePhrase(text)) {
                    val saved = runCatching { taskStore.load() }.getOrNull()
                    if (saved != null) {
                        // saved.goal is plan context only; authority comes from the frozen
                        // original user request and user-authored scene/skill/recipe text.
                        goal = saved.goal
                        carried = saved.steps
                        originalRequest = saved.userGoal
                        trustedAuthority = saved.trustedAuthority
                        AppState.setCaption("Resumed: ${saved.goal.take(40)}")
                    }
                }

                val currentApp = runCatching {
                    com.anyaagent.app.service.ScreenAgentService.instance?.currentPackage().orEmpty()
                }.getOrDefault("")
                com.anyaagent.app.core.TaskTabs.open(this@AgentForegroundService, goal, currentApp, carried)
                val result = controller.run(
                    goal,
                    carried,
                    alternatives = alts,
                    originalRequest = originalRequest,
                    trustedAuthority = trustedAuthority
                )
                com.anyaagent.app.core.TaskTabs.finish(
                    this@AgentForegroundService,
                    goal,
                    if (result.finished) "done" else "not done",
                    result.text.take(100)
                )
                lastGoal = goal
                lastOriginalRequest = originalRequest ?: incoming
                lastTrustedAuthority = trustedAuthority
                AppState.addAnya(result.text)
                // Ask "did this work?" so the task can be saved as a recipe or a lesson.
                if (result.actions.isNotEmpty()) {
                    AppState.setFeedback(
                        com.anyaagent.app.core.FeedbackPrompt(
                            goal, result.actions, controller.lastPlan, controller.lastStartSig
                        )
                    )
                    showFeedbackNotification(goal)
                }
                if (result.pendingAction != null) {
                    AppState.setPending(
                        PendingRun(
                            task = goal,
                            steps = result.steps,
                            action = result.pendingAction,
                            originalRequest = originalRequest ?: incoming,
                            trustedAuthority = trustedAuthority
                        )
                    )
                } else {
                    AppState.clearPending()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val line = "Kuch gadbad hui — ${e.message ?: "unknown error"}"
                AppState.addAnya(line)
                if (AnyaApp.prefs.speakReplies || AppState.inCall.value) {
                    speaker.speak(line)
                }
            } finally {
                // A cancelled run must not reset the state of a newer task.
                if (taskRun == taskRunSeq) {
                    busy = false
                    val muted = (AppState.inCall.value && AppState.callMuted.value) ||
                        com.anyaagent.app.core.CallGuard.inRealCall
                    // Keep the Bluetooth session alive only while hands-free listening
                    // continues after the task.
                    if (!(handsFree && !muted && voice != null)) bluetooth.endSession()
                    updateNotification(
                        getString(
                            if (AppState.inCall.value) R.string.notification_title_live
                            else R.string.notification_title_idle
                        )
                    )
                    // Hands-free: back to listening for the next sentence (unless call muted
                    // or a real call is active).
                    if (handsFree && !muted && voice != null) {
                        AppState.setStatus(AnyaStatus.LISTENING, "listening…")
                        voice?.continuous = true
                        // Continue the same open mic session: do not cancel/restart an utterance.
                        voice?.ensureListening()
                    } else if (handsFree && muted) {
                        AppState.setStatus(AnyaStatus.IDLE, "Muted")
                    } else {
                        // Task khatam: purani state (IDLE) par wapas, agla task taiyar.
                        AppState.setStatus(AnyaStatus.IDLE, "")
                        AppState.setProgress(null)
                    }
                }
            }
        }
    }

    /** Screen on and unlocked: the phone is in the user's hand, not in a pocket. */
    private fun screenReady(): Boolean {
        val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        return power.isInteractive && !keyguard.isKeyguardLocked
    }

    /** "Did it work?" right in the notification bar, so the app need not be opened. */
    private fun showFeedbackNotification(goal: String) {
        runCatching {
            val yes = android.app.PendingIntent.getService(
                this, 2,
                Intent(this, AgentForegroundService::class.java).setAction(ACTION_FB_YES),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )
            val no = android.app.PendingIntent.getService(
                this, 3,
                Intent(this, AgentForegroundService::class.java).setAction(ACTION_FB_NO),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = androidx.core.app.NotificationCompat.Builder(this, AnyaApp.CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_anya_face)
                .setContentTitle("Did Anya do it right?")
                .setContentText(goal.take(80))
                .setAutoCancel(true)
                .addAction(0, "Yes", yes)
                .addAction(0, "No", no)
                .build()
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.notify(FEEDBACK_ID, notification)
        }
    }

    private fun answerFeedback(ok: Boolean) {
        val fb = AppState.feedback.value ?: return
        val recipes = com.anyaagent.app.core.RecipeStore(this)
        recipes.save(
            fb.goal, fb.actions, ok = ok, note = if (ok) "" else "did not work",
            plan = fb.plan, sig = if (ok) fb.sig else ""
        )
        AppState.clearFeedback()
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.cancel(FEEDBACK_ID)
        }
    }

    /** Turns the microphone off but keeps the service alive for the next task. */
    private fun stopListeningOnly() {
        cancelListening("Mic off")
        AppState.endCall()
        updateNotification(getString(R.string.notification_title_idle))
    }

    private fun isSleepPhrase(text: String): Boolean {
        val t = text.lowercase().trim()
        return listOf("sleep", "so jao", "sojao", "mic band", "mic off", "stop listening", "chup")
            .any { t == it || t.startsWith("$it ") }
    }

    /** One-shot voice listener for "answer" / "decline" while a call is ringing. */
    @Volatile
    private var callVoice: VoiceListener? = null

    /** Call voice needs the call assistant switch AND the separate speaker-audio opt-in. */
    private fun callAssistantAllowed(): Boolean {
        val p = AnyaApp.prefs
        return p.callAssistantEnabled && p.callAudioTakeover
    }

    private fun callListenFor() {
        if (!callAssistantAllowed()) {
            callStopListening()
            return
        }
        callVoice?.destroy()
        callVoice = VoiceListener(
            context = this,
            onPartial = { },
            onFinal = { said, _ ->
                if (!callAssistantAllowed()) {
                    callStopListening()
                } else if (speaker.isSpeaking &&
                    com.anyaagent.app.voice.VoiceTurnRules.looksLikeEcho(said, speaker.currentText)
                ) {
                    // Ignore Anya's own announcement echoed back into the call mic.
                } else {
                    // Barge-in on the announcement: the user's call command wins.
                    if (speaker.isSpeaking) speaker.stop()
                    // Verification waits briefly for the real call state; keep that off
                    // the main thread so the service never blocks during a call.
                    scope.launch {
                        val line = withContext(Dispatchers.IO) {
                            com.anyaagent.app.core.CallActions.handle(this@AgentForegroundService, said)
                        }
                        if (!callAssistantAllowed()) {
                            callStopListening()
                        } else if (line != null) {
                            speaker.speak(line)
                            callVoice?.destroy()
                            callVoice = null
                        }
                    }
                }
            },
            onError = { }
        )
        // Keep listening while it rings so a first misunderstood fragment does not end the
        // call-answer session; the session is closed on answer/decline/idle.
        callVoice?.continuous = true
        callVoice?.start()
    }

    private fun callStopListening() {
        callVoice?.destroy()
        callVoice = null
    }

    private fun confirmPending() {
        val pending = AppState.pending.value ?: return
        if (busy) return
        busy = true
        val taskRun = ++taskRunSeq
        taskJob = scope.launch {
            try {
                AppState.clearPending()
                AppState.addUser("haan")
                updateNotification(getString(R.string.notification_title_working))
                val result = controller.run(
                    task = pending.task,
                    carrySteps = pending.steps,
                    resumeWith = pending.action,
                    originalRequest = pending.originalRequest,
                    trustedAuthority = pending.trustedAuthority
                )
                AppState.addAnya(result.text)
                if (result.pendingAction != null) {
                    AppState.setPending(
                        PendingRun(
                            task = pending.task,
                            steps = result.steps,
                            action = result.pendingAction,
                            originalRequest = pending.originalRequest,
                            trustedAuthority = pending.trustedAuthority
                        )
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Without this, one error left `busy` true and Anya stopped answering forever.
                AppState.addAnya("Something went wrong: ${e.message ?: "unknown error"}", error = true)
            } finally {
                // A cancelled run must not reset the state of a newer task.
                if (taskRun == taskRunSeq) {
                    busy = false
                    val muted = (AppState.inCall.value && AppState.callMuted.value) ||
                        com.anyaagent.app.core.CallGuard.inRealCall
                    // Hands-free: keep the Bluetooth session alive while listening
                    // continues after the task.
                    if (!(handsFree && !muted && voice != null)) bluetooth.endSession()
                    updateNotification(
                        getString(
                            if (AppState.inCall.value) R.string.notification_title_live
                            else R.string.notification_title_idle
                        )
                    )
                }
            }
        }
    }

    private fun stopEverything() {
        listenGen++
        handsFree = false
        val oldVoice = voice
        voice = null
        oldVoice?.continuous = false
        AppState.endCall()
        // Stopping only the microphone left the task running: the run coroutine has to die too.
        taskJob?.cancel()
        taskJob = null
        bluetooth.endSession()
        oldVoice?.destroy()
        speaker.stop()
        AppState.setStatus(AnyaStatus.IDLE, "Stopped")
        AppState.clearPending()
        busy = false
        // Stop really stops: the notification goes away and the service ends. Tapping the
        // bubble or the tile starts it again (an overlay app may start a foreground service).
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    // ---------------------------------------------------------- notification

    @Synchronized
    private fun startAsForeground(
        notification: Notification,
        id: Int = NOTIFICATION_ID,
        quiet: Boolean = false
    ): Boolean {
        val micAllowed = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val candidates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ requires an explicit FGS type. A microphone-type service needs
            // RECORD_AUDIO and while-in-use mic access; if the system refuses it (for
            // example when started from the background), fall back to specialUse so the
            // service still becomes foreground instead of being killed a few seconds later.
            buildList {
                if (micAllowed) {
                    add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                }
                add(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            // Android 11–13: type 0 keeps all pre-14 behaviour intact.
            listOf(0)
        }
        for (type in candidates) {
            val ok = runCatching {
                ServiceCompat.startForeground(this, id, notification, type)
            }.isSuccess
            if (ok) {
                activeNotificationId = id
                return true
            }
        }
        if (!quiet) {
            AppState.addAnya(
                "Android blocked the background assistant service. Open Anya or tap the " +
                    "floating bubble once, then try again.",
                error = true
            )
        }
        return false
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Live voice session: ROX-style ongoing call notification (title, status text,
        // running timer, Mute and red Hang up) so it stays usable from the shade while
        // the app is in the background.
        if (AppState.inCall.value) return liveCallNotification(open)

        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, AnyaApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_anya_face)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, getString(R.string.notification_stop), stop)
            .addAction(
                0,
                "Mic off",
                PendingIntent.getService(
                    this,
                    5,
                    Intent(this, AgentForegroundService::class.java).setAction(ACTION_MIC_OFF),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun liveCallNotification(open: PendingIntent): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val hangUp = PendingIntent.getService(
            this,
            6,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_LIVE_END),
            flags
        )
        val mute = PendingIntent.getService(
            this,
            7,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_LIVE_MUTE),
            flags
        )
        val muted = AppState.callMuted.value
        val status = callStatusText()
        val person = Person.Builder()
            .setName(getString(R.string.app_name))
            .setImportant(true)
            .build()
        val builder = NotificationCompat.Builder(this, AnyaApp.CHANNEL_CALL)
            .setSmallIcon(R.drawable.ic_anya_face)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status)
            .setContentIntent(open)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setUsesChronometer(true)
            .setWhen(AppState.callStartedAt.value.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .addPerson(person)
            .addAction(0, if (muted) "Unmute" else "Mute", mute)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUp))
        } else {
            builder.addAction(0, "Hang up", hangUp)
        }
        return builder.build()
    }

    /** Short status line under the call title (matches the on-screen live-call states). */
    private fun callStatusText(): String {
        if (AppState.callMuted.value) return "Muted"
        return when (AppState.status.value) {
            AnyaStatus.LISTENING -> "Listening"
            AnyaStatus.THINKING -> "Thinking…"
            AnyaStatus.ACTING -> "Working…"
            AnyaStatus.SPEAKING -> "Speaking…"
            AnyaStatus.ERROR -> "Error"
            AnyaStatus.IDLE -> "Connected"
        }
    }

    @Synchronized
    private fun updateNotification(text: String) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE)
                as android.app.NotificationManager
            val inCall = AppState.inCall.value
            val targetId = if (inCall) CALL_NOTIFICATION_ID else NOTIFICATION_ID
            val notif = notification(text)
            if (targetId != activeNotificationId) {
                // Moving between the normal channel and the call channel needs the
                // foreground notification id to change as well (Android keeps a
                // notification's channel fixed for its id).
                if (startAsForeground(notif, targetId, quiet = true)) {
                    val old = if (targetId == CALL_NOTIFICATION_ID) NOTIFICATION_ID else CALL_NOTIFICATION_ID
                    runCatching { manager.cancel(old) }
                } else {
                    manager.notify(targetId, notif)
                }
            } else {
                manager.notify(targetId, notif)
            }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 42
        private const val CALL_NOTIFICATION_ID = 43

        const val ACTION_LISTEN = "com.anyaagent.app.LISTEN"
        const val ACTION_STOP = "com.anyaagent.app.STOP"
        const val ACTION_RUN = "com.anyaagent.app.RUN"
        const val ACTION_CONFIRM = "com.anyaagent.app.CONFIRM"
        const val ACTION_MIC_OFF = "com.anyaagent.app.MIC_OFF"
        const val ACTION_FB_YES = "com.anyaagent.app.FB_YES"
        const val ACTION_FB_NO = "com.anyaagent.app.FB_NO"
        const val ACTION_CALL_LISTEN = "com.anyaagent.app.CALL_LISTEN"
        const val ACTION_CALL_STOP = "com.anyaagent.app.CALL_STOP"
        const val ACTION_LIVE_START = "com.anyaagent.app.LIVE_START"
        const val ACTION_LIVE_END = "com.anyaagent.app.LIVE_END"
        const val ACTION_LIVE_MUTE = "com.anyaagent.app.LIVE_MUTE"
        const val ACTION_REAL_CALL_ANSWERED = "com.anyaagent.app.REAL_CALL_ANSWERED"
        const val ACTION_REAL_CALL_ENDED = "com.anyaagent.app.REAL_CALL_ENDED"
        const val FEEDBACK_ID = 2001
        const val EXTRA_TEXT = "text"
        const val EXTRA_ECHO_USER = "echo_user"
        const val EXTRA_ORIGINAL_REQUEST = "original_request"

        /** True while the foreground service is alive — a running one can be told to start a task. */
        @Volatile
        var running: Boolean = false

        /**
         * Android 12+ can reject startForegroundService from the background (and Android 15+
         * narrows the SYSTEM_ALERT_WINDOW exemption to apps with a visible overlay). Report
         * it in the chat instead of crashing the caller.
         */
        private fun startFgs(context: Context, intent: Intent, userHint: String = ""): Boolean {
            val ok = runCatching { context.startForegroundService(intent) }.isSuccess
            if (ok) return true
            if (running) {
                // The service is already foreground: a normal startService delivers the
                // action without needing a new background FGS launch.
                return runCatching { context.startService(intent) }.isSuccess
            }
            AppState.setStatus(AnyaStatus.ERROR, "Background launch blocked by Android")
            AppState.addAnya(
                if (userHint.isNotBlank()) userHint
                else "Android blocked a background start. Open Anya or tap her floating bubble once, then try again.",
                error = true
            )
            return false
        }

        fun listen(context: Context): Boolean {
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_LISTEN)
            return startFgs(context, intent)
        }

        /** Starts the call-style live voice session (continuous listening + spoken replies). */
        fun startLiveCall(context: Context): Boolean {
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_LIVE_START)
            return startFgs(context, intent)
        }

        fun endLiveCall(context: Context) {
            if (!running) {
                AppState.endCall()
                return
            }
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_LIVE_END)
            runCatching { context.startService(intent) }.onFailure { startFgs(context, intent) }
        }

        fun toggleCallMute(context: Context) {
            if (!running) return
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_LIVE_MUTE)
            runCatching { context.startService(intent) }.onFailure { startFgs(context, intent) }
        }

        fun run(
            context: Context,
            text: String,
            echoUser: Boolean = true,
            originalRequest: String? = null
        ) {
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_RUN)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_ECHO_USER, echoUser)
            if (!originalRequest.isNullOrBlank()) {
                intent.putExtra(EXTRA_ORIGINAL_REQUEST, originalRequest)
            }
            startFgs(context, intent)
        }

        fun confirm(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_CONFIRM)
            startFgs(context, intent)
        }

        /**
         * Opens the microphone from the foreground service for an incoming call, so
         * "answer" / "decline" can be heard even while the app is in the background.
         */
        fun callListen(context: Context, caller: String) {
            val p = runCatching { Prefs(context.applicationContext) }.getOrNull()
            if (p == null || !p.callAssistantEnabled || !p.callAudioTakeover) return
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_CALL_LISTEN)
                .putExtra(EXTRA_TEXT, caller)
            startFgs(context, intent)
        }

        fun callStop(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_CALL_STOP)
            runCatching { context.startService(intent) }
        }

        /** A real call was answered while a live-call session is running. */
        fun onRealCallAnswered(context: Context) {
            if (!running) {
                com.anyaagent.app.core.CallAudio.muteMic(context)
                return
            }
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_REAL_CALL_ANSWERED)
            runCatching { context.startService(intent) }
                .onFailure { startFgs(context, intent) }
        }

        /** The real call ended: restore the mic choice, keep the agent muted until Unmute. */
        fun onRealCallEnded(context: Context) {
            if (!running) {
                com.anyaagent.app.core.CallAudio.restoreMic(context)
                return
            }
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_REAL_CALL_ENDED)
            runCatching { context.startService(intent) }
                .onFailure { startFgs(context, intent) }
        }

        fun stop(context: Context) {
            if (!running) {
                // Nothing to stop — do not create a background foreground service just
                // to deliver ACTION_STOP (Android 12+ would reject it from the background).
                AppState.setStatus(AnyaStatus.IDLE, "")
                AppState.clearPending()
                return
            }
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_STOP)
            // The service is already foreground, so startService delivers the stop action
            // without needing a new background FGS launch — works on Android 16 too.
            runCatching { context.startService(intent) }
                .onFailure { startFgs(context, intent) }
        }
    }
}
