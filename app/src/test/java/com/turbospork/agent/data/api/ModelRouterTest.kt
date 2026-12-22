package com.turbospork.agent.data.api

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRouterTest {

    private class InMemoryStore(
        private val keys: Map<LlmProviderType, String>,
        private val priority: List<LlmProviderType> = LlmProviderType.entries
    ) : ModelRouterStore {
        private val models = mutableMapOf<LlmProviderType, String>()
        private val cache = mutableMapOf<LlmProviderType, List<DiscoveredModel>>()
        override fun getProviderPriority() = priority
        override fun getProviderConfig(provider: LlmProviderType) = ProviderConfig(
            provider = provider,
            apiKey = keys[provider].orEmpty(),
            model = models[provider] ?: provider.defaultModel,
            baseUrl = provider.defaultBaseUrl
        )
        override fun hasApiKey(provider: LlmProviderType) = !keys[provider].isNullOrBlank()
        override fun isAutoSelectModel(provider: LlmProviderType) = true
        override fun setModel(provider: LlmProviderType, model: String) { models[provider] = model }
        override fun getCachedModels(provider: LlmProviderType) = cache[provider].orEmpty()
        override fun saveCachedModels(provider: LlmProviderType, models: List<DiscoveredModel>) { cache[provider] = models }
        override fun isModelCacheFresh(provider: LlmProviderType) = cache.containsKey(provider)
    }

    private fun fakeRequest() = AgentRequest(
        userCommand = "Go home",
        sanitizedUiJson = "[]",
        screenWidth = 1080,
        screenHeight = 2400,
        currentPackage = "com.android.launcher",
        isLocked = false
    )

    @Test
    fun scoresVisionFlashModelsAboveDeprecated() {
        val good = ModelRouter.scoreModel(LlmProviderType.GEMINI, "gemini-3.1-flash-lite", supportsVision = true, isFreeHint = true)
        val deprecated = ModelRouter.scoreModel(LlmProviderType.GEMINI, "gemini-1.5-flash", supportsVision = true, isFreeHint = true)
        assertTrue(good > 100)
        assertTrue(deprecated < 0)
    }

    @Test
    fun skipsMissingGoogleKeyAndRoutesToGroq() = runTest {
        val store = InMemoryStore(mapOf(LlmProviderType.GROQ to "gsk_valid_key_12345"))
        val router = ModelRouter(
            store = store,
            providerExecutor = { provider ->
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        return LlmResult.Success(
                            rawResponse = "{}",
                            action = AgentAction("ok", AgentActionType.DONE, speakMessage = "Hi"),
                            usedProvider = provider,
                            usedModel = config.model
                        )
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )

        val result = router.executeWithFailover(fakeRequest(), requireVision = false)
        assertTrue(result is LlmResult.Success)
        assertEquals(LlmProviderType.GROQ, (result as LlmResult.Success).usedProvider)
    }

    @Test
    fun failsOverFromGemini429ToOpenRouterAndTracksCooldown() = runTest {
        var now = 1_000_000L
        val store = InMemoryStore(
            mapOf(
                LlmProviderType.GEMINI to "AIzaFakeKey1234567890",
                LlmProviderType.OPENROUTER to "sk-or-fake1234567890"
            )
        )
        val router = ModelRouter(
            store = store,
            clockMs = { now },
            providerExecutor = { provider ->
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        return if (provider == LlmProviderType.GEMINI) {
                            LlmResult.RateLimited(42, "Quota exceeded")
                        } else {
                            LlmResult.Success(
                                rawResponse = "{}",
                                action = AgentAction("ok", AgentActionType.DONE, speakMessage = "Done"),
                                usedProvider = provider,
                                usedModel = config.model
                            )
                        }
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )

        val result = router.executeWithFailover(fakeRequest(), requireVision = true)
        assertTrue(result is LlmResult.Success)
        assertEquals(LlmProviderType.OPENROUTER, (result as LlmResult.Success).usedProvider)

        val geminiHealth = router.healthSnapshots.value.first { it.provider == LlmProviderType.GEMINI }
        assertEquals(ProviderHealthState.COOLDOWN_429, geminiHealth.state)
        assertTrue(geminiHealth.remainingCooldownSec(now) in 40..42)
    }

    @Test
    fun triesNextModelOn404BeforeLeavingProvider() = runTest {
        val triedModels = mutableListOf<String>()
        val store = InMemoryStore(mapOf(LlmProviderType.GEMINI to "AIzaFakeKey1234567890"))
        store.saveCachedModels(
            LlmProviderType.GEMINI,
            listOf(
                DiscoveredModel("gemini-dead-model", "Dead", true, true, 200, LlmProviderType.GEMINI, true),
                DiscoveredModel("gemini-3.1-flash-lite", "Active", true, true, 195, LlmProviderType.GEMINI, true)
            )
        )

        val router = ModelRouter(
            store = store,
            providerExecutor = {
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        triedModels.add(config.model)
                        return if (config.model == "gemini-dead-model") {
                            LlmResult.ModelUnavailable(404, "Retired")
                        } else {
                            LlmResult.Success("{}", AgentAction("ok", AgentActionType.DONE, speakMessage = "OK"))
                        }
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )

        val res = router.executeWithFailover(fakeRequest(), requireVision = true)
        assertTrue(res is LlmResult.Success)
        assertEquals(listOf("gemini-dead-model", "gemini-3.1-flash-lite"), triedModels)
    }

    @Test
    fun proactivelyShiftsAwayFromProviderAt80PercentTokenBudget() = runTest {
        val now = 2_000_000L
        val store = InMemoryStore(
            keys = mapOf(
                LlmProviderType.GROQ to "gsk_valid_key_12345",
                LlmProviderType.GEMINI to "AIzaFakeKey1234567890"
            ),
            priority = listOf(LlmProviderType.GROQ, LlmProviderType.GEMINI)
        )
        val tracker = TokenBudgetTracker(clockMs = { now })
        // Groq Dec 2026 free budget is 8,000 TPM -> 6,200 billed + ~900 est > 6,400 (80% threshold!)
        tracker.recordUsage(
            LlmProviderType.GROQ,
            TokenUsage(promptTokens = 7000, completionTokens = 400, totalTokens = 7400, cachedTokens = 1200)
        )

        val router = ModelRouter(
            store = store,
            clockMs = { now },
            tokenBudgetTracker = tracker,
            providerExecutor = { provider ->
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        return LlmResult.Success(
                            rawResponse = "{}",
                            action = AgentAction("ok", AgentActionType.DONE, speakMessage = "OK"),
                            usedProvider = provider,
                            usedModel = config.model,
                            usage = TokenUsage(promptTokens = 520, completionTokens = 60, totalTokens = 580, cachedTokens = 300)
                        )
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )

        val res = router.executeWithFailover(fakeRequest(), requireVision = false)
        assertTrue(res is LlmResult.Success)
        assertEquals(LlmProviderType.GEMINI, (res as LlmResult.Success).usedProvider)
        assertEquals(7980, tracker.sessionTotals().totalTokens)
        assertEquals(1500, tracker.sessionTotals().cachedTokens)
    }

    @Test
    fun groqPrefersCachedGptOss20bForTextAndSkipsOnLiveHeaderExhaustion() = runTest {
        val now = 3_000_000L
        val tried = mutableListOf<String>()
        val store = InMemoryStore(
            keys = mapOf(
                LlmProviderType.GROQ to "gsk_valid_key_12345",
                LlmProviderType.GEMINI to "AIzaFakeKey1234567890"
            ),
            priority = listOf(LlmProviderType.GROQ, LlmProviderType.GEMINI)
        )
        store.saveCachedModels(
            LlmProviderType.GROQ,
            listOf(
                DiscoveredModel("qwen/qwen3.8-27b", "Qwen", true, true, 148, LlmProviderType.GROQ, true),
                DiscoveredModel("openai/gpt-oss-20b", "GPT-OSS-20B", false, true, 86, LlmProviderType.GROQ, true)
            )
        )
        val tracker = TokenBudgetTracker(clockMs = { now })
        val router = ModelRouter(
            store = store,
            clockMs = { now },
            tokenBudgetTracker = tracker,
            providerExecutor = { provider ->
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        tried.add("${provider.name}:${config.model}")
                        return LlmResult.Success(
                            rawResponse = "{}",
                            action = AgentAction("ok", AgentActionType.DONE, speakMessage = "OK"),
                            usedProvider = provider,
                            usedModel = config.model,
                            rateLimitHeaders = if (provider == LlmProviderType.GROQ) {
                                RateLimitHeaders(remainingRequests = 1, remainingTokens = 500, resetSeconds = 45)
                            } else RateLimitHeaders()
                        )
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )

        val first = router.executeWithFailover(fakeRequest(), requireVision = false)
        assertTrue(first is LlmResult.Success)
        assertEquals("openai/gpt-oss-20b", (first as LlmResult.Success).usedModel)

        // Second request must proactively skip Groq because live header said 1 request / 500 tokens left!
        val second = router.executeWithFailover(fakeRequest(), requireVision = false)
        assertTrue(second is LlmResult.Success)
        assertEquals(LlmProviderType.GEMINI, (second as LlmResult.Success).usedProvider)
    }

    @Test
    fun openRouterBailsOnFirst429AndPreservesDailyCooldown() = runTest {
        val now = 4_000_000L
        var openRouterCalls = 0
        val store = InMemoryStore(
            keys = mapOf(LlmProviderType.OPENROUTER to "sk-or-fake1234567890"),
            priority = listOf(LlmProviderType.OPENROUTER)
        )
        store.saveCachedModels(
            LlmProviderType.OPENROUTER,
            listOf(
                DiscoveredModel("m1:free", "M1", false, true, 120, LlmProviderType.OPENROUTER, true),
                DiscoveredModel("m2:free", "M2", false, true, 115, LlmProviderType.OPENROUTER, true)
            )
        )
        val router = ModelRouter(
            store = store,
            clockMs = { now },
            providerExecutor = {
                object : LlmProvider {
                    override suspend fun nextAction(config: ProviderConfig, request: AgentRequest): LlmResult {
                        openRouterCalls++
                        return LlmResult.RateLimited(21_600L, "Daily quota reached", isDailyQuota = true)
                    }
                    override suspend fun listModels(config: ProviderConfig) = Result.success(emptyList<DiscoveredModel>())
                    override suspend fun testConnection(config: ProviderConfig) = Result.success("OK")
                }
            }
        )
        val res = router.executeWithFailover(fakeRequest(), requireVision = false)
        assertTrue(res is LlmResult.RateLimited)
        assertEquals(1, openRouterCalls)
        val orHealth = router.healthSnapshots.value.first { it.provider == LlmProviderType.OPENROUTER }
        assertTrue(orHealth.remainingCooldownSec(now) > 3600L)
    }
}
