package synand.desktop

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swresample
import org.bytedeco.ffmpeg.global.swscale
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.LongPointer
import org.bytedeco.javacpp.PointerPointer
import synand.core.Message
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.FloatControl
import javax.sound.sampled.SourceDataLine

/**
 * Decodifica o H.264 que o Android manda, com o FFmpeg (build LGPL, só decodificar).
 * Cada quadro vira um [BufferedImage] reaproveitado; quem mostra copia para a tela.
 * Uma thread só chama [submit] por vez (a de leitura da conexão).
 */
class VideoDecoder(
    private val onFrame: (BufferedImage) -> Unit,
    private val onFailure: (String) -> Unit,
) {
    private var context: AVCodecContext? = null
    private var scaler: SwsContext? = null
    private var packet: AVPacket? = null
    private var frame: AVFrame? = null
    private var image: BufferedImage? = null
    private var width = 0
    private var height = 0
    private var failed = false

    @Synchronized
    fun configure(config: Message.VideoConfig) {
        releaseLocked()
        failed = false
        width = config.width
        height = config.height
        val codec = avcodec.avcodec_find_decoder(avcodec.AV_CODEC_ID_H264)
        if (codec == null || codec.isNull) return fail("Este computador não tem decodificador H.264.")
        val ctx = avcodec.avcodec_alloc_context3(codec)
        // SPS e PPS vêm do Android já com os códigos de início do Annex B.
        val extra = config.sps + config.pps
        ctx.extradata(BytePointer(*extra).also { it.capacity(extra.size.toLong()) })
        ctx.extradata_size(extra.size)
        ctx.thread_count(2)
        if (avcodec.avcodec_open2(ctx, codec, null as PointerPointer<*>?) < 0) {
            avcodec.avcodec_free_context(ctx)
            return fail("Não deu para abrir o decodificador de vídeo.")
        }
        context = ctx
        packet = avcodec.av_packet_alloc()
        frame = avutil.av_frame_alloc()
        image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    }

    @Synchronized
    fun submit(videoFrame: Message.VideoFrame) {
        val ctx = context ?: return
        val pkt = packet ?: return
        if (failed) return
        val data = videoFrame.data
        if (avcodec.av_new_packet(pkt, data.size) < 0) return
        pkt.data().put(data, 0, data.size)
        pkt.pts(videoFrame.ptsUs)
        val sent = avcodec.avcodec_send_packet(ctx, pkt)
        avcodec.av_packet_unref(pkt)
        if (sent < 0) {
            // Quadro quebrado no caminho: pede um quadro-chave e segue, sem derrubar a sessão.
            return
        }
        drain(ctx)
    }

    private fun drain(ctx: AVCodecContext) {
        val decoded = frame ?: return
        while (true) {
            val got = avcodec.avcodec_receive_frame(ctx, decoded)
            if (got == avutil.AVERROR_EAGAIN() || got == avutil.AVERROR_EOF) return
            if (got < 0) return
            paint(decoded)
            avutil.av_frame_unref(decoded)
        }
    }

    private fun paint(decoded: AVFrame) {
        val target = image ?: return
        val w = decoded.width()
        val h = decoded.height()
        if (w <= 0 || h <= 0) return
        if (w != width || h != height) {
            // A tela do outro aparelho girou: imagem nova no tamanho novo.
            width = w
            height = h
            image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
            scaler?.let { swscale.sws_freeContext(it) }
            scaler = null
        }
        val img = image ?: return
        val sws = scaler ?: swscale.sws_getContext(
            w, h, decoded.format(), w, h, avutil.AV_PIX_FMT_BGRA,
            swscale.SWS_BILINEAR, null, null, null as DoublePointer?,
        ).also { scaler = it }
        if (sws == null || sws.isNull) return
        val pixels = (img.raster.dataBuffer as DataBufferInt).data
        val destination = BytePointer(w.toLong() * h * 4)
        try {
            val dstData = PointerPointer<BytePointer>(4).put(0, destination)
            val dstStride = IntPointer(1).put(0, w * 4)
            swscale.sws_scale(
                sws, decoded.data(), decoded.linesize(), 0, h, dstData, dstStride,
            )
            // BGRA na memória, lido como inteiro little-endian, é ARGB: o formato da imagem.
            destination.asBuffer().asIntBuffer().get(pixels)
        } finally {
            destination.close()
        }
        onFrame(img)
    }

    private fun fail(reason: String) {
        failed = true
        onFailure(reason)
    }

    @Synchronized
    fun release() = releaseLocked()

    private fun releaseLocked() {
        scaler?.let { swscale.sws_freeContext(it) }
        scaler = null
        packet?.let { avcodec.av_packet_free(it) }
        packet = null
        frame?.let { avutil.av_frame_free(it) }
        frame = null
        context?.let { avcodec.avcodec_free_context(it) }
        context = null
        image = null
    }
}

/**
 * Toca o som AAC do outro aparelho nos alto-falantes deste computador.
 * Sem placa de som ou sem permissão, avisa e a sessão segue sem som.
 */
class AudioPlayer(private val onProblem: (String) -> Unit) {
    private var context: AVCodecContext? = null
    private var resampler: SwrContext? = null
    private var packet: AVPacket? = null
    private var frame: AVFrame? = null
    private var line: SourceDataLine? = null
    private var sampleRate = 48_000
    private var channels = 2

    @Volatile
    var volume: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            applyVolume()
        }

    @Synchronized
    fun configure(config: Message.AudioConfig) {
        releaseLocked()
        sampleRate = config.sampleRate
        channels = config.channels.coerceIn(1, 2)
        val codec = avcodec.avcodec_find_decoder(avcodec.AV_CODEC_ID_AAC)
        if (codec == null || codec.isNull) return onProblem("Este computador não tem decodificador AAC.")
        val ctx = avcodec.avcodec_alloc_context3(codec)
        if (config.csd.isNotEmpty()) {
            ctx.extradata(BytePointer(*config.csd).also { it.capacity(config.csd.size.toLong()) })
            ctx.extradata_size(config.csd.size)
        }
        if (avcodec.avcodec_open2(ctx, codec, null as PointerPointer<*>?) < 0) {
            avcodec.avcodec_free_context(ctx)
            return onProblem("Não deu para abrir o decodificador de som.")
        }
        context = ctx
        packet = avcodec.av_packet_alloc()
        frame = avutil.av_frame_alloc()
        val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
        line = runCatching {
            AudioSystem.getSourceDataLine(format).apply {
                open(format, sampleRate * channels * 2 / 5)
                start()
            }
        }.getOrElse {
            onProblem("Não deu para abrir a saída de som deste computador.")
            null
        }
        applyVolume()
    }

    private fun applyVolume() {
        val control = runCatching {
            line?.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl
        }.getOrNull() ?: return
        val db = if (volume <= 0.01f) control.minimum else (20 * kotlin.math.log10(volume.toDouble())).toFloat()
        control.value = db.coerceIn(control.minimum, control.maximum)
    }

    @Synchronized
    fun submit(audioFrame: Message.AudioFrame) {
        val ctx = context ?: return
        val pkt = packet ?: return
        val data = audioFrame.data
        if (avcodec.av_new_packet(pkt, data.size) < 0) return
        pkt.data().put(data, 0, data.size)
        val sent = avcodec.avcodec_send_packet(ctx, pkt)
        avcodec.av_packet_unref(pkt)
        if (sent < 0) return
        val decoded = frame ?: return
        while (true) {
            val got = avcodec.avcodec_receive_frame(ctx, decoded)
            if (got == avutil.AVERROR_EAGAIN() || got == avutil.AVERROR_EOF) return
            if (got < 0) return
            play(decoded)
            avutil.av_frame_unref(decoded)
        }
    }

    private fun play(decoded: AVFrame) {
        val out = line ?: return
        val samples = decoded.nb_samples()
        if (samples <= 0) return
        val swr = resampler ?: run {
            val outLayout = AVChannelLayout()
            avutil.av_channel_layout_default(outLayout, channels)
            val inLayout = decoded.ch_layout()
            val created = swresample.swr_alloc()
            val configured = created != null && !created.isNull && swresample.swr_alloc_set_opts2(
                created, outLayout, avutil.AV_SAMPLE_FMT_S16, sampleRate,
                inLayout, decoded.format(),
                decoded.sample_rate().takeIf { it > 0 } ?: sampleRate,
                0, null,
            ) >= 0
            avutil.av_channel_layout_uninit(outLayout)
            if (!configured || swresample.swr_init(created) < 0) {
                onProblem("Não deu para converter o som do outro aparelho.")
                return
            }
            resampler = created
            created
        }
        val bytes = samples * channels * 2
        val buffer = BytePointer(bytes.toLong())
        try {
            val outData = PointerPointer<BytePointer>(1).put(0, buffer)
            val converted = swresample.swr_convert(
                swr, outData, samples, decoded.extended_data(), samples,
            )
            if (converted <= 0) return
            val pcm = ByteArray(converted * channels * 2)
            buffer.get(pcm)
            // Linha cheia é som atrasado: descarta em vez de acumular atraso.
            if (out.available() >= pcm.size) out.write(pcm, 0, pcm.size)
        } finally {
            buffer.close()
        }
    }

    @Synchronized
    fun release() = releaseLocked()

    private fun releaseLocked() {
        line?.let { runCatching { it.stop(); it.close() } }
        line = null
        resampler?.let { swresample.swr_free(it) }
        resampler = null
        packet?.let { avcodec.av_packet_free(it) }
        packet = null
        frame?.let { avutil.av_frame_free(it) }
        frame = null
        context?.let { avcodec.avcodec_free_context(it) }
        context = null
    }
}
