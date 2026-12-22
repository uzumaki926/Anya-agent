package com.turbospork.agent.data.security

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.InputType
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local on-device privacy redaction engine.
 * ALWAYS runs BEFORE any text, UI tree, notification, or screenshot leaves the device.
 */
object PrivacySanitizer {

    data class RedactionResult(
        val text: String,
        val redactionCount: Int
    )

    data class RawUiNode(
        val className: String,
        val viewId: String?,
        val text: String?,
        val contentDescription: String?,
        val hintText: String?,
        val isPassword: Boolean,
        val inputType: Int,
        val isClickable: Boolean,
        val isEditable: Boolean,
        val isFocused: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    data class SanitizedUiNode(
        val index: Int,
        val shortClass: String,
        val text: String?,
        val desc: String?,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val clickable: Boolean,
        val editable: Boolean,
        val focused: Boolean,
        val wasRedacted: Boolean
    )

    data class BoundsBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    // --- Known UPI PSP handles (avoids false-masking random mentions while catching UPI IDs) ---
    private val UPI_HANDLES = setOf(
        "okaxis", "okhdfcbank", "okicici", "oksbi", "ybl", "ibl", "axl",
        "paytm", "ptyes", "ptaxis", "ptsbi", "pthdfc", "upi", "apl", "rapl",
        "fbl", "kotak", "icici", "sbi", "hdfcbank", "barodampay", "jupiteraxis",
        "sliceaxis", "fam", "naviaxis", "pingpay", "postbank", "rbl", "indus",
        "federal", "idfcbank", "aubank", "airtel", "jio", "freecharge", "ikwik",
        "tapicici", "waaxis", "wahdfcbank", "waicici", "wasbi", "cnrb", "pnb",
        "unionbank", "indianbank", "cbin", "kmbl", "boi", "hsbc", "sc", "citi",
        "dbs", "yesbank", "yesg", "timecosmos", "axisbank", "sib", "kvb", "mahb",
        "equitas", "bandhan", "payzapp", "superyes", "niyoicici"
    )

    // 1. Secrets / API keys / tokens
    private val API_KEY_REGEX = Regex(
        """\b(AIza[0-9A-Za-z\-_]{20,}|gsk_[0-9A-Za-z]{16,}|sk-[0-9A-Za-z\-_]{16,}|sk-or-[0-9A-Za-z\-_]{16,})\b"""
    )
    private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9\-._~+/]+=*""")
    private val PASSWORD_KV_REGEX = Regex(
        """(?i)\b(password|passwd|pwd|secret|api[_\s-]?key|token)\s*[:=]\s*\S+"""
    )

    // 2. Card numbers (13-19 digits, verified with Luhn)
    private val CARD_CANDIDATE_REGEX = Regex("""(?<!\d)(?:\d[ -]?){13,19}(?!\d)""")

    // 3. CVV / CVC / MPIN / UPI PIN / ATM PIN
    private val CVV_PIN_REGEX = Regex(
        """(?i)\b(cvv2?|cvc2?|cid|mpin|upi\s*pin|atm\s*pin|tpin|pin\s*code|passcode|security\s*code)\s*(?:is|:|=|-)?\s*\d{3,6}\b"""
    )

    // 4. OTP / Verification Codes (label before OR after digits; English + Hindi)
    private val OTP_LABEL_FIRST_REGEX = Regex(
        """(?i)(\botp\b|\bone[\s-]?time[\s-]?password\b|\bverification\s*code\b|\bverify\s*code\b|\blogin\s*code\b|\bauth\s*code\b|\bsecurity\s*code\b|\b2fa\s*code\b|\bconfirmation\s*code\b|ओटीपी|सत्यापन\s*कोड)[^\d\n]{0,24}(\d{4,8})(?!\d)"""
    )
    private val OTP_CODE_FIRST_REGEX = Regex(
        """(?i)(?<!\d)(\d{4,8})(?!\d)[^\d\n]{0,24}(?:\bis\s+(?:your\s+)?)?(\botp\b|\bone[\s-]?time[\s-]?password\b|\bverification\s*code\b|\blogin\s*code\b|\bauth\s*code\b|\bsecret\s*code\b|ओटीपी|सत्यापन\s*कोड)"""
    )

    // 5. UPI IDs
    private val UPI_REGEX = Regex("""(?i)\b[a-z0-9][a-z0-9._-]{1,63}@([a-z0-9]{2,32})\b""")

    // 6. Indian PAN & IFSC
    private val PAN_REGEX = Regex("""\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
    private val IFSC_REGEX = Regex("""\b[A-Z]{4}0[A-Z0-9]{6}\b""")

    // 7. Bank Balances & Account Numbers
    private val ACCOUNT_REGEX = Regex(
        """(?i)\b(?:a/c|acct|account|acc)(?:\s*(?:no\.?|number|#))?\s*(?:ending(?:\s+with)?|is|:|=|-)?\s*(?:[xX*]{2,}|\d{2,})[xX*\d-]{2,16}\b"""
    )
    private val BALANCE_LABEL_REGEX = Regex(
        """(?i)\b(?:avail(?:able)?|closing|ledger|current|total|clear|net|wallet|a/c|account)?\s*(?:bal(?:ance)?|amt|amount)\s*(?:is|:|=|-)?\s*(?:rs\.?|inr|₹|\$|usd|eur|£)?\s*[\d,]+(?:\.\d{1,2})?\b"""
    )
    private val TXN_CURRENCY_REGEX = Regex(
        """(?i)(?:₹|rs\.?|inr)\s*[\d,]+(?:\.\d{1,2})?"""
    )
    private val BANK_CREDIT_DEBIT_REGEX = Regex(
        """(?i)\b(credited|debited|withdrawn|deposited)\s+(?:with|by|for)?\s*(?:rs\.?|inr|₹|\$)?\s*[\d,]+(?:\.\d{1,2})?"""
    )

    // 8. Aadhaar (12 digits starting 2-9)
    private val AADHAAR_REGEX = Regex("""(?<!\d)[2-9]\d{3}[\s-]?\d{4}[\s-]?\d{4}(?!\d)""")

    // 9. Phone numbers (India +91 / 10-digit mobile + international formats)
    private val INTL_PHONE_REGEX = Regex("""(?<!\w)\+\d{1,3}[\s.-]?(?:\(?\d{2,5}\)?[\s.-]?){2,4}\d{2,5}(?!\w)""")
    private val INDIAN_MOBILE_REGEX = Regex("""(?<!\d)(?:0[\s-]?)?[6-9]\d{4}[\s-]?\d{5}(?!\d)""")
    private val US_PHONE_REGEX = Regex("""(?<!\d)(?:\(\d{3}\)\s*|\d{3}[-.])\d{3}[-.]\d{4}(?!\d)""")

    /**
     * Redacts sensitive text locally before passing to any LLM or TTS.
     */
    fun sanitizeText(input: String, maskCurrencyAmounts: Boolean = true): String {
        return sanitizeTextWithStats(input, maskCurrencyAmounts).text
    }

    fun sanitizeTextWithStats(input: String, maskCurrencyAmounts: Boolean = true): RedactionResult {
        if (input.isBlank()) return RedactionResult(input, 0)
        var text = input
        var count = 0

        fun replaceAll(regex: Regex, replacement: String) {
            val matches = regex.findAll(text).count()
            if (matches > 0) {
                count += matches
                text = regex.replace(text, replacement)
            }
        }

        // 1. Secrets & keys
        replaceAll(API_KEY_REGEX, "[REDACTED_SECRET]")
        replaceAll(BEARER_REGEX, "Bearer [REDACTED_SECRET]")
        text = PASSWORD_KV_REGEX.replace(text) { match ->
            count++
            "${match.groupValues[1]}=[REDACTED_SECRET]"
        }

        // 2. Credit/Debit cards (Luhn verified to avoid mangling harmless IDs)
        text = CARD_CANDIDATE_REGEX.replace(text) { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) {
                count++
                "[REDACTED_CARD]"
            } else {
                match.value
            }
        }

        // 3. CVV / PIN
        replaceAll(CVV_PIN_REGEX, "[REDACTED_PIN]")

        // 4. OTPs
        text = OTP_LABEL_FIRST_REGEX.replace(text) { match ->
            count++
            "${match.groupValues[1]} [REDACTED_OTP]"
        }
        text = OTP_CODE_FIRST_REGEX.replace(text) { match ->
            count++
            "[REDACTED_OTP] ${match.groupValues[2]}"
        }

        // 5. UPI IDs
        text = UPI_REGEX.replace(text) { match ->
            val handle = match.groupValues[1].lowercase(Locale.ROOT)
            if (handle in UPI_HANDLES || handle.startsWith("ok") || handle.endsWith("upi") ||
                handle.endsWith("pay") || handle.endsWith("bank")
            ) {
                count++
                "[REDACTED_UPI]"
            } else {
                match.value
            }
        }

        // 6. PAN & IFSC
        replaceAll(PAN_REGEX, "[REDACTED_PAN]")
        replaceAll(IFSC_REGEX, "[REDACTED_IFSC]")

        // 7. Bank accounts & balances
        replaceAll(ACCOUNT_REGEX, "[REDACTED_ACCOUNT]")
        text = BANK_CREDIT_DEBIT_REGEX.replace(text) { match ->
            count++
            "${match.groupValues[1]} [REDACTED_BALANCE]"
        }
        replaceAll(BALANCE_LABEL_REGEX, "[REDACTED_BALANCE]")
        if (maskCurrencyAmounts) {
            replaceAll(TXN_CURRENCY_REGEX, "[REDACTED_AMOUNT]")
        }

        // 8. Aadhaar
        replaceAll(AADHAAR_REGEX, "[REDACTED_AADHAAR]")

        // 9. Phone numbers
        replaceAll(INTL_PHONE_REGEX, "[REDACTED_PHONE]")
        replaceAll(US_PHONE_REGEX, "[REDACTED_PHONE]")
        replaceAll(INDIAN_MOBILE_REGEX, "[REDACTED_PHONE]")

        return RedactionResult(text, count)
    }

    /**
     * Checks whether a UI node represents a password, OTP, PIN, or sensitive credential input.
     */
    fun isSensitiveInputNode(node: RawUiNode): Boolean {
        if (node.isPassword) return true
        if (isPasswordInputType(node.inputType)) return true

        val meta = buildString {
            node.viewId?.let { append(it).append(' ') }
            node.hintText?.let { append(it).append(' ') }
            node.contentDescription?.let { append(it).append(' ') }
        }.lowercase(Locale.ROOT)

        if (meta.isNotBlank() && AppBlocklist.SENSITIVE_NODE_KEYWORDS.any { meta.contains(it) }) {
            return true
        }
        return false
    }

    fun isPasswordInputType(inputType: Int): Boolean {
        if (inputType == 0) return false
        val typeClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (typeClass) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * Sanitizes a list of raw accessibility nodes and returns both the compact sanitized nodes
     * and the screen bounds that must be blacked out in any screenshot.
     */
    fun sanitizeNodes(
        rawNodes: List<RawUiNode>,
        isFinancialApp: Boolean = false
    ): Pair<List<SanitizedUiNode>, List<BoundsBox>> {
        val sanitized = mutableListOf<SanitizedUiNode>()
        val sensitiveBounds = mutableListOf<BoundsBox>()

        rawNodes.forEachIndexed { idx, raw ->
            val sensitiveField = isSensitiveInputNode(raw)
            val width = max(0, raw.right - raw.left)
            val height = max(0, raw.bottom - raw.top)

            if (sensitiveField) {
                if (width > 0 && height > 0) {
                    sensitiveBounds.add(BoundsBox(raw.left, raw.top, raw.right, raw.bottom))
                }
                sanitized.add(
                    SanitizedUiNode(
                        index = idx,
                        shortClass = shortenClassName(raw.className),
                        text = "[REDACTED_FIELD]",
                        desc = raw.contentDescription?.let { sanitizeText(it, maskCurrencyAmounts = isFinancialApp) },
                        left = raw.left,
                        top = raw.top,
                        width = width,
                        height = height,
                        clickable = raw.isClickable,
                        editable = raw.isEditable,
                        focused = raw.isFocused,
                        wasRedacted = true
                    )
                )
            } else {
                val cleanTextRes = raw.text?.let { sanitizeTextWithStats(it, maskCurrencyAmounts = true) }
                val cleanDescRes = raw.contentDescription?.let { sanitizeTextWithStats(it, maskCurrencyAmounts = true) }
                val wasRedacted = (cleanTextRes?.redactionCount ?: 0) > 0 || (cleanDescRes?.redactionCount ?: 0) > 0

                if (wasRedacted && width > 0 && height > 0) {
                    sensitiveBounds.add(BoundsBox(raw.left, raw.top, raw.right, raw.bottom))
                }

                sanitized.add(
                    SanitizedUiNode(
                        index = idx,
                        shortClass = shortenClassName(raw.className),
                        text = cleanTextRes?.text?.take(160),
                        desc = cleanDescRes?.text?.take(120),
                        left = raw.left,
                        top = raw.top,
                        width = width,
                        height = height,
                        clickable = raw.isClickable,
                        editable = raw.isEditable,
                        focused = raw.isFocused,
                        wasRedacted = wasRedacted
                    )
                )
            }
        }
        return sanitized to sensitiveBounds
    }

    /**
     * Converts sanitized nodes to compact JSON array string (minimizing free-tier API tokens).
     */
    fun toCompactJson(nodes: List<SanitizedUiNode>, maxChars: Int = 3000): String {
        val sb = StringBuilder("[")
        var first = true
        for (node in nodes) {
            val obj = StringBuilder("{")
            obj.append("\"i\":").append(node.index)
            obj.append(",\"c\":\"").append(escapeJson(node.shortClass)).append('"')
            if (!node.text.isNullOrBlank()) {
                obj.append(",\"t\":\"").append(escapeJson(node.text)).append('"')
            }
            if (!node.desc.isNullOrBlank() && node.desc != node.text) {
                obj.append(",\"d\":\"").append(escapeJson(node.desc)).append('"')
            }
            obj.append(",\"b\":[").append(node.left).append(',').append(node.top)
                .append(',').append(node.width).append(',').append(node.height).append(']')
            if (node.clickable) obj.append(",\"cl\":1")
            if (node.editable) obj.append(",\"ed\":1")
            if (node.focused) obj.append(",\"f\":1")
            obj.append('}')

            if (sb.length + obj.length + 2 > maxChars) break
            if (!first) sb.append(',')
            sb.append(obj)
            first = false
        }
        sb.append(']')
        return sb.toString()
    }

    /**
     * Produces a compact delta payload comparing previous & current sanitized UI nodes.
     * - Returns "UI_UNCHANGED" if node signatures are identical (zero redundant token dump).
     * - Returns "DIFF:[...]" containing added/changed nodes when < 65% of the screen changed.
     * - Falls back to the compact full JSON when the screen changed substantially.
     */
    fun diffUiNodesJson(
        previousNodes: List<SanitizedUiNode>?,
        currentNodes: List<SanitizedUiNode>,
        maxChars: Int = 3000
    ): String {
        if (previousNodes.isNullOrEmpty() || currentNodes.isEmpty()) {
            return toCompactJson(currentNodes, maxChars)
        }
        val prevKeys = previousNodes.mapTo(HashSet()) { nodeSignature(it) }
        val currKeys = currentNodes.mapTo(HashSet()) { nodeSignature(it) }
        if (prevKeys == currKeys) {
            return "UI_UNCHANGED"
        }
        val changed = currentNodes.filter { nodeSignature(it) !in prevKeys }
        val removedCount = prevKeys.count { it !in currKeys }
        return if (changed.isNotEmpty() && changed.size * 10 < currentNodes.size * 7) {
            val deltaJson = toCompactJson(changed, maxChars)
            "DIFF(-$removedCount):$deltaJson"
        } else {
            toCompactJson(currentNodes, maxChars)
        }
    }

    private fun nodeSignature(n: SanitizedUiNode): Int {
        var h = n.shortClass.hashCode()
        h = 31 * h + (n.text?.hashCode() ?: 0)
        h = 31 * h + (n.desc?.hashCode() ?: 0)
        h = 31 * h + n.left
        h = 31 * h + n.top
        h = 31 * h + n.width
        h = 31 * h + n.height
        h = 31 * h + (if (n.clickable) 1 else 0) + (if (n.editable) 2 else 0) + (if (n.focused) 4 else 0)
        return h
    }

    /**
     * Sanitizes notification sender/body before passing to AI or TextToSpeech.
     */
    fun sanitizeNotification(sender: String?, body: String?): Pair<String, String> {
        val cleanSender = sanitizeText(sender.orEmpty().take(80), maskCurrencyAmounts = true).trim()
        val cleanBody = sanitizeText(body.orEmpty().take(240), maskCurrencyAmounts = true).trim()
        return cleanSender.ifBlank { "Unknown" } to cleanBody
    }

    /**
     * Redacts sensitive bounding boxes on a screenshot bitmap, scales to maxWidth (default 720px),
     * and compresses to JPEG (quality 60%, clamped 55-75%) to cut upload latency & vision tokens.
     *
     * Always recycles temporary scaled bitmaps to stay light on 3-4GB RAM budget Android phones.
     */
    fun redactAndCompressBitmap(
        source: Bitmap,
        sensitiveBounds: List<Rect>,
        screenWidth: Int,
        screenHeight: Int,
        maxWidth: Int = 720,
        jpegQuality: Int = 60
    ): String {
        val targetWidth = if (source.width > maxWidth) maxWidth else source.width
        val scale = targetWidth.toFloat() / source.width.toFloat().coerceAtLeast(1f)
        val targetHeight = (source.height * scale).roundToInt().coerceAtLeast(1)

        val working = Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
        val mutable = if (working.isMutable && working.config == Bitmap.Config.ARGB_8888) {
            working
        } else {
            val copy = working.copy(Bitmap.Config.ARGB_8888, true)
            if (working !== source && working !== copy) working.recycle()
            copy
        }

        val scaleX = mutable.width.toFloat() / screenWidth.toFloat().coerceAtLeast(1f)
        val scaleY = mutable.height.toFloat() / screenHeight.toFloat().coerceAtLeast(1f)
        val pad = 6f

        val canvas = Canvas(mutable)
        val blackPaint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }

        for (rect in sensitiveBounds) {
            val l = (rect.left * scaleX - pad).coerceIn(0f, mutable.width.toFloat())
            val t = (rect.top * scaleY - pad).coerceIn(0f, mutable.height.toFloat())
            val r = (rect.right * scaleX + pad).coerceIn(0f, mutable.width.toFloat())
            val b = (rect.bottom * scaleY + pad).coerceIn(0f, mutable.height.toFloat())
            if (r > l && b > t) {
                canvas.drawRect(l, t, r, b, blackPaint)
            }
        }

        val out = ByteArrayOutputStream()
        mutable.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(55, 75), out)
        val bytes = out.toByteArray()

        if (mutable !== source) mutable.recycle()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    internal fun passesLuhn(digits: String): Boolean {
        if (digits.length < 13 || digits.length > 19) return false
        var sum = 0
        var alternate = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (n !in 0..9) return false
            if (alternate) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alternate = !alternate
        }
        return sum % 10 == 0
    }

    private fun shortenClassName(full: String): String {
        val simple = full.substringAfterLast('.')
        return simple.ifBlank { "View" }.take(24)
    }

    private fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append(' ') else sb.append(ch)
            }
        }
        return sb.toString()
    }
}
