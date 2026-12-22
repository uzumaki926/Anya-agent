package com.turbospork.agent.data.api

/**
 * Thread-safe rolling 60-second TPM (tokens/min) and RPM (requests/min) budget tracker.
 * Enables proactive provider failover BEFORE hitting HTTP 429 and reports live session savings.
 */
class TokenBudgetTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class UsageSample(
        val timestampMs: Long,
        val totalTokens: Int,
        val cachedTokens: Int
    )

    data class ProviderBudget(
        val maxTpm: Int,
        val maxRpm: Int
    )

    data class ProviderUsageSnapshot(
        val tokensLastMin: Int,
        val requestsLastMin: Int,
        val maxTpm: Int,
        val maxRpm: Int
    ) {
        val utilizationPct: Int
            get() {
                val tPct = if (maxTpm > 0) (tokensLastMin * 100) / maxTpm else 0
                val rPct = if (maxRpm > 0) (requestsLastMin * 100) / maxRpm else 0
                return maxOf(tPct, rPct).coerceIn(0, 100)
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
    private var totalSessionTokens = 0
    private var totalSessionCachedTokens = 0
    private var totalSessionApiCalls = 0
    private var totalLocalCallsSaved = 0

    fun recordUsage(provider: LlmProviderType, usage: TokenUsage, fallbackEstimatedTokens: Int = 950) {
        val now = clockMs()
        val effectiveTokens = when {
            usage.totalTokens > 0 -> usage.totalTokens
            usage.promptTokens + usage.completionTokens > 0 -> usage.promptTokens + usage.completionTokens
            else -> fallbackEstimatedTokens.coerceAtLeast(1)
        }
        val effectiveCached = usage.cachedTokens.coerceIn(0, effectiveTokens)
        synchronized(lock) {
            val dq = buckets.getOrPut(provider) { ArrayDeque() }
            pruneLocked(dq, now)
            dq.addLast(UsageSample(now, effectiveTokens, effectiveCached))
            totalSessionTokens += effectiveTokens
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
     * Returns true when the provider is at or above [thresholdPct] (default 80%) of its
     * conservative rolling 60s TPM or RPM budget so ModelRouter can fail over proactively.
     */
    fun shouldProactivelySkip(
        provider: LlmProviderType,
        estimatedNextTokens: Int = 950,
        thresholdPct: Int = 80
    ): Boolean {
        val snap = snapshot(provider)
        val projectedTokens = snap.tokensLastMin + estimatedNextTokens.coerceAtLeast(0)
        val projectedRequests = snap.requestsLastMin + 1
        val tokenLimit = (snap.maxTpm * thresholdPct) / 100
        val reqLimit = (snap.maxRpm * thresholdPct) / 100
        return projectedTokens >= tokenLimit || projectedRequests > reqLimit
    }

    fun snapshot(provider: LlmProviderType): ProviderUsageSnapshot {
        val now = clockMs()
        val budget = defaultBudgetFor(provider)
        synchronized(lock) {
            val dq = buckets[provider]
            if (dq != null) pruneLocked(dq, now)
            val tokens = dq?.sumOf { it.totalTokens } ?: 0
            val reqs = dq?.size ?: 0
            return ProviderUsageSnapshot(
                tokensLastMin = tokens,
                requestsLastMin = reqs,
                maxTpm = budget.maxTpm,
                maxRpm = budget.maxRpm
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
         * Conservative free-tier 60s budgets used only for proactive failover ordering
         * (never blocks a single remaining configured provider from attempting a request).
         */
        fun defaultBudgetFor(provider: LlmProviderType): ProviderBudget {
            return when (provider) {
                LlmProviderType.GROQ -> ProviderBudget(maxTpm = 12_000, maxRpm = 28)
                LlmProviderType.GEMINI -> ProviderBudget(maxTpm = 120_000, maxRpm = 15)
                LlmProviderType.OPENROUTER -> ProviderBudget(maxTpm = 40_000, maxRpm = 18)
                LlmProviderType.MISTRAL -> ProviderBudget(maxTpm = 60_000, maxRpm = 20)
                LlmProviderType.CEREBRAS -> ProviderBudget(maxTpm = 60_000, maxRpm = 25)
                LlmProviderType.CUSTOM -> ProviderBudget(maxTpm = 60_000, maxRpm = 20)
            }
        }

        /**
         * Fast local token estimate (~3.6 chars/token + ~260 tokens for a 576px JPEG if attached).
         */
        fun estimateRequestTokens(request: AgentRequest): Int {
            val promptChars = LlmClient.SYSTEM_PROMPT.length +
                request.userCommand.length +
                request.sanitizedUiJson.length +
                (request.notificationsSummary?.length ?: 0) +
                (request.matchedAppsHint?.length ?: 0) +
                (request.recentContextHint?.length ?: 0) +
                request.history.sumOf { it.actionSummary.length + it.result.length + 8 }
            val textEst = (promptChars / 4).coerceAtLeast(180)
            val visionEst = if (!request.screenshotJpegBase64.isNullOrBlank()) 280 else 0
            return textEst + visionEst + 90
        }
    }
}
