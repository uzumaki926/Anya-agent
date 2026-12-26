package com.anyaagent.app.agent

/**
 * Everything that must never reach a model is stopped here, on the phone.
 * Two layers: whole apps are blocked, and text that looks like a secret is masked.
 */
object Redactor {

    /** Apps where an agent must not act at all. */
    private val BLOCKED_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user",   // Google Pay
        "com.phonepe.app",                          // PhonePe
        "net.one97.paytm",                          // Paytm
        "com.amazon.mShop.android.shopping",        // Amazon (payment flows)
        "com.flipkart.android",
        "com.sbi.lotusintouch",
        "com.sbi.SBIFreedomPlus",
        "com.icici.lombard",
        "com.icicibank.pockets",
        "com.hdfcbank.android.now",
        "com.hdfc.retail.netbanking",
        "com.axis.mobile",
        "com.kotak.mobile",
        "com.msf.kbank.mobile",
        "com.idfcfirstbank.optimus",
        "com.google.android.apps.authenticator2",
        "com.bitwarden.authenticator",
        "com.authy.authy",
        "com.onepassword.android",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "com.keepassdroid",
        "com.x8bit.bitwarden",
        // System surfaces an agent must never drive: permission prompts, installers,
        // the system UI itself. Same rule Skytaps applies.
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    /** Provider keys sometimes come back inside an error body; never let one reach a file. */
    private val API_KEY = Regex(
        """(?:AIza[0-9A-Za-z_\-]{20,}|gsk_[0-9A-Za-z]{20,}|sk-[0-9A-Za-z_\-]{16,}|sk-or-v1-[0-9A-Za-z]{16,}|Bearer\s+[A-Za-z0-9._\-]{16,})"""
    )

    private val OTP = Regex("""\b\d{4,8}\b""")
    private val CARD = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val UPI = Regex("""\b[\w.\-]{2,}@[a-zA-Z]{2,}\b""")
    private val EMAIL = Regex("""\b[\w.\-]+@[\w\-]+\.[a-zA-Z]{2,}\b""")
    private val PHONE = Regex("""(?:(?:\+?91|0)[\s-]?)?[6-9]\d{4}[\s-]?\d{5}\b""")

    private val SECRET_WORDS = listOf(
        "otp", "one time password", "verification code", "cvv", "pin", "password",
        "passcode", "aadhaar", "aadhar", "upi pin", "mpin", "card number", "ifsc"
    )

    fun isBlockedPackage(packageName: String): Boolean = packageName in BLOCKED_PACKAGES

    /** True when the text around a field suggests a secret. */
    fun looksSecret(hint: String, text: String): Boolean {
        val haystack = "$hint $text".lowercase()
        return SECRET_WORDS.any { w -> Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(haystack) }
    }

    /** Masks anything that looks private but still keeps the sentence readable. */
    fun mask(input: String, context: String = ""): String {
        var out = API_KEY.replace(input) { "•••• key" }
        out = CARD.replace(out) { "•••• card" }
        out = EMAIL.replace(out) { "•••• email" }
        out = UPI.replace(out) { "•••• upi" }
        out = PHONE.replace(out) { "•••• phone" }
        if (looksSecret(context, "")) {
            out = OTP.replace(out) { "••••" }
        }
        return out
    }
}
