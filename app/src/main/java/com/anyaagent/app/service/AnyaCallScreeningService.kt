package com.anyaagent.app.service

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.anyaagent.app.core.CallAnnounceCoordinator
import com.anyaagent.app.core.Prefs

/**
 * Set Anya as the phone's call screening app (Settings → Call assistant). With that role
 * she sees the incoming number without READ_CALL_LOG and passes it to the coordinator
 * before the phone rings, so the notification/telephony channels already know the caller.
 *
 * This service must always pass the call through untouched; when the user has not enabled
 * Call assistant it does nothing at all (no event log, no CallGuard flag).
 */
class AnyaCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val enabled = runCatching { Prefs(applicationContext).callAssistantEnabled }.getOrDefault(false)
        if (enabled) {
            runCatching {
                val incoming = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                    callDetails.callDirection == Call.Details.DIRECTION_INCOMING
                if (incoming) {
                    val number = callDetails.handle?.schemeSpecificPart.orEmpty()
                    val fresh = CallAnnounceCoordinator.onPreRing(number)
                    // Without Notification access the listener cannot announce or log; keep
                    // the ringing event for the report screen anyway.
                    if (fresh && number.isNotBlank() && !AnyaNotificationListener.connected) {
                        RecentEvents.add(
                            RecentEvents.Event("call", number, "", System.currentTimeMillis(), "ringing")
                        )
                    }
                }
            }
        }
        // Do not block or delay the call: Anya only observes and announces (when enabled).
        respondToCall(callDetails, CallResponse.Builder().build())
    }
}
