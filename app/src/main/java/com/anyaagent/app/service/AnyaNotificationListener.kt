package com.anyaagent.app.service

import android.app.Notification
import android.media.AudioManager
import android.telecom.TelecomManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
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
        // Only while it is actually ringing: after the call ends Android posts another
        // call notification, and asking "answer or reject?" then is nonsense.
        if (isCall && isRinging() && title.isNotBlank() && title != announcedFor) {
            announcedFor = title
            announceCall(title)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (announcedFor.isNotEmpty()) {
            announcedFor = ""
            muteRing(false)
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
            audio.adjustStreamVolume(AudioManager.STREAM_RING,
                if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
        }
    }

    private fun announceCall(caller: String) {
        muteRing(true)
        speaker?.speak("$caller 's calling. Should I answer or reject?")
        listener?.destroy()
        listener = VoiceListener(
            context = this,
            onPartial = { },
            onFinal = { said, _ -> handleAnswer(said) },
            onError = { }
        )
        listener?.start()
    }

    private fun unmuteAndStop() {
        muteRing(false)
        listener?.destroy()
        listener = null
    }

    private fun handleAnswer(said: String) {
        val t = said.lowercase()
        val answer = listOf("answer", "attend", "utha", "uthao", "haan", "ha", "le lo", "pick", "receive", "ji")
        val reject = listOf("reject", "kato", "kaat", "cut", "nahi", "na", "decline", "band")
        val telecom = getSystemService(TelecomManager::class.java)
        when {
            reject.any { t.contains(it) } -> {
                runCatching { telecom?.endCall() }
                speaker?.speak("Call rejected.")
            }
            answer.any { t.contains(it) } -> {
                val ok = runCatching { telecom?.acceptRingingCall() }.isSuccess
                speaker?.speak(if (ok) "Answering the call." else "Could not answer the call — pick it up on screen.")
            }
            t.contains("kiska") || t.contains("kaun") -> {
                speaker?.speak("Screen par jo naam dikh raha hai wahi bola — $announcedFor")
            }
        }
        listener?.destroy()
        listener = null
    }
}
