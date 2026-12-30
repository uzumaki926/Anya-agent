package com.anyaagent.app.core

/**
 * Single source of truth for an incoming call's lifecycle:
 * IDLE -> PRE_RINGING (CallScreeningService) -> RINGING (telephony / notification) -> OFFHOOK -> IDLE.
 *
 * Android delivers the same incoming call through several independent channels weeks apart:
 * the screening service sees the number before the ring, the telephony callback reports
 * RINGING, and a call notification may arrive too. Earlier every channel had its own
 * "announced" flag, so either the caller was announced twice or the first partial signal
 * swallowed the real one. This coordinator de-duplicates them and keeps one caller label
 * (preferring a contact name over a raw number, and a real number over "Someone").
 */
object CallAnnounceCoordinator {

    enum class State { IDLE, PRE_RINGING, RINGING, OFFHOOK }

    /** A pre-ring signal older than this is stale (call declined/never rang). */
    private const val PRE_RING_TTL_MS = 20_000L

    /** Safety net: never keep a call "active" longer than this without a new signal. */
    private const val CALL_TTL_MS = 15 * 60_000L

    @Volatile
    private var state: State = State.IDLE

    private var caller: String = ""
    private var announced: Boolean = false
    private var startedAt: Long = 0L
    private var preRingAt: Long = 0L
    private var stateAt: Long = 0L

    fun currentState(): State = state

    @Synchronized
    fun isRinging(now: Long = System.currentTimeMillis()): Boolean {
        val ringingState = state == State.RINGING || state == State.PRE_RINGING
        if (ringingState && startedAt > 0L && now - startedAt > CALL_TTL_MS) {
            resetInternal()
            return false
        }
        return ringingState
    }

    @Synchronized
    fun currentCaller(): String = caller

    /** True once a ringing signal has already been accepted for this call. */
    @Synchronized
    fun wasAnnounced(): Boolean = announced

    /**
     * Called from the call screening service before the phone rings. Returns true when this
     * starts a fresh call session (so callers can log one ringing event).
     */
    @Synchronized
    fun onPreRing(number: String, now: Long = System.currentTimeMillis()): Boolean {
        val clean = number.trim()
        if (clean.isEmpty()) return false
        if (state == State.OFFHOOK) {
            // A stale OFFHOOK (missed IDLE broadcast) must not swallow the next call forever.
            if (now - stateAt <= CALL_TTL_MS) return false
            resetInternal()
        }
        if (state == State.PRE_RINGING) {
            if (now - preRingAt > PRE_RING_TTL_MS) resetInternal()
            else {
                mergeCaller(clean)
                preRingAt = now
                stateAt = now
                return false
            }
        }
        if (state == State.RINGING) {
            // Already ringing (telephony/notification won the race): only improve the label.
            mergeCaller(clean)
            stateAt = now
            return false
        }
        resetInternal()
        state = State.PRE_RINGING
        startedAt = now
        preRingAt = now
        stateAt = now
        mergeCaller(clean)
        return true
    }

    /**
     * A ringing signal from telephony or a call notification.
     * Returns true only for the first accepted ringing signal of this call, i.e. the one
     * that should actually announce the caller.
     */
    @Synchronized
    fun onRinging(signal: String, now: Long = System.currentTimeMillis()): Boolean {
        if (state == State.OFFHOOK) {
            if (now - stateAt <= CALL_TTL_MS) return false
            resetInternal()
        }
        if (state == State.RINGING) {
            if (now - startedAt > CALL_TTL_MS) {
                resetInternal()
            } else {
                mergeCaller(signal)
                stateAt = now
                return false
            }
        }
        if (state == State.PRE_RINGING && now - preRingAt > PRE_RING_TTL_MS) {
            resetInternal()
        }
        if (state == State.IDLE) {
            startedAt = now
            stateAt = now
            state = State.RINGING
            mergeCaller(signal)
            if (!announced) {
                announced = true
                return true
            }
            return false
        }
        // PRE_RINGING -> RINGING
        state = State.RINGING
        stateAt = now
        mergeCaller(signal)
        if (!announced) {
            announced = true
            return true
        }
        return false
    }

    @Synchronized
    fun onOffhook(
        callerHint: String = "",
        now: Long = System.currentTimeMillis()
    ): String {
        if (callerHint.isNotBlank()) mergeCaller(callerHint)
        state = State.OFFHOOK
        stateAt = now
        announced = true
        return caller
    }

    @Synchronized
    fun onIdle() {
        resetInternal()
    }

    @Synchronized
    fun reset() {
        resetInternal()
    }

    /** True when the signal is a placeholder rather than a usable caller label. */
    private fun generic(label: String): Boolean {
        val t = label.trim().lowercase()
        return t.isEmpty() || t == "someone" || t == "unknown" || t == "unknown caller" ||
            t == "private" || t == "restricted" || t == "blocked" || t == "no caller id"
    }

    private fun looksLikeNumber(label: String): Boolean =
        label.count { it.isDigit() } >= 4 &&
            label.all { it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' }

    private fun mergeCaller(incoming: String) {
        val clean = incoming.trim()
        if (generic(clean)) return
        if (generic(caller)) {
            caller = clean
            return
        }
        // A contact name is more useful than the raw number, and a number is more useful
        // than a generic label. Never replace a name with a number.
        if (looksLikeNumber(caller) && !looksLikeNumber(clean)) caller = clean
    }

    private fun resetInternal() {
        state = State.IDLE
        caller = ""
        announced = false
        startedAt = 0L
        preRingAt = 0L
        stateAt = 0L
    }
}
