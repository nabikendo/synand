package io.github.nabikendo.synand.viewer

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import synand.core.Message
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Mostra o vídeo recebido numa superfície, sempre com o menor atraso possível. */
class VideoDecoder(private val requestKeyFrame: () -> Unit, private val onFailure: () -> Unit) {
    private val thread = HandlerThread("synand-decodificador", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private var surface: Surface? = null
    private var config: Message.VideoConfig? = null
    private var codec: MediaCodec? = null
    private val pending = ArrayDeque<Message.VideoFrame>()
    private val freeInputs = ArrayDeque<Int>()
    private var needKeyFrame = true
    private var failures = 0

    fun configure(config: Message.VideoConfig) {
        handler.post {
            this.config = config
            reopen()
        }
    }

    fun submit(frame: Message.VideoFrame) {
        handler.post {
            if (codec == null || (needKeyFrame && !frame.key)) return@post
            needKeyFrame = false
            pending.addLast(frame)
            if (pending.size > MAX_PENDING) restartAtKeyFrame() else feed()
        }
    }

    fun attach(surface: Surface) {
        handler.post {
            this.surface = surface
            if (config == null) return@post
            reopen()
            requestKeyFrame()
        }
    }

    /** Só retorna quando o decodificador largou a superfície, que o Android destrói logo em seguida. */
    fun detach() {
        val done = CountDownLatch(1)
        val posted = handler.post {
            close()
            surface = null
            done.countDown()
        }
        if (posted) done.await(1, TimeUnit.SECONDS)
    }

    fun release() {
        handler.post {
            close()
            thread.quit()
        }
    }

    private fun reopen() {
        close()
        val config = config ?: return
        val surface = surface?.takeIf { it.isValid } ?: return
        val decoder = MediaCodec.createDecoderByType(MIME)
        val format = MediaFormat.createVideoFormat(MIME, config.width, config.height).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(config.sps))
            setByteBuffer("csd-1", ByteBuffer.wrap(config.pps))
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            val lowLatency = decoder.codecInfo.getCapabilitiesForType(MIME)
                .isFeatureSupported(CodecCapabilities.FEATURE_LowLatency)
            if (lowLatency) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        try {
            decoder.setCallback(callback, handler)
            decoder.configure(format, surface, null, 0)
            decoder.start()
            codec = decoder
        } catch (e: RuntimeException) {
            Log.e(TAG, "Decodificador recusou ${config.width}x${config.height}", e)
            decoder.release()
            onFailure()
        }
    }

    private fun close() {
        codec?.release()
        codec = null
        freeInputs.clear()
        pending.clear()
        needKeyFrame = true
    }

    private fun restartAtKeyFrame() {
        pending.clear()
        needKeyFrame = true
        requestKeyFrame()
    }

    private fun feed() {
        val decoder = codec ?: return
        while (freeInputs.isNotEmpty() && pending.isNotEmpty()) {
            val index = freeInputs.removeFirst()
            val frame = pending.removeFirst()
            try {
                val buffer = decoder.getInputBuffer(index)!!
                if (frame.data.size > buffer.capacity()) {
                    Log.w(TAG, "Quadro grande demais: ${frame.data.size}")
                    freeInputs.addFirst(index)
                    restartAtKeyFrame()
                    return
                }
                buffer.put(frame.data)
                decoder.queueInputBuffer(index, 0, frame.data.size, frame.ptsUs, 0)
            } catch (e: IllegalStateException) {
                recover(e)
                return
            }
        }
    }

    /** Um erro isolado se resolve recomeçando; vários seguidos encerram a sessão. */
    private fun recover(cause: Exception) {
        Log.w(TAG, "Falha no decodificador", cause)
        if (++failures > MAX_FAILURES) {
            close()
            onFailure()
        } else {
            reopen()
            requestKeyFrame()
        }
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            if (codec !== this@VideoDecoder.codec) return
            freeInputs.addLast(index)
            feed()
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (codec !== this@VideoDecoder.codec) return
            try {
                codec.releaseOutputBuffer(index, true)
                failures = 0
            } catch (e: IllegalStateException) {
                recover(e)
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            if (codec === this@VideoDecoder.codec) recover(e)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    private companion object {
        const val TAG = "Synand"
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        const val MAX_PENDING = 30
        const val MAX_FAILURES = 3
    }
}
