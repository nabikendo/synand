package io.github.nabikendo.synand.viewer

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import synand.core.TouchAction

/**
 * Mouse ligado neste aparelho (18). O botão esquerdo já chega como toque; aqui entram o que o toque não
 * tem: passar por cima, a roda e o botão direito, que volta.
 */
fun Modifier.mouse(onHover: (Offset) -> Unit, onScroll: (Offset, Float) -> Unit, onSecondary: () -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            var secondary = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                if (change.type != PointerType.Mouse) continue
                when {
                    event.type == PointerEventType.Scroll -> onScroll(change.position, change.scrollDelta.y)
                    event.buttons.isSecondaryPressed && !secondary -> {
                        secondary = true
                        onSecondary()
                    }
                    event.type == PointerEventType.Move && !change.pressed -> onHover(change.position)
                }
                if (secondary) event.changes.forEach { it.consume() }
                if (event.type == PointerEventType.Release && !event.buttons.isSecondaryPressed) secondary = false
            }
        }
    }

/** A roda vira um arrasto curto no lugar do cursor; giros seguidos alongam o mesmo arrasto. */
class MouseWheel(private val scope: CoroutineScope, private val model: ViewerModel) {
    private var pending = 0f
    private var job: Job? = null

    /** [amount] positivo é a roda para baixo: o conteúdo sobe. */
    fun turn(x: Float, y: Float, amount: Float) {
        pending -= amount * STEP
        if (job?.isActive == true) return
        job = scope.launch {
            // O arrasto precisa de espaço para os dois lados.
            var at = y.coerceIn(0.25f, 0.75f)
            model.syntheticTouch(TouchAction.DOWN, x, at)
            var idle = 0
            while (idle < IDLE_FRAMES) {
                delay(16)
                val move = pending.coerceIn(-MAX_MOVE, MAX_MOVE)
                if (move == 0f) {
                    idle++
                    continue
                }
                idle = 0
                pending -= move
                val next = (at + move).coerceIn(0.03f, 0.97f)
                if (next == at) break
                at = next
                model.syntheticTouch(TouchAction.MOVE, x, at)
            }
            model.syntheticTouch(TouchAction.UP, x, at)
            // Chegou na borda com giro sobrando: começa outro arrasto do meio.
            job = null
            if (pending != 0f) turn(x, 0.5f, 0f)
        }
    }

    private companion object {
        const val STEP = 0.1f
        const val MAX_MOVE = 0.035f
        const val IDLE_FRAMES = 6
    }
}
