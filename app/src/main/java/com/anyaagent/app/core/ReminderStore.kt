package com.anyaagent.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.anyaagent.app.service.ReminderReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * On-device reminder storage and AlarmManager scheduler. Works with both exact
 * alarms (when allowed) and
 * inexact `setAndAllowWhileIdle` fallback so it never crashes on Android 12+.
 */
object ReminderStore {

    data class Item(
        val id: String,
        val text: String,
        val whenMillis: Long,
        val repeat: String = "none"
    )

    private const val PREFS = "anya_reminders"
    private const val KEY = "items"
    private const val MAX = 100

    fun list(context: Context): List<Item> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "[]") ?: "[]"
        val out = mutableListOf<Item>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val text = o.optString("text").trim()
                val whenMs = o.optLong("whenMillis", 0L)
                val repeat = o.optString("repeat", "none").ifBlank { "none" }
                if (id.isNotEmpty() && text.isNotEmpty() && whenMs > 0L) {
                    out += Item(id, text, whenMs, repeat)
                }
            }
        }
        return out.sortedBy { it.whenMillis }
    }

    private fun save(context: Context, items: List<Item>) {
        val arr = JSONArray()
        items.sortedBy { it.whenMillis }.take(MAX).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("text", item.text)
                    .put("whenMillis", item.whenMillis)
                    .put("repeat", item.repeat)
            )
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun add(context: Context, text: String, whenMillis: Long, repeat: String = "none"): Item {
        val cleanText = text.trim().ifBlank { "Reminder" }
        val normRepeat = when (repeat.lowercase().trim()) {
            "daily", "weekly" -> repeat.lowercase().trim()
            else -> "none"
        }
        val item = Item(
            id = UUID.randomUUID().toString().take(12),
            text = cleanText,
            whenMillis = whenMillis,
            repeat = normRepeat
        )
        val next = (list(context) + item).sortedBy { it.whenMillis }.take(MAX)
        save(context, next)
        if (next.any { it.id == item.id }) scheduleAlarm(context, item)
        return item
    }

    fun cancel(context: Context, query: String): Int {
        val q = query.trim().lowercase()
        val current = list(context)
        val (toCancel, kept) = if (q == "all" || q == "sab") {
            current to emptyList()
        } else {
            current.partition {
                it.id.equals(q, true) || it.text.lowercase().contains(q)
            }
        }
        toCancel.forEach { cancelAlarm(context, it) }
        if (toCancel.isNotEmpty()) save(context, kept)
        return toCancel.size
    }

    fun onFired(context: Context, id: String): Item? {
        val current = list(context).toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val item = current[idx]
        if (item.repeat == "none") {
            current.removeAt(idx)
            save(context, current)
        } else {
            var nextMs = advanceRepeat(item.whenMillis, item.repeat)
            val now = System.currentTimeMillis()
            while (nextMs <= now) nextMs = advanceRepeat(nextMs, item.repeat)
            val updated = item.copy(whenMillis = nextMs)
            current[idx] = updated
            save(context, current)
            scheduleAlarm(context, updated)
        }
        return item
    }

    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        val kept = mutableListOf<Item>()
        var changed = false
        for (item in list(context)) {
            if (item.repeat == "none" && item.whenMillis < now - 60_000L) {
                changed = true
                continue
            }
            var adjusted = item
            if (item.repeat != "none" && item.whenMillis <= now) {
                var nextMs = item.whenMillis
                while (nextMs <= now) nextMs = advanceRepeat(nextMs, item.repeat)
                adjusted = item.copy(whenMillis = nextMs)
                changed = true
            }
            kept += adjusted
            scheduleAlarm(context, adjusted)
        }
        if (changed) save(context, kept)
    }

    fun formatTime(millis: Long): String = runCatching {
        SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(millis))
    }.getOrDefault(millis.toString())

    fun formatSummary(context: Context): String {
        val items = list(context)
        if (items.isEmpty()) return "No reminders set right now."
        return items.take(5).joinToString("; ") { "${it.text} (${formatTime(it.whenMillis)})" }
    }

    /**
     * Parses spoken relative or clock reminder times:
     *  - "in 15 minutes", "10 min baad", "2 ghante baad"
     *  - "at 6 pm", "kal subah 9 baje", "tomorrow 8:30 am"
     *  - ISO "2026-12-28T09:00"
     */
    fun parseTime(raw: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val t = raw.lowercase().trim()
        if (t.isEmpty()) return null

        // ISO timestamp e.g. 2026-12-28T09:30
        Regex("(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}:\\d{2})").find(t)?.let { m ->
            runCatching {
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                fmt.isLenient = false
                val parsed = fmt.parse("${m.groupValues[1]} ${m.groupValues[2]}")?.time
                if (parsed != null && parsed > nowMs) return parsed
            }
        }

        // Relative offsets: "in 10 minutes", "15 min baad", "1 hour", "2 ghante"
        val rel = Regex("(?:in\\s+)?(\\d{1,3})\\s*(minute|minutes|min|mins|minute baad|min baad|hour|hours|hr|hrs|ghante|ghanta|second|seconds|sec|secs)")
            .find(t)
        if (rel != null) {
            val amount = rel.groupValues[1].toLongOrNull() ?: return null
            val unit = rel.groupValues[2]
            val mult = when {
                unit.startsWith("hour") || unit.startsWith("hr") || unit.startsWith("ghant") -> 3_600_000L
                unit.startsWith("sec") -> 1_000L
                else -> 60_000L
            }
            return nowMs + (amount * mult).coerceAtLeast(5_000L)
        }

        // Clock time: "6:30 pm", "9 am", "7 baje", "kal subah 8 baje"
        var hour: Int? = null
        var minute = 0
        val colon = Regex("(\\d{1,2})[:.](\\d{2})\\s*(am|pm)?").find(t)
        if (colon != null) {
            hour = colon.groupValues[1].toIntOrNull()
            minute = colon.groupValues[2].toIntOrNull() ?: 0
        } else {
            val baje = Regex("(\\d{1,2})\\s*(?:baje|o'?clock)\\s*(\\d{1,2})?").find(t)
            if (baje != null) {
                hour = baje.groupValues[1].toIntOrNull()
                minute = baje.groupValues[2].toIntOrNull() ?: 0
            } else {
                val ampm = Regex("(\\d{1,2})\\s*(am|pm)\\b").find(t)
                if (ampm != null) {
                    hour = ampm.groupValues[1].toIntOrNull()
                }
            }
        }
        if (hour == null || minute !in 0..59) return null
        var h = hour
        val isPm = t.contains("pm") || t.contains("shaam") || t.contains("sham") || t.contains("raat")
        val isAm = t.contains("am") || t.contains("subah") || t.contains("morning")
        if (isPm && h in 1..11) h += 12
        if (isAm && h == 12) h = 0
        if (h !in 0..23) return null

        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val tomorrow = t.contains("tomorrow") || Regex("\\bkal\\b").containsMatchIn(t)
        if (tomorrow) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        } else if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun advanceRepeat(baseMillis: Long, repeat: String): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = baseMillis }
        if (repeat == "weekly") cal.add(Calendar.DAY_OF_YEAR, 7) else cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    private fun scheduleAlarm(context: Context, item: Item) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, item, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching {
            val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.whenMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.whenMillis, pi)
            }
        }.onFailure {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.whenMillis, pi) }
        }
    }

    private fun cancelAlarm(context: Context, item: Item) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, item, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
            ?: return
        runCatching {
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun pendingIntent(context: Context, item: Item, flags: Int): PendingIntent {
        val intent = Intent(context.applicationContext, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_REMINDER)
            .putExtra(ReminderReceiver.EXTRA_ID, item.id)
        return PendingIntent.getBroadcast(context.applicationContext, item.id.hashCode(), intent, flags)
    }
}
