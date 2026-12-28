package io.github.nabikendo.synand

import android.app.Application
import android.content.Context
import android.provider.Settings
import android.os.Build
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.net.Discovery
import io.github.nabikendo.synand.net.PeerStore
import io.github.nabikendo.synand.net.wifiSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.GuestTokens
import synand.core.Identity
import synand.core.Link
import synand.core.Message
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.PairingTokens
import synand.core.Peer
import synand.core.TrustPolicy
import synand.core.cleanName
import java.io.File
import java.net.BindException

class SynandApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        graph.server.start()
        graph.discovery.announce(graph.server.port, graph.identity.fingerprint)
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

    /** Conexão da sessão atual, para arquivos e área de transferência fora da tela de controle. */
    val activeLink = MutableStateFlow<Link?>(null)
    val justPaired = MutableSharedFlow<Peer>(extraBufferCapacity = 1)
    val host = HostController(app)
    val discovery = Discovery(app)

    /** Verdadeiro enquanto este aparelho está vendo a tela do outro. */
    val viewing = MutableStateFlow(false)

    private val trust = object : TrustPolicy {
        override fun isPaired(fingerprint: String) = peers.find(fingerprint) != null
        override fun redeemToken(token: ByteArray) = pairingTokens.redeem(token)
        override fun redeemGuestToken(token: ByteArray) = guestTokens.redeem(token)
        override fun onAccepted(peer: Peer, justPaired: Boolean) {
            if (justPaired) peers.save(peer) else peers.refresh(peer)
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

    fun deviceName(): String =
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
        if (activeLink.value?.peer?.fingerprint == peer.fingerprint) return true
        val endpoints = listOfNotNull(discovery.endpointOf(peer.fingerprint), Endpoint(peer.host, peer.port)).distinct()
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
        activeLink.value?.takeIf { it.peer.fingerprint == peer.fingerprint }?.let { return it }
        val endpoints = listOfNotNull(discovery.endpointOf(peer.fingerprint), Endpoint(peer.host, peer.port)).distinct()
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
        host.stopPeer(fingerprint)
    }

    /**
     * Cria uma identidade nova para este aparelho. Quem tinha a chave antiga não entra mais, e ninguém reconhece este
     * aparelho até parear de novo: aceitar a chave nova por confiança na antiga não serviria se a antiga vazou.
     */
    suspend fun changeKeys() {
        val fresh = withContext(Dispatchers.IO) { Identity.generate().also { saveIdentity(identityFile, it) } }
        host.stop()
        activeLink.value?.close()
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

    private fun openClient() = LinkClient(identity, ::self) { wifiSocket(app) }

    /** Faz o outro aparelho tocar. Devolve false se ele não respondeu. */
    suspend fun ring(peer: Peer): Boolean {
        val endpoints = listOfNotNull(discovery.endpointOf(peer.fingerprint), Endpoint(peer.host, peer.port)).distinct()
        return try {
            val link = withContext(Dispatchers.IO) { client.connect(endpoints, peer.fingerprint, server.port) }
            link.start(object : Link.Listener {
                override fun onMessage(message: Message) = Unit
                override fun onClosed() = Unit
            })
            link.send(Message.Ring)
            // Fecha sozinha depois que o pedido sair.
            link.end(EndReason.FINISHED)
            true
        } catch (_: Exception) {
            false
        }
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
