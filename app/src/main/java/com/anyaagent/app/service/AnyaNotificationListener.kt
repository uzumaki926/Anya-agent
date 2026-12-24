package com.anyaagent.app.service

import android.app.Notification
import android.content.Context
import android.provider.CallLog
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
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
 * Calls, missed calls and messages seen by Anya, kept in memory for the "report" command.
 * Nothing is written to disk and nothing leaves the phone.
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
        recent.filter { it.kind == "call" }.take(5).forEach { e ->
            val what = when (e.outcome) {
                "answered" -> "you answered"
                "declined" -> "you declined"
                "missed" -> "you missed it"
                else -> "missed"
            }
            parts += "${e.who} called — $what"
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

    override fun onCreate() {
        super.onCreate()
        speaker = Speaker(this)
    }

    override fun onDestroy() {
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
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (announcedFor.isNotEmpty()) {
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
        return ringing && telecom?.isInCall != true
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

    private fun announceCall(rawCaller: String) {
        // A number in the title becomes the contact's name when we know it.
        val caller = if (rawCaller.any { it.isDigit() } && rawCaller.count { it.isDigit() } >= 7) {
            com.anyaagent.app.agent.ContactResolver.resolveByNumber(this, rawCaller) ?: rawCaller
        } else rawCaller
        // The ringtone is silenced and Anya says it instead.
        muteRing(true)
        speaker?.speak("$caller is calling. Should I answer or decline?")
        listener?.destroy()
        listener = VoiceListener(
            context = this,
            onPartial = { },
            onFinal = { said, _ -> handleAnswer(said) },
            onError = { }
        )
        listener?.start()
    }

    private fun handleAnswer(said: String) {
        val t = said.lowercase()
        val answer = listOf("answer", "attend", "utha", "uthao", "haan", "ha", "le lo", "pick", "receive", "ji", "yes")
        val reject = listOf("reject", "kato", "kaat", "cut", "nahi", "na", "decline", "band", "no")
        val telecom = getSystemService(TelecomManager::class.java)
        when {
            reject.any { t.contains(it) } -> {
                runCatching { telecom?.endCall() }
                RecentEvents.markCallOutcome("declined")
                speaker?.speak("Call declined.")
            }
            answer.any { t.contains(it) } -> {
                val ok = runCatching { telecom?.acceptRingingCall() }.isSuccess
                RecentEvents.markCallOutcome(if (ok) "answered" else "missed")
                speaker?.speak(if (ok) "Answering the call." else "Could not answer the call — pick it up on screen.")
            }
            t.contains("kiska") || t.contains("kaun") || t.contains("who") -> {
                speaker?.speak("It is $announcedFor.")
            }
        }
        listener?.destroy()
        listener = null
    }
}

