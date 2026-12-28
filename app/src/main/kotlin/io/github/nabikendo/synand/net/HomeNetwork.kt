package io.github.nabikendo.synand.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.HomeItem
import synand.core.HomeKind
import synand.core.homeName
import synand.core.isLocalAddress
import synand.core.mergeHome
import java.net.Inet4Address

/** Roteador, impressora, TV e outros aparelhos que se anunciam na rede de casa. Só lê os anúncios. Thread principal. */
class HomeNetwork(private val context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val found = mutableMapOf<String, HomeItem>()
    private val state = MutableStateFlow<List<HomeItem>>(emptyList())
    val items: StateFlow<List<HomeItem>> = state
    private val searches = mutableListOf<NsdManager.DiscoveryListener>()

    /** O Android só responde um endereço por vez. */
    private val waiting = ArrayDeque<Pair<String, NsdServiceInfo>>()
    private var resolving = false

    /** O app e o protetor de tela podem procurar ao mesmo tempo. */
    private var users = 0

    fun start() {
        if (users++ > 0) return
        found.clear()
        router()?.let { found["roteador"] = HomeItem(HomeKind.ROUTER, "", it) }
        publish()
        for (kind in HomeKind.entries) kind.services.forEach { search(kind, it) }
    }

    fun stop() {
        if (users == 0 || --users > 0) return
        searches.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        searches.clear()
        waiting.clear()
    }

    private fun search(kind: HomeKind, type: String) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                if (this !in searches) return
                val key = "$type/${info.serviceName}"
                found[key] = HomeItem(kind, homeName(info.serviceName))
                publish()
                waiting += key to info
                resolveNext()
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                found.remove("$type/${info.serviceName}")
                publish()
            }

            override fun onStartDiscoveryFailed(type: String, error: Int) {
                main.post { searches.remove(this) }
            }

            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
        }
        searches += listener
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, null, context.mainExecutor, listener) }
            .onFailure { searches.remove(listener) }
    }

    @Suppress("DEPRECATION") // O substituto só existe a partir do Android 14 e acompanha mudanças, que aqui não interessam.
    private fun resolveNext() {
        if (resolving) return
        val (key, info) = waiting.removeFirstOrNull() ?: return
        resolving = true
        fun next() {
            resolving = false
            resolveNext()
        }
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    main.post {
                        val host = (resolved.host as? Inet4Address)?.hostAddress
                        if (host != null) found[key]?.let { found[key] = it.copy(host = host) }
                        publish()
                        next()
                    }
                }

                override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                    main.postDelayed(::next, 300)
                }
            })
        }.onFailure { resolving = false }
    }

    private fun publish() {
        state.value = mergeHome(found.values.toList())
    }

    private fun router(): String? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = wifiNetwork(context) ?: manager.activeNetwork ?: return null
        return manager.getLinkProperties(network)?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?.takeIf(::isLocalAddress)
    }
}
