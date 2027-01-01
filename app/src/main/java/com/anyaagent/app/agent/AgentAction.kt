package com.anyaagent.app.agent

import org.json.JSONArray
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

    /**
     * The model reply could not be turned into an executable action (malformed JSON,
     * say-only object with done=false, ...). Non-terminal: the loop records it and asks
     * for a valid action on the next turn instead of ending the task.
     */
    data class Invalid(val note: String) : AgentAction
    data object Enter : AgentAction
    data object ReadScreen : AgentAction

    /** look_at_screen: take a screenshot on purpose and look at it on the next step. */
    data object LookAtScreen : AgentAction

    /** get_context: the conversation context (last turns, last result list, remembered facts). */
    data object GetContext : AgentAction

    /** wait_for_text: ruko jab tak ye text screen par na aa jaye (screenWaitForText). */
    data class WaitForText(val text: String, val timeoutMs: Int = 4000) : AgentAction

    /** scroll_to_text: scroll karte jao jab tak ye text na mil jaye (screenScrollToText). */
    data class ScrollToText(val text: String, val maxScrolls: Int = 4) : AgentAction

    /** web_search: internet par search kholo (web search intent). */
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
    fun isTerminal(): Boolean = this is Done || this is Ask || this is Stop || this is Invalid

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
        is Invalid -> "invalid action"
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
        }?.lowercase()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (label.isNotEmpty() && PaymentGuard.isPaymentLabel(label)) return "payment"
        // A button whose text starts with "Order"/"Place order" is covered by the exact/phrase
        // matcher above; "Order details" stays ordinary navigation.
        if (PaymentGuard.isPaymentScreen(snapshot) && (this is Tap || this is TapAt ||
                this is LongPress || this is TapLabel || this is TapGrid || this is TapListItem)) {
            return "payment"
        }
        return null
    }
}

/**
 * Payment/order button and screen detection. Kept separate so the screen loop, the
 * step gate and OTP-entry checks all agree on what a payment surface is.
 */
object PaymentGuard {
    private val MONEY_EXACT = setOf(
        "order", "place order", "place your order", "pay", "buy", "checkout", "purchase"
    )
    private val MONEY = listOf(
        "pay", "pay now", "buy", "buy now", "order now", "place order", "place your order",
        "purchase", "checkout", "transfer", "send money", "add money", "bhejo paisa",
        "paisa bhejo", "proceed to pay", "proceed to payment", "continue to payment",
        "confirm payment", "complete payment", "make payment", "submit order",
        "payment karo", "order karo", "order kar do"
    )
    private val PAYMENT_SCREEN = listOf(
        "pay now", "proceed to pay", "proceed to payment", "continue to payment",
        "confirm payment", "complete payment", "make payment", "payment method",
        "select payment", "choose payment", "checkout", "place order", "place your order",
        "buy now", "send money", "add money", "upi pin", "enter upi", "scan & pay",
        "scan and pay", "pay ₹", "pay rs", "amount to pay", "enter card details",
        "card details", "add card", "net banking", "netbanking", "debit card", "credit card"
    )

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun matchesPhrase(haystack: String, phrase: String): Boolean {
        val joined = phrase.split(' ').filter { it.isNotBlank() }
            .joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<![\\p{L}\\p{N}])$joined(?![\\p{L}\\p{N}])").containsMatchIn(haystack)
    }

    fun isPaymentLabel(raw: String): Boolean {
        val label = normalize(raw)
        if (label.isEmpty()) return false
        if (label in MONEY_EXACT) return true
        return MONEY.any { matchesPhrase(label, it) }
    }

    fun isPaymentScreen(snapshot: ScreenSnapshot): Boolean {
        val screen = normalize(snapshot.nodes.joinToString(" ") { it.text })
        return PAYMENT_SCREEN.any { screen.contains(it) }
    }
}

data class AgentStep(
    val say: String,
    val action: AgentAction,
    /** Steps the model planned; executed sequentially until screen/id invalidation or finish. */
    val next: List<AgentAction> = emptyList(),
    /** True when the model marked the top-level JSON `"done": true`. */
    val done: Boolean = false,
    /** Number of planned actions past MAX_PLAN_STEPS that were dropped this turn. */
    val droppedActions: Int = 0
)

object ActionParser {

    /** A plan may carry at most this many steps; the loop still checks each one. */
    private const val MAX_PLAN_STEPS = 6

    fun parse(raw: String): AgentStep = try {
        parseInner(raw)
    } catch (e: Exception) {
        AgentStep(
            "",
            AgentAction.Invalid("malformed reply: ${e.javaClass.simpleName}")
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
                    val total = batch.length()
                    val planned = (0 until minOf(total, MAX_PLAN_STEPS))
                        .mapNotNull { i -> batch.optJSONObject(i)?.let { toAction(it, say) } }
                    val cut = planned.indexOfFirst { it.isTerminal() }
                    val trimmed = if (cut >= 0) planned.take(cut + 1) else planned
                    if (trimmed.isNotEmpty()) {
                        val dropped = (total - planned.size).coerceAtLeast(0)
                        return AgentStep(
                            say, trimmed.first(), trimmed.drop(1),
                            done = doneFlag, droppedActions = dropped
                        )
                    }
                }
                val stepsArr = parsed.optJSONArray("steps")
                if (stepsArr != null && stepsArr.length() > 0) {
                    val total = stepsArr.length()
                    val planned = (0 until minOf(total, MAX_PLAN_STEPS))
                        .mapNotNull { i -> stepsArr.optJSONObject(i)?.let { toAction(it, say) } }
                    val cut = planned.indexOfFirst { it.isTerminal() }
                    val trimmed = if (cut >= 0) planned.take(cut + 1) else planned
                    if (trimmed.isNotEmpty()) {
                        val dropped = (total - planned.size).coerceAtLeast(0)
                        return AgentStep(
                            say, trimmed.first(), trimmed.drop(1),
                            done = doneFlag, droppedActions = dropped
                        )
                    }
                }
                if (say.isNotBlank()) {
                    // A say-only object with done=false is a protocol miss, not a finished task:
                    // narrate the line but ask for an action on the next turn.
                    return if (doneFlag) AgentStep(say, AgentAction.Done(say), done = true)
                    else AgentStep(say, AgentAction.Invalid("say-only reply without action"), done = false)
                }
            }
        }
        // A bare top-level JSON array is accepted: wrap it as an actions batch.
        if (json == null) {
            val arr = extractArray(cleaned)
            if (arr != null) {
                val batch = runCatching { JSONArray(arr) }.getOrNull()
                if (batch != null && batch.length() > 0) {
                    val planned = (0 until minOf(batch.length(), MAX_PLAN_STEPS))
                        .mapNotNull { i -> batch.optJSONObject(i)?.let { toAction(it, "") } }
                    val cut = planned.indexOfFirst { it.isTerminal() }
                    val trimmed = if (cut >= 0) planned.take(cut + 1) else planned
                    if (trimmed.isNotEmpty()) {
                        val total = batch.length()
                        val dropped = (total - planned.size).coerceAtLeast(0)
                        return AgentStep("", trimmed.first(), trimmed.drop(1), done = false, droppedActions = dropped)
                    }
                }
            }
        }
        val plain = cleaned.trim()
        if (plain.isBlank()) {
            return AgentStep("", AgentAction.Invalid("empty model reply"))
        }
        // Genuine prose is a valid final answer; text that still looks like a broken
        // JSON payload must never be spoken verbatim — request a valid action instead.
        if (plain.contains('{') || plain.contains('}') || plain.contains('[') || plain.contains('"')) {
            return AgentStep(
                "",
                AgentAction.Invalid("malformed reply: unparseable JSON-like payload")
            )
        }
        return AgentStep(plain, AgentAction.Done(plain), done = true)
    }

    /** The schema says "id"; older prompts said "index". Read both, id first. */
    private fun idOf(json: JSONObject): Int =
        json.optInt("id", json.optInt("index", -1))

    private fun toAction(json: JSONObject, say: String): AgentAction {
        val type = (json.optString("type").ifBlank { json.optString("op") }).lowercase().trim()
        fun bad(why: String): AgentAction = AgentAction.Stop("Action galat tha ($type): $why")
        fun idRequired(): Pair<Int, AgentAction?> {
            val id = idOf(json)
            return id to if (id < 0) bad("id missing") else null
        }
        return when (type) {
            "tap", "click", "taptool", "tap_tool" -> {
                val label = json.optString("label").trim()
                if (label.isNotBlank()) AgentAction.TapLabel(label)
                else { val (id, err) = idRequired(); err ?: AgentAction.Tap(id) }
            }
            // Coordinate taps bypass the label-based policy gate (a coordinate cannot be
            // checked against "delete"/"pay" labels), so the model must use a screen id.
            "tap_xy", "tap_at" -> bad("use a screen id, not coordinates")
            "tap_grid", "tapgrid", "grid_tap" -> {
                val cell = json.optString("cell").ifBlank { json.optString("grid") }
                    .trim().uppercase()
                if (!cell.matches(Regex("[A-D][1-6]"))) bad("bad grid cell")
                else AgentAction.TapGrid(cell)
            }
            "tap_list_item", "taplistitem", "list_item" -> {
                val index = json.optInt("index", 1)
                if (index < 1) bad("bad list index")
                else AgentAction.TapListItem(index, json.optString("kind").trim())
            }
            "long_press", "longpress" -> {
                val (id, err) = idRequired(); err ?: AgentAction.LongPress(id)
            }
            "type", "type_text", "input", "typetexttool", "typetext", "type_text_tool" -> {
                val text = json.optString("text")
                val label = json.optString("label").trim()
                when {
                    text.isEmpty() -> bad("empty text")
                    label.isNotBlank() -> AgentAction.TypeLabel(label, text)
                    else -> { val (id, err) = idRequired(); err ?: AgentAction.TypeText(id, text) }
                }
            }
            "type_and_submit", "typeandsubmit", "type_submit" -> {
                val text = json.optString("text")
                val label = json.optString("label").trim()
                when {
                    text.isEmpty() -> bad("empty text")
                    label.isNotBlank() -> AgentAction.TypeAndSubmitLabel(label, text)
                    else -> {
                        val (id, err) = idRequired()
                        err ?: AgentAction.TypeAndSubmit(id, text)
                    }
                }
            }
            "swipe", "swipetool", "swipe_tool" -> {
                val d = json.optString("direction", json.optString("dir", "up")).lowercase().trim()
                if (d !in setOf("up", "down", "left", "right")) bad("bad swipe direction")
                else AgentAction.Swipe(d)
            }
            "scroll", "scrolltool", "scroll_tool" -> {
                val d = json.optString("direction", json.optString("dir", "down")).lowercase().trim()
                if (d !in setOf("up", "down")) bad("bad scroll direction")
                else AgentAction.Scroll(d)
            }
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "recents", "recent" -> AgentAction.Recents
            "open_app" -> {
                val name = json.optString("name").trim()
                if (name.isEmpty()) bad("app name missing") else AgentAction.OpenApp(name)
            }
            "open_url" -> {
                val url = json.optString("url").trim()
                // Safety refusal is spoken verbatim by the loop; keep it warm Hinglish.
                if (!isSafeUrl(url)) {
                    AgentAction.Stop("Ye link safe nahi lag raha (sirf https aur public websites allowed hain), isliye main ise open nahi karungi.")
                } else {
                    AgentAction.OpenUrl(url)
                }
            }
            "wait" -> AgentAction.Wait(json.optInt("ms", 800).coerceIn(200, 5000))
            "ask", "question" -> {
                val q = json.optString("question").ifBlank { say }.trim()
                if (q.isEmpty()) bad("empty question") else AgentAction.Ask(q)
            }
            "done", "finish" -> AgentAction.Done(
                json.optString("text").ifBlank { say }.ifBlank { "Done." }
            )
            "enter", "ime_enter" -> AgentAction.Enter
            "read_screen", "read", "readscreentool", "read_screen_tool" -> AgentAction.ReadScreen
            "look_at_screen", "lookatscreen", "lookatscreentool", "screenshot", "look" -> AgentAction.LookAtScreen
            "get_context", "getcontext", "context", "memory" -> AgentAction.GetContext
            "wait_for_text", "waitfortext", "wait_text" -> {
                val text = json.optString("text").trim()
                if (text.isEmpty()) bad("empty text")
                else AgentAction.WaitForText(
                    text,
                    json.optInt("timeout", json.optInt("timeout_ms", 4000)).coerceIn(500, 15000)
                )
            }
            "web_search", "websearch", "search_web", "google" -> {
                val query = json.optString("query").ifBlank { json.optString("text") }.trim()
                if (query.isEmpty()) bad("empty query") else AgentAction.WebSearch(query)
            }
            "scroll_to_text", "scrolltotext", "find_scroll" -> {
                val text = json.optString("text").trim()
                if (text.isEmpty()) bad("empty text")
                else AgentAction.ScrollToText(
                    text,
                    json.optInt("max", json.optInt("max_scrolls", 4)).coerceIn(1, 12)
                )
            }
            "sms_read" -> AgentAction.SmsRead(json.optString("filter", "latest").trim().ifBlank { "latest" })
            "sms_send" -> {
                val to = json.optString("to").trim()
                val text = json.optString("text")
                if (to.isEmpty() || text.isEmpty()) bad("recipient or text missing")
                else AgentAction.SmsSend(to, text)
            }
            "wa_send", "whatsapp_send" -> {
                val to = json.optString("to").ifBlank { json.optString("contact") }.trim()
                val text = json.optString("text")
                if (to.isEmpty() || text.isEmpty()) bad("recipient or text missing")
                else AgentAction.WaSend(to, text)
            }
            "wa_read", "whatsapp_read" -> AgentAction.WaRead(json.optString("filter", "latest").trim().ifBlank { "latest" })
            "wa_reply", "whatsapp_reply" -> {
                val to = json.optString("to").ifBlank { json.optString("contact") }.trim()
                val text = json.optString("text")
                if (to.isEmpty() || text.isEmpty()) bad("recipient or text missing")
                else AgentAction.WaReply(to, text)
            }
            "call", "make_call", "dial" -> {
                val to = json.optString("to").ifBlank { json.optString("contact") }.trim()
                if (to.isEmpty()) bad("number or name missing") else AgentAction.Call(to)
            }
            "stop", "abort" -> AgentAction.Stop(json.optString("reason").ifBlank { say }.ifBlank { "Stopped." })
            else -> AgentAction.Stop("I didn't understand this action: ${type.ifBlank { "missing" }}")
        }
    }

    /** Only http(s) or a bare host; blocks javascript:, file:, intent:, data: and control chars. */
    fun isSafeUrl(raw: String): Boolean {
        if (raw.isBlank() || raw.length > 2048) return false
        if (raw.any { it.isWhitespace() || it.code < 32 || it.code == 127 }) return false
        val lower = raw.lowercase()
        val schemeIdx = lower.indexOf("://")
        val colonIdx = lower.indexOf(':')
        if (schemeIdx >= 0) {
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        } else if (colonIdx > 0 && lower.substring(0, colonIdx).all { it.isLetter() || it == '+' || it == '-' || it == '.' }) {
            return false
        }
        val hostPart = lower.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPart.isBlank() || hostPart.startsWith(".") || hostPart.endsWith(".")) return false
        if (hostPart.contains('@')) return false
        val host = hostPart.substringBefore(':')
        if (!host.matches(Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$"))) return false
        // The shape regex also accepts raw IP literals (127.0.0.1, 169.254.169.254) and
        // local mDNS names; reject loopback/private/link-local targets here so a model-
        // proposed or screen-injected URL cannot probe the local network. Plain http
        // public hosts stay parseable; only the address class is rejected.
        if (WebUrlPolicy.isPrivateHost(host)) return false
        return true
    }

    /**
     * Finds the first balanced JSON object that actually parses, even when the model
     * added prose/braces around it or the first brace candidate is malformed.
     */
    private fun extractObject(text: String): String? {
        var from = 0
        while (true) {
            val start = text.indexOf('{', from)
            if (start < 0) return null
            val candidate = balancedSubstring(text, start, '{', '}')
            if (candidate != null && runCatching { JSONObject(candidate) }.isSuccess) return candidate
            from = start + 1
        }
    }

    private fun balancedSubstring(text: String, start: Int, open: Char, close: Char): String? {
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
                c == open -> depth++
                c == close -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** Finds the first top-level array that actually parses, or null. */
    private fun extractArray(text: String): String? {
        var from = 0
        while (true) {
            val start = text.indexOf('[', from)
            if (start < 0) return null
            val candidate = balancedSubstring(text, start, '[', ']')
            if (candidate != null && runCatching { JSONArray(candidate) }.isSuccess) return candidate
            from = start + 1
        }
    }
}
