package com.anyaagent.app.agent

/**
 * AimCoach — jab ek hi jagah tap karte rehne se screen nahi badalti, to model ko
 * seedha raasta dikhata hai (label se tap, scroll, ya screenshot) bajaye usi tap ko
 * dohrane ke. Poora string-level coaching: koi model call nahi, koi naya tool nahi.
 *
 * Do alag hints hain kyunki galti do tarah ki hoti hai:
 *  - grid/coordinate tap cell se chhote target par miss karta hai,
 *  - id tap wrapper ya shift huye page par land karta hai.
 */
object AimCoach {

    /** Taps jo target ko miss kar sakte hain (grid/coordinate ya snapshot id). */
    fun isTap(a: AgentAction): Boolean = when (a) {
        is AgentAction.Tap, is AgentAction.TapAt, is AgentAction.TapGrid,
        is AgentAction.LongPress, is AgentAction.TapListItem -> true
        else -> false
    }

    /** True for taps aimed by grid/coordinates instead of an element name. */
    private fun isCoordTap(a: AgentAction): Boolean =
        a is AgentAction.TapGrid || a is AgentAction.TapAt

    /**
     * Ek hi jagah par [missStreak] taps bina screen badle ho gaye hon to ek hint,
     * warna null. Hint me hamesha aage ka ek rasta hota hai, sirf "mat karo" nahi.
     */
    fun hint(action: AgentAction, missStreak: Int): String? {
        if (missStreak < 2) return null
        return if (isCoordTap(action)) {
            "grid taps at almost the same spot keep missing — the target may be smaller than the cell; " +
                "tap by the visible label text, use scroll_to_text, or look_at_screen instead of repeating the grid tap."
        } else {
            "the element exists but tapping it changes nothing — the id may point at a wrapper or the page shifted; " +
                "re-read the screen, tap by the visible label text, or scroll and look again."
        }
    }
}
