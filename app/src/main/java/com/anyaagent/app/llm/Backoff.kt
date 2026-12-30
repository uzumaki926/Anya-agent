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
     * Runs [block], retrying only on server errors. A rate-limit (429) hit is never
     * retried on the same model: that would send a duplicate request and burn free-tier
     * quota faster. The router moves to the next provider instead.
     */
    suspend fun <T> withRetry(
        attempts: Int = 2,
        block: suspend (attempt: Int) -> T
    ): T {
        var lastError: LlmException? = null
        for (attempt in 0 until attempts) {
            try {
                return block(attempt)
            } catch (e: LlmException) {
                lastError = e
                if (e.failure != LlmFailure.SERVER || attempt == attempts - 1) throw e
                delay(delayMs(attempt))
            }
        }
        throw lastError ?: LlmException(LlmFailure.SERVER, "Retry fail ho gaya")
    }
}
