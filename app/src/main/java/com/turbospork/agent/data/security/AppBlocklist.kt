package com.turbospork.agent.data.security

import java.util.Locale

/**
 * Default privacy-first application and screen blocklist, plus destructive action keywords.
 * Tailored for global and Indian Android devices (UPI, banks, password managers, OEM security screens).
 */
object AppBlocklist {

    val BANKING_AND_UPI_PACKAGES: Set<String> = setOf(
        // UPI & Payment apps
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "com.one97.paytm",                        // Paytm alt
        "in.org.npci.upiapp",                     // BHIM UPI
        "com.dreamplug.androidapp",               // CRED
        "com.freecharge.android",                 // Freecharge
        "com.mobikwik_new",                       // MobiKwik
        "in.amazon.mShop.android.shopping.pay",   // Amazon Pay
        "com.bharatpe.app",                       // BharatPe
        "com.slice.pay",                          // Slice
        "indwin.c3.shareapp",                     // Slice alt
        "com.money.jupiter",                      // Jupiter
        "com.epifi.paisa",                        // Fi Money
        "com.fampay.in",                          // FamPay
        "com.naviapp",                            // Navi
        "com.whizdm.moneyview",                   // MoneyView
        "com.myairtelapp",                        // Airtel Thanks (UPI/bank)
        "com.jio.myjio",                          // MyJio (JioPay)
        "com.razorpay.payments.app",              // Razorpay
        "com.paypal.android.p2pmobile",           // PayPal
        "com.transferwise.android",               // Wise
        "com.revolut.revolut",                    // Revolut
        "com.venmo",                              // Venmo
        "com.squareup.cash",                      // Cash App
        // Indian & Global Banking Apps
        "com.sbi.lotusintouch",                   // YONO SBI
        "com.sbi.SBIFreedomPlus",                 // YONO Lite SBI
        "com.snapwork.hdfc",                      // HDFC Bank
        "com.hdfcbank.payzapp",                   // PayZapp
        "com.csam.icici.bank.imobile",            // ICICI iMobile
        "com.axis.mobile",                        // Axis Mobile
        "com.msf.kbank.mobile",                   // Kotak 811
        "com.kotak.bank.mobile",                  // Kotak
        "com.Version1",                           // PNB One
        "com.pnb.one",                            // PNB One alt
        "com.bankofbaroda.mconnect",              // bob World
        "com.baroda.bobworld",                    // bob World alt
        "com.canarabank.mobility",                // Canara ai1
        "com.infrasofttech.CentralBank",          // Cent Mobile
        "com.unionbank.ecommerce.mobile.android", // Vyom Union Bank
        "com.fss.indus",                          // IndusMobile
        "com.fedmobile",                          // FedMobile
        "com.idfcfirstbank.optimus",              // IDFC FIRST
        "com.yesbank",                            // YES Bank
        "com.rblbank.mobank",                     // RBL MoBank
        "com.chase.sig.android",                  // Chase
        "com.citi.citimobile",                    // Citi
        "com.infonow.bofa",                       // Bank of America
        "com.wf.wellsfargomobile",                // Wells Fargo
        "com.zerodha.kite3",                      // Zerodha Kite
        "com.nextbillion.groww",                  // Groww
        "in.upstox.app",                          // Upstox
        "com.angelbroking.android",               // Angel One
        "com.paytmmoney",                         // Paytm Money
        "com.samsung.android.spay",               // Samsung Pay
        "com.google.android.apps.walletnfcrel"    // Google Wallet
    )

    val PASSWORD_MANAGER_AND_AUTH_PACKAGES: Set<String> = setOf(
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "com.onepassword.android",
        "com.kunzisoft.keepass.free",
        "com.kunzisoft.keepass.libre",
        "keepass2android.keepass2android",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "proton.android.pass",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.azure.authenticator",
        "com.duo.security.duomobile",
        "com.samsung.android.samsungpass",
        "com.samsung.android.authfw",
        "com.nordpass.android.app.password.manager",
        "com.enpass.android",
        "com.roboform.app"
    )

    val CHAT_AND_MESSAGING_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "org.thoughtcrime.securesms",             // Signal
        "com.google.android.apps.messaging",      // Google Messages (SMS)
        "com.android.mms",                        // AOSP/MIUI/Oppo SMS
        "com.android.messaging",
        "com.samsung.android.messaging",          // Samsung Messages
        "com.vivo.message",                       // Vivo Messages
        "com.coloros.sms",                        // Oppo/Realme Messages
        "com.transsion.sms",                      // Tecno/Infinix Messages
        "com.facebook.orca",                      // Messenger
        "com.facebook.mlite",
        "com.discord",
        "com.slack",
        "jp.naver.line.android",
        "com.viber.voip",
        "com.truecaller",                         // Truecaller SMS/calls
        "com.microsoft.teams",
        "com.snapchat.android"
    )

    val SYSTEM_SECURITY_CLASS_KEYWORDS: List<String> = listOf(
        "security",
        "password",
        "biometric",
        "fingerprint",
        "faceunlock",
        "lockscreen",
        "confirmdevicecredential",
        "credential",
        "keyguard",
        "chooseLock",
        "deviceadmin",
        "encryption",
        "privacydashboard",
        "accessibility",
        "managecredentials",
        "pinentry",
        "patternlock",
        "applock",
        "vault",
        "privatesafe",
        "hiddenapps",
        "wallet",
        "payment",
        "upi",
        "mpin"
    )

    val SYSTEM_SETTINGS_PACKAGES: Set<String> = setOf(
        "com.android.settings",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.oppo.safe",
        "com.vivo.permissionmanager",
        "com.iqoo.secure",
        "com.oneplus.security",
        "com.huawei.systemmanager",
        "com.transsion.phonemaster",
        "com.google.android.gms",
        "com.samsung.android.lool",
        "com.samsung.android.forest"
    )

    val SENSITIVE_NODE_KEYWORDS: List<String> = listOf(
        "password",
        "passwd",
        "passcode",
        "pin_code",
        "pincode",
        "mpin",
        "upi_pin",
        "upipin",
        "otp",
        "cvv",
        "cvc",
        "card_number",
        "cardnumber",
        "aadhaar",
        "aadhar",
        "pan_number",
        "secret_key",
        "api_key",
        "seed_phrase",
        "recovery_phrase",
        "security_code"
    )

    val DESTRUCTIVE_ACTION_KEYWORDS: List<String> = listOf(
        "pay",
        "send money",
        "transfer",
        "proceed to pay",
        "pay now",
        "confirm payment",
        "upi pin",
        "debit",
        "withdraw",
        "delete",
        "uninstall",
        "factory reset",
        "erase all",
        "erase data",
        "format",
        "remove account",
        "delete account",
        "close account",
        "deactivate",
        "revoke",
        "confirm order",
        "place order",
        "buy now",
        "checkout",
        "bhugtan",
        "paise bhejo",
        "hatao",
        "mitao",
        "reset phone",
        "clear all data"
    )

    val DEFAULT_SENSITIVE_PACKAGES: Set<String>
        get() = BANKING_AND_UPI_PACKAGES + PASSWORD_MANAGER_AND_AUTH_PACKAGES

    /**
     * Checks if a package + window/class should be blocked from reading or screen capture.
     */
    fun getBlockReason(
        packageName: String?,
        windowClassName: String?,
        windowTitle: String?,
        strictPrivacyMode: Boolean,
        allowMessages: Boolean,
        customBlockedPackages: Set<String> = emptySet(),
        userOverriddenPackages: Set<String> = emptySet()
    ): String? {
        if (packageName.isNullOrBlank()) return null
        val pkg = packageName.lowercase(Locale.ROOT)

        // User-added custom blocks always apply
        if (customBlockedPackages.any { it.equals(pkg, ignoreCase = true) }) {
            return "Blocked by your custom privacy list ($packageName)"
        }

        val isOverridden = userOverriddenPackages.any { it.equals(pkg, ignoreCase = true) }

        // Banking & UPI apps
        if (!isOverridden && BANKING_AND_UPI_PACKAGES.any { it.equals(pkg, ignoreCase = true) }) {
            return "Banking/UPI app protected by Privacy Shield ($packageName)"
        }

        // Password managers & 2FA apps
        if (!isOverridden && PASSWORD_MANAGER_AND_AUTH_PACKAGES.any { it.equals(pkg, ignoreCase = true) }) {
            return "Password/Auth app protected by Privacy Shield ($packageName)"
        }

        // Heuristic fallback for unknown regional bank/wallet/vault packages
        if (!isOverridden && (
                pkg.contains(".bank") ||
                    pkg.contains("banking") ||
                    pkg.contains("upipay") ||
                    pkg.contains("passman") ||
                    pkg.contains("applock")
                )
        ) {
            return "Financial/security app protected by Privacy Shield ($packageName)"
        }

        // Chat & Messaging privacy toggle
        if (strictPrivacyMode && !allowMessages &&
            CHAT_AND_MESSAGING_PACKAGES.any { it.equals(pkg, ignoreCase = true) }
        ) {
            return "Messaging app hidden (Strict Privacy Mode is ON). Enable 'Allow Reading Messages' in Privacy Settings if desired."
        }

        // System Settings security/password/credential screens (never read security sub-screens)
        if (SYSTEM_SETTINGS_PACKAGES.any { it.equals(pkg, ignoreCase = true) }) {
            val combined = "${windowClassName.orEmpty()} ${windowTitle.orEmpty()}".lowercase(Locale.ROOT)
            if (SYSTEM_SECURITY_CLASS_KEYWORDS.any { combined.contains(it) }) {
                return "System security/credential screen is protected ($packageName)"
            }
        }

        // Keyguard / lock-screen credential pads
        if (pkg == "com.android.systemui") {
            val combined = "${windowClassName.orEmpty()} ${windowTitle.orEmpty()}".lowercase(Locale.ROOT)
            if (combined.contains("keyguard") || combined.contains("pin") ||
                combined.contains("password") || combined.contains("bouncer") ||
                combined.contains("pattern")
            ) {
                return "Device lock/PIN screen is protected"
            }
        }

        return null
    }

    fun isMessagingPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return CHAT_AND_MESSAGING_PACKAGES.any { it.equals(packageName, ignoreCase = true) }
    }

    fun isSensitiveFinancialPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val pkg = packageName.lowercase(Locale.ROOT)
        return BANKING_AND_UPI_PACKAGES.any { it.equals(pkg, ignoreCase = true) } ||
            PASSWORD_MANAGER_AND_AUTH_PACKAGES.any { it.equals(pkg, ignoreCase = true) } ||
            pkg.contains(".bank") ||
            pkg.contains("banking") ||
            pkg.contains("wallet")
    }

    fun findDestructiveKeyword(label: String?): String? {
        if (label.isNullOrBlank()) return null
        val lower = label.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        return DESTRUCTIVE_ACTION_KEYWORDS.firstOrNull { keyword ->
            val pattern = Regex("(^|\\b)${Regex.escape(keyword)}(\\b|$)", RegexOption.IGNORE_CASE)
            pattern.containsMatchIn(lower)
        }
    }
}
