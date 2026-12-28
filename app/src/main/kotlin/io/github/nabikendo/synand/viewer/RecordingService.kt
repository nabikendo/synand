package io.github.nabikendo.synand.viewer

import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.host.screenSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.streamSize

/**
 * Grava a tela de quem controla em Filmes/Synand. Fica num serviço em primeiro plano porque o Android só
 * libera a captura assim, com o aviso visível. Tudo aqui roda na thread principal.
 */
class RecordingService : Service() {
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var file: ParcelFileDescriptor? = null
    private var uri: Uri? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            Notifications.LOCAL_RECORDING_ID, Notifications.recordingHere(this),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        val data = intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        if (recorder != null) return START_NOT_STICKY
        if (data == null || !wanted) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            record(intent.getIntExtra(EXTRA_RESULT, 0), data)
            state.value = true
        } catch (e: Exception) {
            Log.w(TAG, "Não foi possível gravar", e)
            finish(save = false)
        }
        return START_NOT_STICKY
    }

    private fun record(resultCode: Int, data: Intent) {
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, data)
            ?: error("Captura recusada")
        this.projection = projection
        // O Android exige este aviso registrado antes de criar a tela virtual.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = finish(save = true)
        }, Handler(Looper.getMainLooper()))

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Synand-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Synand")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("Sem espaço para o vídeo")
        this.uri = uri
        val file = contentResolver.openFileDescriptor(uri, "rw") ?: error("Sem acesso ao vídeo")
        this.file = file
        val size = streamSize(screenSize(this), 1920, 1080)
        val recorder = MediaRecorder(this)
        this.recorder = recorder
        recorder.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(size.width, size.height)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            setOutputFile(file.fileDescriptor)
            prepare()
        }
        // Antes de ligar a tela: um quadro que chega com o gravador parado pode se perder, e a gravação sai vazia.
        recorder.start()
        display = projection.createVirtualDisplay(
            "Synand-gravacao", size.width, size.height, resources.configuration.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorder.surface, null, null,
        )
    }

    /** Fecha o vídeo e o publica na galeria, ou apaga se não deu certo. */
    private fun finish(save: Boolean) {
        val uri = uri
        this.uri = null
        // stop() lança um erro quando nenhum quadro foi gravado: o arquivo não presta.
        val complete = recorder?.let { runCatching { it.stop() }.isSuccess } ?: false
        recorder?.release()
        recorder = null
        display?.release()
        display = null
        runCatching { file?.close() }
        file = null
        projection?.let {
            projection = null
            it.stop()
        }
        if (uri != null) {
            if (save && complete) {
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } else {
                contentResolver.delete(uri, null, null)
            }
        }
        if (uri != null || !save) {
            val saved = uri != null && save && complete
            Toast.makeText(this, if (saved) R.string.record_saved else R.string.record_failed, Toast.LENGTH_SHORT).show()
        }
        state.value = false
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onDestroy() {
        current = null
        if (uri != null) finish(save = true)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Synand"
        private const val EXTRA_RESULT = "result"
        private const val EXTRA_DATA = "data"
        private val state = MutableStateFlow(false)
        private var current: RecordingService? = null

        /** Falso se a sessão acabou antes de o serviço subir. */
        private var wanted = false

        /** Verdadeiro enquanto este aparelho grava. */
        val active: StateFlow<Boolean> = state

        fun start(context: Context, resultCode: Int, data: Intent) {
            wanted = true
            context.startForegroundService(
                Intent(context, RecordingService::class.java).putExtra(EXTRA_RESULT, resultCode).putExtra(EXTRA_DATA, data),
            )
        }

        fun stop() {
            wanted = false
            current?.takeIf { it.recorder != null }?.finish(save = true)
        }
    }
}
