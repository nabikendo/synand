package synand.core

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Leva conexões TCP por um cabo ou por Bluetooth, que só oferecem um canal de ida e um de volta. Cada aparelho abre uma porta
 * local; o que conecta nela sai na porta [targetPort] do outro. O túnel não protege nada por conta própria:
 * quem passa por ele é a mesma conexão criptografada e autenticada do Wi-Fi.
 *
 * [initiator] tem que ser verdadeiro em um lado e falso no outro, para os dois não darem o mesmo número a
 * conexões diferentes.
 */
class Tunnel(
    input: InputStream,
    private val output: OutputStream,
    initiator: Boolean,
    private val name: String,
    private val targetPort: () -> Int,
    private val onReady: (peerName: String) -> Unit,
    private val onClosed: () -> Unit,
    /** Endereço local das duas pontas. É por ele que a conexão sabe se veio pelo cabo ou pelo Bluetooth. */
    private val loopback: InetAddress = InetAddress.getLoopbackAddress(),
) : Closeable {
    private val input = DataInputStream(input)
    private val closed = AtomicBoolean()
    private val ready = AtomicBoolean()
    private val nextId = AtomicInteger(if (initiator) 1 else 2)

    /** Distingue esta ligação de outra que o mesmo aparelho abra depois. */
    private val instance = SecureRandom().nextLong()

    /** Só a thread de leitura usa. */
    private var peerInstance: Long? = null
    private val streams = ConcurrentHashMap<Int, Stream>()
    private val server = ServerSocket(0, 8, loopback)

    /** Porta local que leva ao outro aparelho. */
    val port: Int get() = server.localPort

    fun start() {
        thread(name = "synand-cabo-leitura", isDaemon = true) { readLoop() }
        thread(name = "synand-cabo-porta", isDaemon = true) { acceptLoop() }
        thread(name = "synand-cabo-ola", isDaemon = true) { greet(first = true) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server.close() }
        dropStreams()
        // Fechar o cabo pode esperar uma escrita terminar.
        thread(name = "synand-cabo-fechar", isDaemon = true) {
            runCatching { input.close() }
            runCatching { output.close() }
        }
        onClosed()
    }

    private fun dropStreams() {
        streams.values.toList().forEach { it.drop() }
        streams.clear()
    }

    private fun acceptLoop() {
        while (!closed.get()) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            if (!ready.get()) {
                runCatching { socket.close() }
                continue
            }
            val stream = Stream(nextId.getAndAdd(2))
            streams[stream.id] = stream
            write(OPEN, stream.id)
            stream.attach(socket)
        }
    }

    private fun readLoop() {
        try {
            findGreeting()
            while (!closed.get()) {
                val type = input.readUnsignedByte()
                val id = input.readInt()
                val size = input.readInt()
                if (size !in 0..MAX_PAYLOAD) throw IOException("Pedaço de tamanho inválido: $size")
                val body = ByteArray(size).also { input.readFully(it) }
                when (type) {
                    HELLO -> onGreeting(body)
                    OPEN -> Stream(id).also { streams[id] = it }.connect()
                    DATA -> streams[id]?.receive(body)
                    CREDIT -> streams[id]?.credit(credited(body))
                    CLOSE -> streams.remove(id)?.finish()
                    else -> throw IOException("Pedaço desconhecido: $type")
                }
            }
        } catch (_: IOException) {
            // Cabo solto ou dados estragados: encerra do mesmo jeito.
        } finally {
            close()
        }
    }

    /** Pula o que sobrou de uma ligação anterior até achar a apresentação do outro lado. */
    private fun findGreeting() {
        var matched = 0
        while (matched < GREETING.size) {
            val byte = input.readByte()
            matched = if (byte == GREETING[matched]) matched + 1 else if (byte == GREETING[0]) 1 else 0
        }
        val size = input.readInt()
        if (size !in 0..MAX_PAYLOAD) throw IOException("Apresentação inválida")
        onGreeting(ByteArray(size).also { input.readFully(it) })
    }

    private fun onGreeting(body: ByteArray) {
        if (body.size < GREETING_FIXED) throw IOException("Apresentação inválida")
        val fields = ByteBuffer.wrap(body)
        val first = fields.get().toInt() == 1
        val instance = fields.getLong()
        // O outro lado reabriu o app: as conexões antigas não existem mais para ele. Já uma apresentação repetida
        // da mesma ligação pode chegar atrasada e não derruba nada.
        if (peerInstance != instance) dropStreams()
        peerInstance = instance
        if (first) {
            // Em outra thread: se os dois só escrevessem ao mesmo tempo, ninguém leria e o cabo travaria.
            thread(name = "synand-cabo-ola", isDaemon = true) { greet(first = false) }
        }
        if (ready.compareAndSet(false, true)) onReady(String(body, GREETING_FIXED, body.size - GREETING_FIXED, Charsets.UTF_8))
    }

    private fun greet(first: Boolean) {
        val label = name.take(MAX_NAME).toByteArray()
        val body = ByteBuffer.allocate(GREETING_FIXED + label.size).put(if (first) 1 else 0).putLong(instance).put(label)
        write(HELLO, HELLO_ID, body.array())
    }

    private fun write(type: Int, id: Int, body: ByteArray = EMPTY, length: Int = body.size) {
        val packet = ByteBuffer.allocate(HEADER + length).put(type.toByte()).putInt(id).putInt(length).put(body, 0, length)
        try {
            synchronized(output) {
                output.write(packet.array())
                output.flush()
            }
        } catch (_: IOException) {
            close()
        }
    }

    private fun credited(body: ByteArray): Int {
        if (body.size != 4) throw IOException("Confirmação inválida")
        return ByteBuffer.wrap(body).getInt()
    }

    /** Uma conexão dentro do cabo. */
    private inner class Stream(val id: Int) {
        private val incoming = LinkedBlockingQueue<ByteArray>()

        /** Quanto ainda pode sair sem o outro lado confirmar. Sem isso, um vídeo atrasado travaria as outras conexões. */
        private val window = Semaphore(WINDOW)
        private val gone = AtomicBoolean()

        @Volatile
        private var socket: Socket? = null

        fun connect() {
            thread(name = "synand-cabo-abrir", isDaemon = true) {
                val local = Socket()
                try {
                    local.bind(InetSocketAddress(loopback, 0))
                    local.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), targetPort()), 3_000)
                    attach(local)
                } catch (_: IOException) {
                    runCatching { local.close() }
                    leave()
                }
            }
        }

        fun attach(local: Socket) {
            local.tcpNoDelay = true
            // Pequeno pelo mesmo motivo do Wi-Fi: o atraso precisa ficar na fila que sabe descartar vídeo.
            local.receiveBufferSize = 64 * 1024
            socket = local
            if (gone.get()) {
                runCatching { local.close() }
                return
            }
            thread(name = "synand-cabo-envia", isDaemon = true) { pumpOut(local) }
            thread(name = "synand-cabo-recebe", isDaemon = true) { pumpIn(local) }
        }

        fun receive(bytes: ByteArray) {
            incoming.put(bytes)
        }

        fun credit(bytes: Int) {
            if (bytes in 1..WINDOW) window.release(bytes)
        }

        /** O outro lado fechou: entrega o que falta antes de fechar aqui. */
        fun finish() {
            incoming.put(EMPTY)
            window.release(WINDOW)
        }

        fun drop() {
            gone.set(true)
            incoming.put(EMPTY)
            window.release(WINDOW)
            runCatching { socket?.close() }
        }

        private fun leave() {
            if (streams.remove(id, this)) write(CLOSE, id)
            drop()
        }

        private fun pumpOut(local: Socket) {
            val buffer = ByteArray(MAX_PAYLOAD)
            try {
                val source = local.getInputStream()
                while (!gone.get()) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    while (!window.tryAcquire(read, 1, TimeUnit.SECONDS)) if (gone.get()) return
                    write(DATA, id, buffer, read)
                }
            } catch (_: IOException) {
                // Conexão local encerrada.
            } finally {
                leave()
            }
        }

        private fun pumpIn(local: Socket) {
            try {
                val target = local.getOutputStream()
                while (true) {
                    val bytes = incoming.take()
                    if (bytes.isEmpty()) break
                    target.write(bytes)
                    write(CREDIT, id, ByteBuffer.allocate(4).putInt(bytes.size).array())
                }
            } catch (_: IOException) {
                // Conexão local encerrada.
            } finally {
                leave()
            }
        }
    }

    private companion object {
        const val HELLO = 'S'.code
        const val OPEN = 1
        const val DATA = 2
        const val CREDIT = 3
        const val CLOSE = 4
        const val HEADER = 9
        const val MAX_PAYLOAD = 16 * 1024
        const val MAX_NAME = 200

        /** Primeira ou resposta (1 byte) e o número da ligação (8). O resto é o nome. */
        const val GREETING_FIXED = 9
        const val WINDOW = 256 * 1024
        val EMPTY = ByteArray(0)

        /** Tipo e número do pedaço de apresentação formam "Synan", para dar para achá-lo no meio de sobras. */
        const val HELLO_ID = 0x796E616E
        val GREETING = "Synan".toByteArray()
    }
}

/**
 * Leitura de um cabo USB. Cada leitura do Android devolve um pacote inteiro, e o que não couber no pedido se
 * perde: por isso lê sempre com espaço de sobra e entrega aos poucos.
 */
class TransferInput(private val readTransfer: (ByteArray) -> Int, private val onClose: () -> Unit = {}) : InputStream() {
    private val buffer = ByteArray(TRANSFER_BYTES)
    private var position = 0
    private var limit = 0

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (position == limit) {
            val read = readTransfer(buffer)
            if (read < 0) return -1
            // Pacote vazio só marca o fim de um envio.
            position = 0
            limit = read
        }
        val count = minOf(length, limit - position)
        buffer.copyInto(target, offset, position, position + count)
        position += count
        return count
    }

    override fun close() = onClose()
}

/**
 * Escrita num cabo USB. Quem recebe só percebe o fim de um envio quando chega um pacote incompleto. Um envio de
 * tamanho múltiplo do pacote ficaria preso até o próximo; dividir em dois evita isso.
 */
class TransferOutput(
    private val writeTransfer: (bytes: ByteArray, offset: Int, length: Int) -> Unit,
    private val onClose: () -> Unit = {},
) : OutputStream() {
    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        var sent = 0
        for (size in transferSizes(length)) {
            writeTransfer(bytes, offset + sent, size)
            sent += size
        }
    }

    override fun close() = onClose()
}

private const val TRANSFER_BYTES = 16 * 1024

/** O menor pacote de dados do USB 2; os outros tamanhos são múltiplos dele. */
private const val PACKET_BYTES = 512

internal fun transferSizes(length: Int): List<Int> = buildList {
    var left = length
    while (left > 0) {
        val size = minOf(left, TRANSFER_BYTES - 1).let { if (it % PACKET_BYTES == 0) it - 1 else it }
        add(size)
        left -= size
    }
}
