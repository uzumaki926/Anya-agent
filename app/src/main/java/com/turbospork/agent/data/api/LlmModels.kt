package com.turbospork.agent.data.api

/**
 * Supported Bring-Your-Own-Key (BYOK) AI providers optimized for free-tier usage.
 */
enum class LlmProviderType(
    val displayName: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val presetModels: List<String>,
    val keyHint: String
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultModel = "gemini-2.5-flash",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        presetModels = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-3-flash-preview"
        ),
        keyHint = "AIza..."
    ),
    GROQ(
        displayName = "Groq",
        defaultModel = "qwen/qwen3.8-27b",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        presetModels = listOf(
            "qwen/qwen3.8-27b",
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b"
        ),
        keyHint = "gsk_..."
    ),
    OPENAI_COMPAT(
        displayName = "OpenRouter / Custom HTTPS",
        defaultModel = "google/gemma-3-27b-it:free",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        presetModels = listOf(
            "google/gemma-3-27b-it:free",
            "openrouter/free",
            "qwen/qwen2.5-vl-32b-instruct:free"
        ),
        keyHint = "sk-or-..."
    )
}

data class ProviderConfig(
    val provider: LlmProviderType,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val maxRequestsPerMinute: Int = 8
)

enum class AgentActionType {
    TAP,
    LONG_PRESS,
    SWIPE,
    TYPE,
    PRESS_BACK,
    PRESS_HOME,
    OPEN_APP,
    SEARCH_GOOGLE,
    SPEAK,
    READ_NOTIFICATIONS,
    DONE
}

data class AgentAction(
    val thought: String,
    val action: AgentActionType,
    val x: Int? = null,
    val y: Int? = null,
    val endX: Int? = null,
    val endY: Int? = null,
    val text: String? = null,
    val packageName: String? = null,
    val speakMessage: String? = null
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
    val preferredLanguage: String = "en-IN"
)

sealed class LlmResult {
    data class Success(val rawResponse: String, val action: AgentAction) : LlmResult()
    data class RateLimited(val retryAfterSeconds: Long, val message: String) : LlmResult()
    data class Error(val code: Int, val message: String, val recoverable: Boolean = true) : LlmResult()
}
