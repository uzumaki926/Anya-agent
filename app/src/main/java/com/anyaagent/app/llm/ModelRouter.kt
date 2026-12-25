package com.anyaagent.app.llm

import com.anyaagent.app.core.Prefs
import com.anyaagent.app.core.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Tries the providers in the order the user chose and moves to the next one when
 * a free-tier limit, a bad key or a server error comes back.
 */
class ModelRouter(
    private val prefs: Prefs,
    private val secure: SecureStore
) {

    private val client = GeminiProvider.defaultClient()
    private val cooldownUntil = ConcurrentHashMap<String, Long>()
    /** Consecutive failures per provider: three in a row opens the circuit for five minutes. */
    private val failStreak = ConcurrentHashMap<String, Int>()

    private fun noteFailure(id: String, base: Long) {
        val streak = (failStreak[id] ?: 0) + 1
        failStreak[id] = streak
        val wait = if (streak >= 3) 5 * 60_000L else base
        cooldownUntil[id] = System.currentTimeMillis() + wait
    }
    private val limiter = RateLimiter(prefs)

    fun providers(): List<LlmProvider> {
        val list = mutableListOf<LlmProvider>(
            OpenAiCompatProvider.kilo(secure, prefs.customBaseUrl("kilo")),
            OpenAiCompatProvider.grexlabs(secure, prefs.customBaseUrl("grexlabs")),
            GeminiProvider(secure, client),
            OpenAiCompatProvider.groq(secure)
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

    fun hasAnyKey(): Boolean = orderedProviders().any { it.hasKey() }

    suspend fun chat(
        system: String,
        turns: List<LlmTurn>,
        image: LlmImage?,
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
            val model = prefs.model(provider.id).ifBlank {
                ProviderConfigs.byId(provider.id)?.defaultModel ?: provider.defaultModel
            }
            if (model.isBlank()) continue
            tried++
            onNote("${provider.label} · $model")

            // Pacing: burst mat maaro, aur din ki limit khatam ho to aage badho.
            val estimatedTokens = (system.length + turns.sumOf { it.text.length }) / 4 + 60
            try {
                limiter.acquire(provider.id, estimatedTokens)
            } catch (e: LlmException) {
                failures += "${provider.label}: ${e.message}"
                cooldownUntil[provider.id] = System.currentTimeMillis() + cooldownFor(e.failure)
                continue
            }

            try {
                val reply = Backoff.withRetry(attempts = 2) {
                    provider.chat(model, system, turns, image)
                }
                prefs.bumpRequestCount(provider.id, today())
                failStreak.remove(provider.id)
                return reply
            } catch (e: LlmException) {
                failures += "${provider.label}: ${e.message}"
                noteFailure(provider.id, cooldownFor(e.failure))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: IOException) {
                failures += "${provider.label}: network problem"
                noteFailure(provider.id, 20_000L)
            } catch (e: Exception) {
                failures += "${provider.label}: ${e.message ?: "unknown error"}"
                noteFailure(provider.id, 20_000L)
            }
        }
        val message = when {
            tried == 0 && failures.isEmpty() ->
                "Koi API key set nahi hai. Settings me Kilo, Gemini, Groq, Cloudflare ya OpenRouter ki free key daalo."
            else -> "Sab providers fail hue:\n" + failures.joinToString("\n") { "• $it" }
        }
        throw LlmException(LlmFailure.NOT_CONFIGURED, message)
    }

    suspend fun modelsFor(providerId: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val provider = provider(providerId)
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown provider"))
        if (!provider.hasKey()) {
            return@withContext Result.failure(IllegalStateException("Key not set"))
        }
        runCatching { provider.listModels() }
    }

    fun requestsToday(providerId: String): Int = prefs.requestCount(providerId, today())

    private fun cooldownFor(failure: LlmFailure): Long = when (failure) {
        LlmFailure.RATE_LIMIT -> 90_000
        LlmFailure.AUTH -> 600_000
        LlmFailure.MODEL_MISSING -> 600_000
        LlmFailure.SERVER -> 30_000
        LlmFailure.NETWORK -> 20_000
        else -> 15_000
    }

    private fun today(): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    companion object {
        val SUPPORTED = ProviderConfigs.all.map { it.id }
    }
}
