package io.github.nabikendo.synand.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private class Echo(val place: Offset) {
    val alpha = Animatable(1f)
}

/**
 * Mostra o dedo aqui na hora, enquanto o toque viaja e a imagem volta. Some devagar depois de soltar,
 * quando a resposta de lá já costuma ter chegado. Só desenha: o toque segue como sempre.
 */
@Composable
fun Modifier.touchEcho(): Modifier {
    val echoes = remember { mutableStateMapOf<PointerId, Echo>() }
    val scope = rememberCoroutineScope()
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { change ->
                    if (change.type == PointerType.Mouse) return@forEach
                    if (change.pressed) {
                        // Um valor novo por movimento faz a camada se redesenhar.
                        echoes[change.id] = Echo(change.position)
                    } else {
                        val last = echoes[change.id] ?: return@forEach
                        scope.launch {
                            last.alpha.animateTo(0f, tween(220))
                            echoes.remove(change.id, last)
                        }
                    }
                }
            }
        }
    }.drawWithContent {
        drawContent()
        echoes.values.forEach { echo ->
            val alpha = echo.alpha.value
            drawCircle(Color.White.copy(alpha = 0.28f * alpha), 22.dp.toPx(), echo.place)
            drawCircle(Color.Black.copy(alpha = 0.35f * alpha), 22.dp.toPx(), echo.place, style = Stroke(1.dp.toPx()))
        }
    }
}
