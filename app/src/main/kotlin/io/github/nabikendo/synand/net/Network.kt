package io.github.nabikendo.synand.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import synand.core.Endpoint
import synand.core.Route
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket

/** Endereços deste aparelho na rede local, inclusive quando ele próprio é o roteador (ponto de acesso). */
fun localAddresses(): List<String> =
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("swlan") || it.name.startsWith("ap") }
        .flatMap { it.inetAddresses.asSequence() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
        .take(4)
        .toList()

/** Abre a conexão pelo caminho de [endpoint]. Cabo e Wi-Fi Direct não passam pela rede Wi-Fi de casa. */
fun socketFor(context: Context, endpoint: Endpoint): Socket =
    if (endpoint.route == Route.WIFI) wifiSocket(context) else Socket()

/** Força a conexão pelo Wi-Fi, para não se perder numa VPN ou nos dados móveis. */
fun wifiSocket(context: Context): Socket {
    val socket = Socket()
    try {
        wifiNetwork(context)?.bindSocket(socket)
    } catch (_: IOException) {
        // O Wi-Fi acabou de cair; a tentativa de conexão vai mostrar o erro certo.
    }
    return socket
}

@Suppress("DEPRECATION") // allNetworks é a única forma síncrona de achar o Wi-Fi quando ele não é a rede padrão.
internal fun wifiNetwork(context: Context): Network? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.allNetworks.firstOrNull {
        val capabilities = manager.getNetworkCapabilities(it) ?: return@firstOrNull false
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }
}
