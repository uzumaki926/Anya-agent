package com.anyaagent.app.agent

import org.json.JSONObject

/** One thing Anya can do on the screen or directly on the device. */
sealed interface AgentAction {
    data class Tap(val index: Int) : AgentAction
    data class TapAt(val x: Int, val y: Int) : AgentAction
    data class TapGrid(val cell: String) : AgentAction
    data class TapListItem(val index: Int, val kind: String = "") : AgentAction
    data class LongPress(val index: Int) : AgentAction
    data class TypeText(val index: Int, val text: String) : AgentAction
    data class TypeAndSubmit(val index: Int, val text: String) : AgentAction
    data class TypeAndSubmitLabel(val label: String, val text: String) : AgentAction
    data class Swipe(val direction: String) : AgentAction
    data class Scroll(val direction: String) : AgentAction
    data object Back : AgentAction
    data object Home : AgentAction
    data object Recents : AgentAction
    data class OpenApp(val name: String) : AgentAction
    data class OpenUrl(val url: String) : AgentAction
    data class Wait(val ms: Int) : AgentAction
    data class Ask(val question: String) : AgentAction
    data class Done(val text: String) : AgentAction
    data class Stop(val reason: String) : AgentAction
    data object Enter : AgentAction
    data object ReadScreen : AgentAction

    /** look_at_screen: take a screenshot on purpose and look at it on the next step. */
    data object LookAtScreen : AgentAction

    /** getrox: the conversation context (last turns, last result list, remembered facts). */
    data object GetContext : AgentAction

    /** wait_for_text: ruko jab tak ye text screen par na aa jaye (Rox: screenWaitForText). */
    data class WaitForText(val text: String, val timeoutMs: Int = 4000) : AgentAction

    /** scroll_to_text: scroll karte jao jab tak ye text na mil jaye (Rox: screenScrollToText). */
    data class ScrollToText(val text: String, val maxScrolls: Int = 4) : AgentAction

    /** web_search: internet par search kholo (Rox ka performSearch). */
    data class WebSearch(val query: String) : AgentAction
    data class SmsRead(val filter: String) : AgentAction
    data class SmsSend(val to: String, val text: String) : AgentAction
    data class WaSend(val to: String, val text: String) : AgentAction
    data class WaRead(val filter: String) : AgentAction
    data class WaReply(val to: String, val text: String) : AgentAction
    data class Call(val to: String) : AgentAction
    data class TapLabel(val label: String) : AgentAction
    data class TypeLabel(val label: String, val text: String) : AgentAction

    /** Short code used by the recipe memory, e.g. "click:3" or "type:4:hello". */
    fun code(): String = when (this) {
        is Tap -> "click:$index"
        is TapGrid -> "grid:$cell"
        is TapListItem -> "item:$index"
        is TypeText -> "type:$index:$text"
        is TypeAndSubmit -> "type_submit:$index:$text"
        is TypeAndSubmitLabel -> "type_submit_lbl:$label:$text"
        is Scroll -> "scroll:$direction"
        is Swipe -> "swipe:$direction"
        is OpenApp -> "open_app:$name"
        is OpenUrl -> "open_url:$url"
        Back -> "back"
        Home -> "home"
        Recents -> "recents"
        Enter -> "enter"
        is Wait -> "wait:$ms"
        else -> ""
    }

    /** True when the goal is finished or Anya must hand back to the user. */
    fun isTerminal(): Boolean = this is Done || this is Ask || this is Stop

    /** True when this action targets a numeric snapshot index from the current screen. */
    fun targetsSnapshotId(): Boolean = when (this) {
        is Tap, is LongPress, is TypeText, is TypeAndSubmit -> true
        else -> false
    }

    /** Short words for the chat and the notification. */
    fun describe(): String = when (this) {
        is Tap -> "tap #$index"
        is TapAt -> "tap at $x,$y"
        is TapGrid -> "tap grid $cell"
        is TapListItem -> "tap item #$index"
        is LongPress -> "long press #$index"
        is TypeText -> "type into #$index"
        is TypeAndSubmit -> "search/submit \"$text\""
        is TypeAndSubmitLabel -> "search/submit \"$text\" in \"$label\""
        is Swipe -> "swipe $direction"
        is Scroll -> "scroll $direction"
        Back -> "back"
        Home -> "home"
        Recents -> "recent apps"
        is OpenApp -> "open $name"
        is OpenUrl -> "open link"
        is Wait -> "wait"
        is Ask -> "ask you"
        is Done -> "done"
        is Stop -> "stop"
        Enter -> "enter"
        ReadScreen -> "read screen"
        is SmsRead -> "read sms"
        is SmsSend -> "send sms"
        is WaSend -> "send whatsapp"
        is WaRead -> "read whatsapp"
        is WaReply -> "reply whatsapp"
        is Call -> "call $to"
        is TapLabel -> "tap \"$label\""
        is TypeLabel -> "type \"$text\" in \"$label\""
        LookAtScreen -> "look at screen"
        GetContext -> "get context"
        is WaitForText -> "wait for \"$text\""
        is ScrollToText -> "scroll to \"$text\""
        is WebSearch -> "search the web for \"$query\""
    }

    /**
     * Only money needs a hard yes/refusal in permissionReason.
     */
    fun permissionReason(snapshot: ScreenSnapshot): String? {
        val label = when (this) {
            is Tap -> snapshot.nodes.getOrNull(index)?.text
            is LongPress -> snapshot.nodes.getOrNull(index)?.text
            is TapLabel -> label
            else -> null
        }?.lowercase().orEmpty()
        val screen = snapshot.nodes.joinToString(" ") { it.text }.lowercase()
        val paymentScreen = listOf(
            "pay now", "proceed to pay", "confirm payment", "complete payment", "make payment",
            "checkout", "place order", "buy now", "send money", "add money", "upi pin",
            "enter upi", "scan & pay", "scan and pay", "pay ₹", "pay rs", "amount to pay"
        ).any { screen.contains(it) }
        if (label.isNotEmpty() && MONEY.any { label.contains(it) }) return "payment"
        if (paymentScreen && (this is Tap || this is TapLabel || this is TapGrid)) return "payment"
        return null
    }

    private companion object {
        val MONEY = listOf(
            "pay", "buy", "order", "purchase", "checkout", "transfer",
            "place order", "book now", "bhejo paisa", "pay now"
        )
    }
}

data class AgentStep(
    val say: String,
    val action: AgentAction,
    /** Steps the model planned; executed sequentially until screen/id invalidation or finish. */
    val next: List<AgentAction> = emptyList(),
    /** True when the model marked the top-level JSON `"done": true`. */
    val done: Boolean = false
)

object ActionParser {

    /** A plan may carry at most this many steps; the loop still checks each one. */
    private const val MAX_PLAN_STEPS = 8

    fun parse(raw: String): AgentStep = try {
        parseInner(raw)
    } catch (e: Exception) {
        AgentStep(
            "",
            AgentAction.Done("Could not read the model reply (${e.javaClass.simpleName}). Say it again?")
        )
    }

    private fun parseInner(raw: String): AgentStep {
        val cleaned = raw
            .replace("```json", "")
            .replace("```", "")
            .trim()

        val json = extractObject(cleaned)
        if (json != null) {
            val parsed = runCatching { JSONObject(json) }.getOrNull()
            if (parsed != null) {
                val say = parsed.optString("say").ifBlank {
                    parsed.optString("message")
                }
                val doneFlag = parsed.optBoolean("done", false)
                val actionJson = parsed.optJSONObject("action")
                    ?: parsed.takeIf { it.has("type") || it.has("op") }
                if (actionJson != null && !actionJson.has("actions")) {
                    return AgentStep(say, toAction(actionJson, say), done = doneFlag)
                }
                val batch = parsed.optJSONArray("actions")
                if (batch != null && batch.length() > 0) {
                    val planned = (0 until minOf(batch.length(), MAX_PLAN_STEPS))
                        .mapNotNull { i -> batch.optJSONObject(i)?.let { toAction(it, say) } }
                    val cut = planned.indexOfFirst { it.isTerminal() }
                    val trimmed = if (cut >= 0) planned.take(cut + 1) else planned
                    if (trimmed.isNotEmpty()) {
                        return AgentStep(say, trimmed.first(), trimmed.drop(1), done = doneFlag)
                    }
                }
                val stepsArr = parsed.optJSONArray("steps")
                if (stepsArr != null && stepsArr.length() > 0) {
                    val planned = (0 until minOf(stepsArr.length(), MAX_PLAN_STEPS))
                        .mapNotNull { i -> stepsArr.optJSONObject(i)?.let { toAction(it, say) } }
                    val cut = planned.indexOfFirst { it.isTerminal() }
                    val trimmed = if (cut >= 0) planned.take(cut + 1) else planned
                    if (trimmed.isNotEmpty()) {
                        return AgentStep(say, trimmed.first(), trimmed.drop(1), done = doneFlag)
                    }
                }
                if (say.isNotBlank()) {
                    return AgentStep(say, AgentAction.Done(say), done = true)
                }
            }
        }
        val plain = cleaned.ifBlank { "Main kuch samajh nahi paayi, dobara bolo?" }
        return AgentStep(plain, AgentAction.Done(plain), done = true)
    }

    /** The schema says "id"; older prompts said "index". Read both, id first. */
    private fun idOf(json: JSONObject): Int =
        json.optInt("id", json.optInt("index", -1))

    private fun toAction(json: JSONObject, say: String): AgentAction {
        val type = (json.optString("type").ifBlank { json.optString("op") }).lowercase().trim()
        return when (type) {
            "tap", "click" -> if (json.optString("label").isNotBlank()) AgentAction.TapLabel(json.optString("label")) else AgentAction.Tap(idOf(json))
            "tap_xy", "tap_at" -> AgentAction.TapAt(json.optInt("x", -1), json.optInt("y", -1))
            "tap_grid", "tapgrid", "grid_tap" -> AgentAction.TapGrid(json.optString("cell").ifBlank { json.optString("grid") })
            "tap_list_item", "taplistitem", "list_item" -> AgentAction.TapListItem(
                json.optInt("index", 1),
                json.optString("kind")
            )
            "long_press", "longpress" -> AgentAction.LongPress(idOf(json))
            "type", "type_text", "input" ->
                if (json.optString("label").isNotBlank())
                    AgentAction.TypeLabel(json.optString("label"), json.optString("text"))
                else
                    AgentAction.TypeText(idOf(json), json.optString("text"))
            "type_and_submit", "typeandsubmit", "type_submit" ->
                if (json.optString("label").isNotBlank())
                    AgentAction.TypeAndSubmitLabel(json.optString("label"), json.optString("text"))
                else
                    AgentAction.TypeAndSubmit(idOf(json), json.optString("text"))
            "swipe" -> AgentAction.Swipe(json.optString("direction", "up"))
            "scroll" -> AgentAction.Scroll(json.optString("direction", json.optString("dir", "down")))
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "recents", "recent" -> AgentAction.Recents
            "open_app" -> AgentAction.OpenApp(json.optString("name"))
            "open_url" -> AgentAction.OpenUrl(json.optString("url"))
            "wait" -> AgentAction.Wait(json.optInt("ms", 800).coerceIn(200, 5000))
            "ask", "question" -> AgentAction.Ask(json.optString("question").ifBlank { say })
            "done", "finish" -> AgentAction.Done(json.optString("text").ifBlank { say })
            "enter", "ime_enter" -> AgentAction.Enter
            "read_screen", "read", "readscreentool", "read_screen_tool" -> AgentAction.ReadScreen
            "look_at_screen", "lookatscreen", "lookatscreentool", "screenshot", "look" -> AgentAction.LookAtScreen
            "getrox", "get_context", "getcontext", "context", "memory" -> AgentAction.GetContext
            "wait_for_text", "waitfortext", "wait_text" -> AgentAction.WaitForText(
                json.optString("text"),
                json.optInt("timeout", json.optInt("timeout_ms", 4000)).coerceIn(500, 15000)
            )
            "web_search", "websearch", "search_web", "google" -> AgentAction.WebSearch(
                json.optString("query").ifBlank { json.optString("text") }
            )
            "scroll_to_text", "scrolltotext", "find_scroll" -> AgentAction.ScrollToText(
                json.optString("text"),
                json.optInt("max", json.optInt("max_scrolls", 4)).coerceIn(1, 12)
            )
            "taptool", "tap_tool" -> if (json.optString("label").isNotBlank()) AgentAction.TapLabel(json.optString("label")) else AgentAction.Tap(idOf(json))
            "typetexttool", "typetext", "type_text_tool" ->
                if (json.optString("label").isNotBlank())
                    AgentAction.TypeLabel(json.optString("label"), json.optString("text"))
                else
                    AgentAction.TypeText(idOf(json), json.optString("text"))
            "scrolltool", "scroll_tool" -> AgentAction.Scroll(json.optString("direction", json.optString("dir", "down")))
            "swipetool", "swipe_tool" -> AgentAction.Swipe(json.optString("direction", json.optString("dir", "up")))
            "sms_read" -> AgentAction.SmsRead(json.optString("filter", "latest"))
            "sms_send" -> AgentAction.SmsSend(json.optString("to"), json.optString("text"))
            "wa_send", "whatsapp_send" -> AgentAction.WaSend(json.optString("to"), json.optString("text"))
            "wa_read", "whatsapp_read" -> AgentAction.WaRead(json.optString("filter", "latest"))
            "wa_reply", "whatsapp_reply" -> AgentAction.WaReply(json.optString("to"), json.optString("text"))
            "call", "make_call", "dial" -> AgentAction.Call(json.optString("to").ifBlank { json.optString("contact") })
            "stop", "abort" -> AgentAction.Stop(json.optString("reason").ifBlank { say })
            else -> AgentAction.Done(say.ifBlank { "Mujhe ye action samajh nahi aaya: $type" })
        }
    }

    /** Finds the outermost JSON object even when the model added text around it. */
    private fun extractObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
