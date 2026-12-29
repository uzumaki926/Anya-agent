package com.anyaagent.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import com.anyaagent.app.core.SessionLog
import com.anyaagent.app.llm.ModelRouter

/**
 * Single place where the long-lived helpers live, so activities and services
 * share one instance of each.
 */
class AnyaApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        secure = SecureStore(this)
        sessionLog = SessionLog(this)
        router = ModelRouter(prefs, secure)
        com.anyaagent.app.service.RecentEvents.init(this)
        com.anyaagent.app.core.AppCatalog.refresh(this)
        com.anyaagent.app.core.ReminderStore.rescheduleAll(this)
        createChannels()
    }

    private fun createChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_SERVICE,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_SERVICE = "anya_service"

        lateinit var instance: AnyaApp
            private set

        lateinit var prefs: Prefs
            private set

        lateinit var secure: SecureStore
            private set

        lateinit var sessionLog: SessionLog

        /** One router for the whole app: rate limits, cooldowns and model choice stay shared. */
        lateinit var router: ModelRouter
            private set
    }
}
