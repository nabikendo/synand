package io.github.nabikendo.synand.net

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import synand.core.Endpoint
import synand.core.TransferInput
import synand.core.TransferOutput
import synand.core.Tunnel
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Ligação por cabo USB entre dois aparelhos, sem depuração. Usa o modo acessório do Android: quem comanda o cabo
 * pede ao outro para virar "acessório" do Synand, e os dois ganham um canal de dados. Por ele passa a mesma
 * conexão criptografada do Wi-Fi (ver [Tunnel]), nos dois sentidos.
 */
class Cable(private val context: Context, private val ownName: () -> String, private val serverPort: () -> Int) {
    sealed interface State {
        data object None : State

        /** Há um aparelho no cabo; falta a pessoa pedir para ligar. */
        data class Plugged(val name: String) : State
        data object Connecting : State

        /** [serviceName] identifica o aparelho pareado, como na busca do Wi-Fi. */
        data class Connected(val serviceName: String, val endpoint: Endpoint) : State
        data object Failed : State
    }

    private val usb: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val scope = CoroutineScope(Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val status = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = status
    private var tunnel: Tunnel? = null

    /** A pessoa pediu para ligar: quando o outro aparelho voltar como acessório, continua sozinho. */
    private var wanted = false
    private var asked: String? = null
    private var opening = false

    /** Quando pediu para o aparelho virar acessório. Por um instante, ele ainda aparece do jeito antigo. */
    private var switchedAtMs = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED, UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    // Se o canal estava aberto, a leitura dele acusa o cabo solto e encerra sozinha.
                    main.postDelayed(::refresh, 300)
                }
                ACTION_PERMISSION -> {
                    if (!intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) wanted = false
                    refresh()
                }
                else -> refresh()
            }
        }
    }

    init {
        if (usb != null) {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
                addAction(ACTION_PERMISSION)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    /** Por onde chegar a [fingerprint] pelo cabo, se é ele que está na outra ponta. */
    fun endpointOf(fingerprint: String): Endpoint? =
        (status.value as? State.Connected)?.takeIf { it.serviceName == Discovery.serviceName(fingerprint) }?.endpoint

    /** Endereço de quem estiver na outra ponta, para parear pelo cabo. */
    val endpoint: Endpoint? get() = (status.value as? State.Connected)?.endpoint

    /** Botão "Ligar pelo cabo". Thread principal. */
    fun connect() {
        wanted = true
        asked = null
        refresh()
    }

    /** Desiste e solta o cabo. Thread principal. */
    fun disconnect() {
        wanted = false
        drop()
        refresh()
    }

    /** Confere o que há no cabo e dá o próximo passo. Thread principal. */
    fun refresh() {
        val usb = usb ?: return
        if (tunnel != null || opening) return
        val accessory = runCatching { usb.accessoryList?.firstOrNull(::isSynand) }.getOrNull()
        if (accessory != null) {
            // Este é o lado que virou acessório. O Android já deu a permissão ao abrir o app pelo cabo.
            if (usb.hasPermission(accessory)) openAccessory(usb, accessory) else if (ask("acessorio")) usb.requestPermission(accessory, permission())
            return
        }
        val device = usb.deviceList.values.firstOrNull(::mayBePhone)
        when {
            device == null -> if (status.value !is State.Connecting) {
                wanted = false
                status.value = State.None
            }
            !wanted -> if (status.value !is State.Failed) status.value = State.Plugged(device.productName.orEmpty())
            !usb.hasPermission(device) -> {
                status.value = State.Plugged(device.productName.orEmpty())
                if (ask(device.deviceName)) usb.requestPermission(device, permission())
            }
            !isAccessoryMode(device) && SystemClock.elapsedRealtime() - switchedAtMs < SWITCH_MS -> Unit
            else -> openDevice(usb, device)
        }
    }

    /** Uma pergunta por aparelho: recusar não pode virar um pedido sem fim. */
    private fun ask(what: String): Boolean {
        if (asked == what) return false
        asked = what
        return true
    }

    private fun permission(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName),
        // O Android escreve a resposta dentro deste aviso.
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openDevice(usb: UsbManager, device: UsbDevice) {
        status.value = State.Connecting
        opening = true
        scope.launch {
            try {
                val connection = usb.openDevice(device) ?: throw IOException("O Android não abriu o cabo")
                if (isAccessoryMode(device)) {
                    val (input, output) = deviceStreams(connection, device)
                    main.post {
                        opening = false
                        start(input, output, initiator = true)
                    }
                } else {
                    try {
                        becomeAccessory(connection)
                    } finally {
                        connection.close()
                    }
                    main.post {
                        opening = false
                        switchedAtMs = SystemClock.elapsedRealtime()
                        // Ele some e volta como acessório; se voltou depressa, o aviso já passou.
                        main.postDelayed(::refresh, SWITCH_MS)
                        // A volta pede outra permissão, e a pessoa precisa de tempo para ler.
                        main.postDelayed({ if (status.value is State.Connecting && tunnel == null && !opening) fail(null) }, 15_000)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    opening = false
                    fail(e)
                }
            }
        }
    }

    /** Sequência padrão do Android Open Accessory: versão, apresentação e início. */
    private fun becomeAccessory(connection: UsbDeviceConnection) {
        val version = ByteArray(2)
        val read = connection.controlTransfer(UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_VENDOR, 51, 0, 0, version, 2, 1_000)
        if (read != 2 || (version[0].toInt() == 0 && version[1].toInt() == 0)) throw IOException("O aparelho do cabo não aceita o modo acessório")
        val texts = listOf(MANUFACTURER, MODEL, "Tela de um aparelho no outro", "1.0", "https://github.com/nabikendo/synand/releases/latest", "synand")
        texts.forEachIndexed { index, text ->
            val bytes = (text + "\u0000").toByteArray()
            if (connection.controlTransfer(UsbConstants.USB_TYPE_VENDOR, 52, 0, index, bytes, bytes.size, 1_000) < 0) {
                throw IOException("O aparelho do cabo recusou a apresentação")
            }
        }
        if (connection.controlTransfer(UsbConstants.USB_TYPE_VENDOR, 53, 0, 0, null, 0, 1_000) < 0) throw IOException("O modo acessório não começou")
    }

    private fun deviceStreams(connection: UsbDeviceConnection, device: UsbDevice): Pair<TransferInput, TransferOutput> {
        val port = device.getInterface(0)
        if (!connection.claimInterface(port, true)) throw IOException("O canal do cabo está ocupado")
        var reading: UsbEndpoint? = null
        var writing: UsbEndpoint? = null
        for (index in 0 until port.endpointCount) {
            val endpoint = port.getEndpoint(index)
            if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (endpoint.direction == UsbConstants.USB_DIR_IN) reading = endpoint else writing = endpoint
        }
        if (reading == null || writing == null) throw IOException("O canal do cabo não tem os dois sentidos")
        val request = UsbRequest()
        if (!request.initialize(connection, reading)) throw IOException("Não deu para ler do cabo")
        val transfer = ByteBuffer.allocateDirect(TRANSFER_BYTES)
        val input = TransferInput(
            { target ->
                transfer.clear()
                // Uma leitura pendente que pode ser cancelada: com bulkTransfer, soltar o cabo deixaria a thread presa.
                if (!request.queue(transfer) || connection.requestWait() == null) throw IOException("O cabo foi solto")
                transfer.flip()
                val size = transfer.remaining()
                transfer.get(target, 0, size)
                size
            },
            onClose = {
                request.cancel()
                connection.close()
            },
        )
        val output = TransferOutput({ bytes, offset, length ->
            var sent = 0
            while (sent < length) {
                val count = connection.bulkTransfer(writing, bytes, offset + sent, length - sent, WRITE_TIMEOUT_MS)
                if (count <= 0) throw IOException("O cabo parou de aceitar dados")
                sent += count
            }
        })
        return input to output
    }

    private fun openAccessory(usb: UsbManager, accessory: UsbAccessory) {
        val file = runCatching { usb.openAccessory(accessory) }.getOrNull() ?: return fail(null)
        status.value = State.Connecting
        val source = FileInputStream(file.fileDescriptor)
        val target = FileOutputStream(file.fileDescriptor)
        start(
            TransferInput({ source.read(it) }, onClose = { file.close() }),
            TransferOutput({ bytes, offset, length -> target.write(bytes, offset, length) }),
            initiator = false,
        )
    }

    private fun start(input: TransferInput, output: TransferOutput, initiator: Boolean) {
        lateinit var opened: Tunnel
        opened = Tunnel(
            input, output, initiator, ownName(), serverPort,
            onReady = { name -> main.post { if (tunnel === opened) status.value = State.Connected(name, Endpoint("127.0.0.1", opened.port)) } },
            onClosed = {
                main.post {
                    if (tunnel === opened) {
                        tunnel = null
                        status.value = State.None
                        // O outro app pode ter reiniciado com o cabo ainda ligado.
                        main.postDelayed(::refresh, 1_000)
                    }
                }
            },
        )
        tunnel = opened
        opened.start()
    }

    private fun drop() {
        val open = tunnel
        tunnel = null
        status.value = State.None
        open?.close()
    }

    private fun fail(cause: Exception?) {
        Log.w("Synand", "Cabo não ligou", cause)
        wanted = false
        status.value = State.Failed
    }

    private fun isSynand(accessory: UsbAccessory) = accessory.manufacturer == MANUFACTURER && accessory.model == MODEL

    private fun isAccessoryMode(device: UsbDevice) = device.vendorId == 0x18D1 && device.productId in 0x2D00..0x2D01

    /** Pendrive, teclado, fone e hub não são celulares: não adianta oferecer. */
    private fun mayBePhone(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_HUB) return false
        return (0 until device.interfaceCount).none { device.getInterface(it).interfaceClass in OTHER_CLASSES }
    }

    private companion object {
        const val ACTION_PERMISSION = "io.github.nabikendo.synand.USB_PERMISSION"
        const val MANUFACTURER = "Synand"
        const val MODEL = "Synand"
        const val SWITCH_MS = 3_000L
        const val TRANSFER_BYTES = 16 * 1024

        /** Mais que uma pausa normal do outro lado; menos que o limite de silêncio da conexão. */
        const val WRITE_TIMEOUT_MS = 5_000
        val OTHER_CLASSES = setOf(
            UsbConstants.USB_CLASS_HID, UsbConstants.USB_CLASS_AUDIO, UsbConstants.USB_CLASS_VIDEO,
            UsbConstants.USB_CLASS_MASS_STORAGE, UsbConstants.USB_CLASS_PRINTER, UsbConstants.USB_CLASS_HUB,
        )
    }
}
