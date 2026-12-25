package com.anyaagent.app.llm

import com.anyaagent.app.core.Prefs
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Request pacing. Free tiers limit three things at once — requests per minute,
 * tokens per minute and requests per day — so a burst of steps is exactly what
 * kills a task. This waits instead of hammering, and refuses early when the
 * day's allowance is already gone.
 *
 * Router calls can overlap (task loop + chit-chat), so these maps are thread-safe
 * (ConcurrentHashMap) and rate-limit waits never block other providers.
 */
class RateLimiter(private val prefs: Prefs) {

    // Thread-safe maps — router calls can overlap across coroutines.
    private val lastCallAt = ConcurrentHashMap<String, Long>()
    private val tokenWindow = ConcurrentHashMap<String, java.util.ArrayDeque<Pair<Long, Int>>>()

    /**
     * Blocks until this provider can take one more request of [tokens].
     * Throws [LlmException] with RATE_LIMIT when the daily cap is spent, so the
     * router can move on to the next provider instead of retrying.
     */
    suspend fun acquire(providerId: String, tokens: Int) {
        val config = ProviderConfigs.byId(providerId) ?: return

        val usedToday = prefs.requestCount(providerId, today())
        if (config.limits.rpd > 0 && usedToday >= config.limits.rpd) {
            throw LlmException(
                LlmFailure.RATE_LIMIT,
                "${config.label}: aaj ki ${config.limits.rpd} request khatam"
            )
        }

        // Requests per minute: keep a gap between calls.
        if (config.limits.rpm > 0) {
            val gap = 60_000L / config.limits.rpm
            while (true) {
                val now = System.currentTimeMillis()
                val last = lastCallAt[providerId] ?: 0L
                val wait = last + gap - now
                if (wait <= 0) break
                delay(wait)
            }
        }

        // Tokens per minute: wait until the oldest tokens fall out of the window.
        if (config.limits.tpm > 0) {
            val window = tokenWindow.getOrPut(providerId) { java.util.ArrayDeque() }
            while (true) {
                val wait = synchronized(window) {
                    trim(window)
                    if (window.sumOf { it.second } + tokens <= config.limits.tpm ||
                        window.isEmpty()
                    ) {
                        window.addLast(System.currentTimeMillis() to tokens)
                        0L
                    } else {
                        // Compute the wait under the lock, sleep outside it so a slow
                        // provider never blocks other providers.
                        (window.first().first + 60_000 - System.currentTimeMillis())
                            .coerceIn(1L, 20_000L)
                    }
                }
                if (wait <= 0L) break
                delay(wait)
            }
        }

        lastCallAt[providerId] = System.currentTimeMillis()
    }

    private fun trim(window: java.util.ArrayDeque<Pair<Long, Int>>) {
        val cutoff = System.currentTimeMillis() - 60_000
        while (window.isNotEmpty() && window.first().first < cutoff) {
            window.removeFirst()
        }
    }

    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
}
