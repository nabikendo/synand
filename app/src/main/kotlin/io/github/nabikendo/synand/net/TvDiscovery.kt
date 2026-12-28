package io.github.nabikendo.synand.net

import android.content.Context
import android.net.wifi.WifiManager
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.DetectedTv
import synand.core.Ssdp
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * TVs sem Synand (Samsung, LG e outras) achadas por SSDP na rede local. Só descoberta e
 * Wake-on-LAN quando o endereço é conhecido: controlar essas TVs não é possível por aqui.
 */
class TvDiscovery(private val context: Context) {
    private val prefs = context.getSharedPreferences("tvs", Context.MODE_PRIVATE)
    private val foundState = MutableStateFlow<List<DetectedTv>>(emptyList())
    val found: StateFlow<List<DetectedTv>> = foundState
    private val scope = CoroutineScope(Dispatchers.IO)
    @Volatile
    private var searching = false

    fun search() {
        if (searching) return
        searching = true
        scope.launch {
            try {
                val tvs = discover()
                foundState.value = tvs.map { tv ->
                    val manualMac = prefs.getString("mac:${tv.host}", "").orEmpty()
                    if (tv.mac.isBlank() && manualMac.isNotBlank()) tv.copy(mac = manualMac) else tv
                }
            } catch (_: Exception) {
                // Rede sem multicast: a lista fica como está.
            } finally {
                searching = false
            }
        }
    }

    fun setManualMac(host: String, mac: String) {
        prefs.edit { putString("mac:$host", mac.uppercase()) }
        foundState.value = foundState.value.map { if (it.host == host) it.copy(mac = mac.uppercase()) else it }
    }

    suspend fun wake(tv: DetectedTv): Boolean = withContext(Dispatchers.IO) {
        val packet = Ssdp.wakePacket(tv.mac) ?: return@withContext false
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (port in listOf(9, 7)) {
                    socket.send(
                        DatagramPacket(packet, packet.size, InetAddress.getByName("255.255.255.255"), port),
                    )
                    socket.send(
                        DatagramPacket(packet, packet.size, InetAddress.getByName(tv.host), port),
                    )
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun discover(): List<DetectedTv> = withContext(Dispatchers.IO) {
        val wifi = context.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("synand-ssdp").apply {
            setReferenceCounted(false)
            acquire()
        }
        try {
            val found = linkedMapOf<String, DetectedTv>()
            DatagramSocket().use { socket ->
                socket.soTimeout = 2_500
                socket.broadcast = true
                val target = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    socket.send(DatagramPacket(Ssdp.SEARCH, Ssdp.SEARCH.size, target, 1900))
                }
                val buffer = ByteArray(4096)
                while (true) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break
                    }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val host = packet.address.hostAddress.orEmpty()
                    val tv = Ssdp.parseResponse(text, host) ?: continue
                    found[host] = tv
                }
            }
            found.values.map { tv -> describe(tv) }
        } finally {
            runCatching { lock.release() }
        }
    }

    /**
     * TVs só oferecem a descrição em HTTP, que o Android bloqueia nos apps. Em vez de liberar HTTP para o app
     * inteiro, faz este único pedido direto à TV da rede local, com limite de tamanho e de tempo.
     */
    private fun fetch(host: String, port: Int, path: String): String = wifiSocket(context).use { socket ->
        socket.connect(InetSocketAddress(host, port), 2_000)
        socket.soTimeout = 2_000
        socket.getOutputStream().write("GET $path HTTP/1.0\r\nHost: $host:$port\r\nConnection: close\r\n\r\n".toByteArray())
        val deadline = System.currentTimeMillis() + 4_000
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        val input = socket.getInputStream()
        while (out.size() < 128 * 1024 && System.currentTimeMillis() < deadline) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }

    private fun describe(tv: DetectedTv): DetectedTv = try {
        val target = Ssdp.descriptionTarget(tv)
        if (target == null) tv else Ssdp.parseDescription(fetch(tv.host, target.first, target.second), tv)
    } catch (_: Exception) {
        tv
    }
}
