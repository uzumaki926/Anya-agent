package com.anyaagent.app.agent

import com.anyaagent.app.core.Nlu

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
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "एक" to 1, "दो" to 2, "तीन" to 3, "चार" to 4, "पाँच" to 5, "पांच" to 5,
        "छह" to 6, "छः" to 6, "सात" to 7, "आठ" to 8, "नौ" to 9, "दस" to 10,
        "ग्यारह" to 11, "बारह" to 12
    )

    /** Devanagari digits (०-९) ko ASCII me badal deta hai; baaki text jaisa hai waisa hi rehta hai. */
    private fun toAsciiDigits(text: String): String = text.map { ch ->
        if (ch in '०'..'९') '0' + (ch - '०') else ch
    }.joinToString("")

    /**
     * [ReminderStore.parseTime] sirf Latin samay-shabd samjhta hai, isliye parse karne se
     * pehle Devanagari samay-shabd aur ank-shabd Latin me badal dete hain. Asli text
     * (reminder ka naam) kabhi nahi badalta — ye sirf waqt nikaalne ke liye hai.
     */
    private val TIME_WORDS = mapOf(
        "बजे" to "baje", "बजकर" to "baje", "कल" to "kal", "सुबह" to "subah",
        "शाम" to "shaam", "रात" to "raat", "मिनट" to "minutes", "घंटे" to "ghante",
        "घंटा" to "ghante", "सेकंड" to "seconds"
    )

    private fun spokenTimeText(text: String): String =
        toAsciiDigits(text).split(' ').joinToString(" ") { token ->
            val core = token.trim(',', '.', '!', '?', ':')
            val replacement: String? = TIME_WORDS[core] ?: if (core.any { it.code > 127 }) {
                NUMBERS[core]?.toString()
            } else null
            if (replacement == null) token else token.replace(core, replacement)
        }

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
        if (parts.size !in 2..3) return listOf(raw)
        // Split only when every part is a real local command. This keeps noun phrases like
        // "SMS aur WhatsApp" together and leaves mixed chat+command sentences for the brain
        // instead of turning them into nonsense routes.
        val allLocal = parts.all { part ->
            val routed = route(Nlu.normalize(part))
            routed != null && routed.confidence >= THRESHOLD &&
                routed.intent !is Intent.Chat && routed.intent !is Intent.AskInfo
        }
        return if (allLocal) parts else listOf(raw)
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

    /** "7 baje", "7:30 am", "saat baje", "7 bajkar 15", "set an alarm for 6 am", "सात बजे" */
    private fun parseTime(text: String): Pair<Int, Int>? {
        val ascii = toAsciiDigits(text)
        val colon = Regex("(\\d{1,2})[:.](\\d{2})").find(ascii)
        if (colon != null) {
            val hour = colon.groupValues[1].toIntOrNull() ?: return null
            val minute = colon.groupValues[2].toIntOrNull() ?: return null
            return to24(hour, minute, ascii)
        }
        // "7 baje", "saat baje", "7 bajkar 15", "सात बजे": number ke turant baad baje/bajkar aata hai.
        // (Pehle ka regex "alarm 6 baje" me "alarm 6" kha jaata tha aur waqt na milta.)
        val baje = Regex("(\\d{1,2}|[a-zऀ-ॿ]+)\\s*(?:baje|bajkar|बजे|बजकर|o'?clock)\\s*(\\d{1,2})?").find(ascii)
        if (baje != null) {
            val head = baje.groupValues[1]
            val hour = head.toIntOrNull() ?: NUMBERS[head]
            if (hour != null) {
                val minute = baje.groupValues[2].toIntOrNull() ?: 0
                return to24(hour, minute, ascii)
            }
        }
        // "6 am", "7 pm", "wake me at 5 am"
        val ampm = Regex("(\\d{1,2}|[a-zऀ-ॿ]+)\\s*(am|pm)\\b").find(ascii)
        if (ampm != null) {
            val head = ampm.groupValues[1]
            val hour = head.toIntOrNull() ?: NUMBERS[head]
            if (hour != null) return to24(hour, 0, ascii)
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
        if (Regex("(?:show|list|kya|mere)\\s+(?:all\\s+|my\\s+)?reminders?|reminders?\\s+(?:dikhao|batao|list)|मेरे\\s+रिमाइंडर|रिमाइंडर\\s+(?:दिखाओ|बताओ|लिस्ट)").containsMatchIn(text)) {
            return Route(Intent.ListReminders, 0.9)
        }
        val cancelMatch = Regex("(?:cancel|delete|remove|hatao|रद्द करो|हटाओ|मिटाओ)\\s+(?:my\\s+|मेरा\\s+)?(?:reminders?|रिमाइंडर)(?:\\s+(?:for|about|ka|के लिए))?\\s*(.*)")
            .find(text)
            ?: Regex("रिमाइंडर\\s+(?:हटाओ|रद्द करो|मिटाओ)(?:\\s+(?:मेरा|वाला))?\\s*(.*)").find(text)
        if (cancelMatch != null) {
            val q = cancelMatch.groupValues[1].trim().ifBlank { "all" }
            return Route(Intent.CancelReminder(q), 0.85)
        }
        if (!Regex("(remind me|yaad dilana|yaad dila\\s*do|reminder|याद दिलाना|याद दिला\\s*दो|रिमाइंडर)").containsMatchIn(text)) return null
        val whenMs = com.anyaagent.app.core.ReminderStore.parseTime(spokenTimeText(text)) ?: return null
        val cleaned = text
            .replace(Regex("^(?:please\\s+)?(?:remind me(?:\\s+to)?|mujhe\\s+yaad\\s+dilana(?:\\s+ki)?|yaad\\s+dila\\s*do(?:\\s+ki)?|set\\s+(?:a\\s+)?reminder(?:\\s+for|to)?|मुझे\\s+याद\\s+(?:दिलाना|दिला\\s*दो)(?:\\s+कि)?|याद\\s+(?:दिलाना|दिला\\s*दो)(?:\\s+कि)?|रिमाइंडर\\s+(?:सेट\\s+करो|लगाओ)(?:\\s+कि)?)\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(?:in\\s+\\d+\\s+(?:minutes?|mins?|hours?|hrs?|seconds?|secs?)|\\d+\\s+(?:minute|min|ghante|ghanta)\\s+baad|at\\s+\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?|\\d{1,2}\\s*baje|tomorrow|kal|subah|shaam|raat)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("(कल|आज|सुबह|शाम|रात|बजे|बजकर|मिनट|घंटे|घंटा|सेकंड)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Reminder" }
        val repeat = when {
            text.contains("daily") || text.contains("roz") || text.contains("every day") || text.contains("रोज") -> "daily"
            text.contains("weekly") || text.contains("every week") || text.contains("हर हफ्ते") -> "weekly"
            else -> "none"
        }
        return Route(Intent.SetReminder(cleaned, whenMs, repeat), 0.9)
    }

    // ------------------------------------------------------------------ timer

    private fun timer(text: String): Route? {
        if (!Regex("(timer|टाइमर)").containsMatchIn(text)) return null
        val ascii = toAsciiDigits(text)
        val match = Regex("(\\d{1,3}|[a-zऀ-ॿ]+)\\s*(minute|min|मिनट|second|sec|सेकंड|hour|hours|hr|hrs|ghante|ghanta|घंटे|घंटा)")
            .find(ascii) ?: return Route(Intent.SetTimer(300), 0.5)
        val head = match.groupValues[1]
        val amount = head.toIntOrNull() ?: NUMBERS[head] ?: return Route(Intent.SetTimer(300), 0.5)
        val unit = match.groupValues[2]
        val seconds = when {
            unit.startsWith("min") || unit == "मिनट" -> amount * 60
            unit.startsWith("hour") || unit.startsWith("hr") || unit.startsWith("ghant") ||
                unit.startsWith("घंट") -> amount * 3600
            else -> amount
        }
        return Route(Intent.SetTimer(seconds.coerceIn(5, 86_400)), 0.95)
    }

    // ----------------------------------------------------------------- volume

    private fun volume(text: String): Route? {
        if (!short(text)) return null
        if (!Regex("(volume|आवाज़|awaaz|sound)").containsMatchIn(text)) return null
        val up = Regex("(badhao|badha|up|increase|tez|zyada|बढ़ाओ|full|maximum|poora|poori|पूरा|पूरी|uncha|ऊँचा|ऊंचा)").containsMatchIn(text)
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
            "गाना चलाओ", "गाना बजाओ", "संगीत चलाओ",
            "gaana lagao", "song lagao", "music lagao", "गाना लगाओ" -> Route(Intent.Media("play"), 0.95)
            "pause", "roko", "band karo", "रोको", "बंद करो",
            "band", "gaana band", "song band", "music band", "gaana roko", "song roko",
            "music roko", "gaana pause", "music pause", "song pause" -> Route(Intent.Media("pause"), 0.95)
            "chalu", "gaana chalu", "song chalu", "music chalu", "gaana chalao dobara" ->
                Route(Intent.Media("play"), 0.95)
            "next", "agla", "agla gaana", "next song", "agla song", "अगला गाना",
            "agla gaana chalao", "agla song chalao", "next song chalao" ->
                Route(Intent.Media("next"), 0.95)
            "previous", "pichla", "pichla gaana", "previous song", "pichla song", "पिछला गाना",
            "pichla song chalao", "previous song chalao" ->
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
        if (short(text) && Regex("(kya time|kitne baje|samay|what time|what is the time|what's the time|tell me the time|time kya hai|time batao|samay batao|समय|कितने बजे|क्या समय|कितना बजा|समय क्या है|समय बताओ)").containsMatchIn(text)) {
            Route(Intent.Time, 0.95)
        } else {
            null
        }

    private fun battery(text: String): Route? =
        if (short(text) && Regex("(battery|बैटरी|charge kitni|charge kitna|charge batao|चार्ज कितना|चार्ज कितनी|चार्ज बताओ)").containsMatchIn(text)) {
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
        "paytm", "phonepe", "gpay", "notes", "calendar", "clock", "message", "sms",
        "फोन", "मोबाइल"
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
        // "lagao" akele khatarnak hai ("naukri lagao", "photo lagao") — sirf gaana/song
        // ke saath hi ye play ka kaam karega, warna baat model ko jaayegi.
        val lagaoRaw = if (Regex("(song|gaana|gana|music|video|गाना)").containsMatchIn(text)) {
            Regex("^lagao\\s+(.+)$", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
                ?: Regex("^(.+?)\\s+lagao\\b", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        } else null
        val raw = verbFirst ?: verbLast ?: lagaoRaw ?: return null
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
            "(?:google|browser|youtube)\\s*(?:\\b(?:par|per|pe|on|me|mein)\\b)?\\s*(.+?)\\s*(?:search|dhundo|khojo|dhoondo|खोजो|ढूंढो|तलाश करो)",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        val afterVerb = Regex(
            "(?:search|dhundo|khojo|dhoondo|खोजो|ढूंढो|तलाश करो|तलाश)\\s*(?:karo|kar do|kro|please|करो|कर दो)?\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(text)?.groupValues?.get(1)
        // "क्रिकेट स्कोर खोजो": shabd pehle, खोजो baad me. Sirf खोजो/ढूंढो ke saath,
        // aur query kam se kam 3 akshar ki ho taaki "ये खोजो" jaisi gol baat na phanse.
        val hindiLast = Regex("^(.+?)\\s+(?:खोजो|ढूंढो)\\s*(?:करो|कर दो)?\\s*$")
            .find(text)?.groupValues?.get(1)
        val query = listOfNotNull(beforeVerb, afterVerb)
            .map { cleanQuery(it) }
            .firstOrNull { it.length >= 2 }
            ?: hindiLast?.let { cleanQuery(it) }?.takeIf { it.length >= 3 }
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
        // A chat opening before the command ("kaise ho, mummy ko call karo") must not become
        // part of the contact name.
        val command = text
            .replace(
                Regex(
                    "^(?:(?:hi|hello|hey|namaste|namaskar|kaise ho|kaisi ho|kya haal(?: hai)?|" +
                        "good morning|good evening|good night)[\\s,]+)+"
                ),
                ""
            )
            .replace(Regex("^(?:नमस्ते|नमस्कार|हैलो|हाय)\\s+"), "")
            .trim()
        // "satyam ko call karo" aur "call karo satyam ko" — dono. Devanagari me bhi
        // ("मम्मी को कॉल करो", "कॉल करो मम्मी को") wahi do aakaar chalte hain.
        val name = Regex("(.+?)\\s*(?:ko|se|को|से)?\\s*(?:call|phone|कॉल|फोन) (?:karo|lagao|kar do|करो|लगाओ|कर दो)")
            .find(command)?.groupValues?.get(1)
            ?: Regex("(?:call|phone|कॉल|फोन)\\s*(?:karo|lagao|kar do|करो|लगाओ|कर दो)\\s+(.+?)(?:\\s+(?:ko|को))?$")
                .find(command)?.groupValues?.get(1)
            ?: return null
        val cleaned = name
            .replace(Regex("\\b(mujhe|mera|meri|please|zara|ko|se|ek)\\b"), "")
            .replace(Regex("(^|\\s)(को|से|एक)(?=\\s|$)"), " ")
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
        val channel = Regex("(whatsapp|sms|message|msg|sandesh|संदेश|मैसेज|व्हाट्सएप|एसएमएस)")
        if (!channel.containsMatchIn(text)) return null
        if (!Regex("(bhejo|bhej do|bhej|karo|kar do|likho|send|भेजो|भेज दो|भेज|लिखो)").containsMatchIn(text)) return null
        val target = Regex("(.+?)\\s+(?:ko\\b|को(?:\\s|$))").find(text)?.groupValues?.get(1)
            ?.replace(
                Regex("\\b(whatsapp|sms|message|msg|par|pe|aur|and|mujhe|mera|meri|please|zara|open|karo|kholo|khol|do|jao|jaake|jaakar|app|bhejo|bhej|likho|send)\\b"),
                " "
            )
            ?.replace(Regex("(^|\\s)(व्हाट्सएप|मैसेज|एसएमएस|पर|को)(?=\\s|$)"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        if (target.isBlank()) return null

        // If it's a phone number, send directly; if it's a short contact name AND we have
        // a message body, route directly so DeviceActions/WaSend can resolve from Contacts.
        val digits = target.filter { it.isDigit() }
        val body = Regex("(?:\\bki\\b|\\bthat\\b|कि|:)\\s+(.+)$").find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val whatsapp = text.contains("whatsapp") || text.contains("व्हाट्सएप")
        if (digits.length >= 10) {
            return Route(Intent.Message(digits, body, whatsapp = whatsapp), 0.85)
        }
        if (body.isNotBlank() && target.split(" ").size <= 3) {
            return Route(Intent.Message(target, body, whatsapp = whatsapp), 0.85)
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
        "hello", "hi", "hey", "namaste", "namaskar", "kaise ho", "kya haal", "kya hal",
        "kya chal raha", "hi yaar", "thanks", "thank you", "shukriya",
        "good morning", "good night", "good evening", "tum kaun",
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
        "नमस्ते", "नमस्कार", "हैलो", "हेलो", "हाय", "कैसे हो", "क्या हाल", "कैसी हो",
        "थैंक्स", "धन्यवाद", "शुक्रिया", "गुड मॉर्निंग", "गुड नाइट", "गुड इवनिंग"
    )

    /**
     * Device-action words in Devanagari. A greeting that also contains one of these is a
     * command with a polite prefix ("नमस्ते ... व्हाट्सएप खोलो"), not small talk.
     */
    private val DEVANAGARI_ACTION_CUES = listOf(
        "खोलो", "खोल दो", "खोल", "बंद करो", "बंद कर", "चलाओ", "चला दो", "बजाओ",
        "भेजो", "भेज दो", "कॉल करो", "कॉल", "लगाओ", "लगा दो", "दिखाओ", "रुको",
        "स्क्रीनशॉट", "अलार्म", "टाइमर", "टॉर्च", "वाईफाई", "ब्लूटूथ", "कैमरा",
        "फोटो", "व्हाट्सएप", "यूट्यूब", "गाना", "मैसेज", "संदेश", "खोजो", "सर्च",
        "रिमाइंडर", "सेट करो", "डायल"
    )

    fun isChitChat(text: String): Boolean {
        val t = text.lowercase().trim()
        if (t.isEmpty() || t.length > 40) return false
        val hasLatin = t.any { it in 'a'..'z' }
        // A greeting written in Devanagari, on its own (no Latin command in the sentence).
        // A polite prefix in front of a real command must still reach the router.
        if (!hasLatin) {
            val greeting = CHIT_DEVANAGARI.any { t.contains(it) }
            val action = DEVANAGARI_ACTION_CUES.any { t.contains(it) }
            if (greeting && !action) return true
        }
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

    /**
     * The task/tab list. A bare mention of "tasks" is not enough: the user must ask to
     * actually show/list/open it. Capability questions ("what tasks can you do?") are
     * conversation and fall through to the brain instead of opening the list.
     */
    private fun listTabs(text: String): Route? {
        val mentionsTasks = Regex("(tasks?|task list|kaam|tab list|tabs?)").containsMatchIn(text)
        if (!mentionsTasks) return null

        // Explicit list/show intent: an imperative verb or a phrase that itself requests
        // the list ("task list", "mere tasks", "kitne task").
        val wantsList = Regex(
            "(dikhao|dikha\\s*do|dikha|\\blist\\b|show|open\\s+(?:the\\s+)?tasks?|" +
                "tasks?\\s+open|batao\\s+kitne|kitne\\s+(?:tasks?|kaam)|" +
                "mere\\s+(?:tasks?|kaam)|task\\s+list|kaam\\s+list|tab\\s+list)"
        ).containsMatchIn(text)
        if (!wantsList) return null

        // "what tasks can you do" / "which tasks do you support" — a capability question.
        val capabilityQuestion = Regex(
            "(can you|could you|do you|what\\s+(?:all\\s+)?(?:tasks?|kaam)|" +
                "which\\s+(?:tasks?|kaam)|kaun\\s+(?:se\\s+)?(?:tasks?|kaam)|" +
                "kya\\s+kya\\s+(?:kar|sak|tasks?)|kar\\s+sakte?\\s+ho|sakti\\s+ho)"
        ).containsMatchIn(text)
        if (capabilityQuestion) return null

        return Route(Intent.ListTabs, 0.9)
    }

    /**
     * Explicit lookup/news cues. A question carrying one of these is a real information
     * request even if the rest is short ("IPL score kya hai", "weather kaisa hai").
     */
    private val INFO_LOOKUP_CUES = listOf(
        "search", "google", "news", "score", "match", "weather", "price", "rating",
        "kisne jeeta", "khabar", "खबर", "मौसम", "तापमान", "खोज"
    )

    /**
     * Words that name no searchable entity of their own: question words, pronouns and
     * deictics, auxiliaries, light conversational verbs, particles and time deictics.
     * After removing these, a genuine factual question still names its subject
     * ("india capital", "ipl score"), while a purely conversational/deictic question
     * ("yeh kya hai", "what do you think", "kal kya hua tha") leaves nothing behind.
     */
    private val ASK_LIGHT_WORDS: Set<String> = setOf(
        // question words
        "kya", "kaun", "kab", "kahan", "kaha", "kitne", "kitna", "kitni", "kaise", "kaisa",
        "kaisi", "kyun", "kyu", "kyon", "kyuki", "what", "who", "whom", "whose", "when",
        "where", "why", "how", "which", "info", "information",
        // pronouns / deictics
        "yeh", "ye", "yah", "yahi", "woh", "wo", "vah", "vahi", "this", "that", "these",
        "those", "it", "its", "here", "there", "yahan", "wahan", "yaha", "waha",
        "tum", "tumhara", "tumhari", "tumhe", "tumko", "tumne", "tumse", "tu", "tera",
        "teri", "tujhe", "aap", "aapka", "aapki", "aapko", "aapne", "apna", "apni", "apne",
        "main", "mein", "mujhe", "mujhko", "mera", "meri", "mere", "hum", "humne", "humein",
        "humara", "humari", "you", "your", "yours", "me", "my", "mine", "i", "we", "our",
        "ours", "he", "she", "they", "them", "his", "her", "hers", "their", "theirs", "us",
        // Hindi auxiliaries / light verbs
        "hai", "hain", "ho", "hoon", "hoga", "hogi", "honge", "tha", "thi", "the", "hua",
        "hui", "hue", "huye", "hona", "hota", "hoti", "hote", "hoke", "kar", "karo", "karna",
        "karte", "karti", "kiya", "kiye", "raha", "rahi", "rahe", "rha", "rhi", "rhe",
        "gaya", "gayi", "gaye", "aaya", "aayi", "aaye", "aya", "ayi", "aye",
        "ja", "jao", "jaa", "do", "de", "dena", "diya", "di", "dene",
        "le", "lo", "lena", "liya", "lene", "batao", "bata", "batana", "bolo", "bol", "kaho",
        "chahiye", "lagta", "lagti", "lagte", "lage",
        // English auxiliaries / light conversational verbs
        "is", "am", "are", "was", "were", "be", "been", "being", "do", "does", "did",
        "doing", "done", "have", "has", "had", "having", "will", "would", "shall", "should",
        "can", "could", "may", "might", "must", "need", "think", "thought", "mean", "meant",
        "know", "knew", "known", "say", "said", "saying", "tell", "told", "telling", "go",
        "going", "went", "gone", "get", "got", "getting", "make", "made", "making", "want",
        "wanted",
        // particles / conjunctions / generic fillers
        "ki", "ka", "ke", "ko", "se", "par", "pe", "per", "me", "and", "or", "but", "if",
        "then", "than", "to", "of", "in", "on", "at", "by", "for", "from", "with", "about",
        "into", "onto", "up", "down", "out", "off", "over", "under", "again", "also", "just",
        "only", "very", "too", "so", "as", "no", "yes", "na", "nahi", "nahin", "not", "ek",
        "please", "plz", "bhai", "yaar", "yar", "dost", "bro", "ji", "sir",
        // time deictics (not concrete subjects on their own)
        "aaj", "kal", "abhi", "ab", "tab", "jab", "kabhi", "phir", "fir", "baad", "pehle",
        "aage", "piche", "time", "day", "today", "tomorrow", "yesterday", "now", "later",
        "before", "after",
        // generic things/people that do not name a lookup target
        "naam", "baat", "cheez", "cheezein", "chiz", "tarah", "type", "kind", "way",
        "thing", "stuff", "something", "anything", "nothing", "someone", "anyone",
        "everyone", "kuch", "sab", "sabhi", "log", "people", "person", "insan", "aadmi"
    )

    /**
     * True when the question names a concrete subject after stripping question words,
     * pronouns, auxiliaries and generic nouns. Pure-digit tokens do not count, so a lone
     * number cannot masquerade as an entity.
     */
    private fun hasConcreteInformationSubject(text: String): Boolean {
        val tokens = text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        return tokens.any { token ->
            token.length > 1 &&
                token !in ASK_LIGHT_WORDS &&
                !token.all { it.isDigit() }
        }
    }

    /** "aaj ka match kya hai", "kisne jeeta" — a question, answered by a web search. */
    /**
     * A question about Anya herself ("what can you do", "what do you think",
     * "kaun se kaam kar sakti ho") is conversation: Anya answers it herself, it must
     * never become a web search.
     */
    private val ABOUT_ANYA = Regex(
        "\\b(you|your|yours|yourself|tum|tumhara|tumhari|tumhe|tumko|tumne|tumse|tu|tera|" +
            "teri|tujhe|aap|aapka|aapki|aapko|aapne|sakti\\s+ho|sakte\\s+ho|sakta\\s+hai)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun ask(text: String): Route? {
        // Greetings are not questions.
        if (Regex("\\b(haal|hal|kaise ho|kya haal|namaste|hello|hi)\\b").containsMatchIn(text)) return null
        val words = listOf(
            "kya", "kaun", "kab", "kahan", "kitne", "kitna", "batao", "bata do", "info",
            "news", "score", "match", "kisne", "kyu", "kyun", "kaise",
            "weather", "mausam", "hua", "what", "who",
            "when", "where", "how many", "tell me"
        )
        // Whole-word match: "whatsapp" must not count as "what".
        val hit = words.any { w ->
            Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(text)
        }
        if (!hit) return null

        val explicitLookup = INFO_LOOKUP_CUES.any { cue ->
            if (cue.any { it.code > 127 }) text.contains(cue)
            else Regex("\\b" + Regex.escape(cue) + "\\b").containsMatchIn(text)
        }
        // A capability / opinion question about Anya ("what can you do", "what do you
        // think") is conversation, unless the sentence carries a real lookup cue.
        if (!explicitLookup && ABOUT_ANYA.containsMatchIn(text)) return null
        // Without an explicit search/news cue, require a real entity. Generic conversational
        // questions ("yeh kya hai", "what do you think") fall through to Chat/the brain.
        if (!explicitLookup && !hasConcreteInformationSubject(text)) return null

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

    /**
     * The local call/message digest ("missed call batao", "kya messages aaye").
     *
     * Generic recap words ("summary", "kya hua tha", "kya aaya") are only a report when
     * call/message context is present, so "movie ki summary" or "kal kya hua tha" are not
     * hijacked away from conversation. Phrases that already name calls/messages are strong
     * enough on their own, as is the explicit "report" feature word.
     */
    private fun report(text: String): Route? {
        val strongPhrases = listOf(
            "report", "missed call", "missed calls", "who called", "kisne call",
            "call aaya", "calls aaye", "call aaye", "kisne phone", "kiska call",
            "message aaya", "messages aaye", "message aaye", "msg aaya", "msgs aaye",
            "kya message", "kya messages", "kya msg", "kya calls", "call summary",
            "message summary", "missed call list"
        )
        if (strongPhrases.any { text.contains(it) }) return Route(Intent.Report, 0.9)

        val recapPhrases = listOf(
            "summary", "kya hua tha", "kya hua", "kya aaya", "batao kya aaya",
            "aaj kya hua", "kal kya hua", "kya news", "update do"
        )
        val hasRecap = recapPhrases.any { text.contains(it) }
        if (!hasRecap) return null

        // The recap must be about calls/messages, not a movie, day or general life.
        val callMessageContext = Regex(
            "(call|calls|called|calling|missed|sms|message|messages|msg|msgs|phone|" +
                "who called|कॉल|मिस्ड|मैसेज|संदेश|फोन)"
        ).containsMatchIn(text)
        return if (callMessageContext) Route(Intent.Report, 0.9) else null
    }

    /** "wifi on/off", "bluetooth on/off", "connect <name>" — local, no model call. */
    private fun connectivity(text: String): Route? {
        val wifi = text.contains("wifi") || text.contains("wi-fi") || text.contains("वाईफाई")
        val bt = text.contains("bluetooth") || text.contains("ब्लूटूथ") || text.contains(" bt") ||
            Regex("\\bbt\\b").containsMatchIn(text)
        // "headphone connect karo" me bluetooth shabd nahi hota, phir bhi ye BT ka kaam hai.
        val btDevice = Regex("(headphones?|earphones?|earbuds?|speakers?|हेडफोन|ईयरफोन|ईयरबड|ईयरबड्स|स्पीकर)")
        val wantsDeviceConnect = btDevice.containsMatchIn(text) &&
            Regex("(connect|जोड़ो|जुड़ो)").containsMatchIn(text) && !wifi
        if (!wifi && !bt && !wantsDeviceConnect) return null
        // "wifi settings kholo" is a settings jump, not a toggle.
        if (text.contains("setting") || text.contains("सेटिंग")) return null
        val off = Regex("\\b(off|band|bnd| बंद|hata|hatao|disconnect)\\b").containsMatchIn(text) ||
            text.contains("band karo") || text.contains("band kar") ||
            text.contains("बंद करो") || text.contains("बंद कर") ||
            text.contains("ऑफ करो") || text.contains("ऑफ़ करो")
        val on = Regex("\\b(on|chalu|chaalu|start|connect)\\b").containsMatchIn(text) ||
            text.contains("chalu karo") || text.contains("chala do") ||
            text.contains("चालू करो") || text.contains("चालू कर") ||
            text.contains("ऑन करो")
        if (text.contains("connect") || text.contains("se connect") || text.contains("se judo") ||
            text.contains("se jodo") || text.contains("से जोड़ो") || text.contains("से जुड़ो")) {
            val target = text.replace(
                Regex("\\b(connect|karo|kar do|please|wifi|wi-fi|bluetooth|to|se|ke saath|device|device se|jodo|judo)\\b", RegexOption.IGNORE_CASE),
                " "
            )
                .replace(Regex("(^|\\s)(ब्लूटूथ|वाईफाई|से|जोड़ो|जुड़ो|करो|कर)(?=\\s|$)"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (target.isNotEmpty()) {
                return Route(Intent.ConnectDevice(if (wifi) "wifi" else "bluetooth", target), 0.85)
            }
        }
        if (wantsDeviceConnect) {
            val target = text.replace(
                Regex("\\b(connect|karo|kar do|please|bluetooth|to|se|jodo|judo|mere|mera|meri)\\b", RegexOption.IGNORE_CASE),
                " "
            )
                .replace(Regex("(^|\\s)(जोड़ो|जुड़ो|से|को|करो|कर|मेरे|मेरा|मेरी|ब्लूटूथ)(?=\\s|$)"), " ")
                .replace(Regex("\\s+"), " ").trim()
                .ifBlank { btDevice.find(text)?.value.orEmpty() }
            if (target.isNotEmpty()) {
                return Route(Intent.ConnectDevice("bluetooth", target), 0.85)
            }
        }
        if (wifi && off) return Route(Intent.Wifi(false), 0.9)
        if (wifi && on) return Route(Intent.Wifi(true), 0.9)
        if (bt && off) return Route(Intent.Bluetooth(false), 0.9)
        if (bt && on) return Route(Intent.Bluetooth(true), 0.9)
        return null
    }

    private fun openSettings(text: String): Route? {
        val hasSettingsWord = Regex("(settings|setting|सेटिंग)").containsMatchIn(text)
        // "settings" shabd ke bina sirf display/storage ke saath kholo-hukm hi chalega
        // ("brightness kholo", "storage khol do"); "brightness badhao" jaise hukm yahan
        // nahi aayenge kyunki brightness badlane ka koi op hi nahi hai — wo model ko jaayega.
        val displayObject = Regex("(display|brightness|screen brightness|डिस्प्ले|ब्राइटनेस)").containsMatchIn(text)
        val storageObject = Regex("(storage|स्टोरेज|भंडारण)").containsMatchIn(text)
        val openVerb = Regex("(kholo|khol do|\\bopen\\b|launch|खोलो|खोल दो|चालू करो)").containsMatchIn(text)
        if (!hasSettingsWord && !(openVerb && (displayObject || storageObject))) return null
        val section = when {
            Regex("(wifi|wi-fi|वाईफाई)").containsMatchIn(text) -> "wifi"
            Regex("(bluetooth|ब्लूटूथ)").containsMatchIn(text) -> "bluetooth"
            Regex("(display|brightness|screen brightness|डिस्प्ले|ब्राइटनेस|रोशनी)").containsMatchIn(text) -> "display"
            Regex("(sound|ringtone|silent|mute|साउंड|ध्वनि|रिंगटोन)").containsMatchIn(text) -> "sound"
            Regex("(battery|power saving|बैटरी|पावर सेविंग)").containsMatchIn(text) -> "battery"
            Regex("(storage|space|स्टोरेज|भंडारण)").containsMatchIn(text) -> "storage"
            Regex("(apps|application|ऐप्स)").containsMatchIn(text) -> "apps"
            else -> "main"
        }
        return Route(Intent.OpenSettings(section), 0.85)
    }

    /** "ratna ke ghar ka rasta", "station tak le chalo", "navigate karo station" */
    private fun navigate(text: String): Route? {
        val candidates = listOfNotNull(
            Regex("(.+?)\\s*(?:ka rasta|ki rasta|tak le chalo|navigate karo|maps (?:par|pe) (?:kholo|dikhao))")
                .find(text)?.groupValues?.get(1),
            Regex("(.+?)\\s*(?:का रास्ता|तक ले चलो|तक ले जाओ|tak le jao)")
                .find(text)?.groupValues?.get(1),
            Regex("^(?:navigate karo|navigation karo|नेविगेट करो)\\s+(.+)$")
                .find(text)?.groupValues?.get(1),
            Regex("maps\\s+(?:par|pe|पर|पे)\\s+(.+?)\\s+(?:kholo|dikhao|खोलो|दिखाओ)\\s*$")
                .find(text)?.groupValues?.get(1),
            Regex("^(.+?)\\s+maps\\s+(?:par|pe|पर|पे)\\s+(?:kholo|dikhao|खोलो|दिखाओ)\\s*$")
                .find(text)?.groupValues?.get(1)
        )
        for (candidate in candidates) {
            val place = candidate
                .replace(Regex("\\b(mujhe|mera|meri|please|zara|ka|ki|ke|rasta|batao)\\b"), " ")
                .replace(Regex("(^|\\s)(मुझे|मेरा|मेरी|का|की|के|रास्ता|बताओ)(?=\\s|$)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (place.isNotBlank()) return Route(Intent.Navigate(place), 0.85)
        }
        return null
    }

    /** "camera kholo", "selfie kheencho" */
    /** "screenshot lo", "screen shot", "स्क्रीनशॉट" — Home ka Screenshot preset bhi yahi hai. */
    private fun screenshot(text: String): Route? {
        if (!Regex("(screenshot|screen shot|screen-shot|स्क्रीनशॉट)").containsMatchIn(text)) return null
        if (short(text, 4)) return Route(Intent.Screenshot, 0.9)
        // Lambi line me sirf saaf hukm ("screenshot kheech do") hi chalega; sawal
        // ("screenshot kaise lete hain") model/info ko jaayega, screenshot nahi hoga.
        val imperative = Regex("(kheecho|kheencho|khicho|kheech\\s+do|le\\s+lo|खींचो|खींच\\s+दो|ले\\s+लो)")
        return if (imperative.containsMatchIn(text)) Route(Intent.Screenshot, 0.9) else null
    }

    private fun camera(text: String): Route? {
        if (!Regex("(camera|photo|selfie|tasveer|कैमरा|फोटो|सेल्फी|तस्वीर)").containsMatchIn(text)) return null
        if (!Regex("(kholo|khol do|open|kheencho|kheecho|khicho|chalu karo|on karo|lo|खोलो|खोल दो|खींचो|चालू करो|ऑन करो)").containsMatchIn(text)) return null
        return Route(Intent.Camera, 0.85)
    }
}
