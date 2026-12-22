package com.turbospork.agent.data.api

/**
 * Thread-safe rolling 60-second TPM (tokens/min) and RPM (requests/min) budget tracker.
 * Syncs with live `x-ratelimit-*` headers from Groq/OpenRouter/OpenAI-compat responses so
 * ModelRouter proactively shifts providers BEFORE hitting HTTP 429 on late-2026 free tiers.
 */
class TokenBudgetTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class UsageSample(
        val timestampMs: Long,
        val totalTokens: Int,
        val cachedTokens: Int
    )

    private data class LiveHeaderState(
        val remainingRequests: Int?,
        val remainingTokens: Int?,
        val resetAtMs: Long,
        val updatedAtMs: Long
    )

    data class ProviderBudget(
        val maxTpm: Int,
        val maxRpm: Int
    )

    data class ProviderUsageSnapshot(
        val tokensLastMin: Int,
        val requestsLastMin: Int,
        val maxTpm: Int,
        val maxRpm: Int,
        val liveRemainingRequests: Int? = null,
        val liveRemainingTokens: Int? = null
    ) {
        val utilizationPct: Int
            get() {
                val tPct = if (maxTpm > 0) (tokensLastMin * 100) / maxTpm else 0
                val rPct = if (maxRpm > 0) (requestsLastMin * 100) / maxRpm else 0
                val headerPct = when {
                    liveRemainingRequests != null && liveRemainingRequests <= 1 -> 95
                    liveRemainingTokens != null && liveRemainingTokens < 950 -> 95
                    else -> 0
                }
                return maxOf(tPct, rPct, headerPct).coerceIn(0, 100)
            }
    }

    data class SessionTotals(
        val totalTokens: Int,
        val cachedTokens: Int,
        val apiCalls: Int,
        val localCallsSaved: Int
    )

    private val lock = Any()
    private val buckets = mutableMapOf<LlmProviderType, ArrayDeque<UsageSample>>()
    private val liveHeaders = mutableMapOf<LlmProviderType, LiveHeaderState>()
    private var totalSessionTokens = 0
    private var totalSessionCachedTokens = 0
    private var totalSessionApiCalls = 0
    private var totalLocalCallsSaved = 0

    fun recordUsage(
        provider: LlmProviderType,
        usage: TokenUsage,
        fallbackEstimatedTokens: Int = 850,
        headers: RateLimitHeaders = RateLimitHeaders()
    ) {
        val now = clockMs()
        val rawTotal = when {
            usage.totalTokens > 0 -> usage.totalTokens
            usage.promptTokens + usage.completionTokens > 0 -> usage.promptTokens + usage.completionTokens
            else -> fallbackEstimatedTokens.coerceAtLeast(1)
        }
        val effectiveCached = usage.cachedTokens.coerceIn(0, rawTotal)
        // Cached input tokens do NOT count against Groq/OpenAI-compatible TPM caps
        val billedForWindow = (rawTotal - effectiveCached).coerceAtLeast(usage.completionTokens.coerceAtLeast(1))
        synchronized(lock) {
            val dq = buckets.getOrPut(provider) { ArrayDeque() }
            pruneLocked(dq, now)
            dq.addLast(UsageSample(now, billedForWindow, effectiveCached))
            if (headers.remainingRequests != null || headers.remainingTokens != null) {
                val resetMs = now + ((headers.resetSeconds ?: 60L).coerceIn(10L, 600L) * 1000L)
                liveHeaders[provider] = LiveHeaderState(
                    remainingRequests = headers.remainingRequests,
                    remainingTokens = headers.remainingTokens,
                    resetAtMs = resetMs,
                    updatedAtMs = now
                )
            }
            totalSessionTokens += rawTotal
            totalSessionCachedTokens += effectiveCached
            totalSessionApiCalls++
        }
    }

    fun recordLocalCallSaved(count: Int = 1) {
        if (count <= 0) return
        synchronized(lock) {
            totalLocalCallsSaved += count
        }
    }

    fun resetSessionTotals() {
        synchronized(lock) {
            totalSessionTokens = 0
            totalSessionCachedTokens = 0
            totalSessionApiCalls = 0
            totalLocalCallsSaved = 0
        }
    }

    /**
     * Returns true when live headers OR the rolling 60s window indicate the provider is at/above
     * [thresholdPct] (default 80%) of its real late-2026 free-tier TPM or RPM ceiling.
     */
    fun shouldProactivelySkip(
        provider: LlmProviderType,
        estimatedNextTokens: Int = 850,
        thresholdPct: Int = 80
    ): Boolean {
        val snap = snapshot(provider)
        if (snap.liveRemainingRequests != null && snap.liveRemainingRequests <= 1) {
            return true
        }
        if (snap.liveRemainingTokens != null && snap.liveRemainingTokens < estimatedNextTokens.coerceAtLeast(700)) {
            return true
        }
        val projectedTokens = snap.tokensLastMin + estimatedNextTokens.coerceAtLeast(0)
        val projectedRequests = snap.requestsLastMin + 1
        val tokenLimit = (snap.maxTpm * thresholdPct) / 100
        val reqLimit = ((snap.maxRpm * thresholdPct) / 100).coerceAtLeast(1)
        return projectedTokens >= tokenLimit || projectedRequests > reqLimit
    }

    fun snapshot(provider: LlmProviderType): ProviderUsageSnapshot {
        val now = clockMs()
        val budget = defaultBudgetFor(provider)
        synchronized(lock) {
            val dq = buckets[provider]
            if (dq != null) pruneLocked(dq, now)
            val hdr = liveHeaders[provider]?.takeIf { it.resetAtMs > now }
            if (hdr == null) liveHeaders.remove(provider)
            val tokens = dq?.sumOf { it.totalTokens } ?: 0
            val reqs = dq?.size ?: 0
            return ProviderUsageSnapshot(
                tokensLastMin = tokens,
                requestsLastMin = reqs,
                maxTpm = budget.maxTpm,
                maxRpm = budget.maxRpm,
                liveRemainingRequests = hdr?.remainingRequests,
                liveRemainingTokens = hdr?.remainingTokens
            )
        }
    }

    fun sessionTotals(): SessionTotals = synchronized(lock) {
        SessionTotals(
            totalTokens = totalSessionTokens,
            cachedTokens = totalSessionCachedTokens,
            apiCalls = totalSessionApiCalls,
            localCallsSaved = totalLocalCallsSaved
        )
    }

    private fun pruneLocked(dq: ArrayDeque<UsageSample>, nowMs: Long) {
        val cutoff = nowMs - WINDOW_MS
        while (dq.isNotEmpty() && dq.first().timestampMs < cutoff) {
            dq.removeFirst()
        }
    }

    companion object {
        private const val WINDOW_MS = 60_000L

        /**
         * Realistic December 2026 free-tier 60s ceilings (used ONLY for proactive failover
         * ordering — never blocks a sole remaining provider from attempting a request).
         */
        fun defaultBudgetFor(provider: LlmProviderType): ProviderBudget {
            return when (provider) {
                LlmProviderType.GROQ -> ProviderBudget(maxTpm = 8_000, maxRpm = 10)
                LlmProviderType.GEMINI -> ProviderBudget(maxTpm = 250_000, maxRpm = 5)
                LlmProviderType.OPENROUTER -> ProviderBudget(maxTpm = 30_000, maxRpm = 18)
                LlmProviderType.CEREBRAS -> ProviderBudget(maxTpm = 30_000, maxRpm = 5)
                LlmProviderType.MISTRAL -> ProviderBudget(maxTpm = 40_000, maxRpm = 20)
                LlmProviderType.CUSTOM -> ProviderBudget(maxTpm = 60_000, maxRpm = 20)
            }
        }

        fun estimateRequestTokens(request: AgentRequest): Int {
            val promptChars = LlmClient.SYSTEM_PROMPT.length +
                request.userCommand.length +
                request.sanitizedUiJson.length +
                (request.notificationsSummary?.length ?: 0) +
                (request.matchedAppsHint?.length ?: 0) +
                (request.recentContextHint?.length ?: 0) +
                request.history.sumOf { it.actionSummary.length + it.result.length + 6 }
            val textEst = (promptChars / 4).coerceAtLeast(160)
            val visionEst = if (!request.screenshotJpegBase64.isNullOrBlank()) 260 else 0
            return textEst + visionEst + 80
        }
    }
}
