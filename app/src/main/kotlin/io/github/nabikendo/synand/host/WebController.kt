package io.github.nabikendo.synand.host

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.net.localAddresses
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.AccessEntry
import synand.core.Message
import synand.core.Size
import synand.core.WebAccess
import synand.core.streamSize
import java.io.ByteArrayOutputStream
import java.io.IOException

/** [address] é o que se digita no navegador; vazio sem rede. [viewer] é quem está vendo agora. */
data class WebState(val address: String, val code: String, val blocked: Boolean, val viewer: String?)

/**
 * Esta tela num navegador da mesma rede, sem instalar nada no computador. Só funciona enquanto a pessoa deixar ligado,
 * entra um navegador por vez e a conexão não é criptografada. Thread principal, menos onde diz.
 */
class WebController(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val status = MutableStateFlow<WebState?>(null)

    /** null com o acesso desligado. */
    val state: StateFlow<WebState?> = status
    val isActive: Boolean get() = session != null

    /** O navegador pode tocar e digitar, e não só ver. */
    val control = MutableStateFlow(false)
    private var session: Session? = null

    @Suppress("DEPRECATION") // Não há janela visível neste aparelho para manter a tela acesa.
    private val screenOn = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "synand:navegador")
        .apply { setReferenceCounted(false) }

    fun start(projection: MediaProjection) {
        if (session != null || context.graph.host.isBusy || context.graph.viewing.value) {
            projection.stop()
            WebService.stop(context)
            return
        }
        try {
            Session(projection).also { session = it }.begin()
            screenOn.acquire()
        } catch (e: Exception) {
            Log.w(TAG, "O acesso pelo navegador não abriu", e)
            stop()
            context.graph.inbox.events.tryEmit(context.getString(R.string.web_failed))
        }
    }

    fun stop() {
        val ending = session ?: return
        session = null
        ending.end()
        screenOn.release()
        ControlService.current.value?.reset()
        WebService.stop(context)
        status.value = null
    }

    private inner class Session(private val projection: MediaProjection) : WebAccess.Host {
        private val thread = HandlerThread("synand-navegador").apply { start() }
        private val handler = Handler(thread.looper)
        private val access = openAccess()
        private var display: VirtualDisplay? = null
        private var reader: ImageReader? = null
        private var waiting: Image? = null
        private var screen: Size? = null
        private var lastFrameMs = 0L
        private var ended = false

        @Volatile
        private var viewer: String? = null
        private var viewerSince = 0L

        private val grab = Runnable { guarded(::sendFrame) }
        private val tick = object : Runnable {
            override fun run() {
                publishState()
                handler.post { guarded(::matchScreen) }
                main.postDelayed(this, 1_000)
            }
        }

        private fun openAccess(): WebAccess {
            val page = context.resources.openRawResource(R.raw.navegador).use { it.readBytes() }
            return try {
                WebAccess(page, this, PORT)
            } catch (_: IOException) {
                WebAccess(page, this, 0)
            }
        }

        fun begin() {
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (session === this@Session) this@WebController.stop()
                }
            }, main)
            access.start()
            tick.run()
        }

        fun end() {
            ended = true
            main.removeCallbacks(tick)
            access.close()
            logViewer()
            handler.post {
                display?.release()
                waiting?.close()
                reader?.close()
                projection.stop()
                thread.quit()
            }
        }

        private fun publishState() {
            val address = localAddresses().firstOrNull()?.let { "http://$it:${access.port}" }.orEmpty()
            status.value = WebState(address, access.code, access.blocked, viewer)
        }

        /** Só na thread da captura. */
        private fun matchScreen() {
            val size = screenSize(context)
            if (size == screen) return
            screen = size
            val picture = streamSize(size, 1280, 720)
            val density = context.resources.configuration.densityDpi
            val previous = reader
            val next = ImageReader.newInstance(picture.width, picture.height, PixelFormat.RGBA_8888, 3)
            next.setOnImageAvailableListener({ guarded { keep(it) } }, handler)
            reader = next
            val current = display
            if (current == null) {
                display = projection.mirrorTo(next.surface, "Synand-navegador", picture, density, handler)
            } else {
                current.surface = null
                current.resize(picture.width, picture.height, density)
                current.surface = next.surface
            }
            waiting?.close()
            waiting = null
            previous?.close()
        }

        /** Tira da fila na hora: com ela cheia, o Android pula a última mudança e a imagem fica velha. */
        private fun keep(source: ImageReader) {
            val image = source.acquireLatestImage() ?: return
            waiting?.close()
            waiting = image
            schedule()
        }

        /** Sem ninguém vendo, uma imagem por segundo basta para a tela já estar lá quando o navegador entrar. */
        private fun schedule() {
            handler.removeCallbacks(grab)
            val gap = if (viewer != null) FRAME_MS else IDLE_FRAME_MS
            handler.postDelayed(grab, (lastFrameMs + gap - SystemClock.uptimeMillis()).coerceAtLeast(0))
        }

        private fun sendFrame() {
            val image = waiting ?: return
            waiting = null
            lastFrameMs = SystemClock.uptimeMillis()
            val jpeg = image.use {
                val plane = it.planes[0]
                val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, it.height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(plane.buffer)
                val picture = if (padded.width == it.width) padded else Bitmap.createBitmap(padded, 0, 0, it.width, it.height)
                ByteArrayOutputStream().also { out -> picture.compress(Bitmap.CompressFormat.JPEG, 72, out) }.toByteArray()
            }
            access.publish(jpeg)
        }

        /** O Android pode encerrar a captura no meio de uma chamada: isso desliga o acesso, não o app. */
        private fun guarded(action: () -> Unit) {
            try {
                action()
            } catch (e: RuntimeException) {
                if (ended) return
                Log.w(TAG, "Captura para o navegador interrompida", e)
                main.post { if (session === this) this@WebController.stop() }
            }
        }

        override val control: Boolean get() = this@WebController.control.value && ControlService.current.value != null

        override fun onInput(message: Message) {
            when (message) {
                is Message.Touch -> ControlService.current.value?.touch(message)
                is Message.Press -> ControlService.current.value?.press(message.button)
                is Message.TextInput -> main.post { SynandKeyboard.current?.type(message) }
                else -> Unit
            }
        }

        override fun onViewer(address: String?) {
            main.post {
                logViewer()
                viewer = address
                if (address != null) viewerSince = System.currentTimeMillis()
                if (!ended) publishState()
            }
        }

        private fun logViewer() {
            if (viewer == null) return
            val name = context.getString(R.string.web_viewer_name)
            context.graph.accessLog.add(AccessEntry(name, viewerSince, System.currentTimeMillis(), hosting = true, guest = !control))
            viewer = null
        }
    }

    private companion object {
        const val TAG = "Synand"
        const val PORT = 47801
        const val FRAME_MS = 80L
        const val IDLE_FRAME_MS = 1_000L
    }
}

/** A captura para o navegador precisa de um serviço em primeiro plano, com o aviso e o botão de encerrar. */
class WebService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            graph.web.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(Notifications.WEB_ID, Notifications.web(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val data = intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        val projection = try {
            data?.let { getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0), it) }
        } catch (e: SecurityException) {
            Log.w("Synand", "O Android recusou a captura", e)
            null
        }
        if (projection == null) stopSelf() else graph.web.start(projection)
        return START_NOT_STICKY
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val EXTRA_RESULT = "result"
        private const val EXTRA_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, WebService::class.java).putExtra(EXTRA_RESULT, resultCode).putExtra(EXTRA_DATA, data),
            )
        }

        fun stop(context: Context) = context.stopService(Intent(context, WebService::class.java))
        fun stopIntent(context: Context): Intent = Intent(context, WebService::class.java).setAction(ACTION_STOP)
    }
}
