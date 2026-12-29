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
    val sensitive: Boolean,
    val focused: Boolean = false,
    val selected: Boolean = false,
    val checked: Boolean? = null,
    /** Field hint/label (kept even for sensitive fields so an OTP box is still recognisable). */
    val hint: String = ""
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
    val screenHeight: Int = 2400,
    val version: Long = 0L,
    val keyboardOpen: Boolean = false
) {
    val blocked: Boolean get() = blockedReason != null

    /**
     * Compact, high-signal text view of the screen:
     * `[3]>btn"Send"@bot-R` (> clickable, * text field, ~ scrollable, @pos spatial hint).
     */
    fun asPrompt(limit: Int = MAX_NODES): String {
        if (blocked) return "APP:$appLabel BLOCKED:$blockedReason"
        val header = buildString {
            append("APP:").append(appLabel)
            if (packageName.isNotBlank()) append(" (").append(packageName).append(")")
            if (keyboardOpen) append(" [KEYBOARD:open]")
        }
        if (nodes.isEmpty()) {
            return "$header (nothing readable in tree — GRID 4x6 A1-D6 available for tap_grid)"
        }

        val seen = HashSet<String>(nodes.size * 2)
        val lines = ArrayList<String>(limit)
        for (node in nodes) {
            if (lines.size >= limit) break
            val rawLabel = if (node.sensitive && node.hint.isNotBlank()) {
                "${node.text.trim()} (hint: ${node.hint.trim()})"
            } else {
                node.text.trim()
            }
            val label = rawLabel.take(MAX_LABEL)
            val important = node.editable || node.clickable || node.scrollable
            if (label.isEmpty() && !important) continue
            val pos = positionHint(node.bounds)
            // Keep identical labels distinct when they sit in different screen zones.
            if (!seen.add("${node.role}|$label|$pos")) continue
            val mark = when {
                node.editable -> "*"
                node.clickable -> ">"
                node.scrollable -> "~"
                else -> ""
            }
            val flags = buildString {
                if (node.focused) append("(focused)")
                if (node.selected) append("(selected)")
                if (node.checked == true) append("(checked)")
                if (node.scrollable) append(" more-below")
            }
            lines.add("[${node.index}]$mark${node.role.take(4)}\"$label\"@$pos$flags")
        }
        return "$header\n" + lines.joinToString("\n")
    }

    private fun positionHint(rect: Rect): String {
        val w = screenWidth.coerceAtLeast(1)
        val h = screenHeight.coerceAtLeast(1)
        val rx = rect.centerX().toFloat() / w
        val ry = rect.centerY().toFloat() / h
        val v = when {
            ry < 0.25f -> "top"
            ry > 0.75f -> "bot"
            else -> "mid"
        }
        val horiz = when {
            rx < 0.34f -> "L"
            rx > 0.66f -> "R"
            else -> "C"
        }
        return "$v-$horiz"
    }

    companion object {
        /** Enough to show top bar + list + bottom action bar without wasting tokens. */
        const val MAX_NODES = 75
        const val MAX_LABEL = 44
    }
}
