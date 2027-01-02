package com.anyaagent.app.llm

import com.anyaagent.app.core.Prefs
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Request pacing. Free tiers limit three things at once — requests per minute,
 * tokens per minute and requests per day — so a burst of steps is exactly what
 * kills a task. This waits instead of hammering, and refuses early when the
 * day's allowance is already gone.
 *
 * The local daily hard-stop (rpd) is now opt-in per provider and is OFF for
 * Gemini by product decision (Jan 2027): Google's own daily quota is the real
 * limit and is surfaced through 429 / Retry-After. When rpd is set, hitting it
 * throws a [LlmException] flagged `localDaily` so the router fails over without
 * treating it as a provider failure.
 */
class RateLimiter(private val prefs: Prefs) {

    // Router calls can overlap (task loop + chit-chat), so these maps must be thread-safe.
    private val lastCallAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tokenWindow = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Pair<Long, Int>>>()

    // One monitor per provider for the rpm slot reservation; computeIfAbsent is atomic
    // on ConcurrentHashMap, so two callers for the same provider share one lock.
    private val rpmLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /**
     * Reserves pacing for one REQUEST ATTEMPT to [providerId] costing [tokens] and
     * blocks until the per-minute slots allow it.
     *
     * Every call counts one attempt in the local ledger (after the daily gate), so
     * retries and model failover are counted too. Throws [LlmException] with
     * `localDaily = true` when the configured local rpd is spent; the router then
     * moves to the next provider without a provider cooldown.
     */
    suspend fun acquire(providerId: String, tokens: Int) {
        val config = ProviderConfigs.byId(providerId) ?: return

        val day = todayKey()
        // Check and count under one lock: two overlapping acquires must not both see
        // rpd - 1 and slip one request past the local daily cap.
        synchronized(prefs) {
            val usedToday = prefs.requestCount(providerId, day)
            if (config.limits.rpd > 0 && usedToday >= config.limits.rpd) {
                throw LlmException(
                    LlmFailure.RATE_LIMIT,
                    "${config.label}: today's ${config.limits.rpd} local request cap is used up — " +
                        "resets at UTC midnight (the provider's own quota may still have room)",
                    localDaily = true
                )
            }
            // Count the attempt at reservation time, exactly once per acquire call.
            prefs.bumpRequestCount(providerId, day)
        }

        // Requests per minute: atomically reserve the next slot. Two concurrent callers
        // must never both observe the same gap and pass, so the read-modify-write of the
        // scheduled slot happens under a per-provider lock; the actual sleep is outside it.
        if (config.limits.rpm > 0) {
            val gap = 60_000L / config.limits.rpm
            val lock = rpmLocks.computeIfAbsent(providerId) { Any() }
            val waitMs = synchronized(lock) {
                val now = System.currentTimeMillis()
                val slot = maxOf(now, (lastCallAt[providerId] ?: 0L) + gap)
                // Store the scheduled slot up front: the next caller spaces from it even
                // while this caller is still sleeping / waiting on tpm.
                lastCallAt[providerId] = slot
                slot - now
            }
            if (waitMs > 0L) delay(waitMs)
        }

        // Tokens per minute: wait until the oldest tokens fall out of the window.
        if (config.limits.tpm > 0) {
            val window = tokenWindow.computeIfAbsent(providerId) { ArrayDeque() }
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
    }

    private fun trim(window: ArrayDeque<Pair<Long, Int>>) {
        val cutoff = System.currentTimeMillis() - 60_000
        while (window.isNotEmpty() && window.first().first < cutoff) {
            window.removeFirst()
        }
    }

    companion object {
        /**
         * The single day key shared by the limiter's cap checks, attempt counters and
         * the router's usage ledger. UTC so the rollover does not depend on the phone's
         * timezone and every component agrees on "today".
         */
        fun todayKey(now: Date = Date()): String =
            SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(now)
    }
}
