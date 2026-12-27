package synand.core

/**
 * Transforma toques que chegam ao vivo em gestos do serviço de Acessibilidade.
 *
 * O Android só aceita um gesto por vez, então o toque é enviado em pequenos trechos encadeados: enquanto
 * um trecho executa, os eventos novos se acumulam e formam o próximo. O dedo permanece "encostado" entre
 * um trecho e outro, o que permite arrastar, segurar e usar vários dedos.
 *
 * Não é seguro para várias threads: todas as chamadas devem vir da mesma.
 */
class GestureEngine(private val dispatcher: Dispatcher) {
    data class Point(val x: Int, val y: Int)
    data class Event(val action: TouchAction, val pointer: Int, val point: Point, val timeMs: Long)

    /**
     * Trecho do movimento de um dedo. Se não [isNew], o primeiro ponto é onde o trecho anterior terminou.
     * Começa [startMs] depois do início do gesto e vai até o fim dele.
     */
    data class Stroke(
        val key: Int,
        val points: List<Point>,
        val isNew: Boolean,
        val willContinue: Boolean,
        val startMs: Long = 0,
    )

    fun interface Dispatcher {
        /** Envia o gesto e depois chama [onCompleted] ou [onCancelled]. Devolve false se o sistema recusou. */
        fun dispatch(strokes: List<Stroke>, durationMs: Long): Boolean
    }

    private class Finger(val key: Int, var last: Point)

    private val queue = ArrayDeque<Event>()
    private val queuedDown = mutableMapOf<Int, Event>()
    private val fingers = linkedMapOf<Int, Finger>()
    private var inFlight = false
    private var nextKey = 0
    private var lastTimeMs = 0L

    fun onEvent(event: Event) {
        when (event.action) {
            TouchAction.DOWN -> {
                // Um "encostar" repetido significa que o "soltar" anterior se perdeu.
                queuedDown[event.pointer]?.let { queue.addLast(it.copy(action = TouchAction.UP, timeMs = event.timeMs)) }
                queuedDown[event.pointer] = event
            }
            TouchAction.MOVE -> {
                if (event.pointer !in queuedDown) return
                queuedDown[event.pointer] = event
            }
            TouchAction.UP -> if (queuedDown.remove(event.pointer) == null) return
        }
        queue.addLast(event)
        flush()
    }

    /** Solta todos os dedos, por exemplo quando a conexão cai no meio de um toque. */
    fun releaseAll() {
        for (event in queuedDown.values.toList()) onEvent(event.copy(action = TouchAction.UP))
    }

    fun onCompleted() {
        inFlight = false
        flush()
    }

    /** Alguém tocou na tela de verdade ou o sistema interrompeu o gesto: esquece os dedos que estavam encostados. */
    fun onCancelled() {
        inFlight = false
        forgetActiveFingers()
        flush()
    }

    private fun forgetActiveFingers() {
        fingers.clear()
        val pending = queue.toList()
        queue.clear()
        queuedDown.clear()
        for (event in pending) {
            when (event.action) {
                TouchAction.DOWN -> queuedDown[event.pointer] = event
                TouchAction.MOVE -> if (event.pointer in queuedDown) queuedDown[event.pointer] = event else continue
                TouchAction.UP -> if (queuedDown.remove(event.pointer) == null) continue
            }
            queue.addLast(event)
        }
    }

    private fun flush() {
        while (!inFlight && queue.isNotEmpty()) {
            val hadFingers = fingers.isNotEmpty()
            val batch = takeBatch()
            val strokes = buildStrokes(batch, joinMs = if (hadFingers) JOIN_MS else 0)
            val start = if (hadFingers) lastTimeMs else batch.first().timeMs
            lastTimeMs = batch.last().timeMs
            val moved = strokes.any { stroke -> stroke.points.any { it != stroke.points.first() } }
            val isWholeTap = strokes.any { it.isNew && !it.willContinue }
            val duration = when {
                moved -> (lastTimeMs - start).coerceIn(1, MAX_SEGMENT_MS)
                isWholeTap -> TAP_MS
                else -> 1
            }
            val longEnough = maxOf(duration, strokes.maxOf { it.startMs } + 1)
            inFlight = true
            if (!dispatcher.dispatch(strokes, longEnough)) {
                inFlight = false
                forgetActiveFingers()
            }
        }
    }

    /** Para antes de um "encostar" que vem depois de um "soltar"; senão dois toques seguidos virariam um só. */
    private fun takeBatch(): List<Event> {
        val batch = mutableListOf<Event>()
        var lifted = false
        while (queue.isNotEmpty()) {
            val event = queue.first()
            if (event.action == TouchAction.DOWN && lifted) break
            if (event.action == TouchAction.UP) lifted = true
            batch += queue.removeFirst()
        }
        return batch
    }

    /**
     * [joinMs]: atraso de um dedo que encosta enquanto outros já estão na tela. O Android cancela o gesto inteiro
     * se um dedo novo aparecer no mesmo instante em que os antigos são retomados.
     */
    private fun buildStrokes(batch: List<Event>, joinMs: Long): List<Stroke> {
        val points = linkedMapOf<Int, MutableList<Point>>()
        val new = mutableSetOf<Int>()
        val lifted = mutableSetOf<Int>()
        for ((pointer, finger) in fingers) points[pointer] = mutableListOf(finger.last)
        for (event in batch) {
            if (event.action == TouchAction.DOWN) {
                fingers[event.pointer] = Finger(nextKey++, event.point)
                points[event.pointer] = mutableListOf(event.point)
                new += event.pointer
            } else {
                val path = points.getValue(event.pointer)
                if (path.last() != event.point) path += event.point
                if (event.action == TouchAction.UP) lifted += event.pointer
            }
        }
        val strokes = points.map { (pointer, path) ->
            val finger = fingers.getValue(pointer)
            finger.last = path.last()
            Stroke(finger.key, path, pointer in new, pointer !in lifted, if (pointer in new) joinMs else 0)
        }
        fingers.keys -= lifted
        return strokes
    }

    private companion object {
        const val MAX_SEGMENT_MS = 40L
        const val TAP_MS = 30L
        const val JOIN_MS = 1L
    }
}
