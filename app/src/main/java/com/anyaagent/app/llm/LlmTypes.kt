package com.anyaagent.app.llm

/** One line of conversation sent to a model. */
data class LlmTurn(val fromUser: Boolean, val text: String)

/** A downscaled JPEG of the current screen, base64 encoded. */
data class LlmImage(val base64Jpeg: String)

/** [tokens] is the provider's reported total usage (prompt + completion), or 0 if unknown. */
data class LlmReply(
    val text: String,
    val model: String,
    val provider: String,
    val tokens: Int = 0
)

enum class LlmFailure { RATE_LIMIT, AUTH, MODEL_MISSING, SERVER, NETWORK, BAD_RESPONSE, NOT_CONFIGURED }

/**
 * Provider/router failure.
 *
 * [retryAfterMs] carries a provider-advertised wait (Retry-After header or a quota
 * reset hint) when one could be parsed, so cooldowns follow the provider's clock.
 * [localDaily] is true only for Anya's own local rpd hard-stop in [RateLimiter];
 * such an exception is not a provider failure and must not cool the provider down
 * or block failover.
 */
class LlmException(
    val failure: LlmFailure,
    message: String,
    val retryAfterMs: Long? = null,
    val localDaily: Boolean = false
) : Exception(message)

interface LlmProvider {
    val id: String
    val label: String
    val defaultModel: String

    fun hasKey(): Boolean

    /** Model IDs the account can actually call. Empty list when the call fails. */
    suspend fun listModels(): List<String>

    /**
     * One model turn. [json] asks the provider for a JSON-only reply (the agent
     * protocol); plain-text callers (chat, link summary, YES/NO decision) pass false
     * so the provider does not force `application/json` on a spoken answer.
     */
    suspend fun chat(
        model: String,
        system: String,
        turns: List<LlmTurn>,
        image: LlmImage?,
        json: Boolean = true
    ): LlmReply
}
