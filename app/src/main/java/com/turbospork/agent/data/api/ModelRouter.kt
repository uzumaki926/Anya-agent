package com.turbospork.agent.data.api

import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Abstraction over KeystoreManager so ModelRouter can be unit-tested on the JVM cleanly.
 */
interface ModelRouterStore {
    fun getProviderPriority(): List<LlmProviderType>
    fun getProviderConfig(provider: LlmProviderType): ProviderConfig
    fun hasApiKey(provider: LlmProviderType): Boolean
    fun isAutoSelectModel(provider: LlmProviderType): Boolean
    fun setModel(provider: LlmProviderType, model: String)
    fun getCachedModels(provider: LlmProviderType): List<DiscoveredModel>
    fun saveCachedModels(provider: LlmProviderType, models: List<DiscoveredModel>)
    fun isModelCacheFresh(provider: LlmProviderType): Boolean
}

class KeystoreModelRouterStore(private val ks: KeystoreManager) : ModelRouterStore {
    override fun getProviderPriority() = ks.getProviderPriority()
    override fun getProviderConfig(provider: LlmProviderType) = ks.getProviderConfig(provider)
    override fun hasApiKey(provider: LlmProviderType) = ks.hasApiKey(provider)
    override fun isAutoSelectModel(provider: LlmProviderType) = ks.isAutoSelectModel(provider)
    override fun setModel(provider: LlmProviderType, model: String) = ks.setModel(provider, model)
    override fun getCachedModels(provider: LlmProviderType) = ks.getCachedModels(provider)
    override fun saveCachedModels(provider: LlmProviderType, models: List<DiscoveredModel>) =
        ks.saveCachedModels(provider, models)
    override fun isModelCacheFresh(provider: LlmProviderType) = ks.isModelCacheFresh(provider)
}

/**
 * Dynamic Model Discovery & Cross-Provider Auto-Fallback Engine.
 *
 * - Queries each provider's live models endpoint and caches results locally with a TTL (6–24h)
 * - Scores & auto-selects the best active vision/multimodal & fast free-tier model
 * - Skips providers with missing/empty keys automatically (never crashes)
 * - On 404 (deprecated/unavailable): cools that model and tries the next ranked model immediately
 * - On 429 (quota/RPM/RPD): cools that model/provider with countdown & fails over mid-task
 * - On 401/403 (bad key): cools provider for 5 min and seamlessly jumps to next configured provider
 * - On 5xx/timeout (spike): cools model briefly and falls back immediately
 */
class ModelRouter(
    private val store: ModelRouterStore,
    private val providerExecutor: (LlmProviderType) -> LlmProvider = { LlmClient.providerFor(it) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    val tokenBudgetTracker: TokenBudgetTracker = TokenBudgetTracker(clockMs)
) {
    private data class CooldownInfo(
        val untilMs: Long,
        val state: ProviderHealthState,
        val reason: String
    )

    private val modelCooldowns = ConcurrentHashMap<String, CooldownInfo>()
    private val providerCooldowns = ConcurrentHashMap<LlmProviderType, CooldownInfo>()
    private val lastOkModel = ConcurrentHashMap<LlmProviderType, String>()

    private val _healthSnapshots = MutableStateFlow<List<ProviderHealthSnapshot>>(emptyList())
    val healthSnapshots: StateFlow<List<ProviderHealthSnapshot>> = _healthSnapshots.asStateFlow()

    private val _activeRouteLabel = MutableStateFlow("No API key configured")
    val activeRouteLabel: StateFlow<String> = _activeRouteLabel.asStateFlow()

    init {
        refreshHealthSnapshots()
    }

    /**
     * Fetches & caches models from the provider's API (respects TTL unless force = true).
     */
    suspend fun refreshModels(provider: LlmProviderType, force: Boolean = false): Result<List<DiscoveredModel>> {
        val config = store.getProviderConfig(provider)
        if (config.apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("No API key saved for ${provider.displayName}."))
        }
        val urlError = LlmClient.validateHttpsBaseUrl(config.baseUrl)
        if (urlError != null) {
            return Result.failure(IllegalArgumentException(urlError))
        }
        if (!force && store.isModelCacheFresh(provider)) {
            return Result.success(store.getCachedModels(provider))
        }

        val res = providerExecutor(provider).listModels(config)
        res.onSuccess { list ->
            if (list.isNotEmpty()) {
                store.saveCachedModels(provider, list)
                // Auto-update active model if user enabled auto-pick
                if (store.isAutoSelectModel(provider)) {
                    val best = list.firstOrNull { it.supportsVision } ?: list.first()
                    store.setModel(provider, best.id)
                }
                refreshHealthSnapshots()
            }
        }
        return res
    }

    /**
     * Discovers live active models for a provider, tests top ranked candidates in order,
     * clears any stale cooldown on success, and saves the best working model.
     */
    suspend fun testAndAutoPickModel(provider: LlmProviderType): Result<String> {
        val baseConfig = store.getProviderConfig(provider)
        if (baseConfig.apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter and save an API key for ${provider.displayName} first."))
        }
        val urlError = LlmClient.validateHttpsBaseUrl(baseConfig.baseUrl)
        if (urlError != null) {
            return Result.failure(IllegalArgumentException(urlError))
        }

        // Refresh models first (best effort — falls back to preset list if /models is unavailable)
        val discovered = refreshModels(provider, force = true).getOrNull().orEmpty()
        val candidates = buildCandidateModels(provider, baseConfig.model, requireVision = true, discoveredOverride = discovered)
            .take(5)

        val exec = providerExecutor(provider)
        var lastError = "No working model found for ${provider.shortName}."

        for (candidate in candidates) {
            val testConfig = baseConfig.copy(model = candidate.id)
            val testRes = exec.testConnection(testConfig)
            if (testRes.isSuccess) {
                store.setModel(provider, candidate.id)
                clearCooldownsFor(provider)
                lastOkModel[provider] = candidate.id
                refreshHealthSnapshots()
                val visionTag = if (candidate.supportsVision) "vision" else "text"
                return Result.success("Connected! Auto-picked ${candidate.id} ($visionTag) on ${provider.shortName}.")
            } else {
                lastError = SecretRedactor.redact(
                    testRes.exceptionOrNull()?.message.orEmpty(),
                    listOf(baseConfig.apiKey)
                )
            }
        }

        return Result.failure(Exception(lastError))
    }

    /**
     * Executes an agent step across the user's priority chain with automatic model & provider failover.
     */
    suspend fun executeWithFailover(
        request: AgentRequest,
        requireVision: Boolean,
        onRouteAttempt: (label: String) -> Unit = {}
    ): LlmResult {
        val now = clockMs()
        val configuredProviders = store.getProviderPriority().filter { store.hasApiKey(it) }
        if (configuredProviders.isEmpty()) {
            _activeRouteLabel.value = "No API key configured"
            refreshHealthSnapshots()
            return LlmResult.Error(
                code = 401,
                message = "No API key configured yet. Open API Settings and add a free Gemini, Groq, or OpenRouter key.",
                recoverable = false
            )
        }

        val allKnownKeys = configuredProviders.map { store.getProviderConfig(it).apiKey }
        val failures = mutableListOf<String>()
        var shortestCooldownSec = Long.MAX_VALUE
        var sawRateLimit = false
        val estimatedTokens = TokenBudgetTracker.estimateRequestTokens(request)

        // Proactive TPM/RPM load shedding: push >=80% saturated providers behind fresh ones
        // (never drops a provider completely if it is the only healthy option left!)
        val orderedProviders = if (configuredProviders.size > 1) {
            val fresh = configuredProviders.filterNot {
                tokenBudgetTracker.shouldProactivelySkip(it, estimatedTokens)
            }
            val hot = configuredProviders.filter {
                tokenBudgetTracker.shouldProactivelySkip(it, estimatedTokens)
            }
            fresh + hot
        } else {
            configuredProviders
        }

        for (provider in orderedProviders) {
            val pCool = providerCooldowns[provider]
            if (pCool != null && pCool.untilMs > now) {
                val rem = ((pCool.untilMs - now) + 999L) / 1000L
                shortestCooldownSec = minOf(shortestCooldownSec, rem)
                if (pCool.state == ProviderHealthState.COOLDOWN_429) sawRateLimit = true
                failures.add("${provider.shortName} (${pCool.state.shortLabel} ${rem}s)")
                continue
            } else if (pCool != null) {
                providerCooldowns.remove(provider)
            }

            val config = store.getProviderConfig(provider)
            val urlErr = LlmClient.validateHttpsBaseUrl(config.baseUrl)
            if (urlErr != null) {
                markProviderCooldown(provider, 300L, ProviderHealthState.COOLDOWN_ERROR, urlErr)
                failures.add("${provider.shortName} (invalid URL)")
                continue
            }

            // Refresh stale model cache lazily only when auto-select is enabled
            if (store.isAutoSelectModel(provider) && !store.isModelCacheFresh(provider)) {
                refreshModels(provider, force = false)
            }

            val candidates = buildCandidateModels(provider, config.model, requireVision)
            var providerRateLimitCount = 0
            var attemptedCount = 0

            for (model in candidates.take(4)) {
                val modelKey = "${provider.name}:${model.id}"
                val mCool = modelCooldowns[modelKey]
                if (mCool != null && mCool.untilMs > now) {
                    val rem = ((mCool.untilMs - now) + 999L) / 1000L
                    shortestCooldownSec = minOf(shortestCooldownSec, rem)
                    continue
                } else if (mCool != null) {
                    modelCooldowns.remove(modelKey)
                }

                attemptedCount++
                val label = "${provider.shortName} [${model.id}]"
                _activeRouteLabel.value = "Trying $label"
                onRouteAttempt(label)

                val attemptConfig = config.copy(model = model.id)
                val result = providerExecutor(provider).nextAction(attemptConfig, request)

                when (result) {
                    is LlmResult.Success -> {
                        lastOkModel[provider] = model.id
                        providerCooldowns.remove(provider)
                        tokenBudgetTracker.recordUsage(
                            provider = provider,
                            usage = result.usage,
                            fallbackEstimatedTokens = estimatedTokens,
                            headers = result.rateLimitHeaders
                        )
                        if (store.isAutoSelectModel(provider)) {
                            store.setModel(provider, model.id)
                        }
                        val snap = tokenBudgetTracker.snapshot(provider)
                        val pct = snap.utilizationPct
                        val remInfo = snap.liveRemainingRequests?.let { " · ${it}r left" }.orEmpty()
                        _activeRouteLabel.value = "${provider.shortName} [${model.id}] -> OK (${pct}%/m$remInfo)"
                        refreshHealthSnapshots()
                        return result.copy(usedProvider = provider, usedModel = model.id)
                    }
                    is LlmResult.ModelUnavailable -> {
                        // 404 / deprecated model: cool for 6 hours and immediately try next model!
                        markModelCooldown(modelKey, 6L * 3600L, ProviderHealthState.COOLDOWN_ERROR, result.message)
                        failures.add("${provider.shortName}/${model.id} 404")
                    }
                    is LlmResult.RateLimited -> {
                        sawRateLimit = true
                        providerRateLimitCount++
                        val coolSec = if (result.isDailyQuota) {
                            result.retryAfterSeconds.coerceIn(300L, 21_600L)
                        } else {
                            result.retryAfterSeconds.coerceIn(15L, 300L)
                        }
                        shortestCooldownSec = minOf(shortestCooldownSec, coolSec)
                        markModelCooldown(modelKey, coolSec, ProviderHealthState.COOLDOWN_429, result.message)
                        val tag = if (result.isDailyQuota) "RPD/TPD" else "429"
                        failures.add("${provider.shortName}/${model.id} $tag (${coolSec}s)")
                        // OpenRouter shares 1 global :free cap & counts failed calls! Bail immediately on any 429.
                        // Also bail immediately if the whole account hit daily cap on Groq/OpenRouter.
                        if (provider == LlmProviderType.OPENROUTER ||
                            (result.isDailyQuota && provider == LlmProviderType.GROQ) ||
                            providerRateLimitCount >= 2
                        ) {
                            markProviderCooldown(provider, coolSec, ProviderHealthState.COOLDOWN_429, result.message)
                            break
                        }
                    }
                    is LlmResult.AuthError -> {
                        // Bad/revoked key: cool whole provider for 5 min and immediately fail over!
                        markProviderCooldown(provider, 300L, ProviderHealthState.BAD_KEY, result.message)
                        failures.add("${provider.shortName} auth error")
                        break
                    }
                    is LlmResult.ServerSpike -> {
                        markModelCooldown(modelKey, 45L, ProviderHealthState.COOLDOWN_ERROR, result.message)
                        failures.add("${provider.shortName}/${model.id} spike")
                        if (attemptedCount >= 2) {
                            markProviderCooldown(provider, 45L, ProviderHealthState.COOLDOWN_ERROR, result.message)
                            break
                        }
                    }
                    is LlmResult.Error -> {
                        val safeErr = SecretRedactor.redact(result.message, allKnownKeys)
                        failures.add("${provider.shortName}/${model.id}: ${safeErr.take(40)}")
                        if (!result.recoverable) break
                    }
                }
            }
        }

        refreshHealthSnapshots()
        val summary = SecretRedactor.redact(failures.joinToString("; "), allKnownKeys)
        return if (sawRateLimit && shortestCooldownSec < Long.MAX_VALUE) {
            val isDaily = shortestCooldownSec >= 300L
            _activeRouteLabel.value = if (isDaily) {
                "All providers daily cap hit"
            } else {
                "All providers cooling (${shortestCooldownSec}s)"
            }
            LlmResult.RateLimited(
                retryAfterSeconds = shortestCooldownSec,
                message = "All configured providers hit quota/rate limits. Retry in ${shortestCooldownSec}s. ($summary)",
                isDailyQuota = isDaily
            )
        } else {
            _activeRouteLabel.value = "All providers failed"
            LlmResult.Error(
                code = 503,
                message = "Could not reach any configured AI provider: $summary",
                recoverable = true
            )
        }
    }

    fun clearCooldownsFor(provider: LlmProviderType) {
        providerCooldowns.remove(provider)
        val prefix = "${provider.name}:"
        modelCooldowns.keys.filter { it.startsWith(prefix) }.forEach { modelCooldowns.remove(it) }
        refreshHealthSnapshots()
    }

    fun clearAllCooldowns() {
        providerCooldowns.clear()
        modelCooldowns.clear()
        refreshHealthSnapshots()
    }

    fun refreshHealthSnapshots() {
        val now = clockMs()
        val priority = store.getProviderPriority()
        val list = priority.map { p ->
            if (!store.hasApiKey(p)) {
                return@map ProviderHealthSnapshot(
                    provider = p,
                    activeModel = store.getProviderConfig(p).model,
                    autoMode = store.isAutoSelectModel(p),
                    state = ProviderHealthState.NO_KEY
                )
            }
            val pCool = providerCooldowns[p]
            val activeModel = lastOkModel[p] ?: store.getProviderConfig(p).model
            if (pCool != null && pCool.untilMs > now) {
                ProviderHealthSnapshot(
                    provider = p,
                    activeModel = activeModel,
                    autoMode = store.isAutoSelectModel(p),
                    state = pCool.state,
                    cooldownUntilMs = pCool.untilMs,
                    lastError = pCool.reason
                )
            } else {
                val mCool = modelCooldowns["${p.name}:$activeModel"]
                if (mCool != null && mCool.untilMs > now) {
                    ProviderHealthSnapshot(
                        provider = p,
                        activeModel = activeModel,
                        autoMode = store.isAutoSelectModel(p),
                        state = mCool.state,
                        cooldownUntilMs = mCool.untilMs,
                        lastError = mCool.reason
                    )
                } else {
                    ProviderHealthSnapshot(
                        provider = p,
                        activeModel = activeModel,
                        autoMode = store.isAutoSelectModel(p),
                        state = if (lastOkModel.containsKey(p)) ProviderHealthState.OK else ProviderHealthState.READY
                    )
                }
            }
        }
        _healthSnapshots.value = list
    }

    private fun buildCandidateModels(
        provider: LlmProviderType,
        currentModel: String,
        requireVision: Boolean,
        discoveredOverride: List<DiscoveredModel>? = null
    ): List<DiscoveredModel> {
        val cached = discoveredOverride ?: store.getCachedModels(provider)
        val presets = provider.presetModels.map { id ->
            val v = inferVisionSupport(provider, id)
            DiscoveredModel(
                id = id,
                displayName = id,
                supportsVision = v,
                isFastTier = inferFastTier(id),
                score = scoreModel(provider, id, v, id.contains("free") || id.contains("flash")),
                provider = provider,
                isFreeHint = id.contains("free") || id.contains("flash")
            )
        }

        // Live discovered `cached` metadata must take precedence over static `presets`
        val merged = (presets + cached)
            .associateBy { it.id }
            .values
            .toMutableList()

        // Ensure explicitly chosen currentModel is always included
        if (currentModel.isNotBlank() && merged.none { it.id == currentModel }) {
            val v = inferVisionSupport(provider, currentModel)
            merged.add(
                DiscoveredModel(
                    id = currentModel,
                    displayName = currentModel,
                    supportsVision = v,
                    isFastTier = inferFastTier(currentModel),
                    score = scoreModel(provider, currentModel, v, false),
                    provider = provider
                )
            )
        }

        return merged.sortedWith(
            compareByDescending<DiscoveredModel> {
                if (!store.isAutoSelectModel(provider) && it.id == currentModel) 1 else 0
            }.thenByDescending {
                if (requireVision) (if (it.supportsVision) 1 else 0)
                else (if (it.isFastTier) 1 else 0)
            }.thenByDescending {
                if (!requireVision && provider == LlmProviderType.GROQ) {
                    // Prefer Groq prompt-cached gpt-oss models on text-only steps (cached input tokens are FREE vs TPM!)
                    val lower = it.id.lowercase()
                    when {
                        lower.contains("gpt-oss-20b") && !lower.contains("safeguard") -> 200
                        lower.contains("gpt-oss-120b") -> 185
                        else -> it.score
                    }
                } else {
                    it.score
                }
            }
        )
    }

    private fun markModelCooldown(key: String, seconds: Long, state: ProviderHealthState, reason: String) {
        modelCooldowns[key] = CooldownInfo(
            untilMs = clockMs() + seconds * 1000L,
            state = state,
            reason = SecretRedactor.redact(reason)
        )
    }

    private fun markProviderCooldown(provider: LlmProviderType, seconds: Long, state: ProviderHealthState, reason: String) {
        providerCooldowns[provider] = CooldownInfo(
            untilMs = clockMs() + seconds * 1000L,
            state = state,
            reason = SecretRedactor.redact(reason)
        )
    }

    companion object {
        fun inferVisionSupport(provider: LlmProviderType, modelId: String): Boolean {
            val lower = modelId.lowercase()
            return when (provider) {
                LlmProviderType.GEMINI -> !lower.contains("embedding") && !lower.contains("tts")
                LlmProviderType.GROQ -> lower.contains("qwen3.8") || lower.contains("vision") ||
                    lower.contains("vl") || lower.contains("scout") || lower.contains("maverick") ||
                    lower.contains("muse-spark")
                LlmProviderType.MISTRAL -> lower.contains("pixtral") || lower.contains("mistral-small-25") ||
                    lower.contains("mistral-medium")
                else -> lower.contains("vision") || lower.contains("-vl") ||
                    lower.contains("pixtral") || lower.contains("gemma-3") ||
                    lower.contains("gpt-4o") || lower.contains("claude-3") ||
                    lower.contains("gemini") || lower.contains("scout") ||
                    lower.contains("maverick") || lower.contains("qwen3.8")
            }
        }

        fun inferFastTier(modelId: String): Boolean {
            val lower = modelId.lowercase()
            return lower.contains("flash") || lower.contains("lite") ||
                lower.contains("mini") || lower.contains("nano") ||
                lower.contains("instant") || lower.contains("fast") ||
                lower.contains("8b") || lower.contains("scout") ||
                lower.contains("12b") || lower.contains("20b") ||
                lower.contains("27b")
        }

        /**
         * Dynamic heuristic scorer preferring active, fast, vision/multimodal, free-tier models
         * and strongly penalizing deprecated/retired or non-chat models.
         */
        fun scoreModel(
            provider: LlmProviderType,
            modelId: String,
            supportsVision: Boolean,
            isFreeHint: Boolean
        ): Int {
            val lower = modelId.lowercase()
            var score = 10

            // Strongly penalize deprecated / retired / non-agent / tiny-TPM models
            if (lower.contains("gemini-1.0") || lower.contains("gemini-1.5") ||
                lower.contains("gemini-2.0") || lower.contains("pro-vision") ||
                lower.contains("embedding") || lower.contains("whisper") ||
                lower.contains("tts") || lower.contains("imagen") ||
                lower.contains("safeguard") ||
                (provider == LlmProviderType.GROQ && (
                    lower.contains("llama-3.1") || lower.contains("llama-3.3") ||
                        lower.contains("llama-4") || lower.contains("qwen3-32b") ||
                        lower.contains("qwen3.6")
                    ))
            ) {
                return -100
            }

            if (supportsVision) score += 60
            if (isFreeHint || lower.endsWith(":free")) score += 35
            if (inferFastTier(lower)) score += 25

            // Prefer newest active flash-lite (higher free RPM & supports minimal thinking) over 5 RPM 2.5-flash
            when {
                lower.contains("gemini-3.5-flash-lite") -> score += 36
                lower.contains("gemini-3.1-flash-lite") -> score += 34
                lower.contains("gemini-2.5-flash-lite") -> score += 32
                lower.contains("gemini-2.5-flash") -> score += 22
                lower.contains("gemini-3-flash") -> score += 24
                lower.contains("qwen3.8") -> score += 28
                lower.contains("pixtral") -> score += 22
                lower.contains("gemma-3-27b") -> score += 24
                lower.contains("gpt-oss-20b") -> score += 26
                lower.contains("gpt-oss-120b") -> score += 22
                lower.contains("scout") -> score += 20
                lower.contains("openrouter/free") -> score += 20
            }

            // Mildly penalize heavy/expensive/preview models unless nothing better exists
            if (lower.contains("ultra") || lower.contains("opus") || lower.contains("405b")) score -= 25
            if (lower.contains("exp") || lower.contains("preview")) score -= 8
            if (lower.contains("thinking") || lower.contains("reasoning")) score -= 6

            return score
        }
    }
}
