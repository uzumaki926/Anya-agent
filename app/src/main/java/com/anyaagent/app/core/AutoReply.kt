package com.anyaagent.app.core

import android.content.Context
import com.anyaagent.app.service.AnyaNotificationListener

/** Handles incoming messages: WhatsApp, SMS, Telegram, etc. */
object AutoReply {

    /** Called when a new message notification arrives. */
    fun onMessage(context: Context, title: String, text: String, isGroup: Boolean) {
        // No auto-reply by default — Anya does not send messages without the user asking.
        // This hook exists for future use.
    }
}
