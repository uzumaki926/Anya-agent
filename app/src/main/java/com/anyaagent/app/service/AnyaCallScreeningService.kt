package com.anyaagent.app.service

import android.telecom.Call
import android.telecom.CallScreeningService

/**
 * Set Anya as the phone's call screening app (Settings → Call assistant). With that role
 * she sees the incoming number without READ_CALL_LOG and can announce the caller herself,
 * the same way Rox does.
 */
class AnyaCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val number = callDetails.handle?.schemeSpecificPart.orEmpty()
        runCatching {
            com.anyaagent.app.service.RecentEvents.add(
                com.anyaagent.app.service.RecentEvents.Event(
                    "call", number.ifBlank { "Unknown" }, "", System.currentTimeMillis(), "ringing"
                )
            )
            com.anyaagent.app.core.CallGuard.active = true
        }
        // Do not block the call: Anya only observes and announces.
        respondToCall(callDetails, CallResponse.Builder().build())
    }
}
