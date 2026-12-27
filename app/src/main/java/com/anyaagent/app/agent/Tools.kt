package com.anyaagent.app.agent

/**
 * The tool list the model is told about — one short line per tool, the same names Rox
 * uses plus Andee-style grid & submit tools.
 */
object Tools {

    data class Tool(val name: String, val aliases: List<String>, val line: String)

    val all: List<Tool> = listOf(
        Tool(
            "read_screen", listOf("read", "readscreentool", "read_screen_tool"),
            "read the screen as numbered lines (text tree)"
        ),
        Tool(
            "look_at_screen", listOf("lookatscreen", "lookatscreentool", "screenshot", "look"),
            "take a screenshot and look at it (when the text tree is empty or taps do nothing)"
        ),
        Tool(
            "tap", listOf("taptool", "tap_tool", "click"),
            "tap element [id], or {\"op\":\"tap\",\"label\":\"Send\"} to tap by text"
        ),
        Tool(
            "tap_grid", listOf("tapgrid", "grid_tap"),
            "tap a 4x6 grid cell on screenshot when tree is empty: {\"op\":\"tap_grid\",\"cell\":\"B3\"}"
        ),
        Tool(
            "tap_list_item", listOf("taplistitem", "list_item"),
            "tap the 1-based item in the main list: {\"op\":\"tap_list_item\",\"index\":1}"
        ),
        Tool(
            "type_text", listOf("typetext", "typetexttool", "type_text_tool", "type", "input"),
            "type into field [id], or by label: {\"op\":\"type_text\",\"label\":\"Search\",\"text\":\"...\"}"
        ),
        Tool(
            "type_and_submit", listOf("typeandsubmit", "type_submit"),
            "type into [id] (or label) and press Search/Enter in one step: {\"op\":\"type_and_submit\",\"id\":N,\"text\":\"...\"}"
        ),
        Tool(
            "scroll", listOf("scrolltool", "scroll_tool"),
            "scroll the screen: {\"op\":\"scroll\",\"dir\":\"up|down\"}"
        ),
        Tool(
            "swipe", listOf("swipetool", "swipe_tool"),
            "swipe the screen: {\"op\":\"swipe\",\"direction\":\"up|down|left|right\"}"
        ),
        Tool(
            "wait_for_text", listOf("waitfortext", "wait_text"),
            "wait until this text shows up: {\"op\":\"wait_for_text\",\"text\":\"...\"}"
        ),
        Tool(
            "scroll_to_text", listOf("scrolltotext", "find_scroll"),
            "scroll until this text is on screen: {\"op\":\"scroll_to_text\",\"text\":\"...\"}"
        ),
        Tool(
            "web_search", listOf("websearch", "search_web", "google"),
            "open a web search: {\"op\":\"web_search\",\"query\":\"...\"}"
        ),
        Tool(
            "getrox", listOf("get_context", "getcontext", "context", "memory"),
            "get the context: last conversation turns, the last result list, the remembered facts"
        )
    )

    /** The block that goes into the system prompt. */
    fun promptBlock(): String = all.joinToString("\n") { "        {\"op\":\"${it.name}\"}  ${it.line}" }

    fun nameOf(raw: String): String? {
        val t = raw.lowercase().trim()
        return all.firstOrNull { it.name == t || t in it.aliases }?.name
    }
}
