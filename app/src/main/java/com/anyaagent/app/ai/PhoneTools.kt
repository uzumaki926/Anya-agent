package com.anyaagent.app.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Gemini function declarations for actions Anya can already perform on the phone.
 *
 * Kept short on purpose: every declaration is resent on each request, so descriptions
 * stay one line and only action-like utterances ask for tools at all.
 */
object PhoneTools {

    val declarations: JSONArray by lazy {
        JSONArray()
            .put(
                tool(
                    "run_automation_task",
                    "Use for multi-step phone tasks that need screens, taps, typing or several apps " +
                        "(e.g. message someone on Instagram, fill a form, order food). Pass the full goal.",
                    mapOf("goal" to string("Complete task in the user's language")),
                    listOf("goal")
                )
            )
            .put(
                tool(
                    "open_app",
                    "Open an installed app by name.",
                    mapOf("name" to string("App name, e.g. WhatsApp or Instagram")),
                    listOf("name")
                )
            )
            .put(
                tool(
                    "set_alarm",
                    "Set an alarm at a 24-hour time.",
                    mapOf(
                        "hour" to integer("Hour 0-23"),
                        "minute" to integer("Minute 0-59")
                    ),
                    listOf("hour", "minute")
                )
            )
            .put(
                tool(
                    "set_timer",
                    "Set a countdown timer in seconds.",
                    mapOf("seconds" to integer("Duration in seconds")),
                    listOf("seconds")
                )
            )
            .put(
                tool(
                    "set_reminder",
                    "Add a reminder with a natural time like '7:30 am' or 'kal subah 8 baje'.",
                    mapOf(
                        "text" to string("What to remember"),
                        "time" to string("When to remind"),
                        "repeat" to enum("Repeat", "none", "daily", "weekly")
                    ),
                    listOf("text", "time")
                )
            )
            .put(
                tool(
                    "list_reminders",
                    "List the saved reminders.",
                    emptyMap()
                )
            )
            .put(
                tool(
                    "cancel_reminder",
                    "Cancel reminders matching a word, or all reminders.",
                    mapOf("query" to string("Reminder text to match, or all")),
                    listOf("query")
                )
            )
            .put(tool("torch", "Toggle the phone flashlight.", emptyMap()))
            .put(
                tool(
                    "volume",
                    "Raise or lower media volume.",
                    mapOf("direction" to enum("Direction", "up", "down")),
                    listOf("direction")
                )
            )
            .put(
                tool(
                    "media",
                    "Control music or video playback.",
                    mapOf("action" to enum("Action", "play", "pause", "next", "previous")),
                    listOf("action")
                )
            )
            .put(
                tool(
                    "call",
                    "Call a contact name or phone number.",
                    mapOf("to" to string("Contact name or phone number")),
                    listOf("to")
                )
            )
            .put(
                tool(
                    "send_whatsapp",
                    "Send a WhatsApp message to a contact or number.",
                    mapOf(
                        "to" to string("Contact name or phone number"),
                        "text" to string("Message text")
                    ),
                    listOf("to", "text")
                )
            )
            .put(
                tool(
                    "send_sms",
                    "Open or send an SMS to a contact or number.",
                    mapOf(
                        "to" to string("Contact name or phone number"),
                        "text" to string("Message text")
                    ),
                    listOf("to", "text")
                )
            )
            .put(
                tool(
                    "read_sms",
                    "Read the latest or unread SMS messages.",
                    mapOf("filter" to enum("Filter", "latest", "unread"))
                )
            )
            .put(
                tool(
                    "read_whatsapp",
                    "Read recent WhatsApp/message notifications.",
                    mapOf("filter" to enum("Filter", "latest", "unread"))
                )
            )
            .put(
                tool(
                    "open_settings",
                    "Open a phone settings page.",
                    mapOf(
                        "section" to enum(
                            "Settings section",
                            "main", "wifi", "bluetooth", "display", "sound",
                            "battery", "storage", "apps"
                        )
                    ),
                    listOf("section")
                )
            )
            .put(
                tool(
                    "wifi",
                    "Open the Wi-Fi panel (Android does not allow apps to toggle it silently).",
                    mapOf("on" to boolean("Want Wi-Fi on or off")),
                    listOf("on")
                )
            )
            .put(
                tool(
                    "bluetooth",
                    "Open Bluetooth settings (Android does not allow silent toggling).",
                    mapOf("on" to boolean("Want Bluetooth on or off")),
                    listOf("on")
                )
            )
            .put(
                tool(
                    "web_search",
                    "Search the web in the browser/Google app.",
                    mapOf("query" to string("Search query")),
                    listOf("query")
                )
            )
            .put(
                tool(
                    "youtube_search",
                    "Search YouTube for a song or video.",
                    mapOf("query" to string("Search query")),
                    listOf("query")
                )
            )
            .put(
                tool(
                    "navigate",
                    "Open directions to a place in Maps.",
                    mapOf("place" to string("Place or address")),
                    listOf("place")
                )
            )
            .put(
                tool(
                    "read_screen",
                    "Read the text currently shown on screen (needs Screen Control).",
                    emptyMap()
                )
            )
            .put(
                tool(
                    "screen_action",
                    "Navigate the current screen: back, home, recents, scroll_up, scroll_down.",
                    mapOf(
                        "action" to enum("Action", "back", "home", "recents", "scroll_up", "scroll_down")
                    ),
                    listOf("action")
                )
            )
            .put(
                tool(
                    "screenshot",
                    "Take a screenshot and save it to Gallery.",
                    emptyMap()
                )
            )
    }

    private const val LATIN_PREFIX_MIN_LEN = 4
    private val DEVANAGARI_CODE_RANGE = 0x0900..0x097F
    private val whitespaceRegex = Regex("\\s+")

    /**
     * All action cues. Existing cues are kept; the added ones cover common Indian
     * commands (cab/ride, reminders, wake/alarm, messaging and dialing).
     */
    private val ACTION_CUES: List<String> = listOf(
        "alarm", "timer", "reminder", "remind", "yaad dil", "yaad dila", "yaad dilana",
        "utha", "uth", "jaga", "wake",
        "khol", "open", "launch", "chalu", "start", "band kar", "band karo",
        "bhej", "send", "message", "msg", "text", "whatsapp", "sms", "call", "dial", "phone",
        "torch", "flash", "volume", "awaz", "sound", "play", "bajao", "pause", "roko",
        "wifi", "wi-fi", "bluetooth", "setting", "set kar", "laga",
        "search", "dhoond", "khoj", "google", "youtube",
        "navigate", "maps", "rasta", "direction",
        "screenshot", "screen", "photo", "share",
        "scroll", "back", "wapas", "home", "recents", "recording", "record",
        "order", "book", "install", "download", "upload", "comment", "follow",
        "subscribe", "like", "checkout", "buy", "form", "fill", "bhar", "likh",
        // Cab / auto / ride-hailing.
        "cab", "cabs", "taxi", "uber", "ola", "rapido", "auto", "rickshaw", "ride",
        // Devanagari equivalents (substring/phrase matched, see [buildCueRegex]).
        "अलार्म", "याद दिला", "याद दिलाना", "उठा", "खोलो", "भेजो",
        "कॉल", "फोन", "मैसेज", "व्हाट्सएप"
    )

    /** Cue patterns compiled once; [looksLikeAction] runs them against each utterance. */
    private val actionCueRegexes: List<Regex> = ACTION_CUES.map { buildCueRegex(it) }

    /**
     * Builds the matcher for one cue:
     *  - Devanagari cues: whitespace-flexible literal phrase/substring (script-appropriate
     *    for inflections and conjuncts, no Latin-only boundaries).
     *  - Single Latin word (length >= [LATIN_PREFIX_MIN_LEN]): a whole token OR a stem-prefix
     *    match, so "open" catches opens/opened/opening and "call" catches calling/called,
     *    while an internal substring (e.g. "call" inside another token) never matches.
     *  - Short Latin words: whole token only.
     *  - Multi-word Latin/Hinglish cues: escaped tokens joined by flexible whitespace with a
     *    leading word boundary; the final verb stem may carry an inflection ("khol" -> "kholo").
     */
    private fun buildCueRegex(cue: String): Regex {
        val tokens = cue.trim().lowercase().split(whitespaceRegex).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Regex("^$")
        val devanagari = cue.any { it.code in DEVANAGARI_CODE_RANGE }
        if (devanagari) {
            return Regex(tokens.joinToString("\\s+") { Regex.escape(it) })
        }
        return if (tokens.size == 1) {
            val stem = Regex.escape(tokens[0])
            if (tokens[0].length >= LATIN_PREFIX_MIN_LEN) {
                Regex("(?<![\\p{L}\\p{N}])$stem[\\p{L}\\p{N}]*")
            } else {
                Regex("(?<![\\p{L}\\p{N}])$stem(?![\\p{L}\\p{N}])")
            }
        } else {
            val head = tokens.dropLast(1).joinToString("\\s+") { Regex.escape(it) }
            val last = Regex.escape(tokens.last())
            Regex("(?<![\\p{L}\\p{N}])$head\\s+$last[\\p{L}\\p{N}]*")
        }
    }

    /**
     * Cheap gate so plain chat does not pay for the tool declarations on every turn.
     * Token-aware cue matching; see [buildCueRegex] for the exact rules.
     */
    fun looksLikeAction(raw: String): Boolean {
        val text = raw.lowercase().trim()
        if (text.length < 3) return false
        return actionCueRegexes.any { it.containsMatchIn(text) }
    }

    private fun tool(
        name: String,
        description: String,
        props: Map<String, JSONObject>,
        required: List<String> = emptyList()
    ): JSONObject {
        val tool = JSONObject()
            .put("name", name)
            .put("description", description)
        if (props.isNotEmpty()) {
            val properties = JSONObject()
            props.forEach { (key, value) -> properties.put(key, value) }
            val parameters = JSONObject()
                .put("type", "OBJECT")
                .put("properties", properties)
            if (required.isNotEmpty()) parameters.put("required", JSONArray(required))
            tool.put("parameters", parameters)
        }
        return tool
    }

    private fun string(description: String): JSONObject =
        JSONObject().put("type", "STRING").put("description", description)

    private fun integer(description: String): JSONObject =
        JSONObject().put("type", "INTEGER").put("description", description)

    private fun boolean(description: String): JSONObject =
        JSONObject().put("type", "BOOLEAN").put("description", description)

    private fun enum(description: String, vararg values: String): JSONObject {
        val array = JSONArray()
        values.forEach { array.put(it) }
        return JSONObject()
            .put("type", "STRING")
            .put("description", description)
            .put("enum", array)
    }
}
