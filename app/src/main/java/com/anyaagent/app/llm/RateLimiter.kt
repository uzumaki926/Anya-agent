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

    private val lastCallAt = mutableMapOf<String, Long>()
    private val tokenWindow = mutableMapOf<String, ArrayDeque<Pair<Long, Int>>>()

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
            val now = System.currentTimeMillis()
            val last = lastCallAt[providerId] ?: 0L
            val wait = last + gap - now
            if (wait > 0) delay(wait)
        }

        // Tokens per minute: wait until the oldest tokens fall out of the window.
        if (config.limits.tpm > 0) {
            val window = tokenWindow.getOrPut(providerId) { ArrayDeque() }
            trim(window)
            while (window.sumOf { it.second } + tokens > config.limits.tpm && window.isNotEmpty()) {
                val oldest = window.first().first
                val wait = oldest + 60_000 - System.currentTimeMillis()
                if (wait <= 0) {
                    trim(window)
                } else {
                    delay(wait.coerceAtMost(20_000))
                    trim(window)
                }
            }
            window.addLast(System.currentTimeMillis() to tokens)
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

