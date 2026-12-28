package io.github.nabikendo.synand.net

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.BLUETOOTH_HOST
import synand.core.Endpoint
import synand.core.Tunnel
import java.io.IOException
import java.net.InetAddress
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Plano B quando o Wi-Fi cai: a conexão criptografada de sempre passa pelo Bluetooth, só para comandos e texto. Os dois
 * aparelhos precisam estar pareados também no Bluetooth do Android, e com a opção ligada.
 */
@SuppressLint("MissingPermission") // Toda entrada confere [allowed] antes.
class BluetoothBridge(
    private val context: Context,
    private val enabled: StateFlow<Boolean>,
    private val ownName: () -> String,
    private val serverPort: () -> Int,
) {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val known = context.getSharedPreferences("bluetooth", Context.MODE_PRIVATE)
    private val opening = Mutex()
    private var server: BluetoothServerSocket? = null

    /** Ligação aberta por este aparelho, com o nome de quem está na outra ponta. */
    @Volatile
    private var current: Pair<String, Tunnel>? = null

    val supported: Boolean get() = adapter != null

    /** O Android deixa o Synand usar o Bluetooth. */
    val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    val ready: Boolean get() = enabled.value && allowed && adapter?.isEnabled == true

    init {
        if (adapter != null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refresh()
            }
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
            )
        }
    }

    /** Começa ou para de aceitar ligações, conforme a opção e o Bluetooth do aparelho. */
    @Synchronized
    fun refresh() {
        if (!ready) {
            server?.let { runCatching { it.close() } }
            server = null
            release()
            return
        }
        if (server != null) return
        val opened = try {
            adapter!!.listenUsingRfcommWithServiceRecord("Synand", SERVICE)
        } catch (e: Exception) {
            Log.w(TAG, "O Bluetooth não abriu", e)
            return
        }
        server = opened
        thread(name = "synand-bluetooth", isDaemon = true) {
            try {
                while (true) {
                    val socket = opened.accept()
                    tunnel(socket, initiator = false, onReady = {}, onClosed = {}).start()
                }
            } catch (_: IOException) {
                // Fechado aqui, ou o Bluetooth foi desligado: refresh() abre de novo quando ele voltar.
                synchronized(this) { if (server === opened) server = null }
            }
        }
    }

    /** Liga com o aparelho [fingerprint] e devolve por onde falar com ele, ou null se não o achou por perto. */
    suspend fun open(fingerprint: String): Endpoint? {
        if (!ready) return null
        val wanted = Discovery.serviceName(fingerprint)
        return opening.withLock {
            withContext(Dispatchers.IO) {
                current?.let { (name, tunnel) -> if (name == wanted) return@withContext tunnel.endpoint else release() }
                // O Android não diz qual aparelho pareado é qual no Synand: na primeira vez, pergunta a cada um.
                val last = known.getString(wanted, null)
                candidates().sortedByDescending { it.address == last }.firstNotNullOfOrNull { device ->
                    connect(device, wanted)?.also {
                        known.edit { putString(wanted, device.address) }
                    }
                }
            }
        }
    }

    /** Solta o rádio quando não há mais o que mandar. */
    fun release() {
        val open = current
        current = null
        open?.second?.close()
    }

    fun forget() = known.edit { clear() }

    private fun candidates(): List<BluetoothDevice> = runCatching { adapter?.bondedDevices }.getOrNull().orEmpty().filter {
        when (it.bluetoothClass?.majorDeviceClass) {
            // Fone, relógio, controle e impressora não têm o Synand.
            BluetoothClass.Device.Major.WEARABLE, BluetoothClass.Device.Major.PERIPHERAL, BluetoothClass.Device.Major.IMAGING,
            BluetoothClass.Device.Major.HEALTH, BluetoothClass.Device.Major.TOY,
            -> false
            BluetoothClass.Device.Major.AUDIO_VIDEO -> it.bluetoothClass.deviceClass in SCREENS
            else -> true
        }
    }

    private suspend fun connect(device: BluetoothDevice, wanted: String): Endpoint? {
        val socket = try {
            device.createRfcommSocketToServiceRecord(SERVICE).apply { connect() }
        } catch (_: IOException) {
            return null
        }
        val name = CompletableDeferred<String?>()
        lateinit var opened: Tunnel
        opened = tunnel(
            socket, initiator = true, onReady = name::complete,
            onClosed = {
                name.complete(null)
                if (current?.second === opened) current = null
            },
        )
        opened.start()
        if (withTimeoutOrNull(6_000) { name.await() } != wanted) {
            opened.close()
            return null
        }
        current = wanted to opened
        return opened.endpoint
    }

    private fun tunnel(socket: BluetoothSocket, initiator: Boolean, onReady: (String) -> Unit, onClosed: () -> Unit) = Tunnel(
        socket.inputStream, socket.outputStream, initiator, ownName(), serverPort, onReady,
        onClosed = {
            runCatching { socket.close() }
            onClosed()
        },
        loopback = InetAddress.getByName(BLUETOOTH_HOST),
    )

    private val Tunnel.endpoint get() = Endpoint(BLUETOOTH_HOST, port)

    private companion object {
        const val TAG = "Synand"
        val SERVICE: UUID = UUID.fromString("7c1f0a52-5d3e-4b0e-9a57-73796e616e64")
        val SCREENS = setOf(
            BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR,
        )
    }
}
