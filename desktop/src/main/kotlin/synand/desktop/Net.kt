package synand.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.DeviceKind
import synand.core.Endpoint
import synand.core.EndReason
import synand.core.Identity
import synand.core.InviteAnswer
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.Message
import synand.core.PairingCode
import synand.core.PairingTokens
import synand.core.Peer
import synand.core.TrustPolicy
import java.io.File
import java.net.BindException
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/** Endereços deste computador na rede local, para o QR de pareamento. */
fun localAddresses(): List<String> =
    NetworkInterface.getNetworkInterfaces().toList().asSequence()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.isVirtual }
        .flatMap { it.inetAddresses.toList().asSequence() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
        .take(4)
        .toList()

/**
 * Descoberta na rede de casa pelo mesmo anúncio do Android (`_synand._tcp`).
 * O anúncio leva só um pedaço da impressão digital; quem garante a identidade
 * é a conexão criptografada. Sem multicast (rede com isolamento, firewall),
 * vale o último endereço conhecido de cada aparelho.
 */
class Discovery(private val ownFingerprint: String) {
    private val found = MutableStateFlow<Map<String, Endpoint>>(emptyMap())
    val visible: StateFlow<Map<String, Endpoint>> = found

    @Volatile
    private var jmdns: JmDNS? = null

    fun endpointOf(fingerprint: String): Endpoint? = found.value[serviceName(fingerprint)]

    fun start(port: Int) {
        if (jmdns != null) return
        Thread({
            runCatching {
                val dns = JmDNS.create()
                jmdns = dns
                dns.addServiceListener(TYPE, object : ServiceListener {
                    override fun serviceAdded(event: ServiceEvent) {
                        if (event.name != serviceName(ownFingerprint)) dns.requestServiceInfo(event.type, event.name, 3_000)
                    }

                    override fun serviceRemoved(event: ServiceEvent) {
                        found.update { it - event.name }
                    }

                    override fun serviceResolved(event: ServiceEvent) {
                        val info = event.info ?: return
                        if (info.name == serviceName(ownFingerprint)) return
                        val address = info.inet4Addresses.firstOrNull()?.hostAddress ?: return
                        found.update { it + (info.name to Endpoint(address, info.port)) }
                    }
                })
                dns.registerService(
                    ServiceInfo.create(TYPE, serviceName(ownFingerprint), port, "Synand"),
                )
            }
        }, "synand-descoberta").apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { jmdns?.unregisterAllServices() }
        runCatching { jmdns?.close() }
        jmdns = null
    }

    companion object {
        private const val TYPE = "_synand._tcp.local."
        fun serviceName(fingerprint: String) = "synand-" + fingerprint.take(12)
    }
}

/**
 * Objetos que vivem enquanto o programa estiver aberto: identidade, pareados,
 * servidor que aceita pareamento e arquivos, e a descoberta na rede.
 * Nesta versão o computador só vê e controla; ser controlado fica para depois.
 */
class DesktopGraph {
    val store = Store()
    val identity: Identity get() = store.identity
    val pairingTokens = PairingTokens({ System.currentTimeMillis() })
    val events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val justPaired = MutableSharedFlow<Peer>(extraBufferCapacity = 1)

    private val peersState = MutableStateFlow(store.loadPeers().sortedWith(peerOrder))
    val peers: StateFlow<List<Peer>> = peersState
    private val latencyState = MutableStateFlow<Map<String, Long>>(emptyMap())
    val latency: StateFlow<Map<String, Long>> = latencyState
    private val onlineState = MutableStateFlow<Set<String>>(emptySet())
    val online: StateFlow<Set<String>> = onlineState

    val inbox = Inbox(store, clipboardOn = { clipboardSync }, events = { events.tryEmit(it) })
    val discovery = Discovery(identity.fingerprint)
    private val scope = CoroutineScope(Dispatchers.IO)

    var deviceName: String
        get() = store.setting("deviceName", computerName())
        set(value) = store.setSetting("deviceName", synand.core.cleanName(value))

    var soundOn: Boolean
        get() = store.setting("sound", "0") == "1"
        set(value) = store.setSetting("sound", if (value) "1" else "0")

    var clipboardSync: Boolean
        get() = store.setting("clipboard", "0") == "1"
        set(value) = store.setSetting("clipboard", if (value) "1" else "0")

    var peerNotifications: Boolean
        get() = store.setting("notifications", "0") == "1"
        set(value) = store.setSetting("notifications", if (value) "1" else "0")

    /** "auto", "nitida" ou "leve". */
    /** Claro, escuro ou AMOLED, como no Android. */
    var theme: String
        get() = store.setting("theme", "escuro")
        set(value) = store.setSetting("theme", value)

    var quality: String
        get() = store.setting("quality", "auto")
        set(value) = store.setSetting("quality", value)

    private fun self() = DeviceInfo(
        name = deviceName,
        isTablet = false,
        kind = DeviceKind.COMPUTER,
        appVersion = DESKTOP_VERSION,
        // O que este computador oferece hoje. Sem NEXT: recurso da versão nova
        // que ele não sabe fazer não é anunciado, então nem é pedido.
        capabilities = Caps.STATUS or Caps.FILES or Caps.CLIPBOARD or Caps.KEYBOARD or Caps.CURSOR,
    )

    /**
     * Como este computador responde "como você está?". O tipo vai UNKNOWN de
     * propósito: aparelho antigo não conhece COMPUTER nesta mensagem e
     * derrubaria a conexão ao lê-la.
     */
    fun statusMessage(): Message.Status {
        val root = File(System.getProperty("user.home"))
        val runtime = Runtime.getRuntime()
        return Message.Status(
            battery = -1,
            charging = false,
            appVersion = DESKTOP_VERSION,
            kind = DeviceKind.UNKNOWN,
            storageFreeMb = runCatching { root.usableSpace / (1024 * 1024) }.getOrDefault(-1),
            ramFreeMb = (runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / (1024 * 1024),
            wifiDbm = -127,
            uptimeMin = runCatching {
                java.lang.management.ManagementFactory.getRuntimeMXBean().uptime / 60_000
            }.getOrDefault(0),
        )
    }

    private val trust = object : TrustPolicy {
        override fun isPaired(fingerprint: String) = findPeer(fingerprint) != null
        override fun redeemToken(token: ByteArray) = pairingTokens.redeem(token)
        override fun onAccepted(peer: Peer, justPaired: Boolean) {
            savePeer(peer.copy(lastSeenMs = System.currentTimeMillis()))
            if (justPaired) {
                this@DesktopGraph.justPaired.tryEmit(peer)
                events.tryEmit("${peer.displayName} pareou com este computador.")
            }
        }
    }

    val server: LinkServer = openServer()
    val client = LinkClient(identity, ::self)

    private fun openServer(): LinkServer {
        fun open(port: Int) = LinkServer(identity, ::self, trust, port) { accept(it) }
        return try {
            open(DEFAULT_PORT)
        } catch (_: BindException) {
            open(0)
        }
    }

    fun start() {
        server.start()
        discovery.start(server.port)
        refreshPeers()
    }

    fun stop() {
        discovery.stop()
        runCatching { server.close() }
    }

    fun findPeer(fingerprint: String): Peer? = peersState.value.find { it.fingerprint == fingerprint }

    private fun savePeer(peer: Peer) {
        val current = peersState.value
        val existing = current.find { it.fingerprint == peer.fingerprint }
        val merged = if (existing == null) {
            peer
        } else {
            peer.copy(
                nickname = existing.nickname,
                favorite = existing.favorite,
                battery = if (peer.battery >= 0) peer.battery else existing.battery,
                charging = if (peer.battery >= 0) peer.charging else existing.charging,
            )
        }
        val next = (current.filterNot { it.fingerprint == peer.fingerprint } + merged).sortedWith(peerOrder)
        peersState.value = next
        scope.launch { runCatching { store.savePeers(next) } }
    }

    fun updatePeer(fingerprint: String, change: (Peer) -> Peer) {
        findPeer(fingerprint)?.let { savePeer(change(it)) }
    }

    fun unpair(fingerprint: String) {
        val next = peersState.value.filterNot { it.fingerprint == fingerprint }
        peersState.value = next
        scope.launch { runCatching { store.savePeers(next) } }
    }

    /** Conteúdo do QR que o celular lê para parear com este computador. Vale 5 minutos, uma vez. */
    fun pairingUri(): String? {
        val hosts = localAddresses()
        if (hosts.isEmpty()) return null
        return PairingCode(deviceName, hosts, server.port, identity.fingerprint, pairingTokens.issue()).toUri()
    }

    fun revokePairing() = pairingTokens.revoke()

    /** Onde procurar um aparelho: endereço anunciado agora, depois o último conhecido. */
    fun endpointsOf(peer: Peer): List<Endpoint> =
        listOfNotNull(discovery.endpointOf(peer.fingerprint), Endpoint(peer.host, peer.port)).distinct()

    /** Pergunta como o aparelho está e mede a latência, sem abrir sessão. */
    fun refreshPeers() {
        peersState.value.forEach { peer ->
            scope.launch { probe(peer) }
        }
    }

    suspend fun probe(peer: Peer): Boolean {
        val started = System.currentTimeMillis()
        val link = try {
            withContext(Dispatchers.IO) { client.connect(endpointsOf(peer), peer.fingerprint, server.port) }
        } catch (_: Exception) {
            onlineState.update { it - peer.fingerprint }
            return false
        }
        val answer = kotlinx.coroutines.CompletableDeferred<Message.Status?>()
        link.statusProvider = ::statusMessage
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                if (message is Message.Status && !answer.isCompleted) answer.complete(message)
                inbox.handle(link, message)
            }

            override fun onClosed() {
                if (!answer.isCompleted) answer.complete(null)
                inbox.onLinkClosed(link)
            }
        })
        link.send(Message.StatusRequest)
        val status = withTimeoutOrNull(2_500) { answer.await() }
        latencyState.update { it + (peer.fingerprint to (System.currentTimeMillis() - started)) }
        onlineState.update { it + peer.fingerprint }
        savePeer(
            link.peer.copy(
                battery = status?.battery ?: peer.battery,
                charging = status?.charging ?: peer.charging,
                appVersion = status?.appVersion ?: link.peer.appVersion,
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
        link.close()
        return true
    }

    /** Conexão curta para enviar arquivo ou texto sem abrir a sessão. */
    suspend fun connectShort(peer: Peer): Link? {
        val link = try {
            withContext(Dispatchers.IO) { client.connect(endpointsOf(peer), peer.fingerprint, server.port) }
        } catch (_: Exception) {
            return null
        }
        link.statusProvider = ::statusMessage
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                inbox.handle(link, message)
            }

            override fun onClosed() = inbox.onLinkClosed(link)
        })
        return link
    }

    /**
     * Conexão que chegou aqui: pareamento, arquivo, texto copiado e pedidos.
     * Controlar este computador ainda não existe, então pedido de tela é
     * recusado com aviso dos dois lados, sem botão falso.
     */
    private fun accept(link: Link) {
        link.statusProvider = ::statusMessage
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                if (inbox.handle(link, message)) return
                when (message) {
                    is Message.StartMirror, is Message.StartCamera, is Message.StartAudio, is Message.StartRemote -> {
                        events.tryEmit("${link.peer.displayName} tentou controlar este computador. Nesta versão, o computador só vê e controla os outros aparelhos.")
                        link.end(EndReason.BUSY)
                    }
                    is Message.Invite -> link.send(Message.InviteReply(InviteAnswer.BUSY))
                    is Message.Ring -> {
                        runCatching { java.awt.Toolkit.getDefaultToolkit().beep() }
                        events.tryEmit("${link.peer.displayName} está chamando este computador.")
                    }
                    is Message.Feature -> {
                        // Clipboard automático do celular, se o interruptor daqui estiver ligado.
                        if (message.kind == "clip-text" && clipboardSync && message.text.isNotEmpty() && !link.peer.guest) {
                            runCatching {
                                java.awt.Toolkit.getDefaultToolkit().systemClipboard
                                    .setContents(java.awt.datatransfer.StringSelection(message.text), null)
                            }
                        } else if (!message.kind.endsWith("-result")) {
                            link.send(
                                Message.Feature(
                                    "${message.kind}-result", message.a, 0,
                                    "O Synand do computador ainda não faz isso.",
                                ),
                            )
                        }
                    }
                    is Message.End -> link.close()
                    else -> Unit
                }
            }

            override fun onClosed() = inbox.onLinkClosed(link)
        })
    }

    private companion object {
        const val DEFAULT_PORT = 47800
        val peerOrder = compareByDescending<Peer> { it.favorite }
            .thenByDescending { it.lastSeenMs }
            .thenBy { it.displayName.lowercase() }
    }
}
