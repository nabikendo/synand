package io.github.nabikendo.synand.viewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import synand.core.strokeWidth

/** Ponto em coordenadas proporcionais à imagem. [pressure] só varia com caneta; dedo é sempre 1. */
data class InkPoint(val x: Float, val y: Float, val pressure: Float)

class InkStroke(val points: List<InkPoint>, val color: Int)

/** Segue um dedo ou a caneta. Depois que a caneta aparece, a mão apoiada na tela não risca mais. */
fun Modifier.inkInput(onBegin: (InkPoint) -> Unit, onMove: (InkPoint) -> Unit, onEnd: () -> Unit) = pointerInput(Unit) {
    var penSeen = false
    awaitEachGesture {
        val down = awaitFirstDown()
        val pen = down.type == PointerType.Stylus
        if (pen) penSeen = true
        if (penSeen && !pen) return@awaitEachGesture
        fun point(x: Float, y: Float, pressure: Float) =
            InkPoint((x / size.width).coerceIn(0f, 1f), (y / size.height).coerceIn(0f, 1f), if (pen) pressure.coerceIn(0f, 1f) else 1f)
        down.consume()
        onBegin(point(down.position.x, down.position.y, down.pressure))
        try {
            while (true) {
                val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                change.historical.forEach { onMove(point(it.position.x, it.position.y, change.pressure)) }
                if (!change.pressed) break
                onMove(point(change.position.x, change.position.y, change.pressure))
                change.consume()
            }
        } finally {
            onEnd()
        }
    }
}

/** Desenha igual na tela e na imagem salva: a grossura acompanha a largura de onde desenha. */
fun drawInk(canvas: Canvas, strokes: List<InkStroke>, width: Float, height: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    val full = minOf(width, height) * 0.012f
    for (stroke in strokes) {
        paint.color = stroke.color
        val first = stroke.points.firstOrNull() ?: continue
        if (stroke.points.size == 1) {
            paint.strokeWidth = strokeWidth(full, first.pressure)
            canvas.drawPoint(first.x * width, first.y * height, paint)
        }
        stroke.points.zipWithNext { from, to ->
            paint.strokeWidth = strokeWidth(full, to.pressure)
            canvas.drawLine(from.x * width, from.y * height, to.x * width, to.y * height, paint)
        }
    }
}

fun annotated(picture: Bitmap, strokes: List<InkStroke>): Bitmap =
    picture.copy(Bitmap.Config.ARGB_8888, true).also { drawInk(Canvas(it), strokes, it.width.toFloat(), it.height.toFloat()) }
