package io.github.nabikendo.synand.net

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.DirectNetwork

/**
 * Conexão sem roteador, por Wi-Fi Direct. Um aparelho cria a rede e põe o nome e a senha dela no QR Code; o outro
 * entra sem perguntas. A rede de cada aparelho é sempre a mesma, então quem já pareou volta com um toque.
 */
class DirectLink(private val context: Context) {
    private val prefs = context.getSharedPreferences("direct", Context.MODE_PRIVATE)
    private val manager: WifiP2pManager? =
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)) context.getSystemService(WifiP2pManager::class.java) else null
    private val channel by lazy { manager?.initialize(context, Looper.getMainLooper(), null) }

    /** Endereço do dono da rede em que este aparelho entrou. */
    private val ownerAddress = MutableStateFlow<String?>(null)
    private val hostingState = MutableStateFlow(false)

    /** Este aparelho está com a rede própria ligada. */
    val hosting: StateFlow<Boolean> = hostingState

    /** Onde cada aparelho pareado apareceu por esta rede. */
    private val addresses = MutableStateFlow<Map<String, String>>(emptyMap())
    val reachable: StateFlow<Map<String, String>> = addresses

    val supported get() = manager != null
    val allowed get() = context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            manager?.requestConnectionInfo(channel ?: return) { info ->
                val joined = info != null && info.groupFormed
                ownerAddress.value = if (joined && !info.isGroupOwner) info.groupOwnerAddress?.hostAddress else null
                if (!joined) addresses.value = emptyMap()
                hostingState.value = joined && info.isGroupOwner
            }
        }
    }

    init {
        if (manager != null) {
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    fun hostOf(fingerprint: String): String? = addresses.value[fingerprint]
    fun remember(fingerprint: String, host: String) = addresses.update { it + (fingerprint to host) }

    /** Rede criada pelo aparelho [fingerprint], aprendida no pareamento. */
    fun networkOf(fingerprint: String): DirectNetwork? =
        DirectNetwork.of(prefs.getString("name:$fingerprint", "").orEmpty(), prefs.getString("pass:$fingerprint", "").orEmpty())

    fun saveNetwork(fingerprint: String, network: DirectNetwork) = prefs.edit {
        putString("name:$fingerprint", network.name)
        putString("pass:$fingerprint", network.passphrase)
    }

    fun forget(fingerprint: String) = prefs.edit {
        remove("name:$fingerprint")
        remove("pass:$fingerprint")
    }

    /** Troca o nome e a senha da rede deste aparelho: quem os conhecia não entra mais. */
    fun changeNetwork() {
        stop()
        forget(OWN)
    }

    /** Liga a rede deste aparelho. Devolve null se o Android não deixar. Thread principal. */
    @SuppressLint("MissingPermission") // Conferida em allowed.
    suspend fun host(): DirectNetwork? {
        val manager = manager ?: return null
        val channel = channel ?: return null
        if (!allowed) return null
        val own = networkOf(OWN) ?: DirectNetwork.create().also { saveNetwork(OWN, it) }
        if (hostingState.value) return own
        leave()
        if (!run { manager.createGroup(channel, config(own), it) }) return null
        hostingState.value = true
        return own
    }

    /** Desliga a rede própria ou sai da rede do outro. Thread principal. */
    fun stop() {
        val channel = channel ?: return
        manager?.removeGroup(channel, null)
        hostingState.value = false
        ownerAddress.value = null
        addresses.value = emptyMap()
    }

    /** Entra na rede de outro aparelho e devolve o endereço dele. Thread principal. */
    @SuppressLint("MissingPermission")
    suspend fun join(network: DirectNetwork): String? {
        val manager = manager ?: return null
        val channel = channel ?: return null
        if (!allowed) return null
        leave()
        if (!run { manager.connect(channel, config(network), it) }) return null
        return withTimeoutOrNull(JOIN_MS) { ownerAddress.filterNotNull().first() }
            .also { if (it == null) manager.cancelConnect(channel, null) }
    }

    private suspend fun leave() {
        val manager = manager ?: return
        val channel = channel ?: return
        run { manager.removeGroup(channel, it) }
        ownerAddress.value = null
        hostingState.value = false
    }

    private fun config(network: DirectNetwork) =
        WifiP2pConfig.Builder().setNetworkName(network.name).setPassphrase(network.passphrase).build()

    private suspend fun run(action: (WifiP2pManager.ActionListener) -> Unit): Boolean {
        val answer = CompletableDeferred<Boolean>()
        return try {
            action(object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    answer.complete(true)
                }

                override fun onFailure(reason: Int) {
                    answer.complete(false)
                }
            })
            withTimeoutOrNull(5_000) { answer.await() } ?: false
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        const val OWN = "own"
        const val JOIN_MS = 25_000L
    }
}
