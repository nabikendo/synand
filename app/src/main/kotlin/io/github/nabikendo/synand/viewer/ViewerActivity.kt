package io.github.nabikendo.synand.viewer

import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.wholeScreenRequest
import io.github.nabikendo.synand.ui.LockGate
import io.github.nabikendo.synand.ui.SynandTheme
import synand.core.Endpoint
import synand.core.RemoteButton
import synand.core.Size
import synand.core.TvKey
import java.io.File

class ViewerActivity : ComponentActivity() {
    private val model: ViewerModel by viewModels()
    private var inPip by mutableStateOf(false)

    private val recordConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            RecordingService.start(this, result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.hasExtra(EXTRA_OPEN_NOTIFICATION)) {
            // Aviso de uma sessão que já acabou: não há mais onde abrir.
            finish()
            return
        }
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val phase = state.phase
            val locked by graph.lock.locked.collectAsStateWithLifecycle()
            // Widget, atalho e botão rápido chegam direto aqui: com a trava ligada, só conecta depois de liberar.
            LaunchedEffect(locked) {
                if (!locked && model.state.value.peerName.isEmpty()) connect()
            }
            LaunchedEffect(Unit) {
                RecordingService.active.collect { if (it != model.state.value.recording) model.setRecording(it) }
            }
            LaunchedEffect(phase) {
                if (phase is ViewerPhase.Showing && !inPip) matchOrientation(phase.size)
                if (phase is ViewerPhase.Ended) RecordingService.stop()
                if (phase == ViewerPhase.Ended(Ending.FINISHED)) finish()
            }
            SynandTheme(dark = true) {
                LockGate {
                    Box {
                        ViewerScreen(
                            state, model,
                            onRetry = ::connect,
                            onClose = ::finish,
                            onScreenshot = ::saveScreenshot,
                            onRecordToggle = ::toggleRecording,
                            onPip = ::enterPip,
                            inPip = inPip,
                        )
                        Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                            io.github.nabikendo.synand.ui.InboxOverlay()
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                graph.inbox.events.collect { message ->
                    android.widget.Toast.makeText(this@ViewerActivity, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val key = intent.getStringExtra(EXTRA_OPEN_NOTIFICATION) ?: return
        if (!graph.lock.locked.value) model.openNotification(key)
    }

    private fun connect() {
        val bounds = windowManager.maximumWindowMetrics.bounds
        val last = model.state.value
        val watchOnly = if (last.peerName.isEmpty()) intent.getBooleanExtra(EXTRA_WATCH_ONLY, false) else last.watchOnly
        val mode = ViewerMode.entries.getOrElse(intent.getIntExtra(EXTRA_MODE, 0)) { ViewerMode.CONTROL }
        val guestHost = intent.getStringExtra(EXTRA_GUEST_HOST)
        val guestEndpoint = guestHost?.let { Endpoint(it, intent.getIntExtra(EXTRA_GUEST_PORT, 0)) }
        model.connect(
            fingerprint = intent.getStringExtra(EXTRA_PEER).orEmpty(),
            screen = Size(bounds.width(), bounds.height()),
            watchOnly = watchOnly,
            mode = if (last.peerName.isEmpty()) mode else last.mode,
            guestEndpoint = guestEndpoint,
            guestToken = intent.getByteArrayExtra(EXTRA_GUEST_TOKEN),
            guestName = intent.getStringExtra(EXTRA_GUEST_NAME).orEmpty(),
        )
    }

    private fun matchOrientation(size: Size) {
        requestedOrientation = if (size.width > size.height) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    /** Teclas de verdade (controle de TV, teclado) viram comandos para o outro aparelho. */
    // O botão voltar físico vai para o aparelho controlado, de propósito:
    // sair da sessão é pelo botão de fechar na tela.
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val state = model.state.value
        if (state.phase !is ViewerPhase.Showing || graph.lock.locked.value) return super.onKeyDown(keyCode, event)
        val handled = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> model.tvKey(TvKey.UP)
            KeyEvent.KEYCODE_DPAD_DOWN -> model.tvKey(TvKey.DOWN)
            KeyEvent.KEYCODE_DPAD_LEFT -> model.tvKey(TvKey.LEFT)
            KeyEvent.KEYCODE_DPAD_RIGHT -> model.tvKey(TvKey.RIGHT)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> model.tvKey(TvKey.OK)
            KeyEvent.KEYCODE_VOLUME_UP -> model.tvKey(TvKey.VOLUME_UP)
            KeyEvent.KEYCODE_VOLUME_DOWN -> model.tvKey(TvKey.VOLUME_DOWN)
            KeyEvent.KEYCODE_MUTE -> model.tvKey(TvKey.MUTE)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> model.tvKey(TvKey.PLAY_PAUSE)
            KeyEvent.KEYCODE_MENU -> model.tvKey(TvKey.MENU)
            // Passa pelo mesmo caminho do gesto: fecha o que estiver aberto por cima antes de voltar no outro aparelho.
            KeyEvent.KEYCODE_BACK -> onBackPressedDispatcher.onBackPressed()
            KeyEvent.KEYCODE_HOME -> model.press(RemoteButton.HOME)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private fun enterPip() {
        val phase = model.state.value.phase as? ViewerPhase.Showing ?: return
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(phase.size.width, phase.size.height))
            .build()
        runCatching { enterPictureInPictureMode(params) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (model.state.value.phase is ViewerPhase.Showing) enterPip()
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        Thread {
            val name = "Synand-${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Synand")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (Build.VERSION.SDK_INT >= 29) {
                    contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                }
            }
            runOnUiThread { Toast.makeText(this, R.string.screenshot_saved, Toast.LENGTH_SHORT).show() }
        }.start()
        model.saveLastImage(bitmap)
    }

    private fun toggleRecording() {
        if (RecordingService.active.value) {
            RecordingService.stop()
            return
        }
        recordConsent.launch(wholeScreenRequest(this))
    }

    override fun onDestroy() {
        if (isFinishing) RecordingService.stop()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PEER = "peer"
        private const val EXTRA_WATCH_ONLY = "watchOnly"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_GUEST_HOST = "guestHost"
        private const val EXTRA_GUEST_PORT = "guestPort"
        private const val EXTRA_GUEST_TOKEN = "guestToken"
        private const val EXTRA_GUEST_NAME = "guestName"
        private const val EXTRA_OPEN_NOTIFICATION = "openNotification"

        /** Volta para a sessão em andamento e abre no outro aparelho a notificação tocada aqui. */
        fun openNotificationIntent(context: Context, key: String): Intent =
            Intent(context, ViewerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_NOTIFICATION, key)

        fun intent(
            context: Context,
            fingerprint: String,
            watchOnly: Boolean = false,
            mode: ViewerMode = ViewerMode.CONTROL,
        ): Intent =
            Intent(context, ViewerActivity::class.java)
                .putExtra(EXTRA_PEER, fingerprint)
                .putExtra(EXTRA_WATCH_ONLY, watchOnly)
                .putExtra(EXTRA_MODE, mode.ordinal)

        fun guestIntent(
            context: Context,
            fingerprint: String,
            host: String,
            port: Int,
            token: ByteArray,
            name: String,
        ): Intent =
            Intent(context, ViewerActivity::class.java)
                .putExtra(EXTRA_PEER, fingerprint)
                .putExtra(EXTRA_WATCH_ONLY, true)
                .putExtra(EXTRA_GUEST_HOST, host)
                .putExtra(EXTRA_GUEST_PORT, port)
                .putExtra(EXTRA_GUEST_TOKEN, token)
                .putExtra(EXTRA_GUEST_NAME, name)
    }
}
