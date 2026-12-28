package io.github.nabikendo.synand

import android.content.ContentUris
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.host.ViewerAudio
import io.github.nabikendo.synand.viewer.ViewerActivity
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.DeviceInfo
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.FILE_CHUNK_BYTES
import synand.core.FileState
import synand.core.Identity
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.Message
import synand.core.Peer
import synand.core.TrustPolicy
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** O que vai além de ver e tocar: arquivos, texto copiado, som, convidado e a trava do app. */
@RunWith(AndroidJUnit4::class)
class ExtrasTest {
    private val graph = Device.context.graph
    private val phone = Identity.generate()
    private val links = mutableListOf<Link>()
    private val savedFiles = mutableListOf<Uri>()

    @Before
    fun prepare() {
        Device.shell("input keyevent KEYCODE_WAKEUP")
        Device.shell("wm dismiss-keyguard")
        Device.shell("appops set ${Device.context.packageName} PROJECT_MEDIA allow")
    }

    @After
    fun cleanUp() {
        links.forEach(Link::close)
        savedFiles.forEach { Device.context.contentResolver.delete(it, null, null) }
        graph.preferences.setClipboardSync(false)
        graph.preferences.setBiometricLock(false)
        graph.guestTokens.revoke()
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
    }

    private fun connect(token: ByteArray): Pair<Link, TestInbox> {
        val link = LinkClient(phone, { DeviceInfo("Celular de teste", isTablet = false) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, token)
        links += link
        val inbox = TestInbox()
        link.start(inbox)
        return link to inbox
    }

    private fun savedFile(name: String): Uri? = Device.context.contentResolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID),
        "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(name), null,
    )?.use {
        if (it.moveToFirst()) ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)) else null
    }

    @Test
    fun arquivoGrandeChegaInteiro() {
        val (link, inbox) = connect(graph.pairingTokens.issue())
        val name = "synand-teste-${System.currentTimeMillis()}.bin"
        val content = Random(7).nextBytes(5 * 1024 * 1024 + 123)
        link.send(Message.FileOffer(1, name, content.size.toLong(), "application/octet-stream"))
        Device.waitFor("pedido de arquivo") { graph.inbox.incomingOffer.value }
        graph.inbox.acceptOffer()
        inbox.next<Message.FileResult> { it.state == FileState.ACCEPTED }
        // Tudo de uma vez: é quando os pedaços se atropelavam.
        for (start in content.indices step FILE_CHUNK_BYTES) {
            link.send(Message.FileChunk(1, start.toLong(), content.copyOfRange(start, minOf(start + FILE_CHUNK_BYTES, content.size))))
        }
        assertEquals(FileState.DONE, inbox.next<Message.FileResult>(30_000).state)
        val uri = savedFile(name) ?: throw AssertionError("o arquivo não apareceu em Downloads")
        savedFiles += uri
        assertArrayEquals(content, Device.context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })

        // O mesmo arquivo de volta, agora enviado pelo app.
        val app = Device.waitFor("conexão do app") { graph.peers.find(phone.fingerprint) }
        assertEquals("Celular de teste", app.name)
        sendBack(uri, content)
    }

    /** Outro aparelho que recebe o arquivo mandado pelo app. */
    private fun sendBack(uri: Uri, content: ByteArray) {
        val inbox = TestInbox()
        val server = fakeDevice { it.start(inbox) }
        val link = LinkClient(graph.identity, { DeviceInfo("App", isTablet = false) })
            .connect(listOf(Endpoint("127.0.0.1", server.port)), phone.fingerprint, 1)
        links += link
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                graph.inbox.handle(link, message)
            }

            override fun onClosed() = graph.inbox.onLinkClosed(link)
        })
        val finished = LinkedBlockingQueue<Unit>()
        graph.inbox.sendFile(link, uri) { finished += Unit }
        val offer = inbox.next<Message.FileOffer>()
        val answer = links.last { it.peer.name == "App" }
        answer.send(Message.FileResult(offer.id, FileState.ACCEPTED, ""))
        val received = java.io.ByteArrayOutputStream()
        while (received.size() < offer.size) {
            val chunk = inbox.next<Message.FileChunk>()
            assertEquals(received.size().toLong(), chunk.offset)
            received.write(chunk.data)
            answer.send(Message.FileAck(offer.id, received.size().toLong()))
        }
        assertArrayEquals(content, received.toByteArray())
        assertNull("só termina quando o outro lado confirma", finished.poll(500, TimeUnit.MILLISECONDS))
        answer.send(Message.FileResult(offer.id, FileState.DONE, ""))
        finished.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("o envio não terminou")
        assertNull(graph.inbox.transfer.value!!.error)

        // Conexão que cai no meio: o envio desiste em vez de esperar para sempre.
        graph.inbox.sendFile(link, uri) { finished += Unit }
        inbox.next<Message.FileOffer>()
        answer.close()
        finished.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("o envio não desistiu")
        assertEquals("erro", graph.inbox.transfer.value!!.error)
        server.close()
    }

    private fun fakeDevice(onLink: (Link) -> Unit): LinkServer {
        val trustAll = object : TrustPolicy {
            override fun isPaired(fingerprint: String) = true
            override fun redeemToken(token: ByteArray) = false
            override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
        }
        return LinkServer(phone, { DeviceInfo("Celular de teste", isTablet = false) }, trustAll, 0) {
            links += it
            onLink(it)
        }.apply { start() }
    }

    @Test
    fun convidadoNaoAlcancaOTextoCopiado() {
        graph.preferences.setClipboardSync(true)
        // Pareado recebe resposta, mesmo que vazia; convidado não recebe nada.
        val (paired, pairedInbox) = connect(graph.pairingTokens.issue())
        paired.send(Message.ClipboardRequest)
        pairedInbox.next<Message.Clipboard>()

        val (guest, guestInbox) = connect(graph.guestTokens.issue())
        guest.send(Message.ClipboardRequest)
        guest.send(Message.FileOffer(9, "x.txt", 1, "text/plain"))
        // A recusa do arquivo vem depois do pedido de texto: se ela chegou, o pedido já foi tratado.
        val answers = mutableListOf<Message>()
        while (answers.none { it is Message.FileResult }) {
            answers += guestInbox.messages.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("sem resposta ao convidado")
        }
        assertTrue("convidado recebeu $answers", answers.none { it is Message.Clipboard })
    }

    @Test
    fun revogarOConviteEncerraASessaoDoConvidado() {
        Device.enableControl()
        val (guest, inbox) = connect(graph.guestTokens.issue())
        guest.send(Message.StartMirror(1280, 720))
        inbox.next<Message.VideoFrame>()
        graph.guestTokens.revoke()
        Device.onMain { graph.host.stopGuest() }
        assertEquals(EndReason.FINISHED, inbox.next<Message.End>().reason)
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
    }

    @Test
    fun aparelhoDespareadoPerdeAConexaoENaoVolta() {
        val (link, inbox) = connect(graph.pairingTokens.issue())
        val peer = Device.waitFor("pareamento") { graph.peers.find(phone.fingerprint) }
        Device.onMain { graph.unpair(peer.fingerprint) }
        graph.peers.refresh(peer)
        assertNull("uma resposta atrasada não pode parear de novo", graph.peers.find(peer.fingerprint))
        link.send(Message.StartMirror(1280, 720))
        assertTrue(inbox.closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun somRecebidoETocado() {
        val audio = ViewerAudio()
        try {
            audio.configure(Message.AudioConfig(48_000, 2, byteArrayOf(0x11, 0x90.toByte())))
            tone().forEach {
                audio.submit(it)
                Thread.sleep(20)
            }
            Device.waitFor("som decodificado") { audio.decodedBytes.takeIf { it > 48_000 } }
        } finally {
            audio.release()
        }
    }

    /** Um segundo de som em AAC, como o aparelho espelhado manda. */
    private fun tone(): List<Message.AudioFrame> {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val frames = mutableListOf<Message.AudioFrame>()
        val info = MediaCodec.BufferInfo()
        var sample = 0
        var ended = false
        while (true) {
            val input = if (ended) -1 else encoder.dequeueInputBuffer(10_000)
            if (input >= 0) {
                val buffer = encoder.getInputBuffer(input)!!
                buffer.clear()
                val count = minOf(1024, 48_000 - sample)
                repeat(count) {
                    val value = (sin(2 * PI * 440 * (sample + it) / 48_000) * 12_000).toInt().toShort()
                    buffer.putShort(value).putShort(value)
                }
                ended = count == 0
                encoder.queueInputBuffer(
                    input, 0, count * 4, sample * 1_000_000L / 48_000, if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                )
                sample += count
            }
            val output = encoder.dequeueOutputBuffer(info, 10_000)
            if (output < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                encoder.getOutputBuffer(output)!!.apply { position(info.offset) }.get(data)
                frames += Message.AudioFrame(info.presentationTimeUs, data)
            }
            encoder.releaseOutputBuffer(output, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        encoder.release()
        return frames
    }

    @Test
    fun atalhoNaoFuraATravaDoApp() {
        val accepted = LinkedBlockingQueue<Link>()
        val server = fakeDevice {
            it.start(TestInbox())
            accepted += it
        }
        graph.peers.save(Peer(phone.fingerprint, "Celular de teste", "127.0.0.1", server.port))
        Device.shell("locksettings set-pin 1234")
        try {
            graph.preferences.setBiometricLock(true)
            graph.lock.lock()
            Device.context.startActivity(
                ViewerActivity.intent(Device.context, phone.fingerprint).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            assertNull("conectou sem destravar", accepted.poll(5, TimeUnit.SECONDS))
            graph.lock.unlock()
            accepted.poll(15, TimeUnit.SECONDS) ?: throw AssertionError("não conectou depois de destravar")
        } finally {
            Device.shell("locksettings clear --old 1234")
            server.close()
        }
    }
}
