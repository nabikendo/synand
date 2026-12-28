package synand.core

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Mostra a tela num navegador da rede local, sem instalar nada nele. Só entra quem digitar o código que está na tela
 * deste aparelho, e um navegador por vez. Sem criptografia: navegadores não aceitam certificado próprio sem assustar
 * a pessoa, então o app avisa para usar só na rede de casa.
 */
class WebAccess(
    private val page: ByteArray,
    private val host: Host,
    port: Int = 0,
    private val random: SecureRandom = SecureRandom(),
) : Closeable {
    interface Host {
        /** Os toques do navegador valem agora? */
        val control: Boolean
        fun onInput(message: Message)

        /** Um navegador começou a ver, ou [address] null se o que estava vendo saiu. */
        fun onViewer(address: String?)
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(port))
    }
    private val connections = Semaphore(MAX_CONNECTIONS)
    private val lock = ReentrantLock()
    private val newFrame = lock.newCondition()
    private var frame: ByteArray? = null
    private var frameNumber = 0L
    private var closed = false
    private var session: String? = null
    private var streaming: Socket? = null
    private var wrong = 0

    val port: Int get() = server.localPort

    /** O código que a pessoa digita no navegador. Vale para uma entrada só. */
    @Volatile
    var code: String = newCode()
        private set

    /** Erraram o código vezes demais: só volta a aceitar se a pessoa começar de novo. */
    @Volatile
    var blocked = false
        private set

    fun start() {
        thread(name = "synand-web", isDaemon = true) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    continue
                }
                if (!isNearby(client) || !connections.tryAcquire()) {
                    runCatching { client.close() }
                    continue
                }
                thread(name = "synand-web-cliente", isDaemon = true) {
                    try {
                        client.use(::serve)
                    } catch (_: Exception) {
                        // Navegador fechado ou pedido malfeito: não há a quem responder.
                    } finally {
                        connections.release()
                    }
                }
            }
        }
    }

    /** Uma imagem nova da tela, em JPEG. Quem estiver atrasado pula as do meio. */
    fun publish(jpeg: ByteArray) = lock.withLock {
        frame = jpeg
        frameNumber++
        newFrame.signalAll()
    }

    override fun close() {
        lock.withLock {
            closed = true
            session = null
            streaming?.let { runCatching { it.close() } }
            newFrame.signalAll()
        }
        runCatching { server.close() }
    }

    private fun isNearby(client: Socket) = client.inetAddress.let { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress }

    private fun serve(client: Socket) {
        client.soTimeout = IDLE_MS
        client.tcpNoDelay = true
        val input = BufferedInputStream(client.getInputStream())
        val output = client.getOutputStream()
        while (true) {
            val request = readRequest(input) ?: return
            if (!isSameSite(request)) {
                output.reply(403)
                return
            }
            val known = isKnown(request)
            when (request.method to request.path) {
                "GET" to "/" -> output.reply(200, "text/html; charset=utf-8", page)
                "POST" to "/entrar" -> enter(request, output)
                "GET" to "/estado" -> if (known) output.reply(200, "application/json", "{\"control\":${host.control}}".toByteArray()) else output.reply(401)
                "POST" to "/comando" -> {
                    if (known && host.control) request.body.decodeToString().lineSequence().mapNotNull(::webInput).forEach(host::onInput)
                    output.reply(if (known) 204 else 401)
                }
                "GET" to "/tela" -> {
                    if (known) stream(client, output) else output.reply(401)
                    return
                }
                else -> output.reply(404)
            }
        }
    }

    private fun enter(request: Request, output: OutputStream) {
        val typed = request.body.decodeToString().filter(Char::isDigit)
        val token = lock.withLock {
            when {
                blocked || closed -> null
                !sameText(typed, code) -> {
                    if (++wrong >= MAX_WRONG) blocked = true
                    null
                }
                else -> {
                    wrong = 0
                    code = newCode()
                    streaming?.let { runCatching { it.close() } }
                    ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }.also { session = it }
                }
            }
        }
        if (token == null) {
            output.reply(if (blocked) 429 else 403)
            return
        }
        output.reply(204, extra = "Set-Cookie: $COOKIE=$token; Path=/; HttpOnly; SameSite=Strict\r\n")
    }

    /** Imagens uma atrás da outra na mesma resposta: qualquer navegador mostra como vídeo. */
    private fun stream(client: Socket, output: OutputStream) {
        lock.withLock {
            streaming?.takeIf { it !== client }?.let { runCatching { it.close() } }
            streaming = client
        }
        host.onViewer(client.inetAddress.hostAddress)
        try {
            output.write(
                ("HTTP/1.1 200 OK\r\n${SAFETY}Content-Type: multipart/x-mixed-replace; boundary=$BOUNDARY\r\nConnection: close\r\n\r\n--$BOUNDARY\r\n")
                    .toByteArray(),
            )
            var sent = 0L
            while (true) {
                val jpeg = lock.withLock {
                    while (!closed && streaming === client && frameNumber == sent) {
                        // Repete a imagem parada de tempos em tempos: é escrevendo que se descobre que o navegador saiu.
                        if (!newFrame.await(REPEAT_MS, TimeUnit.MILLISECONDS) && frame != null) break
                    }
                    if (closed || streaming !== client) return
                    sent = frameNumber
                    frame!!
                }
                // O separador vai logo depois da imagem: sem ele, o navegador só a mostraria quando chegasse a próxima.
                output.write("Content-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".toByteArray())
                output.write(jpeg)
                output.write("\r\n--$BOUNDARY\r\n".toByteArray())
                output.flush()
            }
        } finally {
            val left = lock.withLock { (streaming === client).also { if (it) streaming = null } }
            if (left) host.onViewer(null)
        }
    }

    private fun isKnown(request: Request): Boolean {
        val expected = lock.withLock { session } ?: return false
        val cookies = request.headers["cookie"].orEmpty().split(';').map(String::trim)
        return cookies.any { it.startsWith("$COOKIE=") && sameText(it.removePrefix("$COOKIE="), expected) }
    }

    /**
     * Uma página qualquer da internet pode tentar falar com este endereço pelo navegador da pessoa. O endereço tem que
     * ser um número, e não um nome que aponte para cá, e o pedido tem que vir desta mesma página.
     */
    private fun isSameSite(request: Request): Boolean {
        val address = request.headers["host"] ?: return false
        if (!ADDRESS.matches(address)) return false
        val origin = request.headers["origin"] ?: return true
        return origin == "http://$address"
    }

    private fun sameText(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun newCode() = "%06d".format(random.nextInt(1_000_000))

    private fun readRequest(input: InputStream): Request? {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val byte = input.read()
            if (byte < 0) return null
            head.append(byte.toChar())
            if (head.length > MAX_HEAD) throw IOException("Cabeçalho grande demais")
        }
        val lines = head.split("\r\n")
        val (method, path) = lines[0].split(' ').takeIf { it.size == 3 } ?: throw IOException("Pedido inválido")
        val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        if ("transfer-encoding" in headers) throw IOException("Formato não aceito")
        val size = headers["content-length"]?.let { it.toIntOrNull() ?: throw IOException("Tamanho inválido") } ?: 0
        if (size !in 0..MAX_BODY) throw IOException("Pedido grande demais")
        val body = ByteArray(size)
        var read = 0
        while (read < size) {
            val count = input.read(body, read, size - read)
            if (count < 0) return null
            read += count
        }
        return Request(method, path.substringBefore('?'), headers, body)
    }

    private fun OutputStream.reply(status: Int, type: String? = null, body: ByteArray = ByteArray(0), extra: String = "") {
        val head = buildString {
            append("HTTP/1.1 $status ${REASONS[status]}\r\n$SAFETY$extra")
            if (type != null) append("Content-Type: $type\r\n")
            if (status != 204) append("Content-Length: ${body.size}\r\n")
            append("\r\n")
        }
        write(head.toByteArray() + body)
        flush()
    }

    private companion object {
        const val COOKIE = "synand"
        const val BOUNDARY = "synandquadro"
        const val MAX_CONNECTIONS = 16
        const val MAX_WRONG = 5
        const val MAX_HEAD = 8 * 1024
        const val MAX_BODY = 32 * 1024
        const val IDLE_MS = 15_000
        const val REPEAT_MS = 1_000L
        val ADDRESS = Regex("""\d{1,3}(\.\d{1,3}){3}(:\d{1,5})?""")
        val REASONS = mapOf(200 to "OK", 204 to "No Content", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 429 to "Too Many Requests")
        const val SAFETY = "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n" +
            "Content-Security-Policy: default-src 'none'; img-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'\r\n"
    }
}

/**
 * Um comando da página, um por linha: `d 0 100 200 1234` (toque: d desce, m move, u sobe; dedo, x, y e hora),
 * `b BACK` (botão), `k ENTER` (tecla) ou `t texto` (digitação, codificada como em endereços). Null se não for válido.
 */
fun webInput(line: String): Message? {
    val parts = line.trim().split(' ')
    return when (parts[0]) {
        "d", "m", "u" -> {
            if (parts.size != 5) return null
            val action = when (parts[0]) {
                "d" -> TouchAction.DOWN
                "m" -> TouchAction.MOVE
                else -> TouchAction.UP
            }
            val pointer = parts[1].toIntOrNull()?.takeIf { it in 0..9 } ?: return null
            val x = parts[2].toIntOrNull()?.takeIf { it in 0..65_535 } ?: return null
            val y = parts[3].toIntOrNull()?.takeIf { it in 0..65_535 } ?: return null
            Message.Touch(action, pointer, x, y, parts[4].toLongOrNull() ?: return null)
        }
        "b" -> RemoteButton.entries.find { it.name == parts.getOrNull(1) }?.let(Message::Press)
        "k" -> TextAction.entries.find { it.name == parts.getOrNull(1) && it != TextAction.INSERT }?.let { Message.TextInput(it, "") }
        "t" -> {
            val text = runCatching { URLDecoder.decode(parts.getOrNull(1).orEmpty(), "UTF-8") }.getOrNull()
            if (text.isNullOrEmpty()) null else Message.TextInput(TextAction.INSERT, text.take(4_000))
        }
        else -> null
    }
}
