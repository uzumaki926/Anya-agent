package com.anyaagent.app.service

import android.app.Notification
import android.content.Context
import android.provider.CallLog
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import com.anyaagent.app.R
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.voice.Speaker
import com.anyaagent.app.voice.VoiceListener

/** Last few notifications, kept in memory only — nothing is written or sent anywhere. */
object RecentNotifications {
    data class Item(val pkg: String, val title: String, val text: String, val at: Long)
    private val items = ArrayDeque<Item>()
    /** Guards the deque: notifications are added on the main thread, readers iterate elsewhere. */
    private val lock = Any()
    fun add(item: Item) {
        synchronized(lock) {
            items.addFirst(item)
            while (items.size > 30) items.removeLast()
        }
    }
    fun all(): List<Item> = synchronized(lock) { items.toList() }
}

/**
 * Calls, missed calls and messages seen by Anya, for the "report" command. The last 40 are
 * kept in a private SharedPreferences file on the phone (never sent anywhere), and the
 * message text is cut to 200 characters.
 */
object RecentEvents {
    data class Event(
        val kind: String,          // "call" or "message"
        val who: String,
        val text: String,
        val at: Long,
        var outcome: String        // ringing / answered / declined / missed / ""
    )

    private val events = ArrayDeque<Event>()
    /** Guards the deque: events are added on the main thread, readers iterate elsewhere. */
    private val lock = Any()
    private var sp: android.content.SharedPreferences? = null

    /** Called once at app start: loads yesterday's events back from disk. */
    fun init(context: Context) {
        if (sp != null) return
        sp = context.applicationContext.getSharedPreferences("anya_events", Context.MODE_PRIVATE)
        load()
    }

    private fun load() {
        runCatching {
            val raw = sp?.getString("events", null) ?: return
            val arr = org.json.JSONArray(raw)
            synchronized(lock) {
                events.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    events.add(
                        Event(
                            o.optString("kind"), o.optString("who"), o.optString("text"),
                            o.optLong("at"), o.optString("outcome")
                        )
                    )
                }
            }
        }
    }

    private fun persist() {
        runCatching {
            val arr = org.json.JSONArray()
            synchronized(lock) {
                events.forEach { e ->
                    arr.put(
                        org.json.JSONObject()
                            .put("kind", e.kind).put("who", e.who).put("text", e.text)
                            .put("at", e.at).put("outcome", e.outcome)
                    )
                }
            }
            sp?.edit()?.putString("events", arr.toString())?.apply()
        }
    }

    fun add(event: Event) {
        synchronized(lock) {
            events.addFirst(event)
            while (events.size > 40) events.removeLast()
        }
        persist()
    }

    /** Missed and answered calls straight from the phone's call log (READ_CALL_LOG). */
    private fun callLog(context: Context): List<Event> {
        val out = mutableListOf<Event>()
        runCatching {
            val since = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            val cursor = context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE,
                    CallLog.Calls.DATE
                ),
                "${CallLog.Calls.DATE} > ?",
                arrayOf(since.toString()),
                "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use { c ->
                while (c.moveToNext() && out.size < 10) {
                    val number = c.getString(0).orEmpty()
                    val name = c.getString(1)?.takeIf { it.isNotBlank() }
                        ?: com.anyaagent.app.agent.ContactResolver.resolveByNumber(context, number)
                        ?: number
                    val outcome = when (c.getInt(2)) {
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        CallLog.Calls.INCOMING_TYPE -> "answered"
                        else -> "outgoing"
                    }
                    out.add(Event("call", name, "", c.getLong(3), outcome))
                }
            }
        }
        return out
    }

    /** The newest call still marked "ringing" gets its real outcome. */
    fun markCallOutcome(outcome: String) {
        synchronized(lock) {
            events.firstOrNull { it.kind == "call" && it.outcome == "ringing" }?.outcome = outcome
        }
        persist()
    }

    fun ringStopped() {
        synchronized(lock) {
            events.firstOrNull { it.kind == "call" && it.outcome == "ringing" }?.outcome = "missed"
        }
        persist()
    }

    /** Every call and message kept for the report, newest first (for the Activity screen). */
    fun all(): List<Event> = synchronized(lock) { events.toList() }

    fun lastCall(): Event? = synchronized(lock) { events.firstOrNull { it.kind == "call" } }

    /** Short spoken summary of the last day: calls first, then messages. */
    fun report(context: Context? = null): String {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val logged = if (context != null) callLog(context) else emptyList()
        // The call log is the reliable source for calls; messages come from notifications.
        val stored = synchronized(lock) { events.filter { it.kind != "call" }.toList() }
        val recent = (logged + stored).distinctBy { it.who + it.at / 60000 }
            .filter { it.at >= cutoff }
        if (recent.isEmpty()) return "No calls or messages in the last 24 hours."
        val parts = mutableListOf<String>()
        // Three calls from the same person are one sentence, not three.
        recent.filter { it.kind == "call" }
            .groupBy { it.who.trim().ifBlank { "Unknown number" } }
            .entries.take(5)
            .forEach { (who, list) ->
                val missed = list.count { it.outcome == "missed" }
                val answered = list.count { it.outcome == "answered" }
                val declined = list.count { it.outcome == "declined" }
                val what = buildList {
                    if (missed > 0) add("you missed ${if (missed == 1) "it" else "$missed"}")
                    if (answered > 0) add("you answered ${if (answered == 1) "it" else "$answered"}")
                    if (declined > 0) add("you declined ${if (declined == 1) "it" else "$declined"}")
                }.joinToString(", ").ifBlank { "missed" }
                val times = if (list.size > 1) " called ${list.size} times" else " called"
                parts += "$who$times — $what"
            }
        val msgs = recent.filter { it.kind == "message" }
        if (msgs.isNotEmpty()) {
            parts += "${msgs.size} new message${if (msgs.size > 1) "s" else ""}: " +
                msgs.take(3).joinToString("; ") { "${it.who} — ${it.text.take(60)}" }
        }
        return parts.joinToString(". ") + "."
    }
}

/**
 * Reads notifications locally and answers incoming calls by voice. Nothing here talks to a
 * model or the network: it is the phone's own notification stream, contacts and TTS.
 */
class AnyaNotificationListener : NotificationListenerService() {

    private var speaker: Speaker? = null
    private var listener: VoiceListener? = null
    private var announcedFor: String = ""
    private var phoneStateListener: android.telephony.PhoneStateListener? = null
    private var answerReceiver: android.content.BroadcastReceiver? = null
    @Volatile
    private var ringingNow: Boolean = false

    /** True while Android has this notification listener bound (diagnostics only). */
    companion object {
        @Volatile
        var connected: Boolean = false
            private set
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        connected = false
        stopAnnouncing()
        cleanupCallAudio()
        com.anyaagent.app.core.CallAnnounceCoordinator.reset()
        super.onListenerDisconnected()
    }

    private fun resolveCaller(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        val digits = t.count { it.isDigit() }
        if (digits >= 4 && t.all { it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' }) {
            return com.anyaagent.app.agent.ContactResolver.resolveByNumber(this, t) ?: t
        }
        return t
    }

    /**
     * One ringing path for telephony and notification signals. The coordinator makes sure
     * only the first signal of a call announces, while a later signal can still improve
     * the caller label (number -> contact name).
     */
    private fun handleRinging(rawSignal: String) {
        if (!callAssistantOn() || com.anyaagent.app.core.CallGuard.inRealCall) return
        val resolved = resolveCaller(rawSignal)
        val fromCoordinator = com.anyaagent.app.core.CallAnnounceCoordinator.currentCaller()
        val label = resolved.ifBlank { fromCoordinator }.ifBlank { "Someone" }
        val first = com.anyaagent.app.core.CallAnnounceCoordinator.onRinging(label)
        ringingNow = true
        callAnswered = false
        val caller = com.anyaagent.app.core.CallAnnounceCoordinator.currentCaller().ifBlank { label }
        if (!first) {
            // Duplicate signal for the same call: keep the local label fresh, do not speak again.
            if (caller.isNotBlank()) announcedFor = caller
            return
        }
        announcedFor = caller
        com.anyaagent.app.core.CallGuard.ringing = true
        if (!com.anyaagent.app.core.CallGuard.inRealCall) com.anyaagent.app.core.CallGuard.active = true
        if (audioTakeoverOn()) {
            com.anyaagent.app.core.CallAudio.on(this)
            ringMuted = muteRing(true)
        } else {
            com.anyaagent.app.core.CallAudio.off(this)
        }
        RecentEvents.add(
            RecentEvents.Event("call", caller, "", System.currentTimeMillis(), "ringing")
        )
        announceCall(caller)
    }
    /** True only while this listener itself muted the ringtone, so it never unmutes a user's choice. */
    @Volatile
    private var ringMuted: Boolean = false
    @Volatile
    private var callAnswered: Boolean = false

    private fun callAssistantOn(): Boolean =
        runCatching { Prefs(applicationContext).callAssistantEnabled }.getOrDefault(false)

    private fun audioTakeoverOn(): Boolean =
        runCatching {
            val p = Prefs(applicationContext)
            p.callAssistantEnabled && p.callAudioTakeover
        }.getOrDefault(false)

    /** Lazily created: no TTS engine is bound while the call assistant is switched off. */
    private fun speaker(): Speaker? {
        if (!callAssistantOn()) return null
        return speaker ?: Speaker(this).also { speaker = it }
    }

    override fun onCreate() {
        super.onCreate()
        registerCallState()
        registerAnswerReceiver()
    }

    /**
     * Some phones do not post a notification for an incoming call, so the call state itself is
     * watched too. RINGING -> announce; IDLE -> the call ended.
     */
    @Suppress("DEPRECATION")
    private fun registerCallState() {
        runCatching {
            val tm = getSystemService(android.telephony.TelephonyManager::class.java) ?: return
            phoneStateListener = object : android.telephony.PhoneStateListener() {
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    // Track the real call state even when the call assistant is off: the
                    // live-call session uses this to answer a real call and go silent.
                    when (state) {
                        android.telephony.TelephonyManager.CALL_STATE_RINGING ->
                            com.anyaagent.app.core.CallGuard.setRinging()
                        android.telephony.TelephonyManager.CALL_STATE_OFFHOOK ->
                            com.anyaagent.app.core.CallGuard.setOffhook()
                        android.telephony.TelephonyManager.CALL_STATE_IDLE ->
                            com.anyaagent.app.core.CallGuard.setIdle()
                    }
                    if (!callAssistantOn()) {
                        // Call assistant is off: do not touch audio, the ringtone or RecentEvents
                        // from the telephony callback. Still protect an active live-call session.
                        ringingNow = state == android.telephony.TelephonyManager.CALL_STATE_RINGING
                        announcedFor = ""
                        callAnswered = false
                        if (state == android.telephony.TelephonyManager.CALL_STATE_IDLE) {
                            com.anyaagent.app.core.CallAnnounceCoordinator.onIdle()
                        } else if (state == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK) {
                            com.anyaagent.app.core.CallAnnounceCoordinator.onOffhook()
                        }
                        com.anyaagent.app.core.CallAudio.off(this@AnyaNotificationListener)
                        if (ringMuted) {
                            muteRing(false)
                            ringMuted = false
                        }
                        stopAnnouncing()
                        com.anyaagent.app.service.AgentForegroundService.callStop(this@AnyaNotificationListener)
                        if (state == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK &&
                            com.anyaagent.app.core.AppState.inCall.value
                        ) {
                            com.anyaagent.app.service.AgentForegroundService.onRealCallAnswered(
                                this@AnyaNotificationListener
                            )
                        } else if (state == android.telephony.TelephonyManager.CALL_STATE_IDLE) {
                            com.anyaagent.app.service.AgentForegroundService.onRealCallEnded(
                                this@AnyaNotificationListener
                            )
                        }
                        return
                    }
                    when (state) {
                        android.telephony.TelephonyManager.CALL_STATE_RINGING -> {
                            // phoneNumber is blank when READ_CALL_LOG is missing; the screening
                            // service may already have captured the number before the ring.
                            val who = phoneNumber?.takeIf { it.isNotBlank() }
                                ?: com.anyaagent.app.core.CallAnnounceCoordinator.currentCaller()
                                    .ifBlank { "Someone" }
                            handleRinging(who)
                        }
                        android.telephony.TelephonyManager.CALL_STATE_OFFHOOK -> {
                            // The call was answered (by the user on screen or by Anya).
                            ringingNow = false
                            com.anyaagent.app.core.CallAnnounceCoordinator.onOffhook(announcedFor)
                            if (announcedFor.isNotEmpty() && !callAnswered) {
                                callAnswered = true
                                RecentEvents.markCallOutcome("answered")
                            }
                            stopAnnouncing()
                            com.anyaagent.app.service.AgentForegroundService.callStop(this@AnyaNotificationListener)
                            // A real call answered during a live-call session: mute the call
                            // mic at once and stop the agent from listening.
                            if (com.anyaagent.app.core.AppState.inCall.value) {
                                com.anyaagent.app.service.AgentForegroundService.onRealCallAnswered(
                                    this@AnyaNotificationListener
                                )
                            }
                        }
                        android.telephony.TelephonyManager.CALL_STATE_IDLE -> {
                            ringingNow = false
                            com.anyaagent.app.core.CallAnnounceCoordinator.onIdle()
                            com.anyaagent.app.core.CallAudio.off(this@AnyaNotificationListener)
                            if (ringMuted) {
                                muteRing(false)
                                ringMuted = false
                            }
                            com.anyaagent.app.service.AgentForegroundService.callStop(this@AnyaNotificationListener)
                            stopAnnouncing()
                            com.anyaagent.app.service.AgentForegroundService.onRealCallEnded(
                                this@AnyaNotificationListener
                            )
                            if (announcedFor.isNotEmpty()) {
                                if (!callAnswered) RecentEvents.ringStopped()
                                announcedFor = ""
                            }
                            callAnswered = false
                        }
                    }
                }
            }
            tm.listen(phoneStateListener, android.telephony.PhoneStateListener.LISTEN_CALL_STATE)
        }
    }

    /** Answer / Decline buttons on the call notification, for when talking is not possible. */
    private fun registerAnswerReceiver() {
        runCatching {
            val filter = android.content.IntentFilter().apply {
                addAction("com.anyaagent.app.CALL_ANSWER")
                addAction("com.anyaagent.app.CALL_DECLINE")
            }
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                    if (!callAssistantOn()) return
                    when (intent?.action) {
                        "com.anyaagent.app.CALL_ANSWER" -> handleAnswer("answer")
                        "com.anyaagent.app.CALL_DECLINE" -> handleAnswer("decline")
                    }
                }
            }
            androidx.core.content.ContextCompat.registerReceiver(
                this, receiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            answerReceiver = receiver
        }
    }

    private fun showCallNotification(caller: String) {
        if (!callAssistantOn()) return
        runCatching {
            fun action(code: String): android.app.PendingIntent =
                android.app.PendingIntent.getBroadcast(
                    this,
                    code.hashCode(),
                    android.content.Intent(code).setPackage(packageName),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
            val n = androidx.core.app.NotificationCompat.Builder(this, "anya_calls")
                .setSmallIcon(R.drawable.ic_anya_face)
                .setContentTitle("$caller is calling")
                .setContentText("Answer or decline?")
                .setAutoCancel(true)
                .addAction(0, "Answer", action("com.anyaagent.app.CALL_ANSWER"))
                .addAction(0, "Decline", action("com.anyaagent.app.CALL_DECLINE"))
                .build()
            val nm = getSystemService(android.app.NotificationManager::class.java)
            runCatching {
                nm?.createNotificationChannel(
                    android.app.NotificationChannel(
                        "anya_calls", "Incoming calls", android.app.NotificationManager.IMPORTANCE_HIGH
                    )
                )
            }
            nm?.notify(2002, n)
        }
    }

    override fun onDestroy() {
        connected = false
        stopAnnouncing()
        com.anyaagent.app.core.CallAnnounceCoordinator.reset()
        com.anyaagent.app.core.CallGuard.setIdle()
        com.anyaagent.app.core.CallAudio.off(this)
        // Never leave the phone's ringtone muted if the listener is stopped mid-call.
        if (ringMuted) {
            muteRing(false)
            ringMuted = false
        }
        runCatching {
            getSystemService(android.app.NotificationManager::class.java)?.cancel(2002)
        }
        phoneStateListener?.let { psl ->
            runCatching {
                getSystemService(android.telephony.TelephonyManager::class.java)
                    ?.listen(psl, android.telephony.PhoneStateListener.LISTEN_NONE)
            }
        }
        phoneStateListener = null
        answerReceiver?.let { runCatching { unregisterReceiver(it) } }
        answerReceiver = null
        listener?.destroy()
        speaker?.shutdown()
        super.onDestroy()
    }

    private fun isCallPackage(pkg: String): Boolean =
        Regex("(^|\\.)(dialer|telecom|incallui|phone)(\\.|$)").containsMatchIn(pkg) ||
            pkg == "com.android.server.telecom" || pkg.contains("incallui")

    private fun isMessagePackage(pkg: String): Boolean =
        pkg.contains("whatsapp") || pkg.contains("telegram") ||
            pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("messenger") ||
            pkg == "com.android.mms" || pkg == "com.google.android.apps.messaging" ||
            pkg == "com.samsung.android.messaging" || pkg.endsWith(".sms")

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val n = sbn.notification ?: return
        // Ignore our own notifications (ongoing status, feedback and call prompts).
        if (sbn.packageName == packageName) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return

        RecentNotifications.add(RecentNotifications.Item(sbn.packageName, title, text, System.currentTimeMillis()))

        val pkg = sbn.packageName.lowercase()
        val isCall = n.category == Notification.CATEGORY_CALL || isCallPackage(pkg)
        val looksMissed = text.contains("missed", true) || title.contains("missed", true)

        if (isCall && looksMissed) {
            // Missed-call reporting is useful even with the call assistant off; announcing and
            // audio takeover are separate opt-ins.
            RecentEvents.add(RecentEvents.Event("call", title.ifBlank { text }, "", System.currentTimeMillis(), "missed"))
            return
        }
        // Only while it is actually ringing and the call assistant is on: after the call
        // ends Android posts another call notification, and asking "answer or reject?" then
        // is nonsense. With the assistant off, notifications are ignored for calls.
        if (isCall) {
            if (!callAssistantOn()) return
            val caller = title.ifBlank { text }.trim()
            if (caller.isBlank() || looksLikeActiveCall(caller, text)) return
            if (isRinging()) {
                handleRinging(caller)
            }
            return
        }
        val isMessage = isMessagePackage(pkg)
        if (isMessage && text.isNotBlank() && !text.contains("new message", true)) {
            val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            val isGroupConversation = runCatching {
                extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
            }.getOrDefault(false)
            // Groups, summary cards, call notifications and our own messages are never
            // recorded or auto-replied to.
            if (isGroupSummary || isGroupConversation) return
            if (n.category == Notification.CATEGORY_CALL) return
            if (text.equals(title, true)) return
            RecentEvents.add(RecentEvents.Event("message", title.ifBlank { "Unknown" }, text, System.currentTimeMillis(), ""))
            if (title.isNotBlank() && pkg.contains("whatsapp")) {
                com.anyaagent.app.core.AutoReply.onMessage(this, title, text, isGroup = false)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName?.lowercase().orEmpty()
        if (announcedFor.isNotEmpty() && isCallPackage(pkg)) {
            if (!ringingNow) {
                announcedFor = ""
                if (!callAnswered) RecentEvents.ringStopped()
                if (ringMuted) {
                    muteRing(false)
                    ringMuted = false
                }
                // If telephony never reported the answer/end (e.g. permission missing),
                // release the ringing state so the agent loop is not paused forever.
                val state = com.anyaagent.app.core.CallAnnounceCoordinator.currentState()
                if (state != com.anyaagent.app.core.CallAnnounceCoordinator.State.OFFHOOK) {
                    stopAnnouncing()
                    com.anyaagent.app.core.CallAnnounceCoordinator.onIdle()
                    com.anyaagent.app.core.CallGuard.setIdle()
                    cleanupCallAudio()
                }
            }
        }
    }

    /** Ongoing/outgoing call notifications must never be treated as a new incoming ring. */
    private fun looksLikeActiveCall(title: String, text: String): Boolean {
        val t = "$title $text".lowercase()
        return title.startsWith("calling", ignoreCase = true) ||
            title.startsWith("dialing", ignoreCase = true) ||
            listOf(
                "ongoing", "return to call", "tap to return", "on hold",
                "call ended", "ongoing call", "active call"
            ).any { t.contains(it) }
    }

    /**
     * Ringing detection without the old `!telecom.isInCall` bug: TelecomManager.isInCall()
     * is true while ringing, dialing and in a call, so it cannot exclude an active call.
     * Use the real telephony state when available, the coordinator (pre-ring/ring), and
     * only then a conservative fallback. Muted/silent phones still receive the
     * announcement when Call assistant is on — the user explicitly opted in.
     */
    private fun isRinging(): Boolean {
        if (com.anyaagent.app.core.CallAnnounceCoordinator.isRinging()) return true
        if (com.anyaagent.app.core.CallGuard.inRealCall) return false
        if (ringingNow) return true
        val canRead = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.READ_PHONE_STATE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val telephony = getSystemService(android.telephony.TelephonyManager::class.java)
        if (canRead) {
            val state = runCatching { telephony?.callState }.getOrNull()
            if (state == android.telephony.TelephonyManager.CALL_STATE_RINGING) return true
            if (state == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK) return false
            if (state == android.telephony.TelephonyManager.CALL_STATE_IDLE) return false
        }
        // No phone-state permission (or telephony unavailable): fall back carefully.
        val audio = getSystemService(AudioManager::class.java)
        val telecom = getSystemService(TelecomManager::class.java)
        val possibleCall = runCatching { telecom?.isInCall == true }.getOrDefault(false)
        val audioInCall = audio?.mode == AudioManager.MODE_IN_CALL
        return possibleCall && !audioInCall
    }

    /** Mutes/unmutes only the ring stream; returns true when the change was applied. */
    private fun muteRing(mute: Boolean): Boolean = runCatching {
        val audio = getSystemService(AudioManager::class.java) ?: return false
        if (mute) {
            if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT) return false
            audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
            true
        } else {
            audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0)
            true
        }
    }.getOrDefault(false)

    private var announceRunnable: Runnable? = null
    private var announceCount = 0
    /** One main-looper handler: the pending runnable must be removable via the same one. */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Speaks the caller, repeats while it is still ringing, and mutes the ringtone. */
    private fun announceCall(rawCaller: String) {
        if (!callAssistantOn()) return
        val caller = resolveCaller(rawCaller).ifBlank { "Someone" }
        if (!com.anyaagent.app.core.CallGuard.inRealCall) {
            com.anyaagent.app.core.CallGuard.ringing = true
            com.anyaagent.app.core.CallGuard.active = true
        }
        if (audioTakeoverOn()) {
            com.anyaagent.app.core.CallAudio.on(this)
            ringMuted = muteRing(true)
        }

        stopAnnouncing()
        announceCount = 0
        val runnable = object : Runnable {
            override fun run() {
                if (!callAssistantOn()) {
                    cleanupCallAudio()
                    return
                }
                if (!com.anyaagent.app.core.CallGuard.active) return
                // A call that cuts after one ring is a missed call: no speech. On a normal
                // ring announce quickly (1.2s) instead of waiting 2.6s and missing short rings.
                if (!stillRinging()) {
                    cleanupCallAudio()
                    return
                }
                // Safety net for phones where telephony IDLE never arrives without permission:
                // stop repeating forever and release the call guard.
                if (announceCount >= 6) {
                    cleanupCallAudio()
                    com.anyaagent.app.core.CallAnnounceCoordinator.onIdle()
                    com.anyaagent.app.core.CallGuard.setIdle()
                    return
                }
                announceCount++
                val liveCaller = com.anyaagent.app.core.CallAnnounceCoordinator.currentCaller()
                    .ifBlank { caller }
                if (announceCount == 1) {
                    speaker()?.speak("$liveCaller is calling. Tap Answer or Decline on the notification.")
                    showCallNotification(liveCaller)
                    // Voice answer needs the microphone and the separate audio-takeover opt-in
                    // (speakerphone route) so the mic can hear the other side. Offer it only
                    // when Anya's service is already running; otherwise the notification
                    // buttons are the way.
                    if (audioTakeoverOn() && com.anyaagent.app.service.AgentForegroundService.running) {
                        com.anyaagent.app.service.AgentForegroundService.callListen(
                            this@AnyaNotificationListener, liveCaller
                        )
                    }
                } else {
                    speaker()?.speak("$liveCaller is still calling. Tap Answer or Decline.")
                }
                if (audioTakeoverOn()) {
                    if (ringMuted) muteRing(true)
                } else {
                    cleanupCallAudio()
                }
                mainHandler.postDelayed(this, 5000L)
            }
        }
        announceRunnable = runnable
        // Brief wait: a ring that ends instantly is a missed call, a real ring announces fast.
        mainHandler.postDelayed(runnable, 1200L)
    }

    private fun cleanupCallAudio() {
        if (ringMuted) {
            muteRing(false)
            ringMuted = false
        }
        com.anyaagent.app.core.CallAudio.off(this)
    }

    private fun stopAnnouncing() {
        announceRunnable?.let { r ->
            mainHandler.removeCallbacks(r)
        }
        announceRunnable = null
    }

    private fun stillRinging(): Boolean =
        ringingNow || com.anyaagent.app.core.CallAnnounceCoordinator.isRinging()


    private fun handleAnswer(said: String) {
        if (!callAssistantOn()) return
        val sp = speaker()
        val appContext = applicationContext
        listener?.destroy()
        listener = null
        if (said.contains("kiska") || said.contains("kaun") || said.contains("who")) {
            sp?.speak("It is $announcedFor.")
            return
        }
        // Handle+verify off the main thread so the broadcast receiver never blocks.
        Thread {
            if (!callAssistantOn()) return@Thread
            val line = com.anyaagent.app.core.CallActions.handle(appContext, said)
            if (line != null) sp?.speak(line)
        }.start()
    }
}
