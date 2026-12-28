package io.github.nabikendo.synand.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.Endpoint
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Encontra os aparelhos no Wi-Fi mesmo quando o roteador muda os endereços. O anúncio leva só um pedaço
 * da impressão digital; quem garante a identidade é a conexão criptografada.
 */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val executor = context.mainExecutor
    private val main = Handler(Looper.getMainLooper())
    private var ownName = ""
    private var announcement: NsdManager.RegistrationListener? = null
    private val found = MutableStateFlow<Map<String, Endpoint>>(emptyMap())
    private val watchers = mutableMapOf<String, Watch>()
    private var search: NsdManager.DiscoveryListener? = null
    private var searchers = 0

    /** Endereços visíveis agora, por nome de serviço. Só é atualizado durante a busca. */
    val visible: StateFlow<Map<String, Endpoint>> = found

    fun endpointOf(fingerprint: String): Endpoint? = found.value[serviceName(fingerprint)]

    /** Anuncia este aparelho. Chamar de novo troca o anúncio, quando a identidade muda. */
    fun announce(port: Int, fingerprint: String) {
        announcement?.let { runCatching { nsd.unregisterService(it) } }
        ownName = serviceName(fingerprint)
        val info = NsdServiceInfo().apply {
            serviceName = ownName
            serviceType = TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        announcement = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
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

    /** Acompanhamento do endereço de um aparelho. */
    private fun interface Watch {
        fun stop()
    }

    private fun watch(info: NsdServiceInfo) {
        val name = info.serviceName
        if (name in watchers) return
        if (Build.VERSION.SDK_INT >= 34) follow(name, info) else resolveOnce(name, info)
    }

    @RequiresApi(34)
    private fun follow(name: String, info: NsdServiceInfo) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(info: NsdServiceInfo) = publish(name, info.hostAddresses, info.port)
            override fun onServiceLost() = found.update { it - name }
            override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
                watchers.remove(name)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        watchers[name] = Watch { nsd.unregisterServiceInfoCallback(callback) }
        nsd.registerServiceInfoCallback(info, executor, callback)
    }

    /**
     * O Android 13 só sabe perguntar o endereço uma vez, e recusa perguntas ao mesmo tempo: aí tenta de novo.
     * Se o endereço mudar, o aparelho some e volta na busca, e a pergunta se repete.
     */
    @Suppress("DEPRECATION")
    private fun resolveOnce(name: String, info: NsdServiceInfo, triesLeft: Int = 5) {
        var stopped = false
        val watch = Watch { stopped = true }
        watchers[name] = watch
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) = executor.execute {
                if (!stopped) publish(name, listOfNotNull(resolved.host), resolved.port)
            }

            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                main.postDelayed({
                    if (stopped) return@postDelayed
                    watchers.remove(name, watch)
                    if (triesLeft > 0) resolveOnce(name, info, triesLeft - 1)
                }, 500)
            }
        })
    }

    private fun publish(name: String, addresses: List<InetAddress>, port: Int) {
        val address = addresses.firstOrNull { it is Inet4Address } ?: return
        found.update { it + (name to Endpoint(address.hostAddress.orEmpty(), port)) }
    }

    private fun unwatch(name: String) {
        watchers.remove(name)?.stop()
        found.update { it - name }
    }

    companion object {
        private const val TYPE = "_synand._tcp"
        private const val SEARCH_MS = 4_000L
        fun serviceName(fingerprint: String) = "synand-" + fingerprint.take(12)
    }
}
