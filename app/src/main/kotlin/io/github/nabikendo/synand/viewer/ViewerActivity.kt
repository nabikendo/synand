package io.github.nabikendo.synand.viewer

import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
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
import io.github.nabikendo.synand.ui.SynandTheme
import synand.core.Endpoint
import synand.core.RemoteButton
import synand.core.Size
import synand.core.TvKey
import java.io.File

class ViewerActivity : ComponentActivity() {
    private val model: ViewerModel by viewModels()
    private var inPip by mutableStateOf(false)
    private var recorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recordingUri: Uri? = null

    private val recordConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            startRecording(result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        if (model.state.value.peerName.isEmpty()) connect()

        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val phase = state.phase
            LaunchedEffect(phase) {
                if (phase is ViewerPhase.Showing && !inPip) matchOrientation(phase.size)
                if (phase == ViewerPhase.Ended(Ending.FINISHED)) finish()
            }
            SynandTheme(dark = true) {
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
            LaunchedEffect(Unit) {
                graph.inbox.events.collect { message ->
                    android.widget.Toast.makeText(this@ViewerActivity, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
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
        if (state.phase !is ViewerPhase.Showing) return super.onKeyDown(keyCode, event)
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
            KeyEvent.KEYCODE_BACK -> model.press(RemoteButton.BACK)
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
        if (recorder != null) {
            stopRecording()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        recordConsent.launch(manager.createScreenCaptureIntent())
    }

    private fun startRecording(resultCode: Int, data: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val mediaProjection = runCatching { manager.getMediaProjection(resultCode, data) }.getOrNull() ?: return
        projection = mediaProjection
        val bounds = windowManager.currentWindowMetrics.bounds
        val width = bounds.width() / 2 * 2
        val height = bounds.height() / 2 * 2
        val name = "Synand-${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Synand")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
        recordingUri = uri
        val descriptor = contentResolver.openFileDescriptor(uri, "w") ?: return
        val mediaRecorder = MediaRecorder(this).apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(width, height)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            setOutputFile(descriptor.fileDescriptor)
            prepare()
        }
        recorder = mediaRecorder
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "Synand-gravacao", width, height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mediaRecorder.surface, null, null,
        )
        mediaRecorder.start()
        model.setRecording(true)
    }

    private fun stopRecording() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        virtualDisplay?.release()
        virtualDisplay = null
        projection?.stop()
        projection = null
        recordingUri?.let { uri ->
            if (Build.VERSION.SDK_INT >= 29) {
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
        }
        recordingUri = null
        model.setRecording(false)
        Toast.makeText(this, R.string.record_saved, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        if (recorder != null) stopRecording()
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
