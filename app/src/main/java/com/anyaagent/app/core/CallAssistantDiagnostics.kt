package com.anyaagent.app.core

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * The setup checklist for Call assistant. Caller announcement depends on several Android
 * pieces that live in different settings pages; when one is missing the phone simply
 * stays silent. This lists exactly what is on and what still needs a tap.
 */
object CallAssistantDiagnostics {

    enum class Fix { NONE, SCREENING_ROLE, NOTIFICATION_ACCESS, PERMISSIONS, BATTERY }

    data class Check(
        val id: String,
        val label: String,
        val detail: String,
        val ok: Boolean,
        val fix: Fix
    )

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun screeningRoleHeld(context: Context): Boolean {
        // The call-screening role only exists from Android 10 (API 29).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val rm = runCatching {
            context.getSystemService(RoleManager::class.java)
        }.getOrNull() ?: return false
        return runCatching { rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) }.getOrDefault(false)
    }

    fun notificationAccessGranted(context: Context): Boolean {
        // API 27+ exact per-package check; older Android uses the secure setting list.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = runCatching {
                context.getSystemService(NotificationManager::class.java)
            }.getOrNull()
            if (nm != null) {
                val component = ComponentName(context, com.anyaagent.app.service.AnyaNotificationListener::class.java)
                runCatching { nm.isNotificationListenerAccessGranted(component) }
                    .getOrNull()
                    ?.let { return it }
            }
        }
        val enabled = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ).orEmpty()
        return enabled.split(':').any {
            it.contains(context.packageName) ||
                it.contains(com.anyaagent.app.service.AnyaNotificationListener::class.java.name)
        }
    }

    fun checks(context: Context): List<Check> {
        val prefs = runCatching { Prefs(context.applicationContext) }.getOrNull()
        val assistantOn = prefs?.callAssistantEnabled == true
        val sdk = Build.VERSION.SDK_INT
        return listOf(
            Check(
                id = "assistant",
                label = "Call assistant switch",
                detail = if (assistantOn) "On" else "Turn it on above",
                ok = assistantOn,
                fix = Fix.NONE
            ),
            Check(
                id = "screening",
                label = "Call screening role",
                detail = if (sdk >= Build.VERSION_CODES.Q) {
                    "Lets Anya see the caller's number before the phone rings."
                } else {
                    "Not needed on this Android version (Android 10+)."
                },
                ok = screeningRoleHeld(context),
                fix = if (sdk >= Build.VERSION_CODES.Q) Fix.SCREENING_ROLE else Fix.NONE
            ),
            Check(
                id = "notification_access",
                label = "Notification access",
                detail = "Required for the call watcher, announcements and Answer / Decline buttons.",
                ok = notificationAccessGranted(context),
                fix = Fix.NOTIFICATION_ACCESS
            ),
            Check(
                id = "phone_state",
                label = "Phone state",
                detail = "Detects ringing / answered / ended calls.",
                ok = granted(context, android.Manifest.permission.READ_PHONE_STATE),
                fix = Fix.PERMISSIONS
            ),
            Check(
                id = "answer_calls",
                label = "Answer calls",
                detail = "Allows voice \"answer\" / \"decline\" commands.",
                ok = granted(context, android.Manifest.permission.ANSWER_PHONE_CALLS),
                fix = Fix.PERMISSIONS
            ),
            Check(
                id = "contacts",
                label = "Contacts",
                detail = "Shows the contact name instead of the raw number.",
                ok = granted(context, android.Manifest.permission.READ_CONTACTS),
                fix = Fix.PERMISSIONS
            ),
            Check(
                id = "call_log",
                label = "Call log",
                detail = "Fills in the caller's number when the screening role is unavailable.",
                ok = granted(context, android.Manifest.permission.READ_CALL_LOG),
                fix = Fix.PERMISSIONS
            ),
            Check(
                id = "notifications",
                label = "Notifications",
                detail = "Answer / Decline card and the \"is calling\" notification.",
                ok = sdk < Build.VERSION_CODES.TIRAMISU ||
                    granted(context, android.Manifest.permission.POST_NOTIFICATIONS),
                fix = Fix.PERMISSIONS
            ),
            Check(
                id = "battery",
                label = "Battery optimisation off",
                detail = "Keeps the call watcher alive when the screen is off.",
                ok = runCatching {
                    val pm = context.getSystemService(PowerManager::class.java)
                    pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                }.getOrDefault(false),
                fix = Fix.BATTERY
            )
        )
    }

    /** True when the minimum set needed for an announcement is in place. */
    fun canAnnounce(context: Context): Boolean {
        val prefs = runCatching { Prefs(context.applicationContext) }.getOrNull()
        if (prefs?.callAssistantEnabled != true) return false
        return notificationAccessGranted(context) &&
            granted(context, android.Manifest.permission.READ_PHONE_STATE)
    }
}
