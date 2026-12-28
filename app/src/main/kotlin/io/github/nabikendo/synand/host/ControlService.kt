package io.github.nabikendo.synand.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import io.github.nabikendo.synand.deviceKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.DeviceKind
import synand.core.GestureEngine
import synand.core.Message
import synand.core.OrientationMode
import synand.core.PointerAction
import synand.core.RemoteButton
import synand.core.TvKey
import synand.core.fromWireCoordinate
import synand.core.strokeWidth

/** Executa neste aparelho os toques feitos no outro. Só funciona se a pessoa ligar a Acessibilidade do Synand. */
class ControlService : AccessibilityService() {
    private val thread = HandlerThread("synand-toque").apply { start() }
    private val handler = Handler(thread.looper)
    private val engine = GestureEngine(::dispatch)
    private val openStrokes = mutableMapOf<Int, StrokeDescription>()
    private var dimmer: View? = null
    private var pointerView: PointerView? = null
    private var orientationView: View? = null

    private val gestureCallback = object : GestureResultCallback() {
        override fun onCompleted(gesture: GestureDescription) = engine.onCompleted()
        override fun onCancelled(gesture: GestureDescription) {
            openStrokes.clear()
            engine.onCancelled()
        }
    }

    override fun onServiceConnected() {
        running.value = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running.value = null
        dim(false)
        pointer(Message.Pointer(PointerAction.CLEAR, 0, 0, 0))
        orientation(OrientationMode.FREE)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        running.value = null
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit
    override fun onInterrupt() = Unit

    fun touch(message: Message.Touch) {
        handler.post {
            val screen = screenSize(this)
            val point = GestureEngine.Point(
                fromWireCoordinate(message.x, screen.width),
                fromWireCoordinate(message.y, screen.height),
            )
            engine.onEvent(GestureEngine.Event(message.action, message.pointer, point, message.timeMs))
        }
    }

    fun press(button: RemoteButton) {
        performGlobalAction(
            when (button) {
                RemoteButton.BACK -> GLOBAL_ACTION_BACK
                RemoteButton.HOME -> GLOBAL_ACTION_HOME
                RemoteButton.RECENTS -> GLOBAL_ACTION_RECENTS
                RemoteButton.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            },
        )
    }

    fun lock() {
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }

    /** Baixa o brilho sem mexer na configuração do aparelho. Thread principal. */
    fun dim(on: Boolean) = overrideBrightness(if (on) 0.01f else null)

    /** Brilho da tela física: 1 normal, 0 o mínimo que o painel permite. A captura não muda. Thread principal. */
    fun dimLevel(level: Float) = overrideBrightness(if (level >= 0.99f) null else level.coerceAtLeast(0.001f))

    /** Brilho escolhido por quem controla. Vale até o fim da sessão. Thread principal. */
    fun brightness(percent: Int) = overrideBrightness((percent / 100f).coerceIn(0.01f, 1f))

    /** Uma janela invisível de 1 pixel pede o brilho; sem ela, volta o do aparelho. */
    private fun overrideBrightness(level: Float?) {
        val windows = getSystemService(WindowManager::class.java)
        dimmer?.let(windows::removeView)
        dimmer = null
        if (level == null) return
        dimmer = View(this).also { windows.addView(it, overlay(1, 1).apply { screenBrightness = level }) }
    }

    /** Janela por cima de tudo que não recebe toques nem teclas. */
    private fun overlay(width: Int, height: Int) = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    )

    /** Desenho do ponteiro de quem controla, por cima de tudo e sem capturar toques. Thread principal. */
    fun pointer(message: Message.Pointer) {
        if (message.action == PointerAction.CLEAR) removeDrawing() else drawing().add(message)
    }

    /** Cursor com rastro, para quem está perto ver onde o outro está mexendo. Thread principal. */
    fun cursor(message: Message.Cursor) {
        if (message.visible) drawing().moveCursor(message) else pointerView?.hideCursor()
    }

    /** "Toque aqui": quem ajuda aponta, e a pessoa daqui é que toca. Thread principal. */
    fun highlight(message: Message.Highlight) = drawing().highlight(message)

    private fun drawing(): PointerView = pointerView ?: PointerView(this).also {
        pointerView = it
        val params = overlay(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT).apply {
            // Cobre também as barras do sistema e o recorte da câmera: as coordenadas são da tela inteira.
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
        getSystemService(WindowManager::class.java).addView(it, params)
    }

    private fun removeDrawing() {
        pointerView?.let(getSystemService(WindowManager::class.java)::removeView)
        pointerView = null
    }

    /** Segura a orientação com uma janela invisível que pede a orientação desejada. Thread principal. */
    fun orientation(mode: OrientationMode) {
        val windows = getSystemService(WindowManager::class.java)
        orientationView?.let(windows::removeView)
        orientationView = null
        if (mode == OrientationMode.FREE) return
        val params = overlay(1, 1).apply {
            screenOrientation = if (mode == OrientationMode.PORTRAIT) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }
        orientationView = View(this).also { windows.addView(it, params) }
    }

    /**
     * Teclas de controle remoto. Na TV, direção e OK são as teclas de verdade, que movem o foco. Em celular e
     * tablet, que não têm foco, direção vira deslize e OK vira toque no centro.
     */
    fun tvKey(key: TvKey) {
        val audio = getSystemService(AudioManager::class.java)
        when (key) {
            TvKey.VOLUME_UP -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            TvKey.VOLUME_DOWN -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            TvKey.MUTE -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            TvKey.PLAY_PAUSE -> {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            }
            TvKey.MENU -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            TvKey.OK -> if (!dpad(GLOBAL_ACTION_DPAD_CENTER)) tapCenter()
            TvKey.UP -> if (!dpad(GLOBAL_ACTION_DPAD_UP)) swipe(key)
            TvKey.DOWN -> if (!dpad(GLOBAL_ACTION_DPAD_DOWN)) swipe(key)
            TvKey.LEFT -> if (!dpad(GLOBAL_ACTION_DPAD_LEFT)) swipe(key)
            TvKey.RIGHT -> if (!dpad(GLOBAL_ACTION_DPAD_RIGHT)) swipe(key)
        }
    }

    private fun dpad(action: Int) = deviceKind(this) == DeviceKind.TV && performGlobalAction(action)

    private fun tapCenter() {
        val screen = screenSize(this)
        val path = Path().apply { moveTo(screen.width / 2f, screen.height / 2f) }
        dispatchGesture(
            GestureDescription.Builder().addStroke(StrokeDescription(path, 0, 60)).build(),
            null, handler,
        )
    }

    private fun swipe(key: TvKey) {
        val screen = screenSize(this)
        val cx = screen.width / 2f
        val cy = screen.height / 2f
        val dx = screen.width * 0.28f
        val dy = screen.height * 0.28f
        // Deslizar contra a direção move o foco para ela, como no controle remoto.
        val (endX, endY) = when (key) {
            TvKey.LEFT -> cx + dx to cy
            TvKey.RIGHT -> cx - dx to cy
            TvKey.UP -> cx to cy + dy
            else -> cx to cy - dy
        }
        val path = Path().apply {
            moveTo(cx, cy)
            lineTo(endX, endY)
        }
        dispatchGesture(
            GestureDescription.Builder().addStroke(StrokeDescription(path, 0, 140)).build(),
            null, handler,
        )
    }

    /** Fim da sessão: solta os dedos, devolve o brilho e limpa desenho e orientação. Thread principal. */
    fun reset() {
        handler.post { engine.releaseAll() }
        dim(false)
        pointer(Message.Pointer(PointerAction.CLEAR, 0, 0, 0))
        orientation(OrientationMode.FREE)
    }

    private fun dispatch(strokes: List<GestureEngine.Stroke>, durationMs: Long): Boolean {
        val gesture = GestureDescription.Builder()
        for (stroke in strokes) {
            val path = Path().apply {
                moveTo(stroke.points.first().x.toFloat(), stroke.points.first().y.toFloat())
                stroke.points.drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) }
            }
            val previous = openStrokes.remove(stroke.key)
            val length = durationMs - stroke.startMs
            val description = previous?.continueStroke(path, stroke.startMs, length, stroke.willContinue)
                ?: StrokeDescription(path, stroke.startMs, length, stroke.willContinue)
            if (stroke.willContinue) openStrokes[stroke.key] = description
            gesture.addStroke(description)
        }
        val accepted = dispatchGesture(gesture.build(), gestureCallback, handler)
        if (!accepted) openStrokes.clear()
        return accepted
    }

    companion object {
        private val running = MutableStateFlow<ControlService?>(null)

        /** O serviço em execução, ou null se a Acessibilidade estiver desligada. */
        val current: StateFlow<ControlService?> = running
    }
}

/** Traços do ponteiro e cursor com rastro, em coordenadas proporcionais. Somem sozinhos. */
private class PointerView(context: android.content.Context) : View(context) {
    private class Point(val x: Float, val y: Float, val pressure: Float = 1f, val atMs: Long = SystemClock.uptimeMillis())
    private class Stroke(val points: MutableList<Point>, val color: Int, var endedMs: Long = 0)

    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null
    private val trail = ArrayDeque<Point>()
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun add(message: Message.Pointer) {
        val point = Point(message.x / 65535f, message.y / 65535f, message.pressure / 255f)
        when (message.action) {
            PointerAction.BEGIN -> {
                current?.endedMs = SystemClock.uptimeMillis()
                strokes += Stroke(mutableListOf(point), message.color).also { current = it }
            }
            PointerAction.MOVE -> current?.points?.add(point)
            PointerAction.END -> {
                current?.endedMs = SystemClock.uptimeMillis()
                current = null
            }
            PointerAction.CLEAR -> strokes.clear()
        }
        invalidate()
    }

    fun moveCursor(message: Message.Cursor) {
        trail.addLast(Point(message.x / 65535f, message.y / 65535f))
        while (trail.size > 200) trail.removeFirst()
        invalidate()
    }

    private var target: Point? = null

    /** Conta a partir do primeiro desenho: num aparelho ocupado, a janela demora e comeria o tempo do aviso. */
    private var targetShownMs = 0L
    private val tapHere = context.getString(io.github.nabikendo.synand.R.string.tap_here)

    fun highlight(message: Message.Highlight) {
        target = Point(message.x / 65535f, message.y / 65535f)
        targetShownMs = 0
        invalidate()
    }

    /** Anéis que se fecham no ponto, com o aviso ao lado. O meio fica livre para ver o que há ali. */
    private fun drawTarget(canvas: Canvas, now: Long) {
        val point = target ?: return
        if (targetShownMs == 0L) targetShownMs = now
        val age = now - targetShownMs
        if (age > TARGET_MS) {
            target = null
            return
        }
        val fade = ((TARGET_MS - age) / 400f).coerceIn(0f, 1f)
        val x = point.x * width
        val y = point.y * height
        paint.style = Paint.Style.STROKE
        repeat(2) { ring ->
            val step = ((age + ring * RING_MS / 2) % RING_MS).toFloat() / RING_MS
            paint.color = TARGET_COLOR
            paint.alpha = (255 * fade * step).toInt()
            paint.strokeWidth = 5 * density
            canvas.drawCircle(x, y, (28 + 60 * (1 - step) * (1 - step)) * density, paint)
        }
        paint.color = Color.WHITE
        paint.alpha = (255 * fade).toInt()
        paint.strokeWidth = 8 * density
        canvas.drawCircle(x, y, 26 * density, paint)
        paint.color = TARGET_COLOR
        paint.alpha = (255 * fade).toInt()
        paint.strokeWidth = 4 * density
        canvas.drawCircle(x, y, 26 * density, paint)

        paint.style = Paint.Style.FILL
        paint.textSize = 16 * density
        val padding = 14 * density
        val half = paint.measureText(tapHere) / 2 + padding
        val centerX = x.coerceIn(half + 8 * density, maxOf(half + 8 * density, width - half - 8 * density))
        // Embaixo do ponto; perto do fim da tela, em cima.
        val top = if (y + 110 * density < height) y + 44 * density else y - 84 * density
        canvas.drawRoundRect(centerX - half, top, centerX + half, top + 40 * density, 20 * density, 20 * density, paint)
        paint.color = Color.WHITE
        paint.alpha = (255 * fade).toInt()
        canvas.drawText(tapHere, centerX - half + padding, top + 26 * density, paint)
    }

    fun hideCursor() {
        trail.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        strokes.removeAll { it !== current && now - it.endedMs > STROKE_MS }
        for (stroke in strokes) drawStroke(canvas, stroke, now)
        drawCursor(canvas, now)
        drawTarget(canvas, now)
        // Redesenha só enquanto há algo sumindo: parado, não gasta nem gera quadros de vídeo.
        if (strokes.any { it !== current } || trail.size > 1 || target != null) postInvalidateOnAnimation()
    }

    private fun drawStroke(canvas: Canvas, stroke: Stroke, now: Long) {
        val fade = if (stroke === current) 1f else 1f - (now - stroke.endedMs).toFloat() / STROKE_MS
        paint.color = stroke.color
        // A transparência vai no conjunto: segmentos separados se sobrepõem nas emendas.
        val layer = canvas.saveLayerAlpha(null, (255 * fade.coerceIn(0f, 1f)).toInt())
        paint.style = Paint.Style.STROKE
        val full = width * 0.008f
        stroke.points.zipWithNext { from, to ->
            paint.strokeWidth = strokeWidth(full, to.pressure)
            canvas.drawLine(from.x * width, from.y * height, to.x * width, to.y * height, paint)
        }
        paint.style = Paint.Style.FILL
        stroke.points.last().let { canvas.drawCircle(it.x * width, it.y * height, width * 0.012f, paint) }
        canvas.restoreToCount(layer)
    }

    private fun drawCursor(canvas: Canvas, now: Long) {
        while (trail.size > 1 && now - trail.first().atMs > TRAIL_MS) trail.removeFirst()
        val tip = trail.lastOrNull() ?: return
        paint.style = Paint.Style.STROKE
        paint.color = CURSOR_COLOR
        trail.zipWithNext { from, to ->
            val life = 1f - (now - to.atMs).toFloat() / TRAIL_MS
            if (life <= 0f) return@zipWithNext
            paint.alpha = (170 * life).toInt()
            paint.strokeWidth = 9 * density * life
            canvas.drawLine(from.x * width, from.y * height, to.x * width, to.y * height, paint)
        }
        val x = tip.x * width
        val y = tip.y * height
        paint.style = Paint.Style.FILL
        paint.color = CURSOR_COLOR
        canvas.drawCircle(x, y, 9 * density, paint)
        // Borda branca para aparecer sobre fundo escuro também.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * density
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, 9 * density, paint)
    }

    private companion object {
        const val STROKE_MS = 3_000L
        const val TRAIL_MS = 600L
        const val TARGET_MS = 6_000L
        const val RING_MS = 1_200L
        val TARGET_COLOR = 0xFFB3261E.toInt()
        val CURSOR_COLOR = 0xFF6750A4.toInt()
    }
}
