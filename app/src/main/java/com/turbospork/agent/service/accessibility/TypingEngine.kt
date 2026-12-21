package com.turbospork.agent.service.accessibility

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.accessibility.AccessibilityNodeInfo
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor

data class TypingResult(
    val success: Boolean,
    val strategyUsed: String,
    val finalText: String,
    val submitted: Boolean = false,
    val blockedReason: String? = null
)

/**
 * Multi-strategy Accessibility typing engine with smart Hindi/Hinglish/English query distillation.
 *
 * 1. Distills spoken Hindi/Hinglish command wrappers (e.g. "YouTube par jaake X search karo" -> "X")
 * 2. Enforces PrivacySanitizer & blocks auto-typing into password/OTP/banking fields by default
 * 3. Focuses target node (ACTION_FOCUS + ACTION_CLICK fallback for stubborn WebViews/chat boxes)
 * 4. Primary: ACTION_SET_TEXT
 * 5. Fallback A: Sensitive-flagged clipboard ACTION_PASTE (with optional privacy auto-clear)
 * 6. Fallback B (Submit): ACTION_IME_ENTER (API 30+) or clicking visible Search/Send/Go button
 */
object TypingEngine {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    // Command wrapper prefixes in Roman Hinglish & Devanagari Hindi
    private val LEADING_APP_PREFIX_REGEX = Regex(
        """(?iu)^\s*(?:(?:zara|please|plz|bhai|hey|ok|okay|ab)\s+)?""" +
            """(?:(?:youtube|you\s*tube|google|chrome|amazon|flipkart|play\s*store|maps|instagram|spotify|search\s*bar|search\s*box|browser|यूट्यूब|गूगल|क्रोम|अमेज़न|फ्लिपकार्ट|प्ले\s*स्टोर|सर्च\s*बार|सर्च\s*बॉक्स)\s+)""" +
            """(?:(?:par|pe|mein|me|ke|k|on|in|पर|में)\s+)?""" +
            """(?:(?:jaake|jake|jakar|ja\s*kar|khol\s*ke|kholkar|khol\s*kar|open\s*karke|open\s*kar\s*ke|जाकर|खोलकर)\s+)?"""
    )

    private val LEADING_FILLER_REGEX = Regex(
        """(?iu)^\s*(?:(?:mere\s+liye|hamare\s+liye|please|plz|zara|search|find|type|likho|लिखो|मेरे\s+लिए)\s+(?:for\s+)?)"""
    )

    // Trailing Hindi/Hinglish/English action verbs
    private val TRAILING_COMMAND_SUFFIX_REGEX = Regex(
        """(?iu)\s*(?:(?:ko|ka\s+search|ki\s+search|ke\s+baare\s+mein|ke\s+bare\s+me|के\s+बारे\s+में)\s+)?""" +
            """(?:search\s*kar\s*do|search\s*karo|search\s*kro|search\s*karna|search\s*kijiye|search\s*please|search|""" +
            """dhoondh\s*kar\s*batao|dhundh\s*kar\s*batao|dhoondh\s*kar\s*dikhao|dhundh\s*kar\s*dikhao|""" +
            """dhoondh\s*lo|dhoondho|dhundo|dhundho|khojo|""" +
            """type\s*kar\s*do|type\s*karo|type\s*kro|type\s*kijiye|""" +
            """likh\s*do|likho|likh\s*kar\s*search\s*karo|""" +
            """batao|dikhao|dikha\s*do|play\s*karo|play\s*kar\s*do|chala\s*do|chalao|""" +
            """सर्च\s*कर\s*दो|सर्च\s*करो|सर्च\s*कीजिए|सर्च|खोजो|ढूंढो|ढूंढ\s*कर\s*दिखाओ|लिख\s*दो|लिखो|टाइप\s*कर\s*दो|टाइप\s*करो|दिखाओ|बताओ)""" +
            """[\s.?!।]*$"""
    )

    // Command intent marker check so normal phrases/sentences aren't accidentally altered
    private val COMMAND_MARKER_REGEX = Regex(
        """(?iu)(?:search\s*kar|dhoondh|dhundh|khojo|type\s*kar|likh\s*do|par\s+jaake|pe\s+jaake|par\s+jake|""" +
            """khol\s*kar|kholkar|batao|dikhao|dikha\s*do|play\s*kar|chala\s*do|mere\s+liye|""" +
            """सर्च\s*कर|खोजो|ढूंढो|टाइप\s*कर|लिख\s*दो|दिखाओ|बताओ|मेरे\s+लिए|पर\s+जाकर)"""
    )

    /**
     * Pure testable distiller: converts spoken Hindi/Hinglish/English search or typing requests
     * into ONLY the clean keywords/text meant to be typed into the search bar or field.
     */
    fun extractSmartQuery(rawText: String): String {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ""
        if (!COMMAND_MARKER_REGEX.containsMatchIn(trimmed)) {
            return trimmed
        }

        var cleaned = trimmed
        // Repeatedly peel obvious leading app/filler wrappers and trailing command verbs
        repeat(2) {
            cleaned = LEADING_APP_PREFIX_REGEX.replace(cleaned, "")
            cleaned = LEADING_FILLER_REGEX.replace(cleaned, "")
            cleaned = TRAILING_COMMAND_SUFFIX_REGEX.replace(cleaned, "")
            cleaned = cleaned.trim().trim('"', '\'', ',', '।', '.')
        }

        // Remove leftover standalone Hindi postpositions at edges
        cleaned = cleaned.replace(Regex("""(?iu)^(?:par|pe|mein|me|ke|ki|ka|पर|में)\s+"""), "")
            .replace(Regex("""(?iu)\s+(?:par|pe|mein|me|ke|ki|ka|ko|पर|में)$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        return if (cleaned.length >= 2) cleaned else trimmed
    }

    /**
     * Executes multi-strategy text input onto the active screen safely.
     */
    fun typeIntoScreen(
        context: Context,
        root: AccessibilityNodeInfo,
        currentPackage: String?,
        rawText: String,
        submit: Boolean = false,
        strictPrivacyMode: Boolean = true,
        clearClipboardAfterPaste: Boolean = true,
        allowOverrideSensitive: Boolean = false,
        findEditableFallback: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        findSubmitButton: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        safeRecycle: (AccessibilityNodeInfo?) -> Unit
    ): TypingResult {
        val distilled = extractSmartQuery(rawText)
        val safeText = SecretRedactor.redact(distilled).trim()
        if (safeText.isEmpty()) {
            return TypingResult(false, "none", "", blockedReason = "Empty text after sanitization")
        }

        // Block auto-typing into banking/UPI/password manager apps unless explicitly overridden
        if (!allowOverrideSensitive && AppBlocklist.isSensitiveFinancialPackage(currentPackage)) {
            return TypingResult(
                success = false,
                strategyUsed = "blocked",
                finalText = "",
                blockedReason = "Auto-typing blocked inside protected banking/UPI/auth app."
            )
        }

        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.isEditable }
            ?: findEditableFallback(root)
            ?: return TypingResult(false, "no_editable", safeText, blockedReason = "No editable input field found.")

        try {
            // Check password/OTP/PIN field guard
            val rawCheck = PrivacySanitizer.RawUiNode(
                className = target.className?.toString().orEmpty(),
                viewId = target.viewIdResourceName,
                text = null,
                contentDescription = target.contentDescription?.toString(),
                hintText = target.hintText?.toString(),
                isPassword = target.isPassword,
                inputType = target.inputType,
                isClickable = target.isClickable,
                isEditable = target.isEditable,
                isFocused = target.isFocused,
                left = 0, top = 0, right = 1, bottom = 1
            )
            if (!allowOverrideSensitive && PrivacySanitizer.isSensitiveInputNode(rawCheck)) {
                return TypingResult(
                    success = false,
                    strategyUsed = "blocked",
                    finalText = "",
                    blockedReason = "Auto-typing blocked inside password/OTP/PIN field."
                )
            }

            // Step 1: Ensure node is focused & awake (handles WebViews / Compose / WhatsApp-style boxes)
            if (!target.isFocused) {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }

            // Step 2: Primary — ACTION_SET_TEXT
            val setArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, safeText)
            }
            var typed = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
            var strategy = "ACTION_SET_TEXT"

            // Step 3: Fallback A — Sensitive-flagged clipboard ACTION_PASTE
            if (!typed) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("spork_input", safeText).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        description.extras = PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                    }
                }
                clipboard.setPrimaryClip(clip)
                typed = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                strategy = if (typed) "ACTION_PASTE" else "failed"

                if (typed && strictPrivacyMode && clearClipboardAfterPaste) {
                    scheduleClipboardClear(clipboard)
                }
            }

            // Step 4: Fallback B — Submit / IME_ACTION_SEARCH trigger when requested
            var submitted = false
            if (typed && submit) {
                submitted = target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (!submitted) {
                    val submitBtn = findSubmitButton(root)
                    if (submitBtn != null) {
                        try {
                            submitted = submitBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        } finally {
                            if (submitBtn !== root) safeRecycle(submitBtn)
                        }
                    }
                }
            }

            return TypingResult(
                success = typed,
                strategyUsed = strategy,
                finalText = safeText,
                submitted = submitted
            )
        } finally {
            if (target !== root) safeRecycle(target)
        }
    }

    private fun scheduleClipboardClear(clipboard: ClipboardManager) {
        mainHandler.postDelayed({
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboard.clearPrimaryClip()
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            } catch (_: Exception) {
            }
        }, 900L)
    }
}
