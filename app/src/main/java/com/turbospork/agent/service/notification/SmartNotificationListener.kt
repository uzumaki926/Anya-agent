package com.turbospork.agent.service.notification

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.PrivacySanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CachedNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val sender: String,
    val sanitizedBody: String,
    val timestampMs: Long
)

/**
 * Local-only, strictly in-memory NotificationListenerService.
 * - Never writes notifications to disk
 * - Never sends notifications to any server automatically
 * - Respects STRICT_PRIVACY_MODE & Allow Reading Messages toggle
 * - Strips phone numbers, OTPs, UPI IDs, cards, Aadhaar, PAN, balances locally on ingest & read
 */
class SmartNotificationListener : NotificationListenerService() {

    private lateinit var keystoreManager: KeystoreManager

    override fun onCreate() {
        super.onCreate()
        keystoreManager = KeystoreManager(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (sbn.isOngoing) return

        // Always ignore banking, UPI, and password manager notifications (OTPs/financial alerts)
        if (AppBlocklist.isSensitiveFinancialPackage(pkg)) return

        val strict = keystoreManager.isStrictPrivacyMode()
        val allowMessages = keystoreManager.isAllowReadMessages()
        if (strict && !allowMessages && AppBlocklist.isMessagingPackage(pkg)) return
        if (!allowMessages) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val rawTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return
        val rawBody = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: return

        if (rawTitle.isBlank() && rawBody.isBlank()) return

        val (cleanSender, cleanBody) = PrivacySanitizer.sanitizeNotification(rawTitle, rawBody)
        val appLabel = resolveAppLabel(pkg)

        synchronized(cacheLock) {
            pruneExpiredLocked()
            // Deduplicate rapid updates for same notification key
            notificationCache.removeAll { it.key == sbn.key }
            notificationCache.addFirst(
                CachedNotification(
                    key = sbn.key,
                    packageName = pkg,
                    appLabel = appLabel,
                    sender = cleanSender,
                    sanitizedBody = cleanBody,
                    timestampMs = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis()
                )
            )
            while (notificationCache.size > MAX_CACHE_SIZE) {
                notificationCache.removeLast()
            }
            _cachedCount.value = notificationCache.size
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        synchronized(cacheLock) {
            notificationCache.removeAll { it.key == sbn.key }
            _cachedCount.value = notificationCache.size
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    companion object {
        private const val MAX_CACHE_SIZE = 40
        private const val MAX_AGE_MS = 6L * 60L * 60L * 1000L // 6 hours

        private val cacheLock = Any()
        private val notificationCache = ArrayDeque<CachedNotification>()

        private val _isConnected = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _cachedCount = MutableStateFlow(0)
        val cachedCountFlow: StateFlow<Int> = _cachedCount.asStateFlow()

        private fun pruneExpiredLocked() {
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            notificationCache.removeAll { it.timestampMs < cutoff }
        }

        fun clearCache() {
            synchronized(cacheLock) {
                notificationCache.clear()
                _cachedCount.value = 0
            }
        }

        fun getRecentSanitized(limit: Int = 8, filterSmsOnly: Boolean = false): List<CachedNotification> {
            return synchronized(cacheLock) {
                pruneExpiredLocked()
                notificationCache
                    .asSequence()
                    .filter { entry ->
                        if (!filterSmsOnly) true
                        else {
                            val pkg = entry.packageName.lowercase(Locale.ROOT)
                            pkg.contains("messaging") || pkg.contains("mms") ||
                                pkg.contains("sms") || pkg.contains("message")
                        }
                    }
                    .take(limit)
                    .map {
                        // Re-sanitize defensively on read
                        val (s, b) = PrivacySanitizer.sanitizeNotification(it.sender, it.sanitizedBody)
                        it.copy(sender = s, sanitizedBody = b)
                    }
                    .toList()
            }
        }

        fun formatForPrompt(limit: Int = 8, filterSmsOnly: Boolean = false): String {
            val items = getRecentSanitized(limit, filterSmsOnly)
            if (items.isEmpty()) return "No recent allowed notifications cached."
            val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            return items.joinToString("\n") { n ->
                "[${fmt.format(Date(n.timestampMs))}] ${n.appLabel} - ${n.sender}: ${n.sanitizedBody}"
            }
        }

        fun formatSpokenSummary(limit: Int = 5, filterSmsOnly: Boolean = false): String {
            val items = getRecentSanitized(limit, filterSmsOnly)
            if (items.isEmpty()) {
                return if (filterSmsOnly) {
                    "Koi recent SMS nahi mila."
                } else {
                    "Abhi koi naya message notification nahi aya hai."
                }
            }
            return items.joinToString(". ") { n ->
                val snippet = n.sanitizedBody.take(100)
                if (snippet.isNotBlank()) "${n.appLabel} par ${n.sender} ka message: $snippet"
                else "${n.appLabel} par ${n.sender} se notification"
            }
        }

        fun isNotificationAccessEnabled(context: Context): Boolean {
            if (_isConnected.value) return true
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, SmartNotificationListener::class.java).flattenToString()
            return flat.split(':').any { it.equals(target, ignoreCase = true) }
        }
    }
}
