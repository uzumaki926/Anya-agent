package com.anyaagent.app.llm

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Exponential backoff with jitter. Blind retry (turant dobara) free tier par
 * limit aur jaldi khatam karta hai, isliye har retry pehle se lamba hota hai
 * aur thoda random — taaki teen provider ek saath na takraayein.
 */
object Backoff {

    fun delayMs(attempt: Int, baseMs: Long = 800, maxMs: Long = 20_000): Long {
        val grown = baseMs * (1L shl attempt.coerceIn(0, 5))
        val capped = grown.coerceAtMost(maxMs)
        val jitter = Random.nextLong(0, (capped / 3).coerceAtLeast(1))
        return capped + jitter
    }

    /**
     * Runs [block], retrying server errors. A provider 429 is retried once only when the
     * caller has no other provider to fail over to ([retryRateLimit]); the delay follows
     * the provider's per-minute pacing so a transient limit can clear. The router's own
     * daily quota check runs before this, so an exhausted local daily cap is never retried.
     */
    suspend fun <T> withRetry(
        attempts: Int = 2,
        retryRateLimit: Boolean = false,
        rateLimitBaseMs: Long = 6_000,
        block: suspend (attempt: Int) -> T
    ): T {
        var lastError: LlmException? = null
        for (attempt in 0 until attempts) {
            try {
                return block(attempt)
            } catch (e: LlmException) {
                lastError = e
                val lastAttempt = attempt == attempts - 1
                val retryServer = e.failure == LlmFailure.SERVER && !lastAttempt
                val retryRate = retryRateLimit && e.failure == LlmFailure.RATE_LIMIT && !lastAttempt
                if (!retryServer && !retryRate) throw e
                delay(
                    if (retryRate) delayMs(attempt, baseMs = rateLimitBaseMs)
                    else delayMs(attempt)
                )
            }
        }
        throw lastError ?: LlmException(LlmFailure.SERVER, "Retry fail ho gaya")
    }
}
