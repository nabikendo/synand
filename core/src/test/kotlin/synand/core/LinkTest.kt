package synand.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LinkTest {
    private class Trust : TrustPolicy {
        val paired = mutableSetOf<String>()
        val tokens = PairingTokens({ 0 })
        override fun isPaired(fingerprint: String) = fingerprint in paired
        override fun redeemToken(token: ByteArray) = tokens.redeem(token)
        override fun onAccepted(peer: Peer, justPaired: Boolean) { paired += peer.fingerprint }
    }

    private class Recorder : Link.Listener {
        val messages = LinkedBlockingQueue<Message>()
        val closed = CountDownLatch(1)
        override fun onMessage(message: Message) { messages += message }
        override fun onClosed() = closed.countDown()
        fun next(): Message? = messages.poll(5, TimeUnit.SECONDS)
        fun awaitClosed() = assertTrue(closed.await(5, TimeUnit.SECONDS))
    }

    private val tablet = Identity.generate()
    private val phone = Identity.generate()
    private val trust = Trust()
    private val accepted = LinkedBlockingQueue<Link>()
    private val server = LinkServer(tablet, { DeviceInfo("Tablet", isTablet = true) }, trust, 0) { accepted += it }.apply { start() }
    private val here get() = listOf(Endpoint("127.0.0.1", server.port))
    private val client = LinkClient(phone, { DeviceInfo("Celular", isTablet = false) })

    @After
    fun tearDown() = server.close()

    @Test
    fun `pareia com o qr code e depois reconecta sem ele`() {
        client.connect(here, tablet.fingerprint, 1234, trust.tokens.issue()).close()
        assertNotNull(accepted.poll(5, TimeUnit.SECONDS))

        val link = client.connect(here, tablet.fingerprint, 1234)
        val serverLink = accepted.poll(5, TimeUnit.SECONDS)!!
        assertEquals("Tablet", link.peer.name)
        assertEquals("Celular", serverLink.peer.name)
        assertTrue(link.peer.isTablet)
        assertFalse(serverLink.peer.isTablet)
        assertEquals(phone.fingerprint, serverLink.peer.fingerprint)
        assertEquals(1234, serverLink.peer.port)
    }

    @Test
    fun `pedido curto chega antes de a conexao fechar`() {
        val link = client.connect(here, tablet.fingerprint, 1, trust.tokens.issue())
        val inbox = Recorder()
        accepted.poll(5, TimeUnit.SECONDS)!!.start(inbox)
        val mine = Recorder()
        link.start(mine)
        link.send(Message.Ring)
        link.end(EndReason.FINISHED)
        assertEquals(Message.Ring, inbox.next())
        assertEquals(Message.End(EndReason.FINISHED), inbox.next())
        mine.awaitClosed()
        assertTrue(link.isClosed)
    }

    @Test
    fun `aparelho desconhecido e recusado`() {
        val denied = assertThrows(DeniedException::class.java) { client.connect(here, tablet.fingerprint, 1) }
        assertEquals(DenyReason.NOT_PAIRED, denied.reason)
        assertTrue(accepted.isEmpty())
    }

    @Test
    fun `qr code usado nao serve para outro aparelho`() {
        val token = trust.tokens.issue()
        client.connect(here, tablet.fingerprint, 1, token).close()
        val intruder = LinkClient(Identity.generate(), { DeviceInfo("Intruso", isTablet = false) })
        assertThrows(DeniedException::class.java) { intruder.connect(here, tablet.fingerprint, 1, token) }
    }

    @Test
    fun `impostor no lugar do tablet e recusado`() {
        val token = trust.tokens.issue()
        assertThrows(IOException::class.java) { client.connect(here, Identity.generate().fingerprint, 1, token) }
        assertTrue("a senha não pode ter sido entregue ao impostor", trust.tokens.redeem(token))
    }

    @Test
    fun `tenta o proximo endereco quando o primeiro falha`() {
        trust.paired += phone.fingerprint
        val link = client.connect(listOf(Endpoint("127.0.0.1", 1)) + here, tablet.fingerprint, 1)
        assertEquals(server.port, link.peer.port)
    }

    @Test
    fun `conexao sem criptografia nao derruba o servidor`() {
        Socket("127.0.0.1", server.port).use { it.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray()) }
        trust.paired += phone.fingerprint
        client.connect(here, tablet.fingerprint, 1).close()
    }

    @Test
    fun `mensagens passam nos dois sentidos e o motivo do fim chega`() {
        trust.paired += phone.fingerprint
        val viewer = client.connect(here, tablet.fingerprint, 1)
        val host = accepted.poll(5, TimeUnit.SECONDS)!!
        val atViewer = Recorder().also(viewer::start)
        val atHost = Recorder().also(host::start)

        viewer.send(Message.StartMirror(2340, 1080))
        assertEquals(Message.StartMirror(2340, 1080), atHost.next())
        host.send(Message.VideoFrame(7, true, ByteArray(300_000)))
        assertEquals(300_000, (atViewer.next() as Message.VideoFrame).data.size)

        host.end(EndReason.FINISHED)
        assertEquals(Message.End(EndReason.FINISHED), atViewer.next())
        atViewer.awaitClosed()
        atHost.awaitClosed()
    }

    @Test
    fun `rede lenta descarta video em vez de acumular atraso`() {
        trust.paired += phone.fingerprint
        val viewer = client.connect(here, tablet.fingerprint, 1)
        val host = accepted.poll(5, TimeUnit.SECONDS)!!
        val congested = CountDownLatch(1)
        host.start(object : Link.Listener {
            override fun onMessage(message: Message) = Unit
            override fun onCongestion() = congested.countDown()
            override fun onClosed() = Unit
        })
        // O outro lado não lê nada, como num Wi-Fi travado.
        repeat(400) { host.send(Message.VideoFrame(0, false, ByteArray(50_000))); Thread.sleep(1) }
        assertTrue(congested.await(1, TimeUnit.SECONDS))
        assertFalse(viewer.peer.name.isEmpty())
        viewer.close()
        host.close()
    }
}
