package io.github.nabikendo.synand.viewer

import android.os.SystemClock
import io.github.nabikendo.synand.next.Macro
import io.github.nabikendo.synand.next.MacroStep
import synand.core.MediaAction
import synand.core.Message
import synand.core.RemoteButton
import synand.core.TextAction
import synand.core.TouchAction
import synand.core.TvKey

/** Dedos em movimento mandam dezenas de pontos por segundo; um a cada tanto basta para repetir o gesto. */
private const val MOVE_EVERY_MS = 24L

/**
 * Guarda o que a pessoa faz na sessão, com o tempo entre uma coisa e outra. Tudo é repetido daqui, com
 * as mensagens de sempre: o outro aparelho não precisa saber o que é uma macro.
 */
class MacroRecorder(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val recorded = mutableListOf<MacroStep>()
    private var lastAt = clock()
    private var lastMoveAt = 0L
    val steps: List<MacroStep> get() = recorded
    val full: Boolean get() = recorded.size >= Macro.MAX_STEPS - 10

    /** Quantas ações, contando um gesto inteiro como uma. */
    val actions: Int get() = recorded.count { it.kind != TOUCH || it.a.toInt() and 0xFF == TouchAction.DOWN.ordinal }

    fun add(message: Message) {
        val now = clock()
        val move = message is Message.Touch && message.action == TouchAction.MOVE
        if (move && (now - lastMoveAt < MOVE_EVERY_MS || full)) return
        val step = message.toStep() ?: return
        if (recorded.size >= Macro.MAX_STEPS) return
        if (move) lastMoveAt = now
        // A espera até a primeira ação é só a pessoa se ajeitando.
        val wait = if (recorded.isEmpty()) 0 else (now - lastAt).coerceIn(0, MacroStep.MAX_DELAY_MS)
        recorded += step.copy(delayMs = wait)
        lastAt = now
    }
}

private const val TOUCH = "@touch"

private fun Message.toStep(): MacroStep? = when (this) {
    is Message.Touch -> MacroStep(TOUCH, (pointer.toLong() shl 8) or action.ordinal.toLong(), (x.toLong() shl 16) or y.toLong())
    is Message.Press -> MacroStep("@press", button.ordinal.toLong())
    is Message.RemoteKey -> MacroStep("@key", key.ordinal.toLong())
    is Message.TextInput -> MacroStep("@text", action.ordinal.toLong(), text = text)
    is Message.OpenApp -> MacroStep("@app", text = packageName)
    is Message.MediaCommand -> MacroStep("@media", action.ordinal.toLong(), positionMs, extra)
    is Message.SetVolume -> MacroStep("@volume", percent.toLong())
    is Message.SetBrightness -> MacroStep("@brightness", percent.toLong())
    is Message.Feature -> if (data.isEmpty()) MacroStep(kind, a, b, text) else null
    else -> null
}

/** null quando o passo veio de uma versão que gravava algo desconhecido. */
fun MacroStep.toMessage(now: Long = SystemClock.uptimeMillis()): Message? = when (kind) {
    TOUCH -> TouchAction.entries.getOrNull(a.toInt() and 0xFF)?.let {
        Message.Touch(it, (a shr 8).toInt(), (b shr 16).toInt() and 0xFFFF, b.toInt() and 0xFFFF, now)
    }
    "@press" -> RemoteButton.entries.getOrNull(a.toInt())?.let(Message::Press)
    "@key" -> TvKey.entries.getOrNull(a.toInt())?.let(Message::RemoteKey)
    "@text" -> TextAction.entries.getOrNull(a.toInt())?.let { Message.TextInput(it, text) }
    "@app" -> Message.OpenApp(text)
    "@media" -> MediaAction.entries.getOrNull(a.toInt())?.let { Message.MediaCommand(it, b, text) }
    "@volume" -> Message.SetVolume(a.toInt())
    "@brightness" -> Message.SetBrightness(a.toInt())
    else -> if (kind.startsWith("@")) null else toFeature()
}
