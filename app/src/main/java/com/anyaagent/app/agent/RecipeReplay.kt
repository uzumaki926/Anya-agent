package com.anyaagent.app.agent

import java.net.URI

/**
 * RecipeReplay — ek hi kaam doosri baar wahi screen dikhe to saved recipe ke steps
 * seedha chalte hain, bina model call ke (free key ka token bachta hai).
 *
 * Do hi cheezein karta hai:
 *  - [screenSig]: starting screen ka chhota, stable fingerprint (package + screen text),
 *    taaki replay sirf tab ho jab screen waqai wahi ho.
 *  - [decode]: recipe me saved short code ("click:3", "type:2:hello") ko wapas
 *    [AgentAction] banata hai. Koi bhi anjaan ya ab-safe-nahi code par null.
 */
object RecipeReplay {

    private const val SIG_TEXT_CHARS = 600

    /** Fingerprint of the screen a saved recipe started on. */
    fun screenSig(packageName: String, screenPrompt: String): String {
        val shape = packageName.trim() + "\n" + screenPrompt.trim().take(SIG_TEXT_CHARS)
        // 64-bit-ish FNV style mix so the signature is short and stable across runs.
        var h = -0x340d631b7bdddcdbL
        for (ch in shape) {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return "r1:" + java.lang.Long.toHexString(h)
    }

    /** Turns a saved [AgentAction.code] back into the action, or null if it is not replayable. */
    fun decode(code: String): AgentAction? {
        val c = code.trim()
        if (c.isEmpty()) return null
        // A link carries its own "https://" colons, so it is read before the generic split.
        if (c.startsWith("open_url:")) {
            val url = c.removePrefix("open_url:").trim()
            return if (isHttpUrl(url)) AgentAction.OpenUrl(url) else null
        }
        val parts = c.split(":", limit = 3)
        return when (parts[0]) {
            "click" -> parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }?.let { AgentAction.Tap(it) }
            "grid" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { AgentAction.TapGrid(it) }
            "item" -> parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 1 }?.let { AgentAction.TapListItem(it) }
            "type" -> {
                val i = parts.getOrNull(1)?.toIntOrNull()
                val t = parts.getOrNull(2)
                if (i != null && i >= 0 && t != null) AgentAction.TypeText(i, t) else null
            }
            "type_submit" -> {
                val i = parts.getOrNull(1)?.toIntOrNull()
                val t = parts.getOrNull(2)
                if (i != null && i >= 0 && t != null) AgentAction.TypeAndSubmit(i, t) else null
            }
            "type_submit_lbl" -> {
                val l = parts.getOrNull(1)
                val t = parts.getOrNull(2)
                if (!l.isNullOrBlank() && t != null) AgentAction.TypeAndSubmitLabel(l, t) else null
            }
            "scroll" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { AgentAction.Scroll(it) }
            "swipe" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { AgentAction.Swipe(it) }
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "recents" -> AgentAction.Recents
            "enter" -> AgentAction.Enter
            "wait" -> parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..10_000 }?.let { AgentAction.Wait(it) }
            "open_app" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { AgentAction.OpenApp(it) }
            else -> null
        }
    }

    /** Only plain web links are replayed from memory; anything stranger is left to the model. */
    private fun isHttpUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }
}
