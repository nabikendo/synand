package io.github.nabikendo.synand.host

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import synand.core.BitrateController
import synand.core.Message
import synand.core.Size
import synand.core.streamSize
import java.nio.ByteBuffer

/** Captura a tela e a transforma em vídeo H.264, refazendo o codificador quando o aparelho gira. */
class ScreenEncoder(
    private val context: Context,
    private val projection: MediaProjection,
    @Volatile private var request: Message.StartMirror,
    private val send: (Message) -> Unit,
    private val onFailure: () -> Unit,
) {
    private class Encoder(val codec: MediaCodec, val surface: Surface, val size: Size, val bitrate: BitrateController)

    private val thread = HandlerThread("synand-video", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private var screen: Size? = null
    private var encoder: Encoder? = null
    private var display: VirtualDisplay? = null

    private val recheck = Runnable { guarded(::matchScreen) }

    private val rotationListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            guarded(::matchScreen)
            // O aviso pode chegar antes de o app receber o tamanho novo; com o aparelho ocupado, demora mais de um segundo.
            handler.removeCallbacks(recheck)
            RECHECKS_MS.forEach { handler.postDelayed(recheck, it) }
        }

        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    fun start() {
        post {
            displays.registerDisplayListener(rotationListener, handler)
            matchScreen()
        }
    }

    fun stop() {
        handler.post {
            displays.unregisterDisplayListener(rotationListener)
            display?.release()
            encoder?.close()
            encoder = null
            thread.quit()
        }
    }

    /** O Wi-Fi não acompanhou: reduz a qualidade e recomeça num quadro completo. */
    fun onCongestion() {
        post {
            val current = encoder ?: return@post
            current.bitrate.onCongestion(SystemClock.elapsedRealtime())?.let { setBitrate(current, it) }
            current.codec.requestKeyFrame()
        }
    }

    @Volatile
    private var qualityCapKbps = 0
    @Volatile
    private var qualityMaxLong = 0
    @Volatile
    private var qualityMaxShort = 0

    @Volatile
    private var qualityMaxFps = 0

    /** Outro aparelho passou a assistir: refaz o vídeo no tamanho da tela dele, sem perder a captura. */
    fun retarget(next: Message.StartMirror) {
        post {
            request = next
            qualityCapKbps = 0
            qualityMaxLong = 0
            qualityMaxShort = 0
            qualityMaxFps = 0
            screen = null
            matchScreen()
        }
    }

    /** Qualidade pedida por quem assiste (adaptativa ou manual). Vale no próximo codificador e no teto de taxa. */
    fun setQuality(quality: Message.Quality) {
        qualityCapKbps = quality.maxBitrateKbps
        val sizeChanged = quality.maxLong != qualityMaxLong || quality.maxShort != qualityMaxShort || quality.maxFps != qualityMaxFps
        qualityMaxLong = quality.maxLong
        qualityMaxShort = quality.maxShort
        qualityMaxFps = quality.maxFps
        post {
            val current = encoder ?: return@post
            if (qualityCapKbps > 0) {
                setBitrate(current, minOf(current.bitrate.current, qualityCapKbps * 1000))
            }
            if (sizeChanged) {
                screen = null
                matchScreen()
            }
        }
    }

    /** Com a tela parada não há quadros novos; religar a superfície obriga o Android a desenhar um. */
    fun refresh() {
        post {
            val current = encoder ?: return@post
            current.codec.requestKeyFrame()
            display?.surface = null
            display?.surface = current.surface
        }
    }

    private fun post(action: () -> Unit) {
        handler.post { guarded(action) }
    }

    /**
     * A captura e o codificador podem ser encerrados pelo Android a qualquer momento, inclusive no meio
     * de uma chamada. Isso termina a sessão, não o app.
     */
    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: IllegalStateException) {
            fail(e)
        } catch (e: SecurityException) {
            fail(e)
        }
    }

    private fun fail(cause: Exception) {
        Log.w(TAG, "Captura interrompida", cause)
        encoder?.close()
        encoder = null
        onFailure()
    }

    private fun matchScreen() {
        val size = screenSize(context)
        if (size == screen) return
        screen = size
        val previous = encoder
        val next = openEncoder(size)
        if (next == null) {
            onFailure()
            return
        }
        encoder = next
        val density = context.resources.configuration.densityDpi
        val current = display
        if (current == null) {
            display = projection.createVirtualDisplay(
                "Synand", next.size.width, next.size.height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.surface, null, handler,
            )
        } else {
            current.surface = null
            current.resize(next.size.width, next.size.height, density)
            current.surface = next.surface
        }
        previous?.close()
    }

    private fun openEncoder(screen: Size): Encoder? {
        val maxLong = if (qualityMaxLong > 0) minOf(request.maxLong, qualityMaxLong) else request.maxLong
        val maxShort = if (qualityMaxShort > 0) minOf(request.maxShort, qualityMaxShort) else request.maxShort
        val full = streamSize(screen, maxLong, maxShort)
        val fps = if (qualityMaxFps > 0) qualityMaxFps.coerceIn(5, 60) else 60
        return tryOpen(full, fps) ?: tryOpen(streamSize(screen, 1280, 720), minOf(fps, 30))
    }

    private fun tryOpen(size: Size, fps: Int): Encoder? {
        // Cerca de 0,1 bit por pixel: texto nítido numa rede Wi-Fi doméstica.
        val wanted = (size.width * size.height * fps / 10).coerceIn(4_000_000, 16_000_000)
        val capped = if (qualityCapKbps > 0) minOf(wanted, qualityCapKbps * 1000) else wanted
        val bitrate = BitrateController(capped, min = minOf(1_500_000, capped))
        val format = MediaFormat.createVideoFormat(MIME, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate.current)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
        val codec = MediaCodec.createEncoderByType(MIME)
        return try {
            codec.setCallback(Callback(size), handler)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            Encoder(codec, surface, size, bitrate)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Codificador recusou ${size.width}x${size.height} a $fps qps", e)
            codec.release()
            null
        }
    }

    private inner class Callback(private val size: Size) : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) = guarded {
            val current = encoder?.takeIf { it.codec === codec } ?: return@guarded
            // A configuração já foi enviada em onOutputFormatChanged.
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val buffer = codec.getOutputBuffer(index)!!
                buffer.position(info.offset).limit(info.offset + info.size)
                val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                send(Message.VideoFrame(info.presentationTimeUs, key, buffer.toBytes()))
            }
            codec.releaseOutputBuffer(index, false)
            current.bitrate.onSteady(SystemClock.elapsedRealtime())?.let { setBitrate(current, it) }
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            val sps = format.getByteBuffer("csd-0") ?: return
            val pps = format.getByteBuffer("csd-1") ?: return
            send(Message.VideoConfig(size.width, size.height, sps.toBytes(), pps.toBytes()))
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            if (encoder?.codec === codec) fail(e)
        }
    }

    private fun setBitrate(encoder: Encoder, value: Int) =
        encoder.codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, value) })

    private fun MediaCodec.requestKeyFrame() =
        setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })

    private fun Encoder.close() {
        codec.release()
        surface.release()
    }

    private fun ByteBuffer.toBytes() = ByteArray(remaining()).also { get(it) }

    private companion object {
        const val TAG = "Synand"
        val RECHECKS_MS = longArrayOf(200, 600, 1_500, 4_000)
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
    }
}
