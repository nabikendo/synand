package io.github.nabikendo.synand.host

import android.inputmethodservice.InputMethodService
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.nabikendo.synand.R
import synand.core.Message
import synand.core.TextAction

/**
 * Teclado do Synand no aparelho controlado: recebe o texto digitado no outro aparelho e escreve
 * no campo focado. Só funciona quando a pessoa escolhe este teclado; ele não guarda nada do que passa.
 */
class SynandKeyboard : InputMethodService() {
    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 36)
        }
        layout.addView(TextView(this).apply {
            text = getString(R.string.keyboard_hint)
            textSize = 16f
        })
        return layout
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    fun type(message: Message.TextInput): Boolean {
        val connection = currentInputConnection ?: return false
        return when (message.action) {
            TextAction.INSERT -> connection.commitText(message.text, 1)
            TextAction.BACKSPACE -> connection.deleteSurroundingText(1, 0)
            TextAction.ENTER -> {
                val action = currentInputEditorInfo?.imeOptions?.and(android.view.inputmethod.EditorInfo.IME_MASK_ACTION) ?: 0
                if (action != 0 && action != android.view.inputmethod.EditorInfo.IME_ACTION_NONE) {
                    connection.performEditorAction(action)
                } else {
                    connection.commitText("\n", 1)
                }
            }
        }
    }

    companion object {
        @Volatile
        var current: SynandKeyboard? = null
            private set
    }
}
