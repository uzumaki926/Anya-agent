package com.anyaagent.app.agent

import android.content.Context
import android.provider.ContactsContract

/**
 * Turns a spoken name ("Satyam", "ratna") into a phone number from the phone's contacts.
 * OpenDroid does the same before calling or messaging: resolve the contact first, then
 * use a direct intent instead of tapping through the app.
 */
object ContactResolver {

    /** Best matching number for [name], or null when nothing matches. */
    fun resolve(context: Context, name: String): String? {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return null
        return runCatching {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val cursor = context.contentResolver.query(
                uri,
                projection,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$name%"),
                null
            ) ?: return null
            var exact: String? = null
            var starts: String? = null
            var contains: String? = null
            cursor.use {
                while (it.moveToNext()) {
                    val display = it.getString(0)?.lowercase().orEmpty()
                    val number = it.getString(1)?.trim().orEmpty()
                    if (number.isBlank()) continue
                    when {
                        display == wanted -> if (exact == null) exact = number
                        display.startsWith(wanted) -> if (starts == null) starts = number
                        display.contains(wanted) -> if (contains == null) contains = number
                    }
                }
            }
            exact ?: starts ?: contains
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

