package com.turbospork.agent.service.agent

import android.content.Context
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PersistedSessionRecord(
    val id: Long,
    val startedAtMs: Long,
    val goal: String,
    val status: String,
    val steps: Int,
    val totalTokens: Int,
    val cachedTokens: Int,
    val localCallsSaved: Int,
    val provider: String,
    val lastPackage: String,
    val errorSummary: String = ""
)

/**
 * Local-only redacted JSON session history (last 40 sessions) saved in app-private storage.
 * Enables debugging multi-step behavior and token efficiency without adb or any cloud upload.
 * Always passes text through SecretRedactor + PrivacySanitizer before hitting disk.
 */
class SessionLogStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    fun append(record: PersistedSessionRecord, knownSecrets: List<String> = emptyList()) {
        val safeGoal = redact(record.goal, knownSecrets).take(120)
        val safeErr = redact(record.errorSummary, knownSecrets).take(140)
        val safePkg = redact(record.lastPackage, knownSecrets).take(80)
        val obj = JSONObject()
            .put("id", record.id)
            .put("ts", record.startedAtMs)
            .put("goal", safeGoal)
            .put("status", record.status.take(24))
            .put("steps", record.steps)
            .put("tokens", record.totalTokens)
            .put("cached", record.cachedTokens)
            .put("saved", record.localCallsSaved)
            .put("provider", record.provider.take(32))
            .put("pkg", safePkg)
            .put("err", safeErr)

        synchronized(lock) {
            try {
                val arr = readArrayLocked()
                val next = JSONArray()
                next.put(obj)
                val keep = minOf(arr.length(), MAX_SESSIONS - 1)
                for (i in 0 until keep) {
                    next.put(arr.getJSONObject(i))
                }
                file.writeText(next.toString())
            } catch (_: Exception) {
            }
        }
    }

    fun loadRecent(limit: Int = MAX_SESSIONS): List<PersistedSessionRecord> {
        synchronized(lock) {
            return try {
                val arr = readArrayLocked()
                buildList {
                    for (i in 0 until minOf(arr.length(), limit)) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            PersistedSessionRecord(
                                id = o.optLong("id", 0L),
                                startedAtMs = o.optLong("ts", 0L),
                                goal = o.optString("goal", ""),
                                status = o.optString("status", ""),
                                steps = o.optInt("steps", 0),
                                totalTokens = o.optInt("tokens", 0),
                                cachedTokens = o.optInt("cached", 0),
                                localCallsSaved = o.optInt("saved", 0),
                                provider = o.optString("provider", ""),
                                lastPackage = o.optString("pkg", ""),
                                errorSummary = o.optString("err", "")
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun count(): Int = synchronized(lock) {
        try {
            readArrayLocked().length()
        } catch (_: Exception) {
            0
        }
    }

    fun clear() {
        synchronized(lock) {
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {
            }
        }
    }

    private fun readArrayLocked(): JSONArray {
        if (!file.exists()) return JSONArray()
        val raw = file.readText()
        if (raw.isBlank()) return JSONArray()
        return JSONArray(raw)
    }

    private fun redact(raw: String, knownSecrets: List<String>): String {
        val masked = PrivacySanitizer.sanitizeText(raw, maskCurrencyAmounts = true)
        return SecretRedactor.redact(masked, knownSecrets)
    }

    companion object {
        private const val FILE_NAME = "spork_sessions.json"
        private const val MAX_SESSIONS = 40
    }
}
