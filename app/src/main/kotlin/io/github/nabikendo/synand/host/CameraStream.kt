package io.github.nabikendo.synand.host

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import synand.core.BitrateController
import synand.core.CameraAction
import synand.core.Message
import synand.core.Size
import synand.core.streamSize

/**
 * A câmera deste aparelho como vídeo, no mesmo formato da tela espelhada. A imagem sai sempre em pé, porque é girada
 * aqui. [start], [stop] e [control] são da thread principal.
 */
class CameraStream(
    private val context: Context,
    private var front: Boolean,
    private val send: (Message) -> Unit,
    private val onFailure: () -> Unit,
) : LifecycleOwner {
    private class Encoder(val codec: MediaCodec, val surface: Surface, val size: Size, val bitrate: BitrateController)

    // A câmera segue a sessão, não uma tela: pode continuar com o app fechado.
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private val thread = HandlerThread("synand-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var stopped = false
    private var encoder: Encoder? = null
    private var broken = false

    private val analysis = ImageAnalysis.Builder()
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(android.util.Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            ).build(),
        )
        .build()

    private val orientation = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            // Deitado na mesa não há lado de cima: fica como estava.
            if (degrees == ORIENTATION_UNKNOWN) return
            analysis.targetRotation = when (degrees) {
                in 45..134 -> Surface.ROTATION_270
                in 135..224 -> Surface.ROTATION_180
                in 225..314 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
        }
    }

    fun start() {
        registry.currentState = Lifecycle.State.STARTED
        if (orientation.canDetectOrientation()) orientation.enable()
        analysis.setAnalyzer({ handler.post(it) }, ::draw)
        val opening = ProcessCameraProvider.getInstance(context)
        opening.addListener({
            if (stopped) return@addListener
            try {
                provider = opening.get()
                bind()
            } catch (e: Exception) {
                Log.w(TAG, "A câmera não abriu", e)
                onFailure()
            }
        }, context.mainExecutor)
    }

    fun stop() {
        if (stopped) return
        stopped = true
        orientation.disable()
        analysis.clearAnalyzer()
        provider?.unbind(analysis)
        registry.currentState = Lifecycle.State.DESTROYED
        handler.post {
            closeEncoder()
            thread.quit()
        }
    }

    fun control(action: CameraAction) {
        when (action) {
            CameraAction.SWITCH -> {
                front = !front
                runCatching { bind() }.onFailure {
                    Log.w(TAG, "A outra câmera não abriu", it)
                    onFailure()
                }
            }
            CameraAction.TORCH_ON, CameraAction.TORCH_OFF ->
                camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.cameraControl?.enableTorch(action == CameraAction.TORCH_ON)
        }
    }

    fun refresh() = onThread { encoder?.codec?.requestKeyFrame() }

    /** A conexão não acompanhou: reduz a qualidade e recomeça num quadro completo. */
    fun onCongestion() = onThread {
        val current = encoder ?: return@onThread
        current.bitrate.onCongestion(SystemClock.elapsedRealtime())?.let(current.codec::setBitrate)
        current.codec.requestKeyFrame()
    }

    private fun bind() {
        val provider = provider ?: return
        val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        // Há tablets e TVs com uma câmera só.
        val selector = if (provider.hasCamera(wanted)) wanted else other.also { front = !front }
        provider.unbind(analysis)
        camera = provider.bindToLifecycle(this, selector, analysis)
    }

    private fun draw(image: ImageProxy) = guarded {
        image.use {
            if (broken) return@guarded
            val source = it.toBitmap()
            val degrees = it.imageInfo.rotationDegrees
            val upright = if (degrees % 180 == 0) Size(source.width, source.height) else Size(source.height, source.width)
            val current = encoderFor(streamSize(upright, 1280, 720)) ?: return@guarded
            current.draw(source, degrees)
            source.recycle()
        }
    }

    private fun Encoder.draw(source: Bitmap, degrees: Int) {
        val canvas = surface.lockHardwareCanvas()
        try {
            canvas.concat(
                Matrix().apply {
                    postTranslate(-source.width / 2f, -source.height / 2f)
                    postRotate(degrees.toFloat())
                    postTranslate(size.width / 2f, size.height / 2f)
                },
            )
            val across = if (degrees % 180 == 0) size else Size(size.height, size.width)
            val left = (source.width - across.width) / 2
            val top = (source.height - across.height) / 2
            canvas.drawBitmap(source, null, Rect(left, top, left + across.width, top + across.height), null)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun encoderFor(size: Size): Encoder? {
        encoder?.takeIf { it.size == size }?.let { return it }
        closeEncoder()
        val codec = MediaCodec.createEncoderByType(VIDEO_MIME)
        return try {
            val bitrate = BitrateController((size.width * size.height * FPS / 8).coerceIn(1_500_000, 6_000_000), min = 800_000)
            codec.setCallback(Callback(size), handler)
            codec.configure(liveVideoFormat(size.width, size.height, bitrate.current, FPS), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            Encoder(codec, surface, size, bitrate).also { encoder = it }
        } catch (e: RuntimeException) {
            codec.release()
            throw IllegalStateException("O codificador recusou ${size.width}x${size.height}", e)
        }
    }

    private fun closeEncoder() {
        encoder?.let {
            it.codec.release()
            it.surface.release()
        }
        encoder = null
    }

    private fun onThread(action: () -> Unit) {
        handler.post { guarded(action) }
    }

    /** Câmera e codificador podem ser tirados do app a qualquer momento: isso termina a sessão, não o app. */
    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            if (broken) return
            broken = true
            Log.w(TAG, "Câmera interrompida", e)
            closeEncoder()
            onFailure()
        }
    }

    private inner class Callback(private val size: Size) : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) = guarded {
            val current = encoder?.takeIf { it.codec === codec } ?: return@guarded
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val buffer = codec.getOutputBuffer(index)!!
                buffer.position(info.offset).limit(info.offset + info.size)
                send(Message.VideoFrame(info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, buffer.toBytes()))
            }
            codec.releaseOutputBuffer(index, false)
            current.bitrate.onSteady(SystemClock.elapsedRealtime())?.let(codec::setBitrate)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            val sps = format.getByteBuffer("csd-0") ?: return
            val pps = format.getByteBuffer("csd-1") ?: return
            send(Message.VideoConfig(size.width, size.height, sps.toBytes(), pps.toBytes()))
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) = guarded {
            if (encoder?.codec === codec) throw e
        }
    }

    private companion object {
        const val TAG = "Synand"
        const val FPS = 30
    }
}
