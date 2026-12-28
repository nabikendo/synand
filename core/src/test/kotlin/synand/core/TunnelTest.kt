package synand.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TunnelTest {
    private val open = mutableListOf<AutoCloseable>()

    @After
    fun closeAll() = open.forEach { runCatching { it.close() } }

    /** Um sentido do cabo, com pacotes do jeito do USB: leitura curta demais perderia o resto. */
    private class Wire {
        private val packets = LinkedBlockingQueue<ByteArray>(8)
        val output: OutputStream = TransferOutput(
            { bytes, offset, length ->
                check(length % 512 != 0) { "envio de $length bytes ficaria preso" }
                check(length <= 16_384)
                packets.put(bytes.copyOfRange(offset, offset + length))
            },
            // Cabo solto: a leitura do outro lado termina.
            { packets.offer(ByteArray(0)) },
        )
        val input: InputStream = TransferInput(
            { buffer -> packets.take().also { it.copyInto(buffer) }.size.let { if (it == 0) -1 else it } },
            { packets.offer(ByteArray(0)) },
        )
    }

    private class Ends(val a: Tunnel, val b: Tunnel, val names: LinkedBlockingQueue<String>, val closed: CountDownLatch)

    private fun tunnels(portA: Int, portB: Int, toB: Wire = Wire(), toA: Wire = Wire()): Ends {
        val names = LinkedBlockingQueue<String>()
        val closed = CountDownLatch(2)
        val a = Tunnel(toA.input, toB.output, true, "celular", { portA }, { names += it }, closed::countDown)
        val b = Tunnel(toB.input, toA.output, false, "tablet", { portB }, { names += it }, closed::countDown)
        open += a
        open += b
        a.start()
        b.start()
        assertEquals(setOf("celular", "tablet"), setOf(names.poll(5, TimeUnit.SECONDS), names.poll(5, TimeUnit.SECONDS)))
        return Ends(a, b, names, closed)
    }

    @Test
    fun `cada ponta sabe se a conexao veio pelo cabo ou pelo bluetooth`() {
        assertEquals(Route.BLUETOOTH, routeOf(BLUETOOTH_HOST))
        assertEquals(Route.CABLE, routeOf("127.0.0.1"))
        val server = ServerSocket(0).also { open += it }
        val toB = Wire()
        val toA = Wire()
        val ready = CountDownLatch(2)
        val bluetooth = InetAddress.getByName(BLUETOOTH_HOST)
        val a = Tunnel(toA.input, toB.output, true, "celular", { 1 }, { ready.countDown() }, {}, bluetooth).also { open += it }
        val b = Tunnel(toB.input, toA.output, false, "tablet", { server.localPort }, { ready.countDown() }, {}, bluetooth).also { open += it }
        a.start()
        b.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        java.net.Socket(bluetooth, a.port).use {
            assertEquals(BLUETOOTH_HOST, server.accept().inetAddress.hostAddress)
        }
    }

    private fun echoServer(): ServerSocket = ServerSocket(0, 8, InetAddress.getLoopbackAddress()).also { server ->
        open += server
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { client.use { it.getInputStream().copyTo(it.getOutputStream()) } } }
            }
        }
    }

    private fun Tunnel.socket() = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 10_000 }.also { open += it }

    private fun echo(socket: Socket, bytes: ByteArray) {
        thread(isDaemon = true) { socket.getOutputStream().write(bytes) }
        val back = ByteArray(bytes.size).also { DataInputStream(socket.getInputStream()).readFully(it) }
        assertArrayEquals(bytes, back)
    }

    @Test
    fun `conexoes passam pelo cabo nos dois sentidos e ao mesmo tempo`() {
        val ends = tunnels(echoServer().localPort, echoServer().localPort)
        val sockets = listOf(ends.a.socket(), ends.b.socket(), ends.a.socket())
        val failures = LinkedBlockingQueue<Throwable>()
        sockets.mapIndexed { index, socket ->
            // Bem mais que a janela de fluxo, e com tamanhos que são múltiplos do pacote USB.
            thread { runCatching { echo(socket, ByteArray(1024 * 1024) { (it * 31 + index).toByte() }) }.onFailure(failures::add) }
        }.forEach { it.join(30_000) }
        assertTrue("$failures", failures.isEmpty())
    }

    @Test
    fun `fechar de um lado fecha do outro`() {
        val ends = tunnels(echoServer().localPort, echoServer().localPort)
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { open += it }
        val direct = tunnels(1, server.localPort)
        val client = direct.a.socket()
        client.getOutputStream().write(7)
        val accepted = server.accept().apply { soTimeout = 5_000 }
        assertEquals(7, accepted.getInputStream().read())
        client.close()
        assertEquals(-1, accepted.getInputStream().read())
        ends.a.close()
        assertTrue(ends.closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `quem nao le nao trava as outras conexoes`() {
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress()).also { open += it }
        val ends = tunnels(1, server.localPort)
        val stuck = ends.a.socket()
        thread(isDaemon = true) { runCatching { stuck.getOutputStream().write(ByteArray(8 * 1024 * 1024)) } }
        server.accept()
        Thread.sleep(300)
        val other = ends.a.socket()
        other.getOutputStream().write(9)
        assertEquals(9, server.accept().apply { soTimeout = 5_000 }.getInputStream().read())
    }

    @Test
    fun `sobras de uma ligacao antiga sao ignoradas`() {
        val toB = Wire()
        toB.output.write("lixo Syn Synand".toByteArray().copyOf(9))
        val ends = tunnels(echoServer().localPort, echoServer().localPort, toB = toB)
        echo(ends.a.socket(), byteArrayOf(1, 2, 3))
    }

    /** Fala direto no cabo, para escolher a ordem em que cada pedaço chega. */
    private fun Wire.send(type: Int, id: Int, body: ByteArray) =
        output.write(ByteBuffer.allocate(9 + body.size).put(type.toByte()).putInt(id).putInt(body.size).put(body).array())

    private fun Wire.greet(first: Boolean, instance: Long) =
        send('S'.code, 0x796E616E, ByteBuffer.allocate(12).put(if (first) 1 else 0).putLong(instance).put("cel".toByteArray()).array())

    @Test
    fun `apresentacao atrasada nao derruba conexoes mas app reaberto sim`() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { open += it }
        val toB = Wire()
        val toA = Wire()
        val names = LinkedBlockingQueue<String>()
        open += Tunnel(toB.input, toA.output, false, "tablet", { server.localPort }, { names += it }, {}).also(Tunnel::start)
        thread(isDaemon = true) { runCatching { while (toA.input.read() >= 0) Unit } }
        // A resposta pode sair antes da primeira apresentação do mesmo lado.
        toB.greet(first = false, instance = 7)
        assertEquals("cel", names.poll(5, TimeUnit.SECONDS))
        toB.send(1, 1, ByteArray(0))
        val accepted = server.accept().apply { soTimeout = 5_000 }
        toB.greet(first = true, instance = 7)
        toB.send(2, 1, byteArrayOf(9))
        assertEquals(9, accepted.getInputStream().read())
        toB.greet(first = true, instance = 8)
        assertEquals(-1, accepted.getInputStream().read())
    }

    @Test
    fun `o pareamento e o video funcionam pelo cabo`() {
        val host = Identity.generate()
        val viewer = Identity.generate()
        val got = LinkedBlockingQueue<Message>()
        val trust = object : TrustPolicy {
            override fun isPaired(fingerprint: String) = fingerprint == viewer.fingerprint
            override fun redeemToken(token: ByteArray) = false
            override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
        }
        val server = LinkServer(host, { DeviceInfo("Tablet", isTablet = true) }, trust, 0) { link ->
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) {
                    link.send(message)
                }
                override fun onClosed() = Unit
            })
        }
        open += server
        server.start()
        val ends = tunnels(1, server.port)
        val link = LinkClient(viewer, { DeviceInfo("Celular", isTablet = false) })
            .connect(listOf(Endpoint("127.0.0.1", ends.a.port)), host.fingerprint, 1)
        open += link
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                got += message
            }
            override fun onClosed() = Unit
        })
        val data = ByteArray(300_000) { it.toByte() }
        link.send(Message.VideoFrame(1, true, data))
        val frame = got.poll(10, TimeUnit.SECONDS) as Message.VideoFrame
        assertArrayEquals(data, frame.data)
        assertEquals(Route.CABLE, routeOf(link.peer.host))
    }

    @Test
    fun `nenhum envio termina no limite de um pacote`() {
        for (length in listOf(1, 511, 512, 513, 1024, 16_383, 16_384, 16_896, 100_000, 131_072)) {
            val sizes = transferSizes(length)
            assertEquals(length, sizes.sum())
            assertTrue("$length: $sizes", sizes.all { it % 512 != 0 && it < 16_384 })
        }
        assertTrue(transferSizes(0).isEmpty())
    }
}
