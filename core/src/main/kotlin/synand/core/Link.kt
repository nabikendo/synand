package synand.core

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import kotlin.concurrent.thread

class Peer(
    val fingerprint: String,
    val name: String,
    val host: String,
    val port: Int,
    val isTablet: Boolean = false,
    val kind: DeviceKind = if (isTablet) DeviceKind.TABLET else DeviceKind.PHONE,
    val appVersion: String = "",
    val capabilities: Int = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val nickname: String = "",
    val favorite: Boolean = false,
    val lastSeenMs: Long = 0,
    val guest: Boolean = false,
    /** Escolha deste lado; nunca vem do outro aparelho. */
    val permissions: Set<PeerPermission> = PeerPermission.DEFAULT,
) {
    val displayName: String get() = nickname.ifBlank { name }
    fun has(capability: Int) = capabilities and capability != 0
    fun copy(
        name: String = this.name, host: String = this.host, port: Int = this.port,
        isTablet: Boolean = this.isTablet, kind: DeviceKind = this.kind,
        appVersion: String = this.appVersion, capabilities: Int = this.capabilities,
        battery: Int = this.battery, charging: Boolean = this.charging,
        nickname: String = this.nickname, favorite: Boolean = this.favorite,
        lastSeenMs: Long = this.lastSeenMs, guest: Boolean = this.guest,
        permissions: Set<PeerPermission> = this.permissions,
    ) = Peer(fingerprint, name, host, port, isTablet, kind, appVersion, capabilities, battery, charging, nickname, favorite, lastSeenMs, guest, permissions)
}

data class Endpoint(val host: String, val port: Int) {
    val route: Route get() = routeOf(host)
}

/** Por onde a conexão passa. */
enum class Route { WIFI, DIRECT, CABLE, BLUETOOTH }

/** Endereço local só do túnel por Bluetooth, para ele não se confundir com o cabo. */
const val BLUETOOTH_HOST = "127.0.0.2"

/** O cabo e o Bluetooth chegam por uma porta local, e o Android usa sempre a mesma faixa de endereços no Wi-Fi Direct. */
fun routeOf(host: String): Route = when {
    host == BLUETOOTH_HOST -> Route.BLUETOOTH
    host.startsWith("127.") -> Route.CABLE
    host.startsWith("192.168.49.") -> Route.DIRECT
    else -> Route.WIFI
}

/** O outro aparelho respondeu, mas recusou a conexão. */
class DeniedException(val reason: DenyReason) : IOException("Conexão recusada: $reason")

/** Decide quem pode conectar neste aparelho. */
interface TrustPolicy {
    fun isPaired(fingerprint: String): Boolean
    fun redeemToken(token: ByteArray): Boolean

    /** Senha de convidado: vale por pouco tempo, só para ver, e não vira pareamento. */
    fun redeemGuestToken(token: ByteArray): Boolean = false

    /** Chamado quando [peer] acabou de parear ou voltou a conectar, com endereço e nome atualizados. */
    fun onAccepted(peer: Peer, justPaired: Boolean)
}

/** Conexão criptografada com um aparelho já autenticado pelos dois lados. */
class Link internal constructor(
    private val socket: SSLSocket,
    private val input: DataInputStream,
    val peer: Peer,
) : Closeable {
    /** Tráfego desta conexão, para o painel de estatísticas. */
    val bytesIn = java.util.concurrent.atomic.AtomicLong()
    val bytesOut = java.util.concurrent.atomic.AtomicLong()

    /** Quem sabe responder "como você está?" quando o outro lado pergunta. */
    @Volatile
    var statusProvider: (() -> Message.Status)? = null

    interface Listener {
        fun onMessage(message: Message)

        /** O vídeo atrasou e parte dele foi descartada. */
        fun onCongestion() = Unit

        /** Chamado uma única vez, por qualquer motivo de encerramento. */
        fun onClosed()
    }

    private val queue = OutQueue()
    private val closed = AtomicBoolean()
    private var listener: Listener? = null

    val isClosed: Boolean get() = closed.get()

    fun start(listener: Listener) {
        this.listener = listener
        thread(name = "synand-leitura", isDaemon = true) { readLoop(listener) }
        thread(name = "synand-escrita", isDaemon = true) { writeLoop() }
    }

    /** A mensagem só sai depois de [start]; antes disso, fica na fila. */
    fun send(message: Message) {
        if (!queue.offer(message)) listener?.onCongestion()
    }

    /** Avisa o motivo ao outro lado e fecha assim que o aviso for enviado. */
    fun end(reason: EndReason) = send(Message.End(reason))

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        queue.close()
        // Fechar um socket TLS pode escrever na rede, o que o Android proíbe na thread principal.
        thread(name = "synand-fechar", isDaemon = true) { socket.closeQuietly() }
        listener?.onClosed()
    }

    private fun readLoop(listener: Listener) {
        try {
            socket.soTimeout = SILENCE_LIMIT_MS
            while (!closed.get()) {
                val message = Wire.read(input)
                bytesIn.addAndGet(Wire.encodedSize(message).toLong())
                when (message) {
                    is Message.KeepAlive, is Message.Unknown -> Unit
                    is Message.Ping -> send(Message.Pong(message.seq, message.sentMs))
                    is Message.StatusRequest -> statusProvider?.invoke()?.let(::send)
                    else -> listener.onMessage(message)
                }
            }
        } catch (_: IOException) {
            // Queda de rede, fim da conexão ou mensagem corrompida: encerra do mesmo jeito.
        } finally {
            close()
        }
    }

    private fun writeLoop() {
        try {
            val output = BufferedOutputStream(socket.outputStream, 64 * 1024)
            while (!closed.get()) {
                val message = queue.poll(KEEP_ALIVE_MS) ?: Message.KeepAlive
                if (closed.get()) break
                val packet = Wire.encode(message)
                output.write(packet)
                output.flush()
                bytesOut.addAndGet(packet.size.toLong())
                if (message is Message.End) break
            }
        } catch (_: IOException) {
            // Mesmo tratamento da leitura.
        } finally {
            close()
        }
    }

    private companion object {
        const val KEEP_ALIVE_MS = 2_000L
        const val SILENCE_LIMIT_MS = 10_000
    }
}

/** Aceita conexões de aparelhos pareados, ou de quem apresentar a senha do QR Code que está na tela. */
class LinkServer(
    private val identity: Identity,
    private val self: () -> DeviceInfo,
    private val trust: TrustPolicy,
    port: Int,
    private val onLink: (Link) -> Unit,
) : Closeable {
    // Na conexão TLS qualquer certificado entra; quem decide é accept(), que conhece a senha de pareamento.
    private val socket: SSLServerSocket =
        (tlsContext(identity, expectedFingerprint = null).serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
            reuseAddress = true
            needClientAuth = true
            enabledProtocols = arrayOf("TLSv1.3")
            bind(InetSocketAddress(port))
        }
    private val handshakes = Semaphore(MAX_HANDSHAKES)

    val port: Int get() = socket.localPort

    fun start() {
        thread(name = "synand-servidor", isDaemon = true) {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept() as SSLSocket
                } catch (_: IOException) {
                    continue
                }
                if (!handshakes.tryAcquire()) {
                    client.closeQuietly()
                    continue
                }
                thread(name = "synand-aceitar", isDaemon = true) {
                    val link = try {
                        accept(client)
                    } catch (_: Exception) {
                        client.closeQuietly()
                        null
                    } finally {
                        handshakes.release()
                    }
                    link?.let(onLink)
                }
            }
        }
    }

    private fun accept(client: SSLSocket): Link? {
        client.soTimeout = HANDSHAKE_TIMEOUT_MS
        client.tune()
        client.startHandshake()
        val fingerprint = fingerprintOf(client.session.peerCertificates.first() as X509Certificate)
        val input = DataInputStream(client.inputStream.buffered(64 * 1024))
        val hello = Wire.read(input, Wire.MAX_HANDSHAKE_BYTES) as? Message.Hello ?: throw IOException("Esperava Hello")

        val justPaired = hello.token?.let(trust::redeemToken) ?: false
        val guest = !justPaired && (hello.token?.let(trust::redeemGuestToken) ?: false)
        val denial = when {
            !justPaired && !guest && !trust.isPaired(fingerprint) -> DenyReason.NOT_PAIRED
            hello.version != PROTOCOL_VERSION -> DenyReason.INCOMPATIBLE_VERSION
            else -> null
        }
        if (denial != null) {
            client.outputStream.write(Wire.encode(Message.Denied(denial)))
            client.outputStream.flush()
            client.closeQuietly()
            return null
        }
        val device = hello.device
        val peer = Peer(
            fingerprint, device.name, client.inetAddress.hostAddress.orEmpty(), hello.listenPort, device.isTablet,
            device.kind, device.appVersion, device.capabilities, guest = guest,
        )
        if (!guest) trust.onAccepted(peer, justPaired)
        client.outputStream.write(Wire.encode(Message.Welcome(self())))
        client.outputStream.flush()
        return Link(client, input, peer)
    }

    override fun close() = socket.close()

    private companion object {
        const val MAX_HANDSHAKES = 8
    }
}

/** Abre conexões com outros aparelhos. */
class LinkClient(
    private val identity: Identity,
    private val self: () -> DeviceInfo,
    private val newSocket: (Endpoint) -> Socket = { Socket() },
) {
    /**
     * Tenta cada endereço até encontrar o aparelho com a [fingerprint] esperada.
     * Qualquer outro que responda no lugar dele é recusado.
     */
    @Throws(IOException::class)
    fun connect(endpoints: List<Endpoint>, fingerprint: String, listenPort: Int, token: ByteArray? = null): Link {
        var failure: IOException = IOException("Nenhum endereço conhecido")
        for (endpoint in endpoints) {
            try {
                return connect(endpoint, fingerprint, listenPort, token)
            } catch (denied: DeniedException) {
                throw denied
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure
    }

    private fun connect(endpoint: Endpoint, fingerprint: String, listenPort: Int, token: ByteArray?): Link {
        val raw = newSocket(endpoint)
        try {
            raw.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
            val socket = tlsContext(identity, fingerprint).socketFactory
                .createSocket(raw, endpoint.host, endpoint.port, true) as SSLSocket
            socket.enabledProtocols = arrayOf("TLSv1.3")
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            socket.tune()
            socket.startHandshake()
            socket.outputStream.write(Wire.encode(Message.Hello(PROTOCOL_VERSION, self(), listenPort, token)))
            socket.outputStream.flush()
            val input = DataInputStream(socket.inputStream.buffered(64 * 1024))
            return when (val reply = Wire.read(input, Wire.MAX_HANDSHAKE_BYTES)) {
                is Message.Welcome -> {
                    val peer = Peer(
                        fingerprint, reply.device.name, endpoint.host, endpoint.port, reply.device.isTablet,
                        reply.device.kind, reply.device.appVersion, reply.device.capabilities,
                    )
                    Link(socket, input, peer)
                }
                is Message.Denied -> throw DeniedException(reply.reason)
                else -> throw IOException("Resposta inesperada")
            }
        } catch (e: IOException) {
            raw.closeQuietly()
            throw e
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 3_000
    }
}

private const val HANDSHAKE_TIMEOUT_MS = 10_000

private fun Socket.tune() {
    tcpNoDelay = true
    // Buffer pequeno: o vídeo atrasado precisa ficar na OutQueue, onde pode ser descartado.
    sendBufferSize = 128 * 1024
}

private fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Já estava fechado.
    }
}

private fun tlsContext(identity: Identity, expectedFingerprint: String?): SSLContext =
    SSLContext.getInstance("TLS").apply {
        init(arrayOf(SingleKeyManager(identity)), arrayOf(PinnedTrustManager(expectedFingerprint)), null)
    }

private class SingleKeyManager(private val identity: Identity) : X509ExtendedKeyManager() {
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) =
        ALIAS.takeIf { keyType == null || keyType.startsWith("EC") }
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
        chooseServerAlias(keyType, issuers, null)
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey

    private companion object {
        const val ALIAS = "synand"
    }
}

/**
 * Os certificados são autoassinados, então não há autoridade para consultar: a confiança vem da impressão
 * digital trocada no pareamento. O TLS garante que o outro lado possui a chave do certificado apresentado.
 */
private class PinnedTrustManager(private val expected: String?) : X509ExtendedTrustManager() {
    private fun checkServer(chain: Array<out X509Certificate>?) {
        val actual = chain?.firstOrNull()?.let(::fingerprintOf)
        if (expected == null || actual != expected) throw CertificateException("Este não é o aparelho pareado")
    }

    private fun checkClient(chain: Array<out X509Certificate>?) {
        if (chain.isNullOrEmpty()) throw CertificateException("Certificado ausente")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = checkClient(chain)
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = checkClient(chain)
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = checkClient(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = checkServer(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = checkServer(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = checkServer(chain)
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
