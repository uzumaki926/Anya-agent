package com.anyaagent.app.service

import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.View
import android.widget.TextView

/**
 * Optional tiny IME used only as a `commitText` fallback when `ACTION_SET_TEXT` and
 * clipboard paste both fail (WebView / Compose / OEM fields). The user has to select
 * "AnyaAgent" as a keyboard in system settings; the app never switches IMEs by itself.
 */
class AnyaImeService : InputMethodService() {

    override fun onCreateInputView(): View =
        TextView(this).apply {
            text = "Anya typing mode — switch back to your keyboard anytime"
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#CC1E1E1E"))
            setPadding(24, 20, 24, 20)
        }

    override fun onStartInput(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        active = this
    }

    override fun onFinishInput() {
        if (active === this) active = null
        super.onFinishInput()
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var active: AnyaImeService? = null

        fun isActive(): Boolean = active?.currentInputConnection != null

        /** Types [text] via InputConnection.commitText; false when not active/no target. */
        fun commitText(text: String): Boolean {
            val connection = active?.currentInputConnection ?: return false
            return runCatching {
                connection.commitText(text, 1)
                true
            }.getOrDefault(false)
        }
    }
}
