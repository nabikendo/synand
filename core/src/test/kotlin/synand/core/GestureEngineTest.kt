package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import synand.core.GestureEngine.Event
import synand.core.GestureEngine.Point
import synand.core.GestureEngine.Stroke
import synand.core.TouchAction.DOWN
import synand.core.TouchAction.MOVE
import synand.core.TouchAction.UP

class GestureEngineTest {
    private class Sent(val strokes: List<Stroke>, val durationMs: Long)

    private val sent = mutableListOf<Sent>()
    private var accept = true
    private val engine = GestureEngine { strokes, duration ->
        assertAndroidAccepts(strokes, duration)
        sent += Sent(strokes, duration)
        accept
    }

    /** Regra do MotionEventInjector do Android: no instante zero só podem estar os dedos que já estavam encostados. */
    private fun assertAndroidAccepts(strokes: List<Stroke>, duration: Long) {
        for (stroke in strokes) assertTrue("trecho sem duração", stroke.startMs < duration)
        if (strokes.all { it.isNew }) return
        for (stroke in strokes) assertEquals("dedo novo no instante zero cancela o gesto", stroke.isNew, stroke.startMs > 0)
    }

    private fun touch(action: TouchAction, x: Int, time: Long, pointer: Int = 0) =
        engine.onEvent(Event(action, pointer, Point(x, 0), time))

    private fun xs(stroke: Stroke) = stroke.points.map { it.x }

    @Test
    fun `toque simples encosta e solta`() {
        touch(DOWN, 10, 0)
        engine.onCompleted()
        touch(UP, 10, 60)
        engine.onCompleted()

        assertEquals(2, sent.size)
        val (down, up) = sent.map { it.strokes.single() }
        assertTrue(down.isNew && down.willContinue)
        assertFalse(up.isNew || up.willContinue)
        assertEquals(down.key, up.key)
        assertEquals("soltar parado não deve atrasar", 1L, sent[1].durationMs)
    }

    @Test
    fun `arrastar encadeia trechos sem perder pontos`() {
        touch(DOWN, 0, 0)
        touch(MOVE, 5, 8)
        touch(MOVE, 10, 16)
        assertEquals("espera o trecho anterior terminar", 1, sent.size)
        engine.onCompleted()
        assertEquals(listOf(0, 5, 10), xs(sent[1].strokes.single()))
        assertEquals(16L, sent[1].durationMs)

        touch(MOVE, 20, 24)
        touch(UP, 30, 32)
        engine.onCompleted()
        assertEquals(listOf(10, 20, 30), xs(sent[2].strokes.single()))
        assertFalse(sent[2].strokes.single().willContinue)
    }

    @Test
    fun `dois toques seguidos nao viram um so`() {
        touch(DOWN, 1, 0)
        touch(UP, 1, 40)
        touch(DOWN, 2, 90)
        touch(UP, 2, 130)
        engine.onCompleted()
        engine.onCompleted()
        engine.onCompleted()

        assertEquals(3, sent.size)
        assertFalse(sent[1].strokes.single().willContinue)
        val second = sent[2].strokes.single()
        assertTrue(second.isNew && !second.willContinue)
        assertTrue("um toque inteiro precisa durar o bastante para ser percebido", sent[2].durationMs >= 20)
    }

    @Test
    fun `segurar parado nao envia nada ate soltar`() {
        touch(DOWN, 10, 0)
        engine.onCompleted()
        assertEquals(1, sent.size)
        touch(UP, 10, 900)
        assertEquals(1L, sent[1].durationMs)
    }

    @Test
    fun `pinca mantem os dois dedos no mesmo gesto`() {
        touch(DOWN, 100, 0, pointer = 0)
        engine.onCompleted()
        touch(DOWN, 200, 10, pointer = 1)
        engine.onCompleted()
        touch(MOVE, 90, 20, pointer = 0)
        engine.onCompleted()
        assertEquals("dedo parado precisa ser repetido, senão o Android o solta", 2, sent[2].strokes.size)
        assertEquals(listOf(200), xs(sent[2].strokes[1]))

        touch(UP, 90, 30, pointer = 0)
        engine.onCompleted()
        assertEquals(listOf(false, true), sent[3].strokes.map { it.willContinue })
        touch(UP, 200, 40, pointer = 1)
        assertFalse(sent[4].strokes.single().willContinue)
    }

    @Test
    fun `interrupcao descarta o resto do toque e aceita o proximo`() {
        touch(DOWN, 0, 0)
        touch(MOVE, 5, 8)
        engine.onCancelled()
        touch(MOVE, 9, 16)
        touch(UP, 9, 24)
        assertEquals(1, sent.size)

        touch(DOWN, 50, 100)
        assertTrue(sent[1].strokes.single().isNew)
    }

    @Test
    fun `interrupcao preserva um toque novo que ja estava na fila`() {
        touch(DOWN, 0, 0)
        touch(UP, 0, 10)
        touch(DOWN, 50, 20)
        engine.onCancelled()
        val stroke = sent[1].strokes.single()
        assertTrue(stroke.isNew && stroke.willContinue)
        assertEquals(listOf(50), xs(stroke))
    }

    @Test
    fun `recusa do sistema nao trava os proximos toques`() {
        accept = false
        touch(DOWN, 0, 0)
        accept = true
        touch(UP, 0, 10)
        touch(DOWN, 7, 20)
        assertEquals(2, sent.size)
        assertEquals(listOf(7), xs(sent[1].strokes.single()))
    }

    @Test
    fun `queda da conexao solta os dedos`() {
        touch(DOWN, 0, 0)
        engine.onCompleted()
        engine.releaseAll()
        assertFalse(sent[1].strokes.single().willContinue)
    }

    @Test
    fun `soltar perdido e completado no proximo toque`() {
        touch(DOWN, 0, 0)
        engine.onCompleted()
        touch(DOWN, 9, 100)
        assertFalse(sent[1].strokes.single().willContinue)
        engine.onCompleted()
        assertTrue(sent[2].strokes.single().isNew)
    }
}
