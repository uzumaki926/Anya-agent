package com.anyaagent.app.agent

/**
 * Sabse bada token bachane wala hissa: fixed commands (alarm, volume, time,
 * app kholo) yahan solve hote hain aur model ko bhejе hi nahi jaate.
 *
 * Har match ek confidence deta hai. [THRESHOLD] se kam confidence par kaam
 * model ko diya jaata hai, taaki galat command galti se na chal jaaye.
 */
sealed interface Intent {
    data class OpenApp(val name: String) : Intent
    data class SetAlarm(val hour: Int, val minute: Int) : Intent
    data class SetTimer(val seconds: Int) : Intent
    data class SetReminder(val text: String, val whenMillis: Long, val repeat: String = "none") : Intent
    data object ListReminders : Intent
    data class CancelReminder(val query: String) : Intent
    data class Volume(val up: Boolean) : Intent
    data class Media(val key: String) : Intent
    data object Torch : Intent
    data object Time : Intent
    data object Battery : Intent
    data object Back : Intent
    data object Home : Intent
    data object Recents : Intent
    data class Scroll(val direction: String) : Intent
    data class WebSearch(val query: String) : Intent
    data class YouTubeSearch(val query: String) : Intent

    /** "pehla wala lagao", "iske neeche wala" — tap the Nth result of the last search. */
    data class TapResult(val index: Int) : Intent
    data class Dial(val name: String) : Intent
    data class Message(val target: String, val body: String, val whatsapp: Boolean = false) : Intent
    data class OpenSettings(val section: String) : Intent
    data class Wifi(val on: Boolean) : Intent
    data class Bluetooth(val on: Boolean) : Intent
    data class ConnectDevice(val kind: String, val target: String) : Intent
    data object Report : Intent
    data object ListTabs : Intent
    data class Chat(val text: String) : Intent
    data class ReadLink(val url: String) : Intent
    data class ShareFile(val kind: String, val text: String) : Intent
    data class AskInfo(val query: String) : Intent
    data class Navigate(val place: String) : Intent
    data object Camera : Intent
    data object Screenshot : Intent
}

data class Route(val intent: Intent, val confidence: Double)

object CommandRouter {

    /** Isse neeche confidence ho to model ko poocha jaata hai. */
    const val THRESHOLD = 0.75

    /** Result-list ke pointer words — inhe song search ki query nahi banana. */
    private val ORDINAL_POINTERS = setOf(
        "first", "pehla", "pehle", "second", "doosra", "dusra", "third", "teesra", "tisra",
        "next", "agla", "agle", "neeche", "niche", "upar"
    )

    private val NUMBERS = mapOf(
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "chaar" to 4, "paanch" to 5,
        "panch" to 5, "chhe" to 6, "che" to 6, "saat" to 7, "sat" to 7, "aath" to 8,
        "nau" to 9, "das" to 10, "gyarah" to 11, "barah" to 12, "one" to 1, "two" to 2,
        "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12
    )

    /**
     * "torch on karo aur 7 baje ka alarm lagao" -> two sentences. Only splits on a small
     * set of joiners, and only into 2-3 parts, so an ordinary sentence is left alone.
     */
    fun splitCompound(raw: String): List<String> {
        // Never split inside "call karo aur bolo ki ..." or "message bhejo ki ..."
        val lower = raw.lowercase()
        if (Regex("\\b(?:ki|that|bolo|likho)\\b").containsMatchIn(lower)) return listOf(raw)
        val parts = raw.split(Regex("\\s+(?:aur|and|then)\\s+|\\s*,\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.size in 2..3) parts else listOf(raw)
    }

    fun route(raw: String): Route? {
        val text = raw.lowercase().trim().trimEnd('.', '!', '?')
        // "hi" and "ji" are two letters: answer them as chat before the length guard,
        // otherwise they fall through to the screen agent and it starts tapping apps.
        if (isChitChat(text)) return Route(Intent.Chat(raw), 0.9)
        if (text.length < 3) return null

        alarm(text)?.let { return it }
        reminder(text)?.let { return it }
        timer(text)?.let { return it }
        volume(text)?.let { return it }
        media(text)?.let { return it }
        torch(text)?.let { return it }
        time(text)?.let { return it }
        battery(text)?.let { return it }
        scroll(text)?.let { return it }
        followUp(text)?.let { return it }
        playSong(text)?.let { return it }
        webSearch(text)?.let { return it }
        dial(text)?.let { return it }
        message(text)?.let { return it }
        navigate(text)?.let { return it }
        camera(text)?.let { return it }
        screenshot(text)?.let { return it }
        report(text)?.let { return it }
        listTabs(text)?.let { return it }
        chat(text)?.let { return it }
        readLink(text)?.let { return it }
        shareFile(text)?.let { return it }
        ask(text)?.let { return it }
        connectivity(text)?.let { return it }
        openSettings(text)?.let { return it }
        nav(text)?.let { return it }
        openApp(text)?.let { return it }
        return null
    }

    // ------------------------------------------------------------------ alarm

    private fun alarm(text: String): Route? {
        val keyword = Regex("(alarm|अलार्म|wake me)")
        if (!keyword.containsMatchIn(text)) return null
        val time = parseTime(text)
        return if (time != null) {
            Route(Intent.SetAlarm(time.first, time.second), 0.95)
        } else {
            Route(Intent.SetAlarm(7, 0), 0.5) // waqt not found: model se poochhenge
        }
    }

    /** "7 baje", "7:30 am", "saat baje", "7 bajkar 15", "set an alarm for 6 am" */
    private fun parseTime(text: String): Pair<Int, Int>? {
        val colon = Regex("(\\d{1,2})[:.](\\d{2})").find(text)
        if (colon != null) {
            val hour = colon.groupValues[1].toIntOrNull() ?: return null
            val minute = colon.groupValues[2].toIntOrNull() ?: return null
            return to24(hour, minute, text)
        }
        // "7 baje", "saat baje", "7 bajkar 15": number ke turant baad baje/bajkar aata hai.
        // (Pehle ka regex "alarm 6 baje" me "alarm 6" kha jaata tha aur waqt na milta.)
        val baje = Regex("(\\d{1,2}|[a-z]+)\\s*(?:baje|bajkar|o'?clock)\\s*(\\d{1,2})?").find(text)
        if (baje != null) {
            val head = baje.groupValues[1]
            val hour = head.toIntOrNull() ?: NUMBERS[head]
            if (hour != null) {
                val minute = baje.groupValues[2].toIntOrNull() ?: 0
                return to24(hour, minute, text)
            }
        }
        // "6 am", "7 pm", "wake me at 5 am"
        val ampm = Regex("(\\d{1,2}|[a-z]+)\\s*(am|pm)\\b").find(text)
        if (ampm != null) {
            val head = ampm.groupValues[1]
            val hour = head.toIntOrNull() ?: NUMBERS[head]
            if (hour != null) return to24(hour, 0, text)
        }
        return null
    }

    private fun to24(hour: Int, minute: Int, text: String): Pair<Int, Int>? {
        if (minute !in 0..59) return null
        var h = hour
        if (text.contains("pm") && h in 1..11) h += 12
        if (text.contains("am") && h == 12) h = 0
        if (h !in 0..23) return null
        return h to minute
    }

    // ------------------------------------------------------------------ reminders

    private fun reminder(text: String): Route? {
        if (Regex("(?:show|list|kya|mere)\\s+(?:all\\s+|my\\s+)?reminders?|reminders?\\s+(?:dikhao|batao|list)").containsMatchIn(text)) {
            return Route(Intent.ListReminders, 0.9)
        }
        val cancelMatch = Regex("(?:cancel|delete|remove|hatao)\\s+(?:my\\s+)?reminder(?:s)?(?:\\s+(?:for|about|ka))?\\s*(.*)")
            .find(text)
        if (cancelMatch != null) {
            val q = cancelMatch.groupValues[1].trim().ifBlank { "all" }
            return Route(Intent.CancelReminder(q), 0.85)
        }
        if (!Regex("(remind me|yaad dilana|yaad dila\\s*do|reminder)").containsMatchIn(text)) return null
        val whenMs = com.anyaagent.app.core.ReminderStore.parseTime(text) ?: return null
        val cleaned = text
            .replace(Regex("^(?:please\\s+)?(?:remind me(?:\\s+to)?|mujhe\\s+yaad\\s+dilana(?:\\s+ki)?|yaad\\s+dila\\s*do(?:\\s+ki)?|set\\s+(?:a\\s+)?reminder(?:\\s+for|to)?)\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(?:in\\s+\\d+\\s+(?:minutes?|mins?|hours?|hrs?|seconds?|secs?)|\\d+\\s+(?:minute|min|ghante|ghanta)\\s+baad|at\\s+\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?|\\d{1,2}\\s*baje|tomorrow|kal|subah|shaam|raat)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Reminder" }
        val repeat = when {
            text.contains("daily") || text.contains("roz") || text.contains("every day") -> "daily"
            text.contains("weekly") || text.contains("every week") -> "weekly"
            else -> "none"
        }
        return Route(Intent.SetReminder(cleaned, whenMs, repeat), 0.9)
    }

    // ------------------------------------------------------------------ timer

    private fun timer(text: String): Route? {
        if (!Regex("(timer|टाइमर)").containsMatchIn(text)) return null
        val match = Regex("(\\d{1,3}|[a-z]+)\\s*(minute|min|मिनट|second|sec|सेकंड)")
            .find(text) ?: return Route(Intent.SetTimer(300), 0.5)
        val head = match.groupValues[1]
        val amount = head.toIntOrNull() ?: NUMBERS[head] ?: return Route(Intent.SetTimer(300), 0.5)
        val unit = match.groupValues[2]
        val seconds = if (unit.startsWith("min") || unit == "मिनट") amount * 60 else amount
        return Route(Intent.SetTimer(seconds.coerceIn(5, 86_400)), 0.95)
    }

    // ----------------------------------------------------------------- volume

    private fun volume(text: String): Route? {
        if (!short(text)) return null
        if (!Regex("(volume|आवाज़|awaaz|sound)").containsMatchIn(text)) return null
        val up = Regex("(badhao|badha|up|increase|tez|zyada|बढ़ाओ)").containsMatchIn(text)
        val down = Regex("(kam|down|decrease|dheere|घटाओ|म्यूट)").containsMatchIn(text)
        return when {
            up && !down -> Route(Intent.Volume(true), 0.95)
            down && !up -> Route(Intent.Volume(false), 0.95)
            else -> null
        }
    }

    /**
     * Sirf chhote, saaf media commands. "video chalao youtube par" ek task hai,
     * usko media key samajh lena galti hogi — wo model ke paas jaayega.
     */
    private fun media(text: String): Route? {
        val clean = text
            .replace(Regex("\\b(please|zara|karo|kar do|de|na|mera|meri)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return when (clean) {
            "play", "gaana chalao", "song chalao", "music chalao", "bajao",
            "गाना चलाओ", "गाना बजाओ", "संगीत चलाओ" -> Route(Intent.Media("play"), 0.95)
            "pause", "roko", "band karo", "रोको", "बंद करो",
            "band", "gaana band", "song band", "music band", "gaana roko", "song roko",
            "music roko", "gaana pause", "music pause", "song pause" -> Route(Intent.Media("pause"), 0.95)
            "chalu", "gaana chalu", "song chalu", "music chalu", "gaana chalao dobara" ->
                Route(Intent.Media("play"), 0.95)
            "next", "agla", "agla gaana", "next song", "agla song", "अगला गाना" ->
                Route(Intent.Media("next"), 0.95)
            "previous", "pichla", "pichla gaana", "previous song", "pichla song", "पिछला गाना" ->
                Route(Intent.Media("previous"), 0.95)
            else -> null
        }
    }

    /** Chhoti command hi local chalti hai; lambi baat task hoti hai. */
    private fun short(text: String, max: Int = 5): Boolean =
        text.split(Regex("\\s+")).count { it.isNotBlank() } <= max

    private fun torch(text: String): Route? =
        if (short(text) && Regex("(torch|flashlight|टॉर्च|फ्लैश)").containsMatchIn(text)) {
            Route(Intent.Torch, 0.95)
        } else {
            null
        }

    private fun time(text: String): Route? =
        if (short(text) && Regex("(kya time|kitne baje|samay|what time|समय|कितने बजे|क्या समय|कितना बजा)").containsMatchIn(text)) {
            Route(Intent.Time, 0.95)
        } else {
            null
        }

    private fun battery(text: String): Route? =
        if (short(text) && Regex("(battery|बैटरी|charge kitni|चार्ज कितना|चार्ज कितनी)").containsMatchIn(text)) {
            Route(Intent.Battery, 0.9)
        } else {
            null
        }

    private fun scroll(text: String): Route? {
        if (!short(text)) return null
        if (!Regex("(scroll|स्क्रॉल)").containsMatchIn(text)) return null
        val down = Regex("(down|neeche|niche|नीचे)").containsMatchIn(text)
        val up = Regex("(up|upar|ऊपर)").containsMatchIn(text)
        return when {
            down -> Route(Intent.Scroll("down"), 0.9)
            up -> Route(Intent.Scroll("up"), 0.9)
            else -> null
        }
    }

    /**
     * Apps where "search karo" means a search INSIDE that app, not a web search.
     * The router must not swallow those — the screen agent handles them.
     */
    private val OTHER_APPS = listOf(
        "whatsapp", "whats app", "insta", "instagram", "telegram", "gmail", "mail",
        "contact", "phone", "dialer", "setting", "gallery", "photo", "file", "play store",
        "playstore", "amazon", "flipkart", "myntra", "zomato", "swiggy", "uber", "ola",
        "linkedin", "twitter", "facebook", "snapchat", "spotify", "netflix", "hotstar",
        "paytm", "phonepe", "gpay", "notes", "calendar", "clock", "message", "sms"
    )

    private fun mentionsOtherApp(text: String): Boolean =
        OTHER_APPS.any { text.contains(it) }

    /**
     * "pehla wala video lagao", "iske neeche wala", "agla video" — the user is pointing at
     * the result list that is already on screen (after a search Anya did a moment ago).
     */
    private fun followUp(text: String): Route? {
        val t = text.lowercase()
        val wantsPlay = listOf("lagao", "chalao", "play", "bajao", "kholo", "start", "chalu").any { t.contains(it) }
        val points = listOf(
            "pehla", "pehle wala", "first", "upar wala", "sabse upar",
            "doosra", "dusra", "second", "teesra", "tisra", "third",
            "neeche wala", "neeche", "niche", "agla", "next", "agle"
        )
        if (!wantsPlay || points.none { t.contains(it) }) return null
        val index = when {
            listOf("doosra", "dusra", "second").any { t.contains(it) } -> 1
            listOf("teesra", "tisra", "third").any { t.contains(it) } -> 2
            listOf("neeche", "niche", "agla", "next", "agle").any { t.contains(it) } ->
                com.anyaagent.app.core.LastResult.nextIndex()
            else -> 0
        }
        if (!com.anyaagent.app.core.LastResult.hasList()) return null
        return Route(Intent.TapResult(index), 0.85)
    }

    /** "chalrey chalrey wala song play karo" / "play parvati song" -> YouTube search. */
    private fun playSong(text: String): Route? {
        if (mentionsOtherApp(text)) return null
        // Verb first ("play parvati song", "bajao X") or verb last ("X play karo").
        val verbFirst = Regex(
            "^(?:play|bajao|baja\\s+do|chalao|chala\\s+do|sunao)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        val verbLast = Regex(
            "^(.+?)\\s+(?:play karo|play kar do|play|bajao|baja do|chalao|chala do|sunao)\\b",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        val raw = verbFirst ?: verbLast ?: return null
        val query = cleanQuery(raw).replace(
            Regex("\\b(song|gaana|gana|video|wala|wali|wal|please|zara|youtube|par|pe|on|mujhe|ek|koi|mera|meri|kuch|bhai|yaar|chal|chalao)\\b", RegexOption.IGNORE_CASE),
            " "
        ).replace(Regex("\\s+"), " ").trim()
        if (query.length < 2) return null
        // "first video chalao", "pehla wala chalao": ye result list ka pointer hai, gaana nahi.
        if (ORDINAL_POINTERS.contains(query)) return null
        return Route(Intent.YouTubeSearch(query), 0.85)
    }

    private fun webSearch(text: String): Route? {
        if (mentionsOtherApp(text)) return null
        // Two shapes: "google par X search karo" (query before the verb) and
        // "search karo X" / "google search X" (query after it). Reading only the first
        // shape sent "google search github" to the model with an empty query.
        val beforeVerb = Regex(
            "(?:google|browser|youtube)\\s*(?:\\b(?:par|per|pe|on|me|mein)\\b)?\\s*(.+?)\\s*(?:search|dhundo|khojo|dhoondo)",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        val afterVerb = Regex(
            "(?:search|dhundo|khojo|dhoondo)\\s*(?:karo|kar do|kro|please)?\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        val query = listOfNotNull(beforeVerb, afterVerb)
            .map { cleanQuery(it) }
            .firstOrNull { it.length >= 2 }
            ?: return null
        // "YouTube kholo aur search karo <x>" and "play <song>" belong in the YouTube app,
        // not in a Google search page.
        val lower = text.lowercase()
        val wantsYoutube = lower.contains("youtube") || lower.contains("yt ") ||
            lower.contains("play") || lower.contains("bajao") || lower.contains("baja") ||
            lower.contains("gana") || lower.contains("gaana") || lower.contains("song") ||
            lower.contains("gaana") || lower.contains("chalane wala") || lower.contains("chalne wala")
        return Route(if (wantsYoutube) Intent.YouTubeSearch(query) else Intent.WebSearch(query), 0.85)
    }

    /** Drops the filler words a spoken command wraps around the real search term. */
    private fun cleanQuery(raw: String): String = raw
        .replace(
            Regex("\\b(kholo|khol|open|karo|kar|do|de|aur|and|par|pe|on|jaake|jake|please|zara|google|browser|youtube)\\b", RegexOption.IGNORE_CASE),
            " "
        )
        .replace(Regex("\\s+"), " ")
        .trim()
        .removePrefix("for ")

    private fun dial(text: String): Route? {
        // "satyam ko call karo" aur "call karo satyam ko" — dono.
        val name = Regex("(.+?)\\s*(?:ko|se)?\\s*(?:call|phone) (?:karo|lagao|kar do)")
            .find(text)?.groupValues?.get(1)
            ?: Regex("(?:call|phone)\\s*(?:karo|lagao|kar do)\\s+(.+?)(?:\\s+ko)?$")
                .find(text)?.groupValues?.get(1)
            ?: return null
        val cleaned = name
            .replace(Regex("\\b(mujhe|mera|meri|please|zara|ko|se)\\b"), "")
            .trim()
        return if (cleaned.isBlank()) null else Route(Intent.Dial(cleaned), 0.85)
    }

    private fun nav(text: String): Route? = if (!short(text, 3)) null else when {
        text == "back" || text == "wapas" || text == "piche" || text == "pichle page" ||
            text == "वापस" || text == "पीछे" -> Route(Intent.Back, 0.95)
        text == "home" || text == "ghar" || text == "home screen" || text == "होम" ||
            text == "होम स्क्रीन" -> Route(Intent.Home, 0.95)
        text == "recents" || text == "recent apps" || text == "हाल के ऐप" -> Route(Intent.Recents, 0.95)
        else -> null
    }

    /** "vidmate kholo", "open whatsapp", "instagram khol do" */
    private fun openApp(text: String): Route? {
        val openWords = listOf("kholo", "khol do", "khol", "open", "launch", "chalu karo", "खोलो", "खोल दो", "खोल", "चालू करो")
        val word = openWords.firstOrNull { text.contains(it) } ?: return null
        val cleaned = text
            .replace(word, " ")
            .replace(
                Regex("\\b(app|application|please|zara|mera|meri|ko|ka|ki|kar|do|de|na|karo|hi|hello|hey|namaste)\\b"),
                " "
            )
            // "hi, open whatsapp" leaves the comma behind; it is not part of the app name.
            .replace(Regex("[,.;:!?]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return null
        val words = cleaned.split(' ')
        return if (words.size <= 2) Route(Intent.OpenApp(cleaned), 0.9) else null
    }

    // ------------------------------------------------------- offline commands

    /** "ratna ko whatsapp par message bhejo ki main aa raha hoon" */
    private fun message(text: String): Route? {
        val channel = Regex("(whatsapp|sms|message|msg|sandesh|संदेश)")
        if (!channel.containsMatchIn(text)) return null
        if (!Regex("(bhejo|bhej do|bhej|karo|kar do|likho|send)").containsMatchIn(text)) return null
        val target = Regex("(.+?)\\s+ko\\b").find(text)?.groupValues?.get(1)
            ?.replace(
                Regex("\\b(whatsapp|sms|message|msg|par|pe|aur|and|mujhe|mera|meri|please|zara|open|karo|kholo|khol|do|jao|jaake|jaakar|app)\\b"),
                " "
            )
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        if (target.isBlank()) return null

        // If it's a phone number, send directly; if it's a short contact name AND we have
        // a message body, route directly so DeviceActions/WaSend can resolve from Contacts.
        val digits = target.filter { it.isDigit() }
        val body = Regex("\\b(?:ki|that|:)\\s+(.+)$").find(text)?.groupValues?.get(1)?.trim().orEmpty()
        if (digits.length >= 10) {
            return Route(Intent.Message(digits, body, whatsapp = text.contains("whatsapp")), 0.85)
        }
        if (body.isNotBlank() && target.split(" ").size <= 3) {
            return Route(Intent.Message(target, body, whatsapp = text.contains("whatsapp")), 0.85)
        }
        return null
    }

    /** "wifi settings kholo", "bluetooth on karo" */
    /** A link in the request ("ye repo dekho https://github.com/…") is read, not tapped. */
    private fun readLink(text: String): Route? {
        val url = Regex("https?://[^\\s]+").find(text)?.value ?: return null
        return Route(Intent.ReadLink(url.trimEnd('.', ',', ')')), 0.9)
    }

    /** "whatsapp par ye photo bhejo", "video bhejo", "contact bhejo" — a file share. */
    private fun shareFile(text: String): Route? {
        val kind = when {
            text.contains("photo") || text.contains("photo bhej") || text.contains("image bhej") ||
                text.contains("photo bhejo") || text.contains("photo send") -> "photo"
            text.contains("video bhej") || text.contains("video send") -> "video"
            text.contains("apk bhej") || text.contains("apk send") -> "apk"
            text.contains("contact bhej") || text.contains("contact send") ||
                text.contains("number bhej") -> "contact"
            else -> null
        } ?: return null
        if (!text.contains("bhej") && !text.contains("send")) return null
        return Route(Intent.ShareFile(kind, text), 0.85)
    }

    private val CHIT_CHAT = listOf(
        "hello", "hi", "hey", "namaste", "kaise ho", "kya haal", "kya chal raha", "thanks",
        "thank you", "shukriya", "good morning", "good night", "good evening", "tum kaun",
        "tumhara naam", "kya kar rahi ho", "kya kar rahi", "kaisi ho", "how are you",
        "who are you", "your name"
    )

    /** Words that may appear in a greeting and nowhere else. */
    private val CHIT_FILLER = setOf(
        "hi", "hey", "hello", "namaste", "namaskar", "thanks", "thank", "you", "shukriya",
        "good", "morning", "evening", "night", "kaise", "ho", "kya", "haal", "hal", "chal",
        "raha", "rahi", "hai", "kaisi", "tum", "aap", "kaun", "tumhara", "aapka", "naam",
        "kar", "how", "are", "who", "your", "name", "bhai", "yaar", "bro", "ji", "the", "is"
    )

    /**
     * True for a friendly line that is not a task. Every word must be a greeting word:
     * "hi, open whatsapp" is a command with a greeting in front, not small talk.
     */
    private val CHIT_DEVANAGARI = listOf(
        "नमस्ते", "नमस्कार", "हैलो", "हाय", "कैसे हो", "क्या हाल", "कैसी हो", "थैंक्स", "धन्यवाद"
    )

    fun isChitChat(text: String): Boolean {
        val t = text.lowercase().trim()
        if (t.isEmpty() || t.length > 40) return false
        // A greeting written in Devanagari, on its own (no Latin command in the sentence).
        if (CHIT_DEVANAGARI.any { t.contains(it) } && t.none { it in 'a'..'z' }) return true
        val words = t.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        if (words.any { it !in CHIT_FILLER }) return false
        return CHIT_CHAT.any { phrase ->
            if (phrase.length <= 5) Regex("\\b" + Regex.escape(phrase) + "\\b").containsMatchIn(t)
            else t.contains(phrase)
        }
    }

    private fun chat(text: String): Route? {
        if (!isChitChat(text)) return null
        return Route(Intent.Chat(text), 0.9)
    }

    /** "tasks", "kaam list", "kya chal raha hai" — the tab list. */
    private fun listTabs(text: String): Route? {
        val words = listOf("tasks", "task list", "kaam list", "kaam kya", "mere tasks", "kitne task", "tab list")
        if (words.none { text.contains(it) }) return null
        return Route(Intent.ListTabs, 0.9)
    }

    /** "aaj ka match kya hai", "kisne jeeta" — a question, answered by a web search. */
    private fun ask(text: String): Route? {
        // Greetings are not questions.
        if (Regex("\\b(haal|hal|kaise ho|kya haal|namaste|hello|hi)\\b").containsMatchIn(text)) return null
        val words = listOf(
            "kya", "kaun", "kab", "kahan", "kitne", "kitna", "batao", "bata do", "info",
            "news", "score", "match", "kisne", "kyu", "kyun", "kaise", "hua", "what", "who",
            "when", "where", "how many", "tell me"
        )
        // Whole-word match: "whatsapp" must not count as "what".
        val hit = words.any { w ->
            Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(text)
        }
        if (!hit) return null
        val query = text
            .replace(
                Regex("\\b(mujhe|muje|batao|bata do|bata|please|zara|kuch|info|jankari|do|de|de do|dena|ke bare me|ke baare me|about|kaam|ki|ka|ke|hai|hain|tha|thi|bhai|yaar|chahiye|ek|baat|cheez|cheezon|ke liye)\\b", RegexOption.IGNORE_CASE),
                " "
            )
            // "google karo cricket score" / "cricket score search karo": command ke shabd query
            // me nahi jaane chahiye.
            .replace(
                Regex("\\b(google karo|google par|google pe|google me|search karo|search kar do|search|dhundo|dhoondo|khojo|google|browser)\\b", RegexOption.IGNORE_CASE),
                " "
            )
            .replace(Regex("\\s+"), " ")
            .trim()
        if (query.length < 3) return null
        return Route(Intent.AskInfo(query), 0.85)
    }

    /** "report", "kya aaya tha", "missed call batao" — the local call/message summary. */
    private fun report(text: String): Route? {
        val words = listOf(
            "report", "missed call", "who called", "kisne call", "call aaya", "kya aaya",
            "message aaya", "msg aaya", "kya message", "summary", "batao kya aaya", "kya hua tha"
        )
        return if (words.any { text.contains(it) }) Route(Intent.Report, 0.9) else null
    }

    /** "wifi on/off", "bluetooth on/off", "connect <name>" — local, no model call. */
    private fun connectivity(text: String): Route? {
        val wifi = text.contains("wifi") || text.contains("wi-fi") || text.contains("वाईफाई")
        val bt = text.contains("bluetooth") || text.contains("ब्लूटूथ") || text.contains(" bt")
        if (!wifi && !bt) return null
        // "wifi settings kholo" is a settings jump, not a toggle.
        if (text.contains("setting") || text.contains("सेटिंग")) return null
        val off = Regex("\\b(off|band|bnd| बंद|hata|hatao|disconnect)\\b").containsMatchIn(text) ||
            text.contains("band karo") || text.contains("band kar")
        val on = Regex("\\b(on|chalu|chaalu|start|connect)\\b").containsMatchIn(text) ||
            text.contains("chalu karo") || text.contains("chala do")
        if (text.contains("connect") || text.contains("se connect") || text.contains("se judo")) {
            val target = text.replace(
                Regex("\\b(connect|karo|kar do|please|wifi|wi-fi|bluetooth|to|se|ke saath|device|device se|jodo|judo)\\b", RegexOption.IGNORE_CASE),
                " "
            ).replace(Regex("\\s+"), " ").trim()
            if (target.isNotEmpty()) {
                return Route(Intent.ConnectDevice(if (wifi) "wifi" else "bluetooth", target), 0.85)
            }
        }
        if (wifi && off) return Route(Intent.Wifi(false), 0.9)
        if (wifi && on) return Route(Intent.Wifi(true), 0.9)
        if (bt && off) return Route(Intent.Bluetooth(false), 0.9)
        if (bt && on) return Route(Intent.Bluetooth(true), 0.9)
        return null
    }

    private fun openSettings(text: String): Route? {
        if (!Regex("(settings|setting|सेटिंग)").containsMatchIn(text)) return null
        val section = when {
            Regex("(wifi|wi-fi|वाईफाई)").containsMatchIn(text) -> "wifi"
            Regex("(bluetooth|ब्लूटूथ)").containsMatchIn(text) -> "bluetooth"
            Regex("(display|brightness|screen brightness)").containsMatchIn(text) -> "display"
            Regex("(sound|ringtone|silent|mute)").containsMatchIn(text) -> "sound"
            Regex("(battery|power saving)").containsMatchIn(text) -> "battery"
            Regex("(storage|space)").containsMatchIn(text) -> "storage"
            Regex("(apps|application)").containsMatchIn(text) -> "apps"
            else -> "main"
        }
        return Route(Intent.OpenSettings(section), 0.85)
    }

    /** "ratna ke ghar ka rasta", "station tak le chalo" */
    private fun navigate(text: String): Route? {
        val match = Regex("(.+?)\\s*(?:ka rasta|ki rasta|tak le chalo|navigate karo|maps (?:par|pe) (?:kholo|dikhao))")
            .find(text) ?: return null
        val place = match.groupValues[1]
            .replace(Regex("\\b(mujhe|mera|meri|please|zara|ka|ki|ke|rasta|batao)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (place.isBlank()) null else Route(Intent.Navigate(place), 0.85)
    }

    /** "camera kholo", "selfie kheencho" */
    /** "screenshot lo", "screen shot", "स्क्रीनशॉट" — Home ka Screenshot preset bhi yahi hai. */
    private fun screenshot(text: String): Route? {
        if (!short(text, 4)) return null
        return if (Regex("(screenshot|screen shot|screen-shot|स्क्रीनशॉट)").containsMatchIn(text)) {
            Route(Intent.Screenshot, 0.9)
        } else null
    }

    private fun camera(text: String): Route? {
        if (!Regex("(camera|photo|selfie|tasveer|कैमरा|फोटो)").containsMatchIn(text)) return null
        if (!Regex("(kholo|khol do|open|kheencho|khicho|chalu karo|lo)").containsMatchIn(text)) return null
        return Route(Intent.Camera, 0.85)
    }
}
