package com.anyaagent.app.service

import android.telecom.Call
import android.telecom.CallScreeningService
import com.anyaagent.app.core.Prefs

/**
 * Set Anya as the phone's call screening app (Settings → Call assistant). With that role
 * she sees the incoming number without READ_CALL_LOG and can announce the caller herself,
 * the same way Rox does.
 *
 * This service must always pass the call through untouched; when the user has not enabled
 * Call assistant it does nothing at all (no event log, no CallGuard flag).
 */
class AnyaCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val enabled = runCatching { Prefs(applicationContext).callAssistantEnabled }.getOrDefault(false)
        if (enabled) {
            val number = callDetails.handle?.schemeSpecificPart.orEmpty()
            runCatching {
                RecentEvents.add(
                    RecentEvents.Event(
                        "call", number.ifBlank { "Unknown" }, "", System.currentTimeMillis(), "ringing"
                    )
                )
                com.anyaagent.app.core.CallGuard.active = true
            }
        }
        // Do not block the call: Anya only observes and announces (and only when enabled).
        respondToCall(callDetails, CallResponse.Builder().build())
    }
}
