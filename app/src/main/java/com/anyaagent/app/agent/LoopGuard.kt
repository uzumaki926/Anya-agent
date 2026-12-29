package com.anyaagent.app.agent

/**
 * Deterministic loop circuit-breaker, independent of the model.
 *
 * A model can get stuck repeating the same action on the same screen even when its
 * prompt says not to. This guard records a short rolling window of
 * (screen fingerprint, action) pairs: the second repeat gets a warning injected into
 * the next prompt, the third one stops the run before more taps/tokens are spent.
 */
class LoopGuard(
    private val window: Int = 8,
    private val warnAt: Int = 2,
    private val stopAt: Int = 3
) {
    enum class Verdict { OK, WARN, STOP }

    data class Result(
        val verdict: Verdict,
        val repeats: Int,
        val reason: String = ""
    )

    private val recent = ArrayDeque<String>()

    /** Records this (screen, action) pair and says whether it is a repeat. */
    @Synchronized
    fun observe(screenKey: String, actionKey: String): Result {
        val pair = screenKey + "|" + actionKey
        val repeats = recent.count { it == pair } + 1
        recent.addLast(pair)
        while (recent.size > window) recent.removeFirst()
        return when {
            repeats >= stopAt -> Result(
                Verdict.STOP, repeats,
                "same action on the same screen repeated $repeats times"
            )
            repeats >= warnAt -> Result(
                Verdict.WARN, repeats,
                "same action on the same screen repeated $repeats times"
            )
            else -> Result(Verdict.OK, repeats)
        }
    }

    /** Clears history when a new phase starts (for example after a user correction). */
    @Synchronized
    fun reset() = recent.clear()
}
