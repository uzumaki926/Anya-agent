package com.anyaagent.app.core

/**
 * Small per-app layout hints, injected only for the app currently on screen.
 *
 * Accessibility labels are often missing or ambiguous (an icon button may have no
 * text), so a short known-layout hint saves wrong taps and wasted model steps.
 */
object AppTips {

    private val TIPS: List<Pair<String, String>> = listOf(
        "whatsapp" to
            "Search is the magnifier icon in the top bar. Chat rows open the conversation. " +
            "Inside a chat the message field is at the bottom and Send is the rightmost icon next to it.",
        "youtube" to
            "Search is the magnifier icon in the top bar. The first video result sits under the search bar. " +
            "Shorts have a separate tab/shelf; skip it unless Shorts were asked for.",
        "instagram" to
            "Search is the magnifier icon in the bottom navigation bar. DM/inbox is the paper-plane icon top-right. " +
            "Inside a chat the message field is at the bottom and Send is the rightmost button next to it.",
        "telegram" to
            "Search is the magnifier icon in the top bar. Inside a chat the message field is at the bottom; " +
            "the Send arrow appears at the bottom-right once text is typed.",
        "gmail" to
            "Compose is the floating pencil/plus button at the bottom-right. Search is the bar at the top.",
        "chrome" to
            "The address/search bar is at the top. The menu is the three-dot icon at the top-right. " +
            "Tap a link or result by its visible title.",
        "maps" to
            "The search box is at the top. Route options appear at the bottom after entering a destination.",
        "settings" to
            "Use the search bar at the top to jump directly to a setting instead of scrolling the list.",
        "spotify" to
            "Search is the magnifier icon in the bottom navigation bar. Tap a result to play it.",
        "play store" to
            "Search is the magnifier icon in the top bar. Install is the button on the app details page."
    )

    /** The app label from an Anya screen header ("APP:WhatsApp\\n..."), or null. */
    fun appLabel(screen: String): String? =
        Regex("(?:^|\\n)APP:([^\\n(]+)").find(screen)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

    /** A short tip for the current screen, or null when this app has none. */
    fun tipFor(screen: String): String? {
        val app = appLabel(screen)?.lowercase() ?: return null
        return TIPS.firstOrNull { (key, _) -> app.contains(key) }?.second
    }
}
