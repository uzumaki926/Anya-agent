package com.anyaagent.app.agent

object Redactor {

    private val BLOCKED_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "com.amazon.mShop.android.shopping",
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
        "com.android.systemui",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    private val API_KEY = Regex(
        """(?:AIza[0-9A-Za-z_\-]{20,}|gsk_[0-9A-Za-z]{20,}|sk-[0-9A-Za-z_\-]{16,}|sk-or-v1-[0-9A-Za-z]{16,}|Bearer\s+[A-Za-z0-9._\-]{16,})"""
    )

    private val OTP = Regex("""\b\d{4,8}\b""")
    private val CARD = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val UPI = Regex("""\b[\w.\-]{2,}@[a-zA-Z]{2,}\b""")
    private val EMAIL = Regex("""\b[\w.\-]+@[\w\-]+\.[a-zA-Z]{2,}\b""")
    private val PHONE = Regex("""(?:\+91[-\s]?)?\b[6-9]\d{9}\b""")

    private val SECRET_WORDS = listOf(
        "otp", "one time password", "verification code", "cvv", "pin", "password",
        "passcode", "aadhaar", "aadhar", "upi pin", "mpin", "card number", "ifsc"
    )

    fun isBlockedPackage(packageName: String): Boolean = packageName in BLOCKED_PACKAGES

    fun looksSecret(hint: String, text: String): Boolean {
        val haystack = "$hint $text".lowercase()
        return SECRET_WORDS.any { haystack.contains(it) }
    }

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
