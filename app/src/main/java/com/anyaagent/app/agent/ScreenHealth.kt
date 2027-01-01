package com.anyaagent.app.agent

/**
 * ScreenHealth — "kuch nahi mila" ke do bilkul alag matlab hain, aur dono ko ek hi
 * line me mila dena galat advice deta hai:
 *
 *  - [Kind.SELF_DRAWN]: ye app/pane apne pixels khud banata hai (game, WebView canvas).
 *    Yahan screenshot/grid hi raasta hai, dobara dump lena bekar hai.
 *  - [Kind.STALE_CONNECTION]: yahi app kuch der pehle sahi tree de raha tha aur ab zero
 *    nodes — ye accessibility connection ke atak jaane ka signature hai, app ka nahi.
 *    Model ise tool call se theek nahi kar sakta; user ko Settings me Anya ek baar
 *    off/on karna hoga.
 *
 * Sirf memory me (har process fresh), koi Android import nahi — isliye test karna aasan.
 */
object ScreenHealth {

    enum class Kind { OK, SELF_DRAWN, STALE_CONNECTION }

    /** Itni der tak "pehle padha tha" ginta hai. */
    const val READABLE_WINDOW_MS: Long = 30L * 60L * 1000L

    // null = is package se kabhi tree nahi mila (time 0 par dekha tha, aisa nahi).
    private val lastReadable = HashMap<String, Long>()

    fun noteReadable(pkg: String, now: Long) {
        if (pkg.isBlank()) return
        lastReadable[pkg] = now
    }

    fun diagnose(pkg: String, nodeCount: Int, now: Long): Kind {
        if (nodeCount > 0) return Kind.OK
        val seen = lastReadable[pkg] ?: return Kind.SELF_DRAWN
        val age = now - seen
        return if (age in 0..READABLE_WINDOW_MS) Kind.STALE_CONNECTION else Kind.SELF_DRAWN
    }

    const val SELF_DRAWN_HINT =
        "this page draws its own pixels (no element tree) — a screenshot/grid will be used; " +
            "prefer back/home or a different route over blind grid taps."

    const val STALE_HINT =
        "this app showed a readable screen earlier and now returns nothing — the accessibility " +
            "connection may be stale; ask the user to switch Anya off and on in Android Accessibility settings."

    /** Spoken line jab do baar lagataar tree khaali aaye. */
    const val STALE_ASK_LINE =
        "Screen abhi readable nahi aa rahi — accessibility connection atak gaya lagta hai. " +
            "Settings > Accessibility me Anya ko ek baar off karke on kar do, phir bolo."

    /** Test isolation. */
    fun clear() {
        lastReadable.clear()
    }
}
