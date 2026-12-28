package io.github.nabikendo.synand.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.content.pm.ActivityInfo
import android.graphics.Canvas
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

    /** Baixa o brilho com uma janela invisível de 1 pixel, sem mexer na configuração do aparelho. Thread principal. */
    fun dim(on: Boolean) {
        val windows = getSystemService(WindowManager::class.java)
        dimmer?.let(windows::removeView)
        dimmer = null
        if (!on) return
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { screenBrightness = 0.01f }
        dimmer = View(this).also { windows.addView(it, params) }
    }

    /** Brilho da tela física: 1 normal, 0 o mínimo que o painel permite. A captura não muda. Thread principal. */
    fun dimLevel(level: Float) {
        if (level >= 0.99f) {
            dim(false)
            return
        }
        val windows = getSystemService(WindowManager::class.java)
        dimmer?.let(windows::removeView)
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { screenBrightness = level.coerceIn(0f, 1f).let { if (it == 0f) 0.001f else it } }
        dimmer = View(this).also { windows.addView(it, params) }
    }

    /** Desenho do ponteiro de quem controla, por cima de tudo e sem capturar toques. Thread principal. */
    fun pointer(message: Message.Pointer) {
        val windows = getSystemService(WindowManager::class.java)
        if (message.action == PointerAction.CLEAR) {
            pointerView?.let(windows::removeView)
            pointerView = null
            return
        }
        val view = pointerView ?: PointerView(this).also {
            pointerView = it
            windows.addView(
                it,
                WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                ),
            )
        }
        view.add(message)
    }

    /** Segura a orientação com uma janela invisível que pede a orientação desejada. Thread principal. */
    fun orientation(mode: OrientationMode) {
        val windows = getSystemService(WindowManager::class.java)
        orientationView?.let(windows::removeView)
        orientationView = null
        if (mode == OrientationMode.FREE) return
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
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

/** Traços do ponteiro, em coordenadas proporcionais. Somem sozinhos depois de alguns segundos. */
private class PointerView(context: android.content.Context) : View(context) {
    private data class Stroke(val points: MutableList<Pair<Float, Float>>, val color: Int, var bornMs: Long)

    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun add(message: Message.Pointer) {
        val x = message.x / 65535f
        val y = message.y / 65535f
        when (message.action) {
            PointerAction.BEGIN -> {
                current = Stroke(mutableListOf(x to y), message.color, System.currentTimeMillis())
                strokes += current!!
            }
            PointerAction.MOVE -> current?.points?.add(x to y)
            PointerAction.END -> current = null
            PointerAction.CLEAR -> strokes.clear()
        }
        invalidate()
        postDelayed({ invalidate() }, 3_000)
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.currentTimeMillis()
        strokes.removeAll { now - it.bornMs > 3_000 && it !== current }
        for (stroke in strokes) {
            val age = (now - stroke.bornMs).coerceAtLeast(0)
            val alpha = if (stroke === current) 255 else (255 * (1f - age / 3_000f)).toInt().coerceIn(0, 255)
            paint.color = stroke.color
            paint.alpha = alpha
            paint.strokeWidth = width * 0.008f
            val path = Path()
            stroke.points.forEachIndexed { index, (x, y) ->
                if (index == 0) path.moveTo(x * width, y * height) else path.lineTo(x * width, y * height)
            }
            canvas.drawPath(path, paint)
            stroke.points.lastOrNull()?.let { (x, y) ->
                paint.style = Paint.Style.FILL
                canvas.drawCircle(x * width, y * height, width * 0.012f, paint)
                paint.style = Paint.Style.STROKE
            }
        }
    }
}
