package io.github.nabikendo.synand.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.Endpoint
import java.net.Inet4Address

/**
 * Encontra os aparelhos no Wi-Fi mesmo quando o roteador muda os endereços. O anúncio leva só um pedaço
 * da impressão digital; quem garante a identidade é a conexão criptografada.
 */
class Discovery(context: Context, fingerprint: String) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val executor = context.mainExecutor
    private val ownName = serviceName(fingerprint)
    private val found = MutableStateFlow<Map<String, Endpoint>>(emptyMap())
    private val watchers = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private var search: NsdManager.DiscoveryListener? = null
    private var searchers = 0

    /** Endereços visíveis agora, por nome de serviço. Só é atualizado durante a busca. */
    val visible: StateFlow<Map<String, Endpoint>> = found

    fun endpointOf(fingerprint: String): Endpoint? = found.value[serviceName(fingerprint)]

    fun announce(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = ownName
            serviceType = TYPE
            this.port = port
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        })
    }

    /** Procura um aparelho por alguns segundos, para quando o último endereço conhecido não responde. Thread principal. */
    suspend fun search(fingerprint: String): Endpoint? {
        startSearch()
        return try {
            withTimeoutOrNull(SEARCH_MS) { found.mapNotNull { it[serviceName(fingerprint)] }.first() }
        } finally {
            stopSearch()
        }
    }

    /** Chamar na thread principal, assim como [stopSearch]. Cada início precisa do seu fim. */
    fun startSearch() {
        searchers++
        if (search != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName != ownName && search === this) watch(info)
            }

            override fun onServiceLost(info: NsdServiceInfo) = unwatch(info.serviceName)
            override fun onStartDiscoveryFailed(type: String, error: Int) {
                if (search === this) search = null
            }

            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
        }
        search = listener
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, null, executor, listener)
    }

    fun stopSearch() {
        if (--searchers > 0) return
        search?.let(nsd::stopServiceDiscovery)
        search = null
        watchers.keys.toList().forEach(::unwatch)
    }

    private fun watch(info: NsdServiceInfo) {
        val name = info.serviceName
        if (name in watchers) return
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(info: NsdServiceInfo) {
                val address = info.hostAddresses.firstOrNull { it is Inet4Address } ?: return
                found.update { it + (name to Endpoint(address.hostAddress.orEmpty(), info.port)) }
            }

            override fun onServiceLost() = found.update { it - name }
            override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
                watchers.remove(name)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        watchers[name] = callback
        nsd.registerServiceInfoCallback(info, executor, callback)
    }

    private fun unwatch(name: String) {
        watchers.remove(name)?.let(nsd::unregisterServiceInfoCallback)
        found.update { it - name }
    }

    companion object {
        private const val TYPE = "_synand._tcp"
        private const val SEARCH_MS = 4_000L
        fun serviceName(fingerprint: String) = "synand-" + fingerprint.take(12)
    }
}
