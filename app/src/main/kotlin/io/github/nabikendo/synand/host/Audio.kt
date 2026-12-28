package io.github.nabikendo.synand.host

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import synand.core.Message
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Som do aparelho espelhado: captura o que os apps tocam (quando eles deixam), comprime em AAC
 * e manda junto da imagem. App que bloqueia captura simplesmente sai mudo.
 */
class HostAudio(
    private val projection: MediaProjection,
    private val send: (Message) -> Unit,
    private val onState: (Message.AudioState) -> Unit,
) {
    @Volatile
    private var running = false
    private var record: AudioRecord? = null
    private var codec: MediaCodec? = null

    @SuppressLint("MissingPermission") // Quem chama já conferiu a permissão de microfone.
    fun start() {
        if (running) return
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = try {
            AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(config)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE))
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "Captura de som recusada", e)
            onState(Message.AudioState(false, "unsupported"))
            return
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onState(Message.AudioState(false, "unsupported"))
            return
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val codecFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, SAMPLE_RATE)
        }
        try {
            encoder.configure(codecFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            recorder.startRecording()
        } catch (e: Exception) {
            Log.w(TAG, "Codificador de som recusou", e)
            recorder.release()
            encoder.release()
            onState(Message.AudioState(false, "unsupported"))
            return
        }
        record = recorder
        codec = encoder
        running = true
        send(Message.AudioConfig(SAMPLE_RATE, 2, byteArrayOf(0x11, 0x90.toByte())))
        onState(Message.AudioState(true, ""))
        thread(name = "synand-som", isDaemon = true) { pump(recorder, encoder) }
    }

    private fun pump(recorder: AudioRecord, encoder: MediaCodec) {
        val buffer = ByteArray(8192)
        var ptsUs = 0L
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read < 0) throw IllegalStateException("A captura de som parou: $read")
                if (read > 0) {
                    val index = encoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = encoder.getInputBuffer(index)!!
                        input.clear()
                        input.put(buffer, 0, read)
                        encoder.queueInputBuffer(index, 0, read, ptsUs, 0)
                        ptsUs += read * 1_000_000L / (SAMPLE_RATE * 2 * 2)
                    }
                }
                while (true) {
                    val outIndex = encoder.dequeueOutputBuffer(info, 0)
                    if (outIndex < 0) break
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val out = encoder.getOutputBuffer(outIndex)!!
                        out.position(info.offset).limit(info.offset + info.size)
                        send(Message.AudioFrame(info.presentationTimeUs, ByteArray(out.remaining()).also { out.get(it) }))
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Som interrompido", e)
            if (running) onState(Message.AudioState(false, "blocked"))
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            runCatching { encoder.stop() }
            encoder.release()
        }
    }

    fun stop() {
        running = false
    }

    private companion object {
        const val TAG = "Synand"
        const val SAMPLE_RATE = 48_000
    }
}

/** Toca o som recebido, com volume e mudo locais. */
class ViewerAudio {
    private val thread = HandlerThread("synand-som-viewer").apply { start() }
    private val handler = Handler(thread.looper)
    private var codec: MediaCodec? = null
    private var track: AudioTrack? = null
    private val pending = ArrayDeque<Message.AudioFrame>()
    private val freeInputs = ArrayDeque<Int>()

    /** Quanto som já saiu do decodificador. */
    @Volatile
    var decodedBytes = 0L
        private set

    @Volatile
    var volume = 1f
        set(value) {
            field = value
            handler.post { track?.setVolume(value) }
        }

    fun configure(config: Message.AudioConfig) {
        handler.post {
            close()
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.sampleRate, config.channels)
            if (config.csd.isNotEmpty()) format.setByteBuffer("csd-0", ByteBuffer.wrap(config.csd))
            val channelMask = if (config.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuffer = AudioTrack.getMinBufferSize(config.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(config.sampleRate).setChannelMask(channelMask).build(),
                )
                .setBufferSizeInBytes(minBuffer.coerceAtLeast(4096)) // baixa latência (127): buffer mínimo
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            try {
                decoder.setCallback(callback, handler)
                decoder.configure(format, null, null, 0)
                decoder.start()
                audioTrack.setVolume(volume)
                audioTrack.play()
                codec = decoder
                track = audioTrack
            } catch (e: Exception) {
                Log.w("Synand", "Som recebido recusado", e)
                decoder.release()
                audioTrack.release()
            }
        }
    }

    fun submit(frame: Message.AudioFrame) {
        handler.post {
            if (codec == null) return@post
            pending.addLast(frame)
            // Som atrasado não serve: melhor pular um pedaço do que ficar cada vez mais fora da imagem.
            while (pending.size > MAX_PENDING) pending.removeFirst()
            feed()
        }
    }

    /** O decodificador avisa quando tem espaço ([MediaCodec.Callback]); pedir espaço a ele lançaria um erro. */
    private fun feed() {
        val decoder = codec ?: return
        try {
            while (freeInputs.isNotEmpty() && pending.isNotEmpty()) {
                val frame = pending.removeFirst()
                val index = freeInputs.first()
                val input = decoder.getInputBuffer(index)!!
                if (frame.data.size > input.capacity()) continue
                freeInputs.removeFirst()
                input.put(frame.data)
                decoder.queueInputBuffer(index, 0, frame.data.size, frame.ptsUs, 0)
            }
        } catch (e: IllegalStateException) {
            Log.w("Synand", "Som interrompido", e)
            close()
        }
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            if (codec !== this@ViewerAudio.codec) return
            freeInputs.addLast(index)
            feed()
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (codec !== this@ViewerAudio.codec) return
            try {
                val buffer = codec.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    buffer.position(info.offset).limit(info.offset + info.size)
                    val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                    decodedBytes += bytes.size
                    track?.write(bytes, 0, bytes.size)
                }
                codec.releaseOutputBuffer(index, false)
            } catch (e: IllegalStateException) {
                Log.w("Synand", "Som interrompido", e)
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.w("Synand", "Erro no som recebido", e)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }

    private fun close() {
        codec?.release()
        codec = null
        track?.release()
        track = null
        pending.clear()
        freeInputs.clear()
    }

    fun release() {
        handler.post {
            close()
            thread.quit()
        }
    }

    private companion object {
        /** Cerca de meio segundo de som. */
        const val MAX_PENDING = 24
    }
}
