package io.github.nabikendo.synand.viewer

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import synand.core.RemoteButton
import synand.core.TextAction

/**
 * Teclado de verdade ligado neste aparelho (18): o que se digita cai no campo de texto do outro.
 * As letras de um mesmo instante vão juntas, para quem digita rápido não atropelar o outro lado.
 */
class HardKeyboard(private val model: ViewerModel) {
    private val handler = Handler(Looper.getMainLooper())
    private val typed = StringBuilder()
    private var accent = 0

    private fun flush() {
        handler.removeCallbacksAndMessages(null)
        if (typed.isEmpty()) return
        model.sendText(typed.toString())
        typed.clear()
    }

    /** true quando a tecla era de digitar. Controle de TV e gamepad não passam por aqui. */
    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        val keyboard = event.device?.let { it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true
        if (!keyboard || !model.state.value.canTouch || event.isCtrlPressed || event.isMetaPressed) return false
        when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> key(TextAction.ENTER)
            KeyEvent.KEYCODE_DEL -> key(TextAction.BACKSPACE)
            KeyEvent.KEYCODE_ESCAPE -> model.press(RemoteButton.BACK)
            else -> return type(event.unicodeChar)
        }
        return true
    }

    private fun key(action: TextAction) {
        flush()
        model.textKey(action)
    }

    private fun type(code: Int): Boolean {
        if (code == 0) return false
        // Til, crase e os outros acentos esperam a letra seguinte.
        if (code and KeyCharacterMap.COMBINING_ACCENT != 0) {
            accent = code and KeyCharacterMap.COMBINING_ACCENT_MASK
            return true
        }
        val joined = if (accent == 0) code else KeyCharacterMap.getDeadChar(accent, code).takeIf { it != 0 }
        if (joined == null) typed.appendCodePoint(accent).appendCodePoint(code) else typed.appendCodePoint(joined)
        accent = 0
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(::flush, 80)
        return true
    }
}
