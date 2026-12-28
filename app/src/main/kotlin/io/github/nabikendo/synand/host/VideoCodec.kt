package io.github.nabikendo.synand.host

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.os.Bundle
import java.nio.ByteBuffer

const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC

/** H.264 para ver na hora: sem quadros que dependam do futuro e com a imagem parada repetida. */
fun liveVideoFormat(width: Int, height: Int, bitrate: Int, fps: Int): MediaFormat =
    MediaFormat.createVideoFormat(VIDEO_MIME, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        // Codificação por região (126): intra-refresh renova a imagem aos poucos e os
        // quadros entre chaves só carregam o que mudou, sem pico de quadro-chave inteiro.
        runCatching { setInteger(MediaFormat.KEY_INTRA_REFRESH_PERIOD, fps.coerceAtLeast(30)) }
    }

fun MediaCodec.setBitrate(value: Int) = setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, value) })

fun MediaCodec.requestKeyFrame() = setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })

fun ByteBuffer.toBytes() = ByteArray(remaining()).also { get(it) }
