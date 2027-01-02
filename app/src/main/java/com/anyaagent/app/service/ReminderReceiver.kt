package com.anyaagent.app.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.anyaagent.app.MainActivity
import com.anyaagent.app.R
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.ReminderStore

/** Fires scheduled on-device reminders and reschedules them on device reboot. */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                ReminderStore.rescheduleAll(context)
            ACTION_REMINDER -> {
                val id = intent.getStringExtra(EXTRA_ID) ?: return
                val item = ReminderStore.onFired(context, id) ?: return
                showNotification(context, item)
                AppState.addAnya("Reminder: ${item.text}")
            }
        }
    }

    private fun showNotification(context: Context, item: ReminderStore.Item) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Anya Reminders",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            val open = PendingIntent.getActivity(
                context,
                item.id.hashCode(),
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_anya_face)
                .setContentTitle("Anya Reminder")
                .setContentText(item.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(item.text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            nm.notify(4000 + (item.id.hashCode() and 0x7FFF), notification)
        }
    }

    companion object {
        const val ACTION_REMINDER = "com.anyaagent.app.REMINDER_TRIGGER"
        const val EXTRA_ID = "reminder_id"
        private const val CHANNEL_ID = "anya_reminders"
    }
}
