package com.anyaagent.app.llm

import com.anyaagent.app.core.Prefs
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Request pacing. Free tiers limit three things at once — requests per minute,
 * tokens per minute and requests per day — so a burst of steps is exactly what
 * kills a task. This waits instead of hammering, and refuses early when the
 * day's allowance is already gone.
 */
class RateLimiter(private val prefs: Prefs) {

    // Router calls can overlap (task loop + chit-chat), so these maps must be thread-safe.
    private val lastCallAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tokenWindow = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Pair<Long, Int>>>()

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
                "${config.label}: today's ${config.limits.rpd} requests are used up — resets tomorrow"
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
            val window = tokenWindow.getOrPut(providerId) { ArrayDeque() }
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

    private fun trim(window: ArrayDeque<Pair<Long, Int>>) {
        val cutoff = System.currentTimeMillis() - 60_000
        while (window.isNotEmpty() && window.first().first < cutoff) {
            window.removeFirst()
        }
    }

    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
}
