package com.anyaagent.app.agent

import android.graphics.Rect

/**
 * A node of the accessibility tree that Anya is allowed to see.
 * [path] is the chain of child indexes from the root, so the same node can be
 * found again on a fresh read of the screen.
 */
data class UiNode(
    val index: Int,
    val path: List<Int>,
    val role: String,
    val text: String,
    val editable: Boolean,
    val clickable: Boolean,
    val scrollable: Boolean,
    val bounds: Rect,
    val sensitive: Boolean
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

data class ScreenSnapshot(
    val packageName: String,
    val appLabel: String,
    val nodes: List<UiNode>,
    val blockedReason: String? = null,
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400
) {
    val blocked: Boolean get() = blockedReason != null

    /**
     * The text form that goes into the prompt. Every element of the screen is kept
     * — only the way it is written is short, because each character is a token the
     * user pays for out of a free-tier quota.
     *
     * [3]>btn"Send"   > tap it, * text field, ~ scrollable
     *
     * No coordinates: the model only picks an ID, and the ID is mapped back to the
     * node's real bounds on the phone. Removing them costs nothing in accuracy and
     * saves ~8 characters on every line of every step.
     */
    fun asPrompt(limit: Int = MAX_NODES): String {
        if (blocked) return "APP:$appLabel BLOCKED:$blockedReason"
        if (nodes.isEmpty()) return "APP:$appLabel (nothing readable)"

        val seen = HashSet<String>(nodes.size * 2)
        val lines = ArrayList<String>(limit)
        for (node in nodes) {
            if (lines.size >= limit) break
            val label = node.text.trim().take(MAX_LABEL)
            val important = node.editable || node.clickable || node.scrollable
            if (label.isEmpty() && !important) continue
            if (!seen.add("${node.role}|$label")) continue
            val mark = when {
                node.editable -> "*"
                node.clickable -> ">"
                node.scrollable -> "~"
                else -> ""
            }
            val more = if (node.scrollable) " more-below" else ""
            lines.add("[${node.index}]$mark${node.role.take(4)}\"$label\"$more")
        }
        return "APP:$appLabel\n" + lines.joinToString("\n")
    }

    companion object {
        /** Enough to show the whole screen, never so many that it is unreadable. */
        const val MAX_NODES = 45
        const val MAX_LABEL = 36
    }
}

