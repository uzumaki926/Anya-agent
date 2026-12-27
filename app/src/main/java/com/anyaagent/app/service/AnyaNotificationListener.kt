package com.anyaagent.app.service

import android.app.Notification
import android.content.Context
import android.provider.CallLog
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import com.anyaagent.app.R
import com.anyaagent.app.voice.Speaker
import com.anyaagent.app.voice.VoiceListener

/** Last few notifications, kept in memory only — nothing is written or sent anywhere. */
object RecentNotifications {
    data class Item(val pkg: String, val title: String, val text: String, val at: Long)
    private val items = ArrayDeque<Item>()
    fun add(item: Item) {
        items.addFirst(item)
        while (items.size > 30) items.removeLast()
    }
    fun all(): List<Item> = items.toList()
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

    private fun persist() {
        runCatching {
            val arr = org.json.JSONArray()
            events.forEach { e ->
                arr.put(
                    org.json.JSONObject()
                        .put("kind", e.kind).put("who", e.who).put("text", e.text)
                        .put("at", e.at).put("outcome", e.outcome)
                )
            }
            sp?.edit()?.putString("events", arr.toString())?.apply()
        }
    }

    fun add(event: Event) {
        events.addFirst(event)
        while (events.size > 40) events.removeLast()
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
        events.firstOrNull { it.kind == "call" && it.outcome == "ringing" }?.outcome = outcome
        persist()
    }

    fun ringStopped() {
        events.firstOrNull { it.kind == "call" && it.outcome == "ringing" }?.outcome = "missed"
        persist()
    }

    /** Every call and message kept for the report, newest first (for the Activity screen). */
    fun all(): List<Event> = events.toList()

    fun lastCall(): Event? = events.firstOrNull { it.kind == "call" }

    /** Short spoken summary of the last day: calls first, then messages. */
    fun report(context: Context? = null): String {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val logged = if (context != null) callLog(context) else emptyList()
        // The call log is the reliable source for calls; messages come from notifications.
        val recent = (logged + events.filter { it.kind != "call" }).distinctBy { it.who + it.at / 60000 }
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

    override fun onCreate() {
        super.onCreate()
        speaker = Speaker(this)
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
                    when (state) {
                        android.telephony.TelephonyManager.CALL_STATE_RINGING -> {
                            val who = phoneNumber?.takeIf { it.isNotBlank() } ?: "Someone"
                            ringingNow = true
                            if (who != announcedFor) {
                                announcedFor = who
                                com.anyaagent.app.core.CallGuard.active = true
                                com.anyaagent.app.core.CallAudio.on(this@AnyaNotificationListener)
                                muteRing(true)
                                RecentEvents.add(
                                    RecentEvents.Event("call", who, "", System.currentTimeMillis(), "ringing")
                                )
                                announceCall(who)
                            }
                        }
                        android.telephony.TelephonyManager.CALL_STATE_IDLE -> {
                            ringingNow = false
                            com.anyaagent.app.core.CallGuard.active = false
                            com.anyaagent.app.core.CallAudio.off(this@AnyaNotificationListener)
                            com.anyaagent.app.service.AgentForegroundService.callStop(this@AnyaNotificationListener)
                            stopAnnouncing()
                            if (announcedFor.isNotEmpty()) {
                                announcedFor = ""
                                RecentEvents.ringStopped()
                            }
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
        stopAnnouncing()
        com.anyaagent.app.core.CallGuard.active = false
        com.anyaagent.app.core.CallAudio.off(this)
        // Never leave the phone's ringtone muted if the listener is stopped mid-call.
        if (ringingNow || announcedFor.isNotEmpty()) muteRing(false)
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

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val n = sbn.notification ?: return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return

        RecentNotifications.add(RecentNotifications.Item(sbn.packageName, title, text, System.currentTimeMillis()))

        val pkg = sbn.packageName.lowercase()
        val isCall = n.category == Notification.CATEGORY_CALL ||
            pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("incallui") ||
            pkg.contains("phone")
        val looksMissed = text.contains("missed", true) || title.contains("missed", true)

        if (isCall && looksMissed) {
            RecentEvents.add(RecentEvents.Event("call", title.ifBlank { text }, "", System.currentTimeMillis(), "missed"))
            return
        }
        // Only while it is actually ringing: after the call ends Android posts another
        // call notification, and asking "answer or reject?" then is nonsense.
        if (isCall && isRinging() && title.isNotBlank() && title != announcedFor) {
            announcedFor = title
            RecentEvents.add(RecentEvents.Event("call", title, "", System.currentTimeMillis(), "ringing"))
            announceCall(title)
            return
        }
        if (!isCall) {
            val isMessage = pkg.contains("whatsapp") || pkg.contains("mms") || pkg.contains("messaging") ||
                pkg.contains("sms") || pkg.contains("telegram")
            if (isMessage && text.isNotBlank() && !text.contains("new message", true)) {
                RecentEvents.add(RecentEvents.Event("message", title.ifBlank { "Unknown" }, text, System.currentTimeMillis(), ""))
                val isGroup = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                com.anyaagent.app.core.AutoReply.onMessage(this, title, text, isGroup)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName?.lowercase().orEmpty()
        val callPkg = pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("incallui") || pkg.contains("phone")
        if (announcedFor.isNotEmpty() && callPkg) {
            announcedFor = ""
            RecentEvents.ringStopped()
            // The ring stays muted: Anya announces every call herself instead of the ringtone.
        }
    }

    private fun isRinging(): Boolean {
        val audio = getSystemService(AudioManager::class.java)
        val telecom = getSystemService(TelecomManager::class.java)
        val ringing = audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL ||
            audio?.ringerMode == AudioManager.RINGER_MODE_VIBRATE
        val canRead = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.READ_PHONE_STATE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val inCall = if (canRead) telecom?.isInCall == true else false
        return ringing && !inCall
    }

    private fun muteRing(mute: Boolean) {
        runCatching {
            val audio = getSystemService(AudioManager::class.java) ?: return
            audio.adjustStreamVolume(
                AudioManager.STREAM_RING,
                if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                0
            )
        }
    }

    private var announceRunnable: Runnable? = null
    private var announceCount = 0

    /** Speaks the caller, repeats while it is still ringing, and mutes the ringtone. */
    private fun announceCall(rawCaller: String) {
        val caller = if (rawCaller.any { it.isDigit() } && rawCaller.count { it.isDigit() } >= 7) {
            com.anyaagent.app.agent.ContactResolver.resolveByNumber(this, rawCaller) ?: rawCaller
        } else rawCaller
        com.anyaagent.app.core.CallGuard.active = true
        muteRing(true)

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        stopAnnouncing()
        announceCount = 0
        val runnable = object : Runnable {
            override fun run() {
                if (!com.anyaagent.app.core.CallGuard.active) return
                // A call that cuts after one or two rings is a missed call: no speech.
                if (announceCount == 0 && !stillRinging()) return
                announceCount++
                if (announceCount == 1) {
                    speaker?.speak("$caller is calling. Tap Answer or Decline on the notification.")
                    showCallNotification(caller)
                    // Voice answer needs the microphone, and Android 14+ only allows that
                    // while the app is in the foreground. Offer it only when Anya's service
                    // is already running; otherwise the notification buttons are the way.
                    if (com.anyaagent.app.service.AgentForegroundService.running) {
                        com.anyaagent.app.service.AgentForegroundService.callListen(
                            this@AnyaNotificationListener, caller
                        )
                    }
                } else {
                    speaker?.speak("$caller is still calling. Tap Answer or Decline.")
                }
                muteRing(true)
                handler.postDelayed(this, 5000L)
            }
        }
        announceRunnable = runnable
        // Wait a moment first: a single ring that ends at once is just a missed call.
        handler.postDelayed(runnable, 2600L)
    }

    private fun stopAnnouncing() {
        announceRunnable?.let { r ->
            android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacks(r)
        }
        announceRunnable = null
    }

    private fun stillRinging(): Boolean = ringingNow


    private fun handleAnswer(said: String) {
        val line = com.anyaagent.app.core.CallActions.handle(this, said)
        if (line != null) {
            speaker?.speak(line)
        } else if (said.contains("kiska") || said.contains("kaun") || said.contains("who")) {
            speaker?.speak("It is $announcedFor.")
        }
        listener?.destroy()
        listener = null
    }
}
