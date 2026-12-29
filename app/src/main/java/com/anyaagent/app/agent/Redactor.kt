package com.anyaagent.app.agent

import java.util.Locale

/**
 * Everything that must never reach a model is stopped here, on the phone.
 * Two layers: whole apps are blocked, and text that looks like a secret is masked.
 */
object Redactor {

    /** Apps where an agent must not act at all (banking, UPI, wallets, authenticators). */
    private val BLOCKED_PACKAGES = setOf(
        // UPI / wallets / payments
        "com.google.android.apps.nbu.paisa.user",   // Google Pay (India)
        "com.google.android.apps.walletnfcrel",     // Google Wallet
        "com.phonepe.app",                          // PhonePe
        "net.one97.paytm",                          // Paytm
        "com.paytm.pgsdk",
        "com.mobikwik_new",
        "com.freecharge.android",
        "com.bharatpe.app",
        "com.cred",
        "in.org.npci.upiapp",
        // Banks
        "com.sbi.lotusintouch",
        "com.sbi.SBIFreedomPlus",
        "com.sbi.yono",
        "com.icici.lombard",
        "com.icicibank.pockets",
        "com.icicibank.imobile",
        "com.hdfcbank.android.now",
        "com.hdfc.retail.netbanking",
        "com.axis.mobile",
        "com.kotak.mobile",
        "com.msf.kbank.mobile",
        "com.idfcfirstbank.optimus",
        "com.yesbank",
        "com.bankofbaroda.mconnect",
        "com.pnb.pnb",
        "com.samsung.android.spay",
        "com.samsung.android.samsungpass",
        // Password managers / authenticators / 2FA
        "com.google.android.apps.authenticator2",
        "com.microsoft.authenticator",
        "com.azure.authenticator",
        "com.bitwarden.authenticator",
        "com.authy.authy",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "com.keepassdroid",
        "com.x8bit.bitwarden",
        "com.trusona.authenticator",
        "com.duo.android",
        // System surfaces an agent must never drive: permission prompts, installers and
        // the system UI. Phone Settings is a normal app (direct open_settings intents
        // also exist), so it stays available for ordinary tasks.
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    /** Provider keys sometimes come back inside an error body; never let one reach a file. */
    private val API_KEY = Regex(
        """(?:AIza[0-9A-Za-z_\-]{20,}""" +
            """|gsk_[0-9A-Za-z]{20,}""" +
            """|sk-[0-9A-Za-z_\-]{16,}""" +
            """|sk-or-v1-[0-9A-Za-z]{16,}""" +
            """|sk-ant-[0-9A-Za-z_\-]{16,}""" +
            """|sk-proj-[0-9A-Za-z_\-]{16,}""" +
            """|xai-[0-9A-Za-z_\-]{16,}""" +
            """|hf_[0-9A-Za-z]{16,}""" +
            """|re_[0-9A-Za-z_]{16,}""" +
            """|gh[pousr]_[0-9A-Za-z]{20,}""" +
            """|github_pat_[0-9A-Za-z_]{20,}""" +
            """|AKIA[0-9A-Z]{16}""" +
            """|eyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}""" +
            """|Bearer\s+[A-Za-z0-9._\-]{16,})"""
    )
    private val API_KEY_FIELD = Regex(
        """(?i)\b(?:api[_-]?key|access[_-]?token|auth[_-]?token|secret[_-]?key|password)\b\s*[:=]\s*["']?[A-Za-z0-9._\-]{8,}["']?"""
    )

    private val OTP = Regex("""\b\d{4,8}\b""")
    private val CARD = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val AADHAAR = Regex("""\b\d{4}[\s-]?\d{4}[\s-]?\d{4}\b""")
    private val UPI = Regex("""\b[\w.\-]{2,}@[a-zA-Z]{2,}\b""")
    private val EMAIL = Regex("""\b[\w.\-]+@[\w\-]+\.[a-zA-Z]{2,}\b""")
    private val PHONE = Regex("""(?:(?:\+?91|0)[\s-]?)?[6-9]\d{4}[\s-]?\d{5}\b""")

    private val SECRET_WORDS = listOf(
        "otp", "one time password", "one-time password", "verification code", "verify code",
        "cvv", "cvc", "pin", "upi pin", "mpin", "atm pin", "password", "passcode", "passphrase",
        "aadhaar", "aadhar", "pan number", "card number", "credit card", "debit card",
        "ifsc", "recovery phrase", "seed phrase", "private key", "secret key",
        "bank account", "account number", "net banking", "netbanking",
        "पासवर्ड", "पिन", "ओटीपी", "सीवीवी", "आधार", "कार्ड नंबर", "खाता संख्या",
        "गुप्त", "सत्यापन कोड", "बैंक खाता"
    )

    /** Postal-code wording contains "pin" but is not a banking PIN. */
    private val PINCODE_CONTEXT = Regex(
        """(?i)\b(?:pin\s*code|pincode|postal\s*code|post\s*code|zip\s*code|zipcode)\b|पिन\s*कोड|पिनकोड"""
    )

    private fun normalize(input: String): String =
        input.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

    private fun containsPhrase(haystack: String, phrase: String): Boolean {
        val p = normalize(phrase)
        if (p.isEmpty() || haystack.isEmpty()) return false
        val tokens = p.split(' ').filter { it.isNotEmpty() }
        val joined = tokens.joinToString("\\s+") { Regex.escape(it) }
        val nonLatin = p.any { it.code > 127 }
        val pattern = if (nonLatin) joined else "(?<![\\p{L}\\p{N}])$joined(?![\\p{L}\\p{N}])"
        return Regex(pattern).containsMatchIn(haystack)
    }

    fun isBlockedPackage(packageName: String): Boolean = packageName in BLOCKED_PACKAGES

    /**
     * True when text carries a secret that must never be sent out or typed elsewhere:
     * OTP/password/PIN/CVV/card/Aadhaar/API-key-like data. Ordinary message text passes.
     */
    fun containsSensitiveData(input: String): Boolean {
        if (input.isBlank()) return false
        if (API_KEY.containsMatchIn(input) || API_KEY_FIELD.containsMatchIn(input)) return true
        if (CARD.containsMatchIn(input) || AADHAAR.containsMatchIn(input)) return true
        val cleaned = normalize(input).replace(PINCODE_CONTEXT, " ")
        return SECRET_WORDS.any { containsPhrase(cleaned, it) }
    }

    /** True when the text around a field suggests a secret. */
    fun looksSecret(hint: String, text: String): Boolean {
        val haystack = normalize("$hint $text").replace(PINCODE_CONTEXT, " ")
        if (haystack.isEmpty()) return false
        return SECRET_WORDS.any { containsPhrase(haystack, it) }
    }

    /** Masks anything that looks private but still keeps the sentence readable. */
    fun mask(input: String, context: String = ""): String {
        if (input.isEmpty()) return input
        var out = API_KEY.replace(input) { "•••• key" }
        out = API_KEY_FIELD.replace(out) { "•••• key" }
        out = CARD.replace(out) { "•••• card" }
        out = EMAIL.replace(out) { "•••• email" }
        out = UPI.replace(out) { "•••• upi" }
        out = PHONE.replace(out) { "•••• phone" }
        if (looksSecret(context, input)) {
            out = AADHAAR.replace(out) { "•••• id" }
            out = OTP.replace(out) { "••••" }
        }
        return out
    }
}
