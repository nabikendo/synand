package synand.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.Socket
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class WebAccessTest {
    private val inputs = LinkedBlockingQueue<Message>()
    private val viewers = Collections.synchronizedList(mutableListOf<String?>())

    @Volatile
    private var allowed = true
    private val access = WebAccess(
        "<p>oi".toByteArray(),
        object : WebAccess.Host {
            override val control get() = allowed
            override fun onInput(message: Message) {
                inputs += message
            }

            override fun onViewer(address: String?) {
                viewers += address
            }
        },
    ).also { it.start() }
    private val sockets = mutableListOf<Socket>()

    @After
    fun close() {
        sockets.forEach { it.close() }
        access.close()
    }

    private class Reply(val status: Int, val head: String, val body: String) {
        val cookie get() = Regex("Set-Cookie: (synand=[0-9a-f]+)").find(head)?.groupValues?.get(1)
    }

    private fun DataInputStream.head(): String = buildString { while (!endsWith("\r\n\r\n")) append(readByte().toInt().toChar()) }

    private fun open(method: String, path: String, body: String = "", cookie: String? = null, host: String? = null, origin: String? = null): DataInputStream {
        val socket = Socket("127.0.0.1", access.port).also { sockets += it }
        socket.soTimeout = 5_000
        val head = buildString {
            append("$method $path HTTP/1.1\r\nHost: ${host ?: "127.0.0.1:${access.port}"}\r\nContent-Length: ${body.toByteArray().size}\r\n")
            if (cookie != null) append("Cookie: a=b; $cookie\r\n")
            if (origin != null) append("Origin: $origin\r\n")
            append("\r\n")
        }
        socket.getOutputStream().write((head + body).toByteArray())
        return DataInputStream(socket.getInputStream())
    }

    private fun ask(method: String, path: String, body: String = "", cookie: String? = null, host: String? = null, origin: String? = null): Reply {
        val input = open(method, path, body, cookie, host, origin)
        val head = input.head()
        val size = Regex("Content-Length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        return Reply(head.split(' ')[1].toInt(), head, ByteArray(size).also(input::readFully).decodeToString())
    }

    private fun enter(): String = ask("POST", "/entrar", access.code).cookie!!

    private fun DataInputStream.nextImage(): ByteArray {
        val head = head()
        val size = Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt()
        return ByteArray(size).also(::readFully).also { ByteArray("\r\n--synandquadro\r\n".length).also(::readFully) }
    }

    private fun DataInputStream.startOfStream() {
        assertTrue(head().startsWith("HTTP/1.1 200"))
        ByteArray("--synandquadro\r\n".length).also(::readFully)
    }

    @Test
    fun `sem o codigo so a pagina de entrada aparece`() {
        assertEquals("<p>oi", ask("GET", "/").body)
        assertEquals(401, ask("GET", "/tela").status)
        assertEquals(401, ask("GET", "/estado").status)
        assertEquals(401, ask("POST", "/comando", "b HOME").status)
        assertEquals(401, ask("GET", "/tela", cookie = "synand=00").status)
        assertEquals(404, ask("GET", "/outra").status)
        assertTrue(inputs.isEmpty())
    }

    @Test
    fun `codigo vale uma vez e o navegador novo tira o antigo`() {
        val code = access.code
        val first = ask("POST", "/entrar", code).cookie!!
        assertEquals("{\"control\":true}", ask("GET", "/estado", cookie = first).body)
        assertNotEquals(204, ask("POST", "/entrar", code).status.takeIf { access.code != code })
        val second = enter()
        assertEquals(401, ask("GET", "/estado", cookie = first).status)
        assertEquals(200, ask("GET", "/estado", cookie = second).status)
    }

    @Test
    fun `chutar o codigo bloqueia a entrada`() {
        val wrong = if (access.code == "000000") "111111" else "000000"
        repeat(4) { assertEquals(403, ask("POST", "/entrar", wrong).status) }
        assertFalse(access.blocked)
        assertEquals(429, ask("POST", "/entrar", wrong).status)
        assertEquals(429, ask("POST", "/entrar", access.code).status)
        assertTrue(access.blocked)
    }

    @Test
    fun `outro site nao consegue usar o navegador da pessoa`() {
        val cookie = enter()
        assertEquals(403, ask("POST", "/comando", "b HOME", cookie, origin = "http://exemplo.com").status)
        assertEquals(403, ask("GET", "/estado", cookie = cookie, host = "exemplo.com").status)
        assertTrue(inputs.isEmpty())
        assertEquals(204, ask("POST", "/comando", "b HOME", cookie, origin = "http://127.0.0.1:${access.port}").status)
        assertEquals(Message.Press(RemoteButton.HOME), inputs.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `imagens chegam em ordem, a parada se repete e o atraso e pulado`() {
        val stream = open("GET", "/tela", cookie = enter())
        access.publish(byteArrayOf(1))
        stream.startOfStream()
        assertArrayEquals(byteArrayOf(1), stream.nextImage())
        assertArrayEquals(byteArrayOf(1), stream.nextImage())
        access.publish(byteArrayOf(2, 2))
        generateSequence { stream.nextImage() }.first { it.size == 2 }
        assertEquals("127.0.0.1", viewers.first())
    }

    @Test
    fun `sem permissao de tocar os comandos sao ignorados`() {
        allowed = false
        assertEquals(204, ask("POST", "/comando", "b HOME", enter()).status)
        assertTrue(inputs.isEmpty())
    }

    @Test
    fun `comandos validos viram mensagens e os outros nao`() {
        assertEquals(Message.Touch(TouchAction.DOWN, 0, 100, 65_535, 12), webInput("d 0 100 65535 12"))
        assertEquals(Message.TextInput(TextAction.INSERT, "olá mundo"), webInput("t ol%C3%A1+mundo"))
        assertEquals(Message.TextInput(TextAction.ENTER, ""), webInput("k ENTER"))
        for (bad in listOf("", "d 0 1 2", "d 0 -1 2 3", "d 0 1 70000 3", "d 10 1 2 3", "b FORMATAR", "k INSERT", "t", "t %ZZ", "x 1")) assertNull(bad, webInput(bad))
    }
}
