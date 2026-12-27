package io.github.nabikendo.synand

import android.app.Application
import android.content.Context
import android.provider.Settings
import android.os.Build
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.net.Discovery
import io.github.nabikendo.synand.net.PeerStore
import io.github.nabikendo.synand.net.wifiSocket
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import synand.core.DeviceInfo
import synand.core.Identity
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
        graph.discovery.announce(graph.server.port)
        MainScope().launch { graph.peers.all.collect { publishShortcuts(this@SynandApp, it) } }
    }
}

val Context.graph: Graph get() = (applicationContext as SynandApp).graph

/** Objetos que vivem enquanto o processo existir. Com a Acessibilidade ligada, o Android mantém o processo ativo. */
class Graph(private val app: Application) {
    val identity = loadIdentity(File(app.noBackupFilesDir, "identity"))
    val peers = PeerStore(app)
    val preferences = Preferences(app)
    val updater = Updater(app)
    val pairingTokens = PairingTokens({ System.currentTimeMillis() })
    val justPaired = MutableSharedFlow<Peer>(extraBufferCapacity = 1)
    val host = HostController(app)
    val discovery = Discovery(app, identity.fingerprint)

    /** Verdadeiro enquanto este aparelho está vendo a tela do outro. */
    val viewing = MutableStateFlow(false)

    private val trust = object : TrustPolicy {
        override fun isPaired(fingerprint: String) = peers.find(fingerprint) != null
        override fun redeemToken(token: ByteArray) = pairingTokens.redeem(token)
        override fun onAccepted(peer: Peer, justPaired: Boolean) {
            peers.save(peer)
            if (justPaired) this@Graph.justPaired.tryEmit(peer)
        }
    }

    val server = openServer()
    val client = LinkClient(identity, ::self) { wifiSocket(app) }

    fun deviceName(): String =
        cleanName(Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL)

    /** Mesmo critério do Android para telas grandes. Dobráveis mudam de lado ao abrir. */
    val isTablet: Boolean get() = app.resources.configuration.smallestScreenWidthDp >= 600

    private fun self() = DeviceInfo(deviceName(), isTablet)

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
            val identity = Identity.generate()
            // Grava em outro arquivo e renomeia, para nunca restar uma identidade pela metade.
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(identity.encode())
            check(temporary.renameTo(file)) { "Não foi possível salvar a identidade" }
            return identity
        }
    }
}
