package io.github.nabikendo.synand.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.GestureEngine
import synand.core.Message
import synand.core.RemoteButton
import synand.core.fromWireCoordinate

/** Executa neste aparelho os toques feitos no outro. Só funciona se a pessoa ligar a Acessibilidade do Synand. */
class ControlService : AccessibilityService() {
    private val thread = HandlerThread("synand-toque").apply { start() }
    private val handler = Handler(thread.looper)
    private val engine = GestureEngine(::dispatch)
    private val openStrokes = mutableMapOf<Int, StrokeDescription>()
    private var dimmer: View? = null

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

    /** Fim da sessão: solta os dedos que ficaram encostados e devolve o brilho. Thread principal. */
    fun reset() {
        handler.post { engine.releaseAll() }
        dim(false)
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
