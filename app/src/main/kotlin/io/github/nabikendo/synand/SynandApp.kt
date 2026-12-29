package io.github.nabikendo.synand

import android.app.Application
import android.content.Context
import android.provider.Settings
import android.os.Build
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.host.WebController
import io.github.nabikendo.synand.net.BluetoothBridge
import io.github.nabikendo.synand.net.Cable
import io.github.nabikendo.synand.net.DirectLink
import io.github.nabikendo.synand.net.Discovery
import io.github.nabikendo.synand.net.HomeNetwork
import io.github.nabikendo.synand.net.PeerStore
import io.github.nabikendo.synand.net.socketFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import synand.core.Caps
import synand.core.EndReason
import synand.core.FeatureRule
import synand.core.allows
import synand.core.featureRule
import synand.core.Endpoint
import synand.core.GuestTokens
import synand.core.Identity
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Link
import synand.core.Message
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.PairingTokens
import synand.core.Peer
import synand.core.Route
import synand.core.TrustPolicy
import synand.core.cleanName
import synand.core.routeOf
import java.io.File
import java.net.BindException
import java.util.concurrent.CopyOnWriteArrayList

class SynandApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        startTexts(this)
        graph = Graph(this)
        graph.server.start()
        graph.discovery.announce(graph.server.port, graph.identity.fingerprint)
        graph.cable.refresh()
        graph.bluetooth.refresh()
        graph.look.refresh()
        MainScope().launch {
            combine(graph.viewing, graph.host.state) { viewing, host -> viewing to host }.collect {
                io.github.nabikendo.synand.widget.SynandWidget.refresh(this@SynandApp)
            }
        }
        MainScope().launch {
            graph.peers.all.collect {
                publishShortcuts(this@SynandApp, it)
                io.github.nabikendo.synand.widget.SynandWidget.refresh(this@SynandApp)
            }
        }
    }
}

val Context.graph: Graph get() = (applicationContext as SynandApp).graph

/** Objetos que vivem enquanto o processo existir. Com a Acessibilidade ligada, o Android mantém o processo ativo. */
class Graph(private val app: Application) {
    fun appContext(): Application = app

    private val identityFile = File(app.noBackupFilesDir, "identity")

    @Volatile
    var identity = loadIdentity(identityFile)
        private set
    val peers = PeerStore(app)
    val preferences = Preferences(app)
    val lock = AppLock(app, preferences)
    val updater = Updater(app)
    val pairingTokens = PairingTokens({ System.currentTimeMillis() })
    val guestTokens = GuestTokens({ System.currentTimeMillis() })
    val accessLog = AccessLog(app)
    val inbox = Inbox(app, preferences)
    val tvDiscovery = io.github.nabikendo.synand.net.TvDiscovery(app)

    /** Conexões das sessões em andamento. Pode haver duas, com dois aparelhos lado a lado. */
    private val sessions = CopyOnWriteArrayList<Link>()
    val justPaired = MutableSharedFlow<Peer>(extraBufferCapacity = 1)
    val host = HostController(app)
    val discovery = Discovery(app)

    val cable = Cable(app, { Discovery.serviceName(identity.fingerprint) }) { server.port }
    val direct = DirectLink(app)

    /** Só para comandos: vídeo e arquivos não cabem nele. */
    val bluetooth = BluetoothBridge(app, preferences.bluetooth, { Discovery.serviceName(identity.fingerprint) }) { server.port }
    val web = WebController(app)
    val focus = FocusLink(app, preferences, ::tellFocus)
    val look = LookController(app, preferences) { inbox.events.tryEmit(it) }
    private val scope = MainScope()
    val home = HomeNetwork(app)

    /** O QR do Wi-Fi pedido pelo outro aparelho, até alguém fechar. */
    val wifiQr = MutableStateFlow<String?>(null)
    val nextHost = io.github.nabikendo.synand.next.NextHost(
        app,
        // Traz a senha do Wi-Fi: fica só na tela, nunca em aviso nem em registro.
        onShowWifiQr = { wifiQr.value = it },
        onBarcode = { value, _ -> inbox.events.tryEmit(tr(R.string.codigo_lido, value)) },
        onTimerEnd = { endSessions() },
        locationOptIn = { io.github.nabikendo.synand.next.NextPrefs.getBoolean(app, "location_opt_in", false) },
    )
    val nextNet = io.github.nabikendo.synand.next.NextNet(app) { text ->
        // Clipboard automático (79): não há lista de destinos nas preferências, então
        // vai a todos os pareados com Caps.NEXT — nunca a convidado (convidado nem
        // entra em peers.all, e o filtro abaixo reforça). Opt-in dos dois lados:
        // aqui só dispara com o interruptor local ligado (AutoClipboard), e quem
        // recebe só cola se o opt-in dele também estiver ligado (onRemoteText).
        peers.all.value.filter { it.has(Caps.NEXT) && !it.guest }.forEach { peer ->
            scope.launch { tell(peer, Message.Feature("clip-text", 0, 0, text)) }
        }
    }
    val nextVoice = io.github.nabikendo.synand.next.NextVoice(app)

    private val viewers = mutableSetOf<Any>()
    private val viewingState = MutableStateFlow(false)

    /** Verdadeiro enquanto este aparelho está vendo a tela de outro. */
    val viewing: StateFlow<Boolean> = viewingState

    val inSession: Boolean get() = viewing.value || host.isBusy

    /** Encerra o que houver: esta tela sendo vista, ou outra vista daqui. */
    @Synchronized
    fun endSessions(): Boolean {
        val viewing = viewers.filterIsInstance<io.github.nabikendo.synand.viewer.ViewerModel>()
        viewing.forEach { it.disconnect() }
        return host.stopAny() || viewing.isNotEmpty()
    }

    /** Cada tela de controle avisa quando começa e quando termina. */
    @Synchronized
    fun setViewing(viewer: Any, on: Boolean) {
        if (on) viewers += viewer else viewers -= viewer
        viewingState.value = viewers.isNotEmpty()
    }

    fun sessionStarted(link: Link) {
        sessions += link
    }

    fun sessionEnded(link: Link?) {
        sessions -= link ?: return
    }

    fun sessionWith(fingerprint: String): Link? = sessions.lastOrNull { it.peer.fingerprint == fingerprint && !it.isClosed }

    /** Onde procurar um aparelho, do caminho mais rápido para o menos certo. */
    fun endpointsOf(peer: Peer): List<Endpoint> = listOfNotNull(
        cable.endpointOf(peer.fingerprint),
        direct.hostOf(peer.fingerprint)?.let { Endpoint(it, peer.port) },
        discovery.endpointOf(peer.fingerprint),
        Endpoint(peer.host, peer.port),
    ).distinct()

    private val trust = object : TrustPolicy {
        override fun isPaired(fingerprint: String) = peers.find(fingerprint) != null
        override fun redeemToken(token: ByteArray) = pairingTokens.redeem(token)
        override fun redeemGuestToken(token: ByteArray) = guestTokens.redeem(token)
        override fun onAccepted(peer: Peer, justPaired: Boolean) {
            if (justPaired) peers.save(peer) else peers.refresh(peer)
            if (routeOf(peer.host) == Route.DIRECT) direct.remember(peer.fingerprint, peer.host)
            if (justPaired) {
                this@Graph.justPaired.tryEmit(peer)
                Notifications.showNewDevice(app, peer)
            }
        }
    }

    @Volatile
    var server = openServer()
        private set

    @Volatile
    var client = openClient()
        private set

    /** Como este aparelho se apresenta aos outros. */
    fun deviceName(): String = preferences.deviceName.value.ifEmpty { androidName() }.let(::cleanName)

    fun androidName(): String =
        cleanName(Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL)

    /** Mesmo critério do Android para telas grandes. Dobráveis mudam de lado ao abrir. */
    val isTablet: Boolean get() = app.resources.configuration.smallestScreenWidthDp >= 600

    val kind get() = deviceKind(app)

    private fun self() = selfInfo(app, deviceName())

    /**
     * Pergunta ao aparelho como ele está (bateria, versão, tipo) e mede a latência, sem abrir sessão.
     * Aparelho antigo não responde: vale o tempo de conectar como medida aproximada.
     */
    suspend fun probe(peer: Peer): Boolean {
        if (sessionWith(peer.fingerprint) != null) return true
        val endpoints = endpointsOf(peer)
        val started = System.currentTimeMillis()
        val link = try {
            withContext(Dispatchers.IO) { client.connect(endpoints, peer.fingerprint, server.port) }
        } catch (_: Exception) {
            return false
        }
        val status = withTimeoutOrNull(2_500) {
            val answer = kotlinx.coroutines.CompletableDeferred<Message.Status?>()
            link.statusProvider = { statusMessage(app) }
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) {
                    if (message is Message.Status && !answer.isCompleted) answer.complete(message)
                    inbox.handle(link, message)
                }

                override fun onClosed() {
                    if (!answer.isCompleted) answer.complete(null)
                }
            })
            link.send(Message.StatusRequest)
            link.send(Message.Ping(1, System.currentTimeMillis()))
            answer.await()
        }
        val latency = System.currentTimeMillis() - started
        status?.let { peers.setHealth(peer.fingerprint, it) }
        peers.setLatency(peer.fingerprint, latency)
        peers.refresh(
            link.peer.copy(
                battery = status?.battery ?: -1,
                charging = status?.charging ?: false,
                appVersion = status?.appVersion ?: link.peer.appVersion,
                kind = status?.kind ?: link.peer.kind,
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
        link.close()
        return true
    }

    /** Conexão curta para enviar arquivo a partir do cartão, sem abrir a tela de controle. */
    suspend fun connectForFile(peer: Peer): Link? {
        sessionWith(peer.fingerprint)?.let { return it }
        val endpoints = endpointsOf(peer)
        return try {
            val link = withContext(Dispatchers.IO) { client.connect(endpoints, peer.fingerprint, server.port) }
            link.statusProvider = { statusMessage(app) }
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) {
                    inbox.handle(link, message)
                }

                override fun onClosed() = inbox.onLinkClosed(link)
            })
            link
        } catch (_: Exception) {
            null
        }
    }

    /** Esquece um aparelho e encerra o que ele estiver fazendo aqui. */
    fun unpair(fingerprint: String) {
        peers.remove(fingerprint)
        direct.forget(fingerprint)
        host.stopPeer(fingerprint)
    }

    /**
     * Cria uma identidade nova para este aparelho. Quem tinha a chave antiga não entra mais, e ninguém reconhece este
     * aparelho até parear de novo: aceitar a chave nova por confiança na antiga não serviria se a antiga vazou.
     */
    suspend fun changeKeys() {
        val fresh = withContext(Dispatchers.IO) { Identity.generate().also { saveIdentity(identityFile, it) } }
        host.stop()
        sessions.forEach(Link::close)
        cable.disconnect()
        bluetooth.release()
        bluetooth.forget()
        direct.changeNetwork()
        pairingTokens.revoke()
        guestTokens.revoke()
        // A porta fecha antes de esquecer os pares: nada novo entra com a chave antiga.
        withContext(Dispatchers.IO) { server.close() }
        identity = fresh
        peers.all.value.forEach { peers.remove(it.fingerprint) }
        server = withContext(Dispatchers.IO) { openServer() }
        client = openClient()
        server.start()
        discovery.announce(server.port, fresh.fingerprint)
    }

    private fun openClient() = LinkClient(identity, ::self) { socketFor(app, it) }

    /** Entra na rede do outro aparelho, sem roteador, e confere se é ele mesmo. Thread principal. */
    suspend fun joinDirect(peer: Peer): Boolean {
        val host = direct.join(direct.networkOf(peer.fingerprint) ?: return false) ?: return false
        direct.remember(peer.fingerprint, host)
        return probe(peer)
    }

    /**
     * Pede para [peer] abrir a tela ou o som deste aparelho, ou para continuar a sessão com [subject].
     * Devolve null se ele não respondeu.
     */
    suspend fun invite(peer: Peer, mode: InviteMode, subject: String = ""): InviteAnswer? {
        val answer = CompletableDeferred<InviteAnswer?>()
        val link = try {
            withContext(Dispatchers.IO) { client.connect(endpointsOf(peer), peer.fingerprint, server.port) }
        } catch (_: Exception) {
            return null
        }
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                if (message is Message.InviteReply) answer.complete(message.answer)
            }

            override fun onClosed() {
                answer.complete(null)
            }
        })
        link.send(Message.Invite(mode, subject))
        return withTimeoutOrNull(8_000) { answer.await() }.also { link.end(EndReason.FINISHED) }
    }

    /** Faz o outro aparelho tocar. Devolve false se ele não respondeu. */
    suspend fun ring(peer: Peer): Boolean = tell(peer, Message.Ring)

    /** Último aviso de pedido recusado, por aparelho: pedidos repetidos não enchem a tela. */
    private val refusedAtMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Todo pedido de outro aparelho entra por aqui, venha pela conexão que vier, e só passa com a permissão dele.
     * [onDevice]: pode mexer neste aparelho; nas conexões que saem daqui só chegam respostas e trechos.
     */
    fun onFeature(from: Peer, feature: Message.Feature, onDevice: Boolean = false, reply: (Message) -> Unit) {
        val peer = peers.find(from.fingerprint)
        val rule = featureRule(feature)
        if (!rule.allows(peer?.permissions.orEmpty(), host.isControlledBy(from.fingerprint))) {
            val name = peer?.displayName ?: from.displayName
            val answer = if (rule == FeatureRule.Never) tr(R.string.peer_never) else tr(R.string.peer_refused, deviceName())
            reply(Message.Feature("${feature.kind}-result", feature.a, 0, answer))
            val now = android.os.SystemClock.elapsedRealtime()
            val last = refusedAtMs.put(from.fingerprint, now)
            if (rule != FeatureRule.Never && (last == null || now - last > 30_000)) inbox.events.tryEmit(tr(R.string.peer_asked, name))
            return
        }
        if (onDevice && nextHost.handle(feature, reply)) return
        if (!nextNet.handle(feature, reply)) nextVoice.handle(feature, reply)
    }

    /** Manda um recurso da versão nova; aparelho antigo nem recebe (não anuncia Caps.NEXT). */
    suspend fun sendFeature(peer: Peer, feature: Message.Feature): Boolean =
        peer.has(Caps.NEXT) && tell(peer, feature)

    /**
     * Manda um recurso e espera a resposta ("<kind>-result") numa conexão curta própria,
     * para a tela mostrar o resultado de verdade (onde está, casa inteligente, VPN…).
     * Na resposta, b=0 é "não deu"; null é ninguém ter respondido a tempo.
     */
    suspend fun askFor(peer: Peer, feature: Message.Feature, timeoutMs: Long = 12_000): Message.Feature? {
        if (!peer.has(Caps.NEXT) || peer.guest) return null
        val link = try {
            connect(endpointsOf(peer), peer)
        } catch (_: Exception) {
            return null
        }
        val answer = CompletableDeferred<Message.Feature>()
        return try {
            link.statusProvider = { statusMessage(app) }
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) {
                    when {
                        message is Message.Feature && message.kind.endsWith("-result") -> answer.complete(message)
                        message is Message.Feature -> onFeature(peer, message) { link.send(it) }
                        else -> inbox.handle(link, message)
                    }
                }

                override fun onClosed() = inbox.onLinkClosed(link)
            })
            link.send(feature)
            withTimeoutOrNull(timeoutMs) { answer.await() }
        } catch (_: Exception) {
            null
        } finally {
            link.close()
        }
    }

    /**
     * Mede vazão e atraso pelo canal de recurso, numa conexão curta própria.
     * Não usa [connectForFile]: o ouvinte dele só entrega para a caixa de entrada,
     * então as respostas "speed" nunca chegariam ao [nextNet] — e fechar aquele
     * link derrubaria uma sessão/arquivo em andamento com o mesmo aparelho.
     */
    suspend fun measureSpeed(peer: Peer, rounds: Int = 8): io.github.nabikendo.synand.next.SpeedMeter.Result? {
        if (!peer.has(Caps.NEXT) || peer.guest) return null
        val link = try {
            connect(endpointsOf(peer), peer)
        } catch (_: Exception) {
            return null
        }
        return try {
            link.statusProvider = { statusMessage(app) }
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) {
                    // Feature (inclusive as respostas da medição) vai para o nextNet;
                    // o resto continua caindo na caixa de entrada, como nas outras
                    // conexões curtas.
                    if (message is Message.Feature) {
                        onFeature(peer, message) { link.send(it) }
                    } else {
                        inbox.handle(link, message)
                    }
                }

                override fun onClosed() = inbox.onLinkClosed(link)
            })
            nextNet.speed.measure({ message -> link.send(message) }, rounds = rounds)
        } catch (_: Exception) {
            null
        } finally {
            link.close()
        }
    }

    /** Manda [message] numa conexão curta. Sem rede, o que for pequeno ainda tenta o Bluetooth. */
    private suspend fun tell(peer: Peer, message: Message): Boolean {
        val link = try {
            connect(endpointsOf(peer), peer)
        } catch (_: Exception) {
            val nearby = if (message is Message.Look) null else bluetooth.open(peer.fingerprint)
            nearby?.let { runCatching { connect(listOf(it), peer) }.getOrNull() } ?: return false
        }
        val closed = CompletableDeferred<Unit>()
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) = Unit
            override fun onClosed() {
                closed.complete(Unit)
            }
        })
        link.send(message)
        // Fecha sozinha depois que o pedido sair.
        link.end(EndReason.FINISHED)
        if (routeOf(link.peer.host) == Route.BLUETOOTH) {
            withTimeoutOrNull(10_000) { closed.await() }
            releaseBluetooth()
        }
        return true
    }

    private suspend fun connect(endpoints: List<Endpoint>, peer: Peer) =
        withContext(Dispatchers.IO) { client.connect(endpoints, peer.fingerprint, server.port) }

    /** Desliga o rádio, a não ser que uma sessão esteja passando por ele. */
    fun releaseBluetooth() {
        if (sessions.none { !it.isClosed && routeOf(it.peer.host) == Route.BLUETOOTH }) bluetooth.release()
    }

    /** O Não Perturbe mudou aqui: os outros aparelhos acompanham, se quiserem. */
    private fun tellFocus(on: Boolean) = peers.all.value.filter { it.has(Caps.FOCUS) }.forEach { peer ->
        scope.launch { tell(peer, Message.Focus(on)) }
    }

    /** Manda o papel de parede daqui. Devolve quantos aparelhos receberam. */
    suspend fun sendLook(): Int {
        val message = look.message() ?: return 0
        return peers.all.value.filter { it.has(Caps.LOOK) }.count { tell(it, message) }
    }

    private fun openServer(): LinkServer {
        fun open(port: Int) = LinkServer(identity, ::self, trust, port) { host.accept(it) }
        return try {
            open(DEFAULT_PORT)
        } catch (_: BindException) {
            open(0)
        }
    }

    private companion object {
        const val DEFAULT_PORT = 47800

        fun loadIdentity(file: File): Identity {
            if (file.exists()) return Identity.decode(file.readBytes())
            return Identity.generate().also { saveIdentity(file, it) }
        }

        fun saveIdentity(file: File, identity: Identity) {
            // Grava em outro arquivo e renomeia, para nunca restar uma identidade pela metade.
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(identity.encode())
            check(temporary.renameTo(file)) { "Não foi possível salvar a identidade" }
        }
    }
}
