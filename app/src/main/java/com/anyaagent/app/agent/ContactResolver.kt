package com.anyaagent.app.agent

import android.content.Context
import android.provider.ContactsContract

/**
 * Turns a spoken name ("Satyam", "ratna") into a phone number from the phone's contacts.
 * OpenDroid does the same before calling or messaging: resolve the contact first, then
 * use a direct intent instead of tapping through the app.
 */
object ContactResolver {

    /** Relationship words people actually say, mapped to names a contact may be saved as. */
    private val ALIASES: Map<String, List<String>> = mapOf(
        "papa" to listOf("papa", "dad", "father", "पापा", "पिताजी"),
        "dad" to listOf("papa", "dad", "father", "पापा", "पिताजी"),
        "father" to listOf("papa", "dad", "father", "पापा", "पिताजी"),
        "mummy" to listOf("mummy", "mumma", "mom", "mother", "मम्मी", "माँ"),
        "mom" to listOf("mummy", "mumma", "mom", "mother", "मम्मी", "माँ"),
        "mother" to listOf("mummy", "mumma", "mom", "mother", "मम्मी", "माँ"),
        "bhai" to listOf("bhai", "brother", "भाई"),
        "brother" to listOf("bhai", "brother", "भाई"),
        "didi" to listOf("didi", "sister", "बहन", "दीदी"),
        "sister" to listOf("didi", "sister", "बहन", "दीदी"),
        "bhaiya" to listOf("bhaiya", "bhai", "brother", "भैया")
    )

    /** Lowercase, no punctuation, single spaces. */
    private fun norm(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9\u0900-\u097F ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** Edit distance, capped: enough to say "Satyam" ~ "Satyaam". */
    private fun near(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 2) return false
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length] <= 2
    }

    /**
     * Best matching number for [name], or null when nothing matches.
     * Four tiers (OpenDroid's idea): exact name, starts-with, contains, then a near match.
     * Relationship words are expanded first, so "papa ko call karo" finds a contact saved
     * as "Dad".
     */
    fun resolve(context: Context, name: String): String? {
        val wanted = norm(name)
        if (wanted.isEmpty()) return null
        val variants = (listOf(wanted) + ALIASES[wanted].orEmpty()).distinct()
        return runCatching {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            var exact: String? = null
            var starts: String? = null
            var contains: String? = null
            var fuzzy: String? = null
            for (variant in variants) {
                val cursor = context.contentResolver.query(
                    uri,
                    projection,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                    arrayOf("%$variant%"),
                    null
                ) ?: continue
                cursor.use {
                    while (it.moveToNext()) {
                        val display = norm(it.getString(0).orEmpty())
                        val number = it.getString(1)?.trim().orEmpty()
                        if (number.isBlank() || display.isEmpty()) continue
                        when {
                            display == variant -> if (exact == null) exact = number
                            display.startsWith(variant) -> if (starts == null) starts = number
                            display.contains(variant) -> if (contains == null) contains = number
                            near(display, variant) -> if (fuzzy == null) fuzzy = number
                        }
                    }
                }
                if (exact != null) break
            }
            exact ?: starts ?: contains ?: fuzzy
        }.getOrNull()
    }

    /** The other way round: a phone number -> the contact's name, or null when unknown. */
    fun resolveByNumber(context: Context, number: String): String? = runCatching {
        val digits = number.filter { it.isDigit() }
        if (digits.length < 7) return null
        val uri = android.net.Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(digits)
        )
        context.contentResolver.query(
            uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Digits only, with the country code WhatsApp links expect (India assumed when missing). */
    fun whatsappDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.length == 10 -> "91$digits"
            digits.length == 12 && digits.startsWith("91") -> digits
            digits.length == 13 && digits.startsWith("091") -> digits.drop(1)
            digits.isNotEmpty() -> digits
            else -> ""
        }
    }
}
