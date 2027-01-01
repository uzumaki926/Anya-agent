package com.anyaagent.app.llm

import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Tries the providers in the order the user chose and moves to the next one when
 * a free-tier limit, a bad key or a server error comes back.
 */
class ModelRouter(
    private val prefs: Prefs,
    private val secure: SecureStore
) {

    private val client = GeminiProvider.defaultClient()
    private val cooldownUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Consecutive failures per provider: three in a row opens the circuit for five minutes. */
    private val failStreak = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Model list per provider, fetched once from /models and kept for the session. */
    private val modelCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun noteFailure(id: String, base: Long) {
        val streak = (failStreak[id] ?: 0) + 1
        failStreak[id] = streak
        val escalated = if (streak >= 3) 5 * 60_000L else base
        // Never let streak escalation shorten an explicit provider Retry-After/quota hint.
        val wait = maxOf(base, escalated)
        cooldownUntil[id] = System.currentTimeMillis() + wait
    }

    /** Shared pacing/attempt counter; exposed so the lightweight chat engine uses the same slot. */
    internal val limiter = RateLimiter(prefs)

    /**
     * The model id to use for [providerId]: the user's saved override when present,
     * otherwise the built-in default. Shared by the router and the direct chat client.
     */
    fun resolveModel(providerId: String): String =
        prefs.model(providerId).ifBlank {
            ProviderConfigs.byId(providerId)?.defaultModel.orEmpty()
        }

    fun providers(): List<LlmProvider> {
        val list = mutableListOf<LlmProvider>(
            OpenAiCompatProvider.kilo(secure),
            OpenAiCompatProvider.grexlabs(secure),
            GeminiProvider(secure, client),
            OpenAiCompatProvider.groq(secure),
            OpenAiCompatProvider.deepseek(secure)
        )
        // Workers AI is account scoped, so it only exists once an account id is set.
        val account = prefs.cloudflareAccountId
        if (account.isNotBlank()) {
            list.add(OpenAiCompatProvider.cloudflare(secure, account))
        }
        list.add(OpenAiCompatProvider.openRouter(secure))
        return list
    }

    fun provider(id: String): LlmProvider? = providers().firstOrNull { it.id == id }

    fun orderedProviders(): List<LlmProvider> {
        val order = prefs.providerOrder.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val all = providers()
        val ordered = order.mapNotNull { id -> all.firstOrNull { it.id == id } }
        return ordered + all.filter { p -> ordered.none { it.id == p.id } }
    }

    fun hasAnyKey(): Boolean = orderedProviders().any { prefs.enabled(it.id) && it.hasKey() }

    suspend fun chat(
        system: String,
        turns: List<LlmTurn>,
        image: LlmImage?,
        json: Boolean = true,
        onNote: (String) -> Unit = {}
    ): LlmReply {
        val failures = mutableListOf<String>()
        var tried = 0
        for (provider in orderedProviders()) {
            if (!prefs.enabled(provider.id)) continue
            if (!provider.hasKey()) continue
            if ((cooldownUntil[provider.id] ?: 0L) > System.currentTimeMillis()) {
                failures += "${provider.label}: cooling down"
                continue
            }
            val first = prefs.model(provider.id).ifBlank {
                ProviderConfigs.byId(provider.id)?.defaultModel ?: provider.defaultModel
            }
            if (first.isBlank()) continue
            tried++

            // Ek key, kai models: agar pehle model ki limit khatam ho gayi to usi key ke
            // doosre free model par kaam chalta rahega (OpenRouter par 400+ models hain).
            val candidates = mutableListOf(first)
            var index = 0
            // MODEL_MISSING /models self-heal runs at most once per provider attempt.
            var missingExpanded = false
            while (index < candidates.size) {
                val model = candidates[index]
                onNote("${provider.label} · $model")

                // Pacing: burst mat maaro, aur din ki limit khatam ho to aage badho.
                val inputEstimate = (system.length + turns.sumOf { it.text.length }) / 4 + 40
                val imageEstimate = if (image != null) IMAGE_TOKENS else 0
                val estimatedTokens = inputEstimate + imageEstimate + 20
                try {
                    limiter.acquire(provider.id, estimatedTokens)
                } catch (e: LlmException) {
                    failures += "${provider.label}: ${e.message}"
                    if (e.localDaily) {
                        // Our OWN local rpd stop, not a provider failure: do not set the
                        // 90s RATE_LIMIT cooldown. The `break` ends only this provider's
                        // model while-loop; the outer for-loop then fails over to the next
                        // provider normally.
                    } else {
                        cooldownUntil[provider.id] = System.currentTimeMillis() + cooldownMs(e)
                    }
                    break
                }

                try {
                    // A single-provider setup has nowhere to fail over to, so one
                    // transient 429 is retried after the provider's per-minute gap.
                    val now = System.currentTimeMillis()
                    val hasAlternate = orderedProviders().any { p ->
                        p.id != provider.id && prefs.enabled(p.id) && p.hasKey() &&
                            (cooldownUntil[p.id] ?: 0L) <= now
                    }
                    val rpm = ProviderConfigs.byId(provider.id)?.limits?.rpm ?: 0
                    val rateLimitBaseMs = if (rpm > 0) {
                        (60_000L / rpm).coerceIn(2_000L, 15_000L)
                    } else {
                        6_000L
                    }
                    val reply = Backoff.withRetry(
                        attempts = 2,
                        retryRateLimit = !hasAlternate,
                        rateLimitBaseMs = rateLimitBaseMs
                    ) {
                        provider.chat(model, system, turns, image, json)
                    }
                    // Request attempts are counted by RateLimiter.acquire (once per slot),
                    // so no success-only bump here.
                    recordUsage(provider.id, reply, inputEstimate + imageEstimate)
                    failStreak.remove(provider.id)
                    // Jo model chala, use yaad rakho — agli baar seedha wahi try hoga.
                    if (index > 0) prefs.setModel(provider.id, model)
                    return reply
                } catch (e: LlmException) {
                    // Text-only models (e.g. DeepSeek/Groq text models) reject image_url with 400.
                    // Retry the same model with the text UI tree + OCR instead of burning the provider.
                    if (image != null && e.failure == LlmFailure.BAD_RESPONSE) {
                        val textFallback = runCatching {
                            provider.chat(model, system, turns, null, json)
                        }.getOrNull()
                        if (textFallback != null) {
                            // The fallback HTTP attempt was already counted by acquire().
                            recordUsage(provider.id, textFallback, inputEstimate)
                            failStreak.remove(provider.id)
                            return textFallback
                        }
                    }
                    failures += "${provider.label} ($model): ${e.message}"
                    if (e.failure == LlmFailure.RATE_LIMIT || e.failure == LlmFailure.MODEL_MISSING) {
                        // OpenRouter limits each free model separately, so another free model
                        // on the same key can still work. Every other provider's quota is
                        // shared by the whole key: retrying another model only burns time.
                        if (provider.id == "openrouter" && candidates.size < 4) {
                            val list = modelCache[provider.id] ?: runCatching { provider.listModels() }
                                .getOrNull()?.also { modelCache[provider.id] = it }
                            if (list != null) {
                                freeModels(provider.id, list)
                                    .filter { it != first && it !in candidates }
                                    .take(2)
                                    .forEach { candidates += it }
                            }
                        }
                        // A retired/typo default model is not provider-specific: for ANY
                        // provider, pull the real /models list once and queue up to two other
                        // chat models so the default self-heals without a settings edit.
                        if (e.failure == LlmFailure.MODEL_MISSING && !missingExpanded) {
                            missingExpanded = true
                            val list = modelCache[provider.id] ?: runCatching { provider.listModels() }
                                .getOrNull()?.also { modelCache[provider.id] = it }
                            if (list != null) {
                                pickBestModels(provider.id, list, limit = 4)
                                    .filter { it != model && it !in candidates }
                                    .take(2)
                                    .forEach { candidates += it }
                            }
                        }
                        if (index == candidates.lastIndex) {
                            noteFailure(provider.id, cooldownMs(e))
                        }
                        index++
                        continue
                    }
                    noteFailure(provider.id, cooldownMs(e))
                    break
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: IOException) {
                    failures += "${provider.label}: network problem"
                    noteFailure(provider.id, 20_000L)
                    break
                } catch (e: Exception) {
                    failures += "${provider.label}: ${e.message ?: "unknown error"}"
                    noteFailure(provider.id, 20_000L)
                    break
                }
            }
        }
        val message = when {
            tried == 0 && failures.isEmpty() ->
                "No model provider is on. Add a free key for Gemini, Groq or OpenRouter in Settings → Models."
            else -> "All providers failed:\n" + failures.joinToString("\n") { "• $it" }
        }
        throw LlmException(LlmFailure.NOT_CONFIGURED, message)
    }

    /** Free models of a provider — OpenRouter marks them with a ":free" suffix. */
    private fun freeModels(providerId: String, list: List<String>): List<String> = when (providerId) {
        "openrouter" -> list.filter { it.endsWith(":free") }
        else -> emptyList()
    }

    /** Adds the real (provider-reported) token usage to the local ledger; estimate when absent. */
    private fun recordUsage(providerId: String, reply: LlmReply, inputEstimate: Int) {
        val used = reply.tokens.takeIf { it > 0 }
            ?: (inputEstimate + reply.text.length / 4)
        runCatching { prefs.addTokenUsage(providerId, RateLimiter.todayKey(), used) }
    }

    /**
     * Picks a model for a provider from its own /models list and saves it. Called right
     * after a key is saved, so the user never has to type a model id.
     */
    suspend fun autoPickModel(providerId: String): String? {
        val provider = provider(providerId) ?: return null
        if (!provider.hasKey()) return null
        val list = modelCache[providerId] ?: runCatching { provider.listModels() }
            .getOrNull()?.also { modelCache[providerId] = it } ?: return null
        val pick = pickBest(providerId, list) ?: return null
        prefs.setModel(providerId, pick)
        return pick
    }

    /**
     * Picks the model to use from a provider's own list: a free one, skipping the models
     * that are not chat (embeddings, speech, image), and preferring the fast ones
     * (flash / mini / lite / fast / instant / small).
     */
    private fun pickBest(providerId: String, list: List<String>): String? =
        pickBestModels(providerId, list, limit = 1).firstOrNull()

    /**
     * Up to [limit] usable chat models, fast ones first, in provider order otherwise.
     * Backs both [pickBest] and the MODEL_MISSING self-heal (which needs a few candidates).
     */
    private fun pickBestModels(providerId: String, list: List<String>, limit: Int): List<String> {
        val free = freeModels(providerId, list).ifEmpty { list }
        val chat = free.filterNot { id ->
            SKIP_MODEL_HINTS.any { id.lowercase().contains(it) }
        }.ifEmpty { free }
        val fast = chat.filter { id ->
            FAST_MODEL_HINTS.any { id.lowercase().contains(it) }
        }
        return (fast + chat.filter { it !in fast }).distinct().take(limit)
    }

    suspend fun modelsFor(providerId: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val provider = provider(providerId)
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown provider"))
        if (!provider.hasKey()) {
            return@withContext Result.failure(IllegalStateException("Key not set"))
        }
        runCatching { provider.listModels() }.onSuccess { modelCache[providerId] = it }
    }

    fun requestsToday(providerId: String): Int =
        prefs.requestCount(providerId, RateLimiter.todayKey())

    private fun cooldownFor(failure: LlmFailure): Long = when (failure) {
        LlmFailure.RATE_LIMIT -> 90_000
        LlmFailure.AUTH -> 600_000
        LlmFailure.MODEL_MISSING -> 600_000
        LlmFailure.SERVER -> 30_000
        LlmFailure.NETWORK -> 20_000
        else -> 15_000
    }

    /**
     * Cooldown for a caught provider exception: honor an explicit Retry-After / quota
     * hint when present (clamped), otherwise the failure-type default. Normal hints are
     * capped at 10 minutes; a daily-quota hint (provider signals ~30m) is allowed through.
     */
    private fun cooldownMs(e: LlmException): Long {
        val hint = e.retryAfterMs ?: return cooldownFor(e.failure)
        val ceiling = if (hint > 10L * 60_000L) 30L * 60_000L else 10L * 60_000L
        return hint.coerceIn(2_000L, ceiling)
    }

    companion object {
        val SUPPORTED = ProviderConfigs.all.map { it.id }

        /** Not chat models — never pick these. */
        private val SKIP_MODEL_HINTS = listOf(
            "embedding", "tts", "audio", "image", "imagen", "veo", "live", "robotics",
            "transcribe", "whisper", "guard", "moderation", "rerank", "reward"
        )

        /** Fast chat models first for quick replies. */
        private val FAST_MODEL_HINTS = listOf("flash", "mini", "lite", "fast", "instant", "small", "nano")

        /** Rough token cost of a 720px screenshot; only an estimate for pacing and budget. */
        private const val IMAGE_TOKENS = 1200
    }
}
