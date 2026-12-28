package com.anyaagent.app.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray

/**
 * "Main Anya hoon, unki assistant…" — sent to the contacts the user picked, three minutes
 * after their message, and only in a 1-1 chat. Groups are never answered.
 */
object AutoReply {

    /** Three minutes: matches the user-facing text in Settings and the doc above. */
    const val DELAY_MS = 3 * 60 * 1000L

    const val TEXT =
        "Main Anya hoon, inki assistant. Boss abhi busy hain, thodi der me aapko reply karenge."

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences("anya_autoreply", Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = sp(context).getBoolean("on", false)

    /** Called when Anya sends a message herself: the user already answered. */
    fun noteUserReply(context: Context) {
        sp(context).edit().putLong("last_reply", System.currentTimeMillis()).apply()
    }

    private fun lastUserReply(context: Context): Long = sp(context).getLong("last_reply", 0L)

    fun setEnabled(context: Context, value: Boolean) {
        sp(context).edit().putBoolean("on", value).apply()
    }

    fun contacts(context: Context): List<String> {
        val raw = sp(context).getString("contacts", null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
    }

    fun add(context: Context, who: String) {
        val name = who.trim()
        if (name.isEmpty()) return
        val list = contacts(context).filterNot { it.equals(name, true) } + name
        sp(context).edit().putString("contacts", JSONArray(list).toString()).apply()
    }

    fun remove(context: Context, who: String) {
        val list = contacts(context).filterNot { it.equals(who.trim(), true) }
        sp(context).edit().putString("contacts", JSONArray(list).toString()).apply()
    }

    /** Fallback when the task cannot start from the background: one tap sends the reply. */
    private fun postAskNotification(context: Context, name: String, task: String) {
        runCatching {
            val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                android.app.NotificationChannel(
                    "anya_autoreply", "Auto reply", android.app.NotificationManager.IMPORTANCE_HIGH
                )
            )
            val pi = android.app.PendingIntent.getService(
                context,
                name.hashCode(),
                android.content.Intent(context, com.anyaagent.app.service.AgentForegroundService::class.java)
                    .setAction(com.anyaagent.app.service.AgentForegroundService.ACTION_RUN)
                    .putExtra(com.anyaagent.app.service.AgentForegroundService.EXTRA_TEXT, task),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = androidx.core.app.NotificationCompat.Builder(context, "anya_autoreply")
                .setSmallIcon(com.anyaagent.app.R.drawable.ic_anya_face)
                .setContentTitle("Reply to $name?")
                .setContentText(TEXT)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .addAction(0, "Send now", pi)
                .build()
            nm.notify(3000 + name.hashCode(), n)
        }
    }

    private val pending = HashSet<String>()

    private fun isBlockedByCall(): Boolean = CallGuard.active

    /**
     * Called for every incoming message notification. Schedules the reply only for a
     * picked contact, in a 1-1 chat, and only if auto reply is switched on.
     */
    fun onMessage(context: Context, sender: String, text: String, isGroup: Boolean = false) {
        if (!isEnabled(context)) return
        // A group summary or group chat is never answered.
        if (sender.isBlank() || text.isBlank() || isGroup) return
        if (isBlockedByCall()) return
        val name = contacts(context).firstOrNull { it.equals(sender.trim(), true) } ?: return
        // WhatsApp posts several notifications for one message: reply once.
        val key = sender.trim().lowercase() + "|" + text.trim().take(60)
        synchronized(pending) { if (!pending.add(key)) return }
        val at = System.currentTimeMillis()
        val task = "WhatsApp par $name ko message bhejo: $TEXT"
        Handler(Looper.getMainLooper()).postDelayed({
            synchronized(pending) { pending.remove(key) }
            if (!isEnabled(context)) return@postDelayed
            if (isBlockedByCall()) return@postDelayed
            // The person answered by themselves while the timer ran: no auto-reply.
            if (lastUserReply(context) > at) return@postDelayed
            // Android 12+ blocks starting a foreground service from the background. If the
            // service is already alive we can just hand it the task; otherwise one tap.
            val svc = com.anyaagent.app.service.AgentForegroundService
            val started = svc.running && runCatching { svc.run(context, task) }.isSuccess
            if (!started) postAskNotification(context, name, task)
        }, DELAY_MS)
    }
}
