package com.turbospork.agent.data.api

/**
 * Supported Bring-Your-Own-Key (BYOK) AI providers with dynamic model discovery & failover.
 * Default priority order: GEMINI -> GROQ -> OPENROUTER -> MISTRAL -> CEREBRAS -> CUSTOM.
 */
enum class LlmProviderType(
    val displayName: String,
    val shortName: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val presetModels: List<String>,
    val keyHint: String
) {
    GEMINI(
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultModel = "gemini-2.5-flash-lite",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        presetModels = listOf(
            "gemini-2.5-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash",
            "gemini-3-flash-preview"
        ),
        keyHint = "AIza..."
    ),
    GROQ(
        displayName = "Groq",
        shortName = "Groq",
        defaultModel = "openai/gpt-oss-20b",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        presetModels = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "qwen/qwen3.8-27b"
        ),
        keyHint = "gsk_..."
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortName = "OpenRouter",
        defaultModel = "google/gemma-3-27b-it:free",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        presetModels = listOf(
            "google/gemma-3-27b-it:free",
            "openrouter/free",
            "qwen/qwen2.5-vl-32b-instruct:free"
        ),
        keyHint = "sk-or-..."
    ),
    MISTRAL(
        displayName = "Mistral AI",
        shortName = "Mistral",
        defaultModel = "pixtral-12b-2409",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        presetModels = listOf(
            "pixtral-12b-2409",
            "mistral-small-latest",
            "pixtral-large-latest"
        ),
        keyHint = "Mistral API key"
    ),
    CEREBRAS(
        displayName = "Cerebras",
        shortName = "Cerebras",
        defaultModel = "llama-4-scout-17b-16e-instruct",
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        presetModels = listOf(
            "llama-4-scout-17b-16e-instruct",
            "qwen-3-32b",
            "llama3.1-8b"
        ),
        keyHint = "csk-..."
    ),
    CUSTOM(
        displayName = "Custom OpenAI-Compatible HTTPS",
        shortName = "Custom",
        defaultModel = "gpt-4o-mini",
        defaultBaseUrl = "https://api.openai.com/v1",
        presetModels = listOf(
            "gpt-4o-mini",
            "google/gemma-3-27b-it:free"
        ),
        keyHint = "sk-..."
    )
}

data class ProviderConfig(
    val provider: LlmProviderType,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val maxRequestsPerMinute: Int = 8
)

data class DiscoveredModel(
    val id: String,
    val displayName: String,
    val supportsVision: Boolean,
    val isFastTier: Boolean,
    val score: Int,
    val provider: LlmProviderType,
    val isFreeHint: Boolean = false
)

enum class ProviderHealthState(val shortLabel: String) {
    OK("OK"),
    READY("Ready"),
    NO_KEY("No key"),
    COOLDOWN_429("429 cooldown"),
    BAD_KEY("Auth error"),
    COOLDOWN_ERROR("Cooldown")
}

data class ProviderHealthSnapshot(
    val provider: LlmProviderType,
    val activeModel: String,
    val autoMode: Boolean,
    val state: ProviderHealthState,
    val cooldownUntilMs: Long = 0L,
    val lastError: String? = null
) {
    fun remainingCooldownSec(nowMs: Long = System.currentTimeMillis()): Long {
        if (cooldownUntilMs <= nowMs) return 0L
        return ((cooldownUntilMs - nowMs) + 999L) / 1000L
    }

    fun formatCompact(nowMs: Long = System.currentTimeMillis()): String {
        val rem = remainingCooldownSec(nowMs)
        val autoTag = if (autoMode) " [auto]" else ""
        return when {
            state == ProviderHealthState.NO_KEY -> "${provider.shortName}: No key"
            rem > 0L -> "${provider.shortName} -> ${state.shortLabel} ${rem}s"
            else -> "${provider.shortName}$autoTag -> ${state.shortLabel}"
        }
    }
}

enum class AgentActionType {
    TAP,
    TAP_NODE,
    LONG_PRESS,
    LONG_PRESS_NODE,
    SWIPE,
    SCROLL,
    TYPE,
    IME_SEARCH,
    WAIT,
    PRESS_BACK,
    PRESS_HOME,
    OPEN_APP,
    OPEN_SETTINGS,
    SEARCH_GOOGLE,
    SEND_MESSAGE,
    READ_SCREEN,
    SPEAK,
    READ_NOTIFICATIONS,
    DONE
}

data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val cachedTokens: Int = 0,
    val thinkingTokens: Int = 0
)

data class RateLimitHeaders(
    val remainingRequests: Int? = null,
    val remainingTokens: Int? = null,
    val resetSeconds: Long? = null
)

data class AgentAction(
    val thought: String,
    val action: AgentActionType,
    val nodeIndex: Int? = null,
    val direction: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val endX: Int? = null,
    val endY: Int? = null,
    val text: String? = null,
    val packageName: String? = null,
    val speakMessage: String? = null,
    val submit: Boolean? = null,
    val waitMs: Long? = null,
    val subgoals: List<String> = emptyList(),
    val nextSteps: List<AgentAction> = emptyList()
)

data class StepMemory(
    val step: Int,
    val actionSummary: String,
    val result: String
)

data class AgentRequest(
    val userCommand: String,
    val sanitizedUiJson: String,
    val screenshotJpegBase64: String? = null,
    val screenWidth: Int,
    val screenHeight: Int,
    val currentPackage: String?,
    val isLocked: Boolean,
    val notificationsSummary: String? = null,
    val history: List<StepMemory> = emptyList(),
    val privacyBlockedReason: String? = null,
    val stepNumber: Int = 1,
    val maxSteps: Int = 12,
    val preferredLanguage: String = "en-IN",
    val activeGoal: String? = null,
    val subgoals: List<String> = emptyList(),
    val stagnationCount: Int = 0,
    val matchedAppsHint: String? = null,
    val recentContextHint: String? = null,
    val altTranscriptsHint: String? = null,
    val compactFormat: Boolean = true
)

sealed class LlmResult {
    data class Success(
        val rawResponse: String,
        val action: AgentAction,
        val usedProvider: LlmProviderType? = null,
        val usedModel: String? = null,
        val usage: TokenUsage = TokenUsage(),
        val rateLimitHeaders: RateLimitHeaders = RateLimitHeaders()
    ) : LlmResult()

    data class RateLimited(
        val retryAfterSeconds: Long,
        val message: String,
        val isDailyQuota: Boolean = false
    ) : LlmResult()
    data class AuthError(val code: Int, val message: String) : LlmResult()
    data class ModelUnavailable(val code: Int, val message: String) : LlmResult()
    data class ServerSpike(val code: Int, val message: String) : LlmResult()
    data class Error(val code: Int, val message: String, val recoverable: Boolean = true) : LlmResult()
}
