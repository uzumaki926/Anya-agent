package com.anyaagent.app.llm

import kotlinx.coroutines.delay
import kotlin.random.Random

object Backoff {

    fun delayMs(attempt: Int, baseMs: Long = 800, maxMs: Long = 20_000): Long {
        val grown = baseMs * (1L shl attempt.coerceIn(0, 5))
        val capped = grown.coerceAtMost(maxMs)
        val jitter = Random.nextLong(0, (capped / 3).coerceAtLeast(1))
        return capped + jitter
    }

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
                val retryable = e.failure == LlmFailure.RATE_LIMIT || e.failure == LlmFailure.SERVER
                if (!retryable || attempt == attempts - 1) throw e
                delay(delayMs(attempt))
            }
        }
        throw lastError ?: LlmException(LlmFailure.SERVER, "Retry fail ho gaya")
    }
}
