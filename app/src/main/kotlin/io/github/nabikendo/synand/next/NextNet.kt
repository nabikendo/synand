package io.github.nabikendo.synand.next

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.nabikendo.synand.host.launchIntent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.ClipboardDecision
import synand.core.Endpoint
import synand.core.Message
import synand.core.PairingCode
import synand.core.clipboardDecision
import synand.core.clipboardHash
import synand.core.safeFileName
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Rede e troca entre aparelhos da versão nova: NFC (113), velocidade (22), VPN/Tailscale
 * (8), multi-espectador (33), gaveta da casa (90), scanner em lote (82), área de
 * transferência automática (79) e copiar imagem (164).
 *
 * Kinds de [Message.Feature] tratados em [NextNet.handle]:
 * - "speed" a=1 bloco (responde a=2 com os mesmos dados), a=6 ping (responde a=7),
 *   a=3 bloco de medição em massa, a=4 fim (responde a=5 com bytes e tempo).
 * - "vpn-info" responde o estado da VPN/Tailscale deste aparelho.
 * - "drawer-list" / "drawer-add" (text=nome, data=bytes) / "drawer-remove" (a=id).
 * - "scan-batch" a=1 página JPEG em data, a=2 fechar PDF (text=nome), a=0 limpar.
 * - "clip-auto" a=0 desliga a sincronização automática neste aparelho; a=1 é recusado:
 *   remoto nunca liga o opt-in, ligar só pelo interruptor local deste aparelho.
 *   "clip-text" text=texto copiado no outro aparelho (só cola com o opt-in local ligado).
 * - "clip-image" data=PNG/JPEG para colar na área de transferência daqui (idem: só com
 *   o opt-in local ligado, senão o remoto sobrescreveria a área de transferência).
 *
 * Permissões novas para o coordenador declarar: NFC (113) e
 * `<uses-feature android:name="android.hardware.nfc" android:required="false"/>`.
 * O resto usa o que já existe (INTERNET, ACCESS_NETWORK_STATE, FileProvider
 * `${applicationId}.fileprovider` com cache/drag e cache/scan já no manifesto).
 */
class NextNet(
    context: Context,
    /** Texto que chegou pela sincronização automática, já aplicado aqui. */
    private val onClipboardText: (String) -> Unit = {},
) {
    private val context = context.applicationContext
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val nfc = NfcSession(context)
    val speed = SpeedMeter()
    val spectators = SpectatorRegistry()
    val drawer = HomeDrawer(context)
    val scanner = BatchScanner(context)
    val clipboard = AutoClipboard(context) { text ->
        // Quem coordena decide para quais aparelhos pareados mandar; aqui só avisa.
        onClipboardText(text)
    }

    /** Devolve true se o kind era desta frente. Pode ser chamado de qualquer thread. */
    fun handle(feature: Message.Feature, reply: (Message) -> Unit): Boolean {
        when (feature.kind) {
            "speed" -> speed.onFeature(feature, reply)
            "vpn-info" -> {
                // Endereço da VPN só sai com o opt-in local de descoberta da casa.
                if (!NextPrefs.getBoolean(context, "home_discovery_opt_in", false)) {
                    reply(Message.Feature("vpn-result", 0, 0,
                        "Desligado aqui: ligue Descoberta da casa em Casa e continuidade neste aparelho."))
                } else {
                    val info = VpnInfo.detect(context)
                    reply(Message.Feature("vpn-result", if (info.active) 1 else 0, 1, info.describe()))
                }
            }
            "drawer-list" -> io.launch {
                val items = drawer.list()
                reply(
                    Message.Feature(
                        "drawer-result", items.size.toLong(), 1,
                        items.joinToString("\n") { "${it.id}|${it.name}|${it.size}|${it.mime}" }.take(7_000),
                    ),
                )
            }
            "drawer-add" -> io.launch {
                val saved = drawer.addBytes(feature.text.ifBlank { "arquivo" }, feature.data)
                reply(
                    Message.Feature(
                        "drawer-result", if (saved != null) 1 else 0, if (saved != null) 1 else 0,
                        saved?.let { "Guardado na gaveta: ${it.name}" }
                            ?: "Não deu para guardar (gaveta cheia ou arquivo grande vai pelo envio de arquivos normal).",
                    ),
                )
            }
            "drawer-part" -> io.launch {
                val ok = drawer.addPart(feature.text, feature.a, feature.b, feature.data)
                reply(
                    Message.Feature(
                        "drawer-result", feature.a, if (ok) 1 else 0,
                        if (ok) "Guardado na gaveta." else "A gaveta daqui está cheia.",
                    ),
                )
            }
            "drawer-get" -> io.launch {
                val part = drawer.read(feature.a, feature.b)
                reply(
                    if (part == null) Message.Feature("drawer-file-result", 0, 0, "Este arquivo não está mais na gaveta.")
                    else Message.Feature("drawer-file-result", part.second, 1, "", part.first),
                )
            }
            "drawer-remove" -> io.launch {
                val removed = drawer.remove(feature.a)
                reply(
                    Message.Feature(
                        "drawer-result", feature.a, if (removed) 1 else 0,
                        if (removed) "Removido da gaveta." else "Não deu para remover (só apago o que o Synand guardou).",
                    ),
                )
            }
            "scan-batch" -> io.launch {
                when (feature.a) {
                    0L -> {
                        scanner.clear()
                        reply(Message.Feature("scan-result", 0, 1, "Páginas descartadas."))
                    }
                    2L -> {
                        val pdf = runCatching { scanner.toPdf(feature.text.ifBlank { "digitalizacao.pdf" }) }
                        reply(
                            Message.Feature(
                                "scan-result", scanner.pageCount.toLong(),
                                if (pdf.isSuccess) 1 else 0,
                                pdf.getOrNull()?.absolutePath
                                    ?: "Não deu para fechar o PDF: ${pdf.exceptionOrNull()?.message}",
                            ),
                        )
                    }
                    else -> {
                        val ok = scanner.addJpeg(feature.data)
                        reply(
                            Message.Feature(
                                "scan-result", scanner.pageCount.toLong(), if (ok) 1 else 0,
                                if (ok) "Página ${scanner.pageCount} recebida." else "Página ilegível, grande demais ou lote cheio.",
                            ),
                        )
                    }
                }
            }
            "clip-auto" -> {
                // Remoto só pode desligar. Ligar é opt-in de quem está com o aparelho na
                // mão: nenhum pareado liga a sincronização daqui à distância.
                if (feature.a == 1L) {
                    reply(
                        Message.Feature(
                            "clip-auto-result", feature.a, 0,
                            "Não liguei: a sincronização automática só liga no interruptor deste aparelho.",
                        ),
                    )
                } else {
                    clipboard.setEnabled(false)
                    reply(
                        Message.Feature(
                            "clip-auto-result", feature.a, 1,
                            "Sincronização automática desligada neste aparelho.",
                        ),
                    )
                }
            }
            "clip-text" -> {
                val applied = clipboard.onRemoteText(feature.text)
                reply(
                    Message.Feature(
                        "clip-text-result", 0, if (applied) 1 else 0,
                        if (applied) "Texto copiado aqui." else "Ignorado (desligado, vazio ou repetido).",
                    ),
                )
            }
            "clip-image" -> {
                // Sem o opt-in local, imagem remota não sobrescreve a área de transferência.
                if (!clipboard.enabled) {
                    reply(
                        Message.Feature(
                            "clip-image-result", 0, 0,
                            "Ignorado: ligue a sincronização automática neste aparelho para receber imagem.",
                        ),
                    )
                } else io.launch {
                    val ok = ImageClipboard.copyBytes(context, feature.data)
                    reply(
                        Message.Feature(
                            "clip-image-result", 0, if (ok) 1 else 0,
                            if (ok) "Imagem na área de transferência." else "Imagem ilegível ou grande demais.",
                        ),
                    )
                }
            }
            else -> return false
        }
        return true
    }
}

// ---------------------------------------------------------------------- 113: NFC

/**
 * Sessão por NFC: encostar os aparelhos troca o mesmo conteúdo do QR Code de pareamento
 * (nome, endereços, porta, impressão digital e senha de uso único), sem procurar na lista.
 *
 * Limites honestos: o Android Beam morreu (removido no Android 14); o caminho atual é
 * leitura em primeiro plano (reader mode / foreground dispatch) de um aparelho e, no
 * outro, uma etiqueta NDEF — que pode ser uma tag física gravada aqui ou o modo de
 * emulação de cartão (HCE), que exige um serviço declarado no manifesto e não está
 * nesta frente. Na prática: um aparelho mostra "encoste aqui" com reader mode e o
 * outro encosta com a tag gravada, ou os dois leem a mesma tag da casa. A senha de uso
 * único continua valendo: encostar não pareia sem a confirmação de sempre.
 *
 * Manifesto (coordenador): permissão NFC, uses-feature nfc required=false e, para abrir
 * o app ao encostar numa tag, um intent-filter NDEF_DISCOVERED com o MIME abaixo.
 */
class NfcSession(private val context: Context) {
    private val adapter: NfcAdapter? get() = NfcAdapter.getDefaultAdapter(context)

    val available: Boolean get() = adapter != null
    val enabled: Boolean get() = adapter?.isEnabled == true

    /** Mensagem NDEF com o pareamento: registro MIME próprio + registro do app. */
    fun ndefMessage(code: PairingCode): NdefMessage = NdefMessage(
        arrayOf(
            NdefRecord.createMime(MIME_TYPE, code.toUri().toByteArray(Charsets.UTF_8)),
            NdefRecord.createApplicationRecord(context.packageName),
        ),
    )

    /** Lê o pareamento de uma intent NDEF_DISCOVERED/TAG_DISCOVERED, se houver. */
    fun parseIntent(intent: Intent): PairingCode? {
        @Suppress("DEPRECATION")
        val messages = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
            ?: return null
        return messages.filterIsInstance<NdefMessage>().firstNotNullOfOrNull { parseMessage(it) }
    }

    fun parseMessage(message: NdefMessage): PairingCode? =
        message.records.firstNotNullOfOrNull { record ->
            val text = runCatching { String(record.payload, Charsets.UTF_8) }.getOrNull()
            text?.let { PairingCode.parse(it.trim()) }
        }

    /**
     * Liga a leitura enquanto a tela estiver na frente. A leitura da tag roda em thread
     * de fundo; [onCode] e [onTag] chegam na thread principal (quem for gravar com
     * [writeTag] a partir de [onTag] precisa sair da principal de novo).
     * Chamar em onResume e [stopReading] em onPause.
     */
    fun startReading(
        activity: Activity,
        onCode: (PairingCode) -> Unit,
        onTag: (Tag) -> Unit = {},
    ): Boolean {
        val nfc = adapter ?: return false
        if (!nfc.isEnabled) return false
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        nfc.enableReaderMode(activity, { tag ->
            // Ler a tag é I/O (connect/leitura NDEF): fora da thread principal.
            // Só os avisos voltam para a tela.
            thread(name = "synand-nfc", isDaemon = true) {
                val code = readTag(tag)
                Handler(Looper.getMainLooper()).post {
                    onTag(tag)
                    code?.let(onCode)
                }
            }
        }, flags, null)
        return true
    }

    fun stopReading(activity: Activity) {
        runCatching { adapter?.disableReaderMode(activity) }
    }

    /** Alternativa clássica ao reader mode, para quem já tem a tela de pareamento. */
    fun enableForegroundDispatch(activity: Activity): Boolean {
        val nfc = adapter ?: return false
        val pending = PendingIntent.getActivity(
            activity, 0,
            Intent(activity, activity.javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_MUTABLE,
        )
        val filters = arrayOf(
            IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
                runCatching { addDataType(MIME_TYPE) }
            },
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
        )
        runCatching { nfc.enableForegroundDispatch(activity, pending, filters, null) }
        return true
    }

    fun disableForegroundDispatch(activity: Activity) {
        runCatching { adapter?.disableForegroundDispatch(activity) }
    }

    /** Lê o pareamento de uma tag já encostada. Chamar fora da thread principal. */
    fun readTag(tag: Tag): PairingCode? {
        val ndef = Ndef.get(tag) ?: return null
        return runCatching {
            ndef.connect()
            try {
                ndef.ndefMessage?.let { parseMessage(it) }
            } finally {
                runCatching { ndef.close() }
            }
        }.getOrNull()
    }

    /**
     * Grava o pareamento numa tag física (a "tag da casa" na geladeira, por exemplo).
     * Devolve o erro em pt-BR, ou null se gravou. Fora da thread principal.
     */
    fun writeTag(tag: Tag, code: PairingCode): String? {
        val message = ndefMessage(code)
        val size = message.toByteArray().size
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return runCatching {
                ndef.connect()
                try {
                    when {
                        !ndef.isWritable -> "Esta tag é só de leitura."
                        ndef.maxSize < size -> "Tag pequena demais ($size bytes necessários)."
                        else -> {
                            ndef.writeNdefMessage(message)
                            null
                        }
                    }
                } finally {
                    runCatching { ndef.close() }
                }
            }.getOrElse { "Não deu para gravar: ${it.message}" }
        }
        val formatable = NdefFormatable.get(tag)
            ?: return "Esta tag não aceita NDEF."
        return runCatching {
            formatable.connect()
            try {
                formatable.format(message)
                null
            } finally {
                runCatching { formatable.close() }
            }
        }.getOrElse { "Não deu para formatar a tag: ${it.message}" }
    }

    /** Abre os ajustes de NFC quando ele está desligado. */
    fun openSettings(): Boolean = runCatching {
        context.startActivity(
            Intent("android.settings.NFC_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    companion object {
        const val MIME_TYPE = "application/vnd.synand.pair"
    }
}

// ---------------------------------------------------------------------- 22: velocidade

/**
 * Teste de velocidade entre os aparelhos pela própria conexão criptografada:
 * blocos de dados vão e voltam (ping-pong) e o tempo mede a vazão real do caminho,
 * incluindo criptografia. Blocos de até 512 KiB, bem abaixo do teto de 2 MiB do fio.
 */
class SpeedMeter {
    private val PINGS = 15

    data class Result(
        val latencyMs: Long,
        val roundTripMbps: Double,
        val bytesMoved: Long,
        val rounds: Int,
        /** Cada ida e volta medida, na ordem. */
        val pings: List<Long> = listOf(latencyMs),
    ) {
        fun describe(): String =
            "Latência ${latencyMs} ms · vazão ida e volta ${"%.1f".format(roundTripMbps)} Mb/s"
    }

    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Message.Feature>>()
    private val nextSeq = AtomicLong(System.currentTimeMillis())

    // Medição em massa (quem recebe conta).
    @Volatile private var bulkBytes = 0L
    @Volatile private var bulkStartedMs = 0L

    /** Trata um "speed" recebido; devolve true se era daqui. */
    fun onFeature(feature: Message.Feature, reply: (Message) -> Unit): Boolean {
        when (feature.a) {
            PHASE_BLOCK -> reply(Message.Feature("speed", PHASE_BLOCK_REPLY, feature.b, "", feature.data))
            PHASE_PING -> reply(Message.Feature("speed", PHASE_PONG, feature.b))
            PHASE_BULK -> {
                if (bulkStartedMs == 0L) bulkStartedMs = System.currentTimeMillis()
                bulkBytes += feature.data.size
            }
            PHASE_BULK_END -> {
                val elapsedMs = (System.currentTimeMillis() - bulkStartedMs).coerceAtLeast(1)
                val mbps = bulkBytes * 8.0 / (elapsedMs / 1000.0) / 1_000_000.0
                reply(
                    Message.Feature(
                        "speed", PHASE_BULK_RESULT, bulkBytes,
                        "Recebi ${bulkBytes / 1024} KiB em ${elapsedMs} ms (${"%.1f".format(mbps)} Mb/s).",
                    ),
                )
                bulkBytes = 0
                bulkStartedMs = 0
            }
            PHASE_BLOCK_REPLY, PHASE_PONG, PHASE_BULK_RESULT -> {
                waiting.remove(feature.b)?.complete(feature)
            }
            else -> return false
        }
        return true
    }

    /**
     * Mede latência e vazão com [send] mandando para o outro aparelho. As respostas
     * precisam voltar para [onFeature]. Devolve null se o outro lado não responder
     * (versão antiga sem Caps.NEXT, por exemplo).
     */
    suspend fun measure(
        send: (Message) -> Unit,
        chunkBytes: Int = 256 * 1024,
        rounds: Int = 8,
    ): Result? {
        val chunk = ByteArray(chunkBytes.coerceIn(1024, 512 * 1024)) { (it % 251).toByte() }

        val pings = List(PINGS) {
            val started = System.nanoTime()
            exchange(send, Message.Feature("speed", PHASE_PING, nextSeq.incrementAndGet())) ?: return null
            (System.nanoTime() - started) / 1_000_000
        }

        var moved = 0L
        val started = System.nanoTime()
        repeat(rounds) {
            val seq = nextSeq.incrementAndGet()
            val back = exchange(send, Message.Feature("speed", PHASE_BLOCK, seq, "", chunk))
                ?: return null
            moved += chunk.size + back.data.size
        }
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        val mbps = if (seconds > 0) moved * 8.0 / seconds / 1_000_000.0 else 0.0
        return Result(pings.sorted()[pings.size / 2], mbps, moved, rounds, pings)
    }

    private suspend fun exchange(
        send: (Message) -> Unit,
        feature: Message.Feature,
    ): Message.Feature? {
        val deferred = CompletableDeferred<Message.Feature>()
        waiting[feature.b] = deferred
        return try {
            send(feature)
            withTimeoutOrNull(15_000) { deferred.await() }
        } finally {
            waiting.remove(feature.b)
        }
    }

    companion object {
        const val PHASE_BLOCK = 1L
        const val PHASE_BLOCK_REPLY = 2L
        const val PHASE_BULK = 3L
        const val PHASE_BULK_END = 4L
        const val PHASE_BULK_RESULT = 5L
        const val PHASE_PING = 6L
        const val PHASE_PONG = 7L
    }
}

// ---------------------------------------------------------------------- 8: VPN / Tailscale

/**
 * VPN e Tailscale: o Synand não cria túnel nem liga a VPN de outro app (o Android só
 * deixa um app de VPN cuidar da própria). O que dá, e é o que importa: perceber que o
 * túnel está de pé, achar o endereço 100.x do Tailscale e orientar a conexão manual
 * por esse endereço, que funciona de qualquer rede como se fosse a de casa.
 */
class VpnInfo private constructor(
    val active: Boolean,
    val interfaceName: String?,
    val addresses: List<String>,
    /** Endereço na faixa 100.64.0.0/10, a assinatura do Tailscale. */
    val tailscaleAddress: String?,
) {
    val looksLikeTailscale: Boolean get() = tailscaleAddress != null

    fun describe(): String = when {
        !active -> "Nenhuma VPN ligada neste aparelho."
        looksLikeTailscale ->
            "Tailscale ligado neste aparelho: $tailscaleAddress. " +
                "Do outro aparelho, conecte manualmente por esse endereço."
        else -> "VPN ligada (${interfaceName ?: "túnel"}): ${addresses.joinToString(", ")}."
    }

    companion object {
        const val TAILSCALE_PACKAGE = "com.tailscale.ipn"

        fun detect(context: Context): VpnInfo {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION") // allNetworks é o caminho síncrono para achar a VPN.
            val vpnActive = manager.allNetworks.any { network ->
                manager.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            var tunnelName: String? = null
            val tunnelAddresses = mutableListOf<String>()
            runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && (it.name.startsWith("tun") || it.name.startsWith("ppp")) }
                    .forEach { iface ->
                        tunnelName = iface.name
                        iface.inetAddresses.toList().forEach { address ->
                            address.hostAddress?.substringBefore('%')?.let { tunnelAddresses += it }
                        }
                    }
            }
            val tailscale = tunnelAddresses.firstOrNull { isTailscaleAddress(it) }
            return VpnInfo(
                active = vpnActive || tunnelName != null,
                interfaceName = tunnelName,
                addresses = tunnelAddresses,
                tailscaleAddress = tailscale,
            )
        }

        /** 100.64.0.0/10: faixa que o Tailscale usa para os aparelhos da conta. */
        fun isTailscaleAddress(host: String): Boolean {
            val parts = host.split('.').map { it.toIntOrNull() }
            return parts.size == 4 && parts[0] == 100 && (parts[1] ?: -1) in 64..127
        }

        /** Valida um endereço digitado à mão (IP, 100.x do Tailscale ou nome .ts.net). */
        fun manualEndpoint(host: String, port: Int): Endpoint? {
            val clean = host.trim().removePrefix("http://").removePrefix("https://")
                .substringBefore('/').substringBefore(':')
            if (clean.isEmpty() || port !in 1..65535) return null
            val looksLikeIp = clean.split('.').let { parts ->
                parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
            }
            val looksLikeName = clean.matches(Regex("[A-Za-z0-9._-]{1,253}"))
            return if (looksLikeIp || looksLikeName) Endpoint(clean, port) else null
        }

        fun tailscaleInstalled(context: Context): Boolean =
            launchIntent(context, TAILSCALE_PACKAGE) != null

        /** Abre o Tailscale para a pessoa ligar o túnel; ou a loja, se não tiver. */
        fun openTailscale(context: Context): Boolean {
            val intent = launchIntent(context, TAILSCALE_PACKAGE)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$TAILSCALE_PACKAGE"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }

        const val GUIDANCE: String =
            "Para usar de fora de casa: instale o Tailscale nos dois aparelhos, entre com a " +
                "mesma conta, ligue o túnel nos dois e conecte pelo endereço 100.x que " +
                "aparece aqui. O Synand não liga a VPN por você — o Android não permite."
    }
}

// ---------------------------------------------------------------------- 33: multi-espectador

/**
 * Registro de quem está assistindo ao mesmo tempo. Hoje o HostController atende um
 * aparelho por vez; esta peça guarda a lista, limita a quantidade e distribui
 * mensagens para todos. Ligar o vídeo para vários é trabalho do coordenador
 * (o codificador precisa de um "T" para cada Link), mas o registro e a distribuição
 * de comandos/avisos já funcionam por aqui.
 */
class SpectatorRegistry(private val maxSpectators: Int = 8) {
    class Spectator(
        val fingerprint: String,
        val name: String,
        val send: (Message) -> Boolean,
        val joinedAtMs: Long = System.currentTimeMillis(),
    )

    private val spectators = ConcurrentHashMap<String, Spectator>()
    private val state = MutableStateFlow<List<Spectator>>(emptyList())
    val all: StateFlow<List<Spectator>> = state

    /** Devolve false se já está cheio (e quem chamou avisa o aparelho). */
    fun register(fingerprint: String, name: String, send: (Message) -> Boolean): Boolean {
        if (!spectators.containsKey(fingerprint) && spectators.size >= maxSpectators) return false
        spectators[fingerprint] = Spectator(fingerprint, name, send)
        publish()
        return true
    }

    fun unregister(fingerprint: String) {
        spectators.remove(fingerprint)
        publish()
    }

    fun clear() {
        spectators.clear()
        publish()
    }

    val count: Int get() = spectators.size

    /** Manda para todos (menos [exceptFingerprint]); devolve quantos receberam. */
    fun broadcast(message: Message, exceptFingerprint: String? = null): Int {
        var delivered = 0
        for (spectator in spectators.values) {
            if (spectator.fingerprint == exceptFingerprint) continue
            if (runCatching { spectator.send(message) }.getOrDefault(false)) {
                delivered++
            } else {
                // Link morto sai da lista na hora, sem esperar o fechamento formal.
                spectators.remove(spectator.fingerprint)
            }
        }
        publish()
        return delivered
    }

    private fun publish() {
        state.value = spectators.values.sortedBy { it.joinedAtMs }
    }
}

// ---------------------------------------------------------------------- 90: gaveta da casa

/**
 * Gaveta da casa: arquivos compartilhados que moram em Downloads/Synand-Casa e
 * qualquer aparelho pareado pode listar, guardar e pegar. Fica em Downloads (e não
 * numa pasta privada) para a pessoa enxergar e mexer nos arquivos sem o Synand.
 *
 * Limites: guardar pela Feature aceita até o teto do fio (2 MiB); arquivo maior vai
 * pelo envio normal (FileOffer) e depois entra na gaveta com [add]. A gaveta inteira
 * tem cota de [MAX_DRAWER_BYTES]: sem isso, um pareado encheria o armazenamento aos
 * poucos. Apagar só apaga item que está mesmo em Downloads/[FOLDER] — id de outro
 * arquivo de Downloads é recusado aqui, sem depender da proteção do Android.
 */
class HomeDrawer(private val context: Context) {
    data class Item(
        val id: Long,
        val name: String,
        val size: Long,
        val mime: String,
        val modifiedMs: Long,
        val uri: Uri,
    )

    /** Índice da gaveta, do mais novo para o mais antigo. Fora da thread principal. */
    fun list(): List<Item> {
        val columns = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.DATE_MODIFIED,
        )
        val items = mutableListOf<Item>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                columns,
                "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf("%$FOLDER%"),
                "${MediaStore.Downloads.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    items += Item(
                        id = id,
                        name = cursor.getString(1).orEmpty(),
                        size = if (cursor.isNull(2)) 0 else cursor.getLong(2),
                        mime = cursor.getString(3).orEmpty(),
                        modifiedMs = if (cursor.isNull(4)) 0 else cursor.getLong(4) * 1000,
                        uri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString()),
                    )
                }
            }
        }
        return items
    }

    /** Quanto a gaveta já ocupa, somando o índice. Fora da thread principal. */
    fun totalBytes(): Long = list().sumOf { it.size }

    /** Copia um arquivo escolhido pela pessoa para dentro da gaveta. */
    fun add(source: Uri): Item? {
        val sourceSize = querySize(source)
        if (sourceSize > 0 && totalBytes() + sourceSize > MAX_DRAWER_BYTES) return null
        val name = queryName(source) ?: "arquivo"
        val mime = context.contentResolver.getType(source) ?: "application/octet-stream"
        val target = createEntry(name, mime) ?: return null
        val copied = runCatching {
            context.contentResolver.openInputStream(source)?.use { input ->
                context.contentResolver.openOutputStream(target)?.use { output ->
                    input.copyTo(output)
                } ?: error("sem saída")
            } ?: error("sem entrada")
            true
        }.getOrDefault(false)
        // Tamanho desconhecido antes de copiar também não fura a cota: confere depois.
        if (!copied || totalBytes() > MAX_DRAWER_BYTES) {
            runCatching { context.contentResolver.delete(target, null, null) }
            return null
        }
        markReady(target)
        return list().firstOrNull { it.uri == target }
    }

    /** Guarda bytes vindos pela Feature (arquivo pequeno), respeitando a cota da gaveta. */
    fun addBytes(name: String, data: ByteArray): Item? {
        if (data.isEmpty() || data.size > MAX_FEATURE_FILE) return null
        if (totalBytes() + data.size > MAX_DRAWER_BYTES) return null
        return store(safeFileName(name), guessMime(name)) { it.write(data) }
    }

    /** Junta um arquivo que chega em pedaços; só entra na gaveta quando o último chega. */
    @Synchronized
    fun addPart(key: String, index: Long, total: Long, data: ByteArray): Boolean {
        if (index !in 0 until total || data.isEmpty() || total > MAX_PARTS) return false
        val folder = File(context.cacheDir, "drawer").apply { mkdirs() }
        // Pedaço de um envio que ficou pela metade não serve para nada depois de um dia.
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() }
        val file = File(folder, Integer.toHexString(key.hashCode()))
        if (index == 0L) file.delete() else if (!file.exists()) return false
        if (totalBytes() + file.length() + data.size > MAX_DRAWER_BYTES) {
            file.delete()
            return false
        }
        file.appendBytes(data)
        if (index < total - 1) return true
        val name = safeFileName(key.substringAfter('|'))
        val saved = store(name, guessMime(name)) { output -> file.inputStream().use { it.copyTo(output) } }
        file.delete()
        return saved != null
    }

    /** O pedaço que começa em [offset] e o tamanho total; null se o arquivo não é da gaveta. */
    fun read(id: Long, offset: Long): Pair<ByteArray, Long>? {
        if (id <= 0 || offset < 0 || !isInDrawer(id)) return null
        val uri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                java.io.FileInputStream(descriptor.fileDescriptor).use { input ->
                    input.channel.position(offset)
                    input.readNBytes(PART_BYTES) to descriptor.statSize
                }
            }
        }.getOrNull()
    }

    private fun store(name: String, mime: String, write: (java.io.OutputStream) -> Unit): Item? {
        val target = createEntry(name, mime) ?: return null
        val written = runCatching { context.contentResolver.openOutputStream(target)!!.use(write) }.isSuccess
        if (!written) {
            runCatching { context.contentResolver.delete(target, null, null) }
            return null
        }
        markReady(target)
        return list().firstOrNull { it.uri == target }
    }

    /**
     * Apaga um item da gaveta pelo id. O id vem do outro aparelho, então primeiro
     * confere no MediaStore que ele está mesmo em Downloads/[FOLDER]: id de qualquer
     * outro arquivo de Downloads não apaga nada.
     */
    fun remove(id: Long): Boolean {
        if (id <= 0 || !isInDrawer(id)) return false
        return runCatching {
            val uri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }

    private fun isInDrawer(id: Long): Boolean = runCatching {
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads.RELATIVE_PATH),
            "${MediaStore.Downloads._ID} = ?",
            arrayOf(id.toString()),
            null,
        )?.use { cursor ->
            cursor.moveToFirst() &&
                cursor.getString(0)?.trim('/') == Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER
        } ?: false
    }.getOrDefault(false)

    private fun createEntry(name: String, mime: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeFileName(name))
            put(MediaStore.Downloads.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER,
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        return runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    private fun markReady(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                context.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null, null,
                )
            }
        }
    }

    private fun queryName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L } ?: -1L
    }.getOrDefault(-1L)

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "txt", "md" -> "text/plain"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    companion object {
        const val FOLDER = "Synand-Casa"
        const val MAX_FEATURE_FILE = 2 * 1024 * 1024
        const val PART_BYTES = 1_500_000
        const val MAX_PARTS = 400L

        /** Cota da gaveta inteira: 500 MiB. */
        const val MAX_DRAWER_BYTES = 500L * 1024 * 1024
    }
}

/**
 * Teto de pixels para imagem que chega pela rede (~16 MP). Sem isso, um JPEG pequeno
 * no fio pode virar um bitmap gigante na memória ao decodificar (bomba de imagem).
 * A conferência é só nos limites ([BitmapFactory.Options.inJustDecodeBounds]),
 * sem alocar o bitmap.
 */
private const val MAX_IMAGE_PIXELS = 16_000_000L

private fun imageWithinPixelLimit(data: ByteArray): Boolean {
    if (data.isEmpty()) return false
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    return width > 0 && height > 0 && width.toLong() * height.toLong() <= MAX_IMAGE_PIXELS
}

/** Decodifica só se a imagem couber no teto de pixels; senão devolve null sem alocar. */
private fun decodeImageBounded(data: ByteArray): Bitmap? =
    if (!imageWithinPixelLimit(data)) null
    else BitmapFactory.decodeByteArray(data, 0, data.size)

// ---------------------------------------------------------------------- 82: scanner em lote

/**
 * Scanner em lote: junta várias páginas fotografadas num PDF só (A4 por página),
 * no mesmo espírito do ScannedPages que já existe, mas aceitando páginas que chegam
 * pela Feature e com leitura de texto opcional pelo ML Kit que já é dependência.
 * O PDF nasce em cache/scan, caminho que o FileProvider já compartilha.
 */
class BatchScanner(context: Context) {
    private val context = context.applicationContext
    private val folder = File(context.cacheDir, "scan-batch")
    private val pages = mutableListOf<File>()

    val pageCount: Int get() = synchronized(pages) { pages.size }

    fun clear() {
        synchronized(pages) { pages.clear() }
        folder.deleteRecursively()
    }

    /** Página fotografada aqui, com a rotação que a câmera informou. */
    fun addPage(photo: Bitmap, rotationDegrees: Int = 0): Boolean {
        val scale = minOf(1f, MAX_SIDE / maxOf(photo.width, photo.height).toFloat())
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotationDegrees.toFloat())
        }
        val upright = Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
        val out = ByteArrayOutputStream()
        if (!upright.compress(Bitmap.CompressFormat.JPEG, 85, out)) return false
        return addJpeg(out.toByteArray())
    }

    /**
     * Página que chegou em JPEG pela rede. Recusa imagem acima do teto de pixels
     * (conferido nos limites, sem decodificar) e lote acima da cota: sem isso, um
     * pareado encheria o cache página a página.
     */
    fun addJpeg(jpeg: ByteArray): Boolean {
        if (!imageWithinPixelLimit(jpeg)) return false
        folder.mkdirs()
        val file = File(folder, "${UUID.randomUUID()}.jpg")
        return synchronized(pages) {
            val batchBytes = folder.listFiles()?.sumOf { it.length() } ?: 0L
            if (pages.size >= MAX_PAGES || batchBytes + jpeg.size > MAX_BATCH_BYTES) {
                false
            } else {
                runCatching {
                    file.writeBytes(jpeg)
                    pages += file
                    true
                }.getOrDefault(false)
            }
        }
    }

    /** Fecha o lote num PDF e devolve o arquivo (em cache/scan, compartilhável). */
    fun toPdf(name: String, blackAndWhite: Boolean = false): File {
        val current = synchronized(pages) { pages.toList() }
        require(current.isNotEmpty()) { "Nenhuma página para juntar." }
        val scanFolder = File(context.cacheDir, "scan").apply { mkdirs() }
        val document = PdfDocument()
        try {
            current.forEachIndexed { index, file ->
                val picture = BitmapFactory.decodeFile(file.path) ?: error("Página ilegível")
                val upright = picture.height >= picture.width
                val width = if (upright) A4_SHORT else A4_LONG
                val height = if (upright) A4_LONG else A4_SHORT
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(width, height, index + 1).create(),
                )
                val scale = minOf(width.toFloat() / picture.width, height.toFloat() / picture.height)
                val left = (width - picture.width * scale) / 2
                val top = (height - picture.height * scale) / 2
                page.canvas.drawBitmap(
                    if (blackAndWhite) picture.toPaper() else picture,
                    null,
                    RectF(left, top, left + picture.width * scale, top + picture.height * scale),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
                document.finishPage(page)
            }
            val pdfName = safeFileName(name).let { if (it.endsWith(".pdf", true)) it else "$it.pdf" }
            return File(scanFolder, pdfName).also { file ->
                file.outputStream().use(document::writeTo)
            }
        } finally {
            document.close()
        }
    }

    /** Texto da página pelo ML Kit (já é dependência; funciona sem internet). */
    suspend fun recognizeText(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    recognizer.close()
                    if (continuation.isActive) continuation.resume(result.text)
                }
                .addOnFailureListener {
                    recognizer.close()
                    if (continuation.isActive) continuation.resume("")
                }
        }
    }

    private fun Bitmap.toPaper(): Bitmap {
        val contrast = 1.6f
        val shift = 128f * (1 - contrast) + 30f
        val filter = ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, shift,
                        0f, contrast, 0f, 0f, shift,
                        0f, 0f, contrast, 0f, shift,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { out ->
            Canvas(out).drawBitmap(this, 0f, 0f, Paint().apply {
                colorFilter = ColorMatrixColorFilter(filter)
            })
        }
    }

    private companion object {
        const val MAX_SIDE = 2000
        const val A4_SHORT = 595
        const val A4_LONG = 842

        /** Cota do lote em disco: 500 MiB, igual à da gaveta. */
        const val MAX_BATCH_BYTES = 500L * 1024 * 1024
        const val MAX_PAGES = 200
    }
}

// ---------------------------------------------------------------------- 79: clipboard automático

/**
 * Área de transferência automática, com opt-in e anti-loop: copiou aqui, cola lá;
 * copiou lá, cola aqui — sem o texto ficar pingando entre os aparelhos.
 *
 * Limite honesto do Android 10+: app em segundo plano não lê a área de transferência.
 * O ouvinte dispara, mas o conteúdo vem vazio se o Synand não estiver na frente (ou
 * não for o teclado padrão). Na prática funciona com o Synand aberto; fechado, vale o
 * caminho manual que já existe (Inbox.sendClipboard/requestClipboard).
 *
 * O opt-in mora em SharedPreferences próprias ("next_clip_auto") para esta frente não
 * mexer em Preferences.kt; o coordenador pode ligar [setEnabled] à preferência que já
 * existe (clipboardSync) se preferir um interruptor só. Ligar é só pelo interruptor
 * local ([setEnabled] chamado pela tela daqui): remoto só desliga (ver "clip-auto").
 *
 * Texto marcado como sensível por quem copiou ([ClipDescription.EXTRA_IS_SENSITIVE],
 * ex.: senha copiada de um gerenciador) e texto que parece segredo
 * ([synand.core.looksLikeSecret], via [clipboardDecision]) nunca saem daqui.
 */
class AutoClipboard(
    context: Context,
    /** Texto copiado aqui, para mandar aos aparelhos pareados. */
    private val onLocalCopy: (String) -> Unit,
) {
    private val context = context.applicationContext
    private val prefs = context.getSharedPreferences("next-net", Context.MODE_PRIVATE)
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private var listening = false
    private var lastSentHash: String? = null
    private var lastReceivedHash: String? = null
    private var suppressUntilMs = 0L
    private var pending: Runnable? = null

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) start() else stop()
    }

    fun start() {
        if (listening || !enabled) return
        listening = true
        clipboard.addPrimaryClipChangedListener(listener)
    }

    fun stop() {
        if (!listening) return
        listening = false
        clipboard.removePrimaryClipChangedListener(listener)
    }

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        if (enabled && System.currentTimeMillis() >= suppressUntilMs) {
            // Pequeno respiro: copiar várias vezes seguidas manda só a última.
            pending?.let { main.removeCallbacks(it) }
            val task = Runnable {
                val text = currentText()
                if (text != null) {
                    // Decisão do core: desligado, vazio, grande demais, repetido ou
                    // parecendo segredo (senha, cartão, código) não sai daqui.
                    val decision = clipboardDecision(enabled, text, lastSentHash, MAX_TEXT)
                    val hash = clipboardHash(text)
                    // Anti-loop: não devolve o que acabou de chegar nem repete o que já foi.
                    if (decision == ClipboardDecision.SEND && hash != lastReceivedHash) {
                        lastSentHash = hash
                        onLocalCopy(text)
                    }
                }
            }
            pending = task
            main.postDelayed(task, 300)
        }
    }

    init {
        // Nasce ouvindo se o opt-in local já estava ligado; sem isto, só ligava
        // depois de desligar e ligar de novo no interruptor.
        if (enabled) start()
    }

    /**
     * Texto que chegou do outro aparelho: cola aqui sem disparar o caminho de volta.
     * Só com o opt-in local ligado — remoto não cola nada aqui por conta própria.
     */
    fun onRemoteText(text: String): Boolean {
        if (!enabled || text.isEmpty() || text.length > MAX_TEXT) return false
        val hash = clipboardHash(text)
        if (hash == lastReceivedHash || hash == lastSentHash) return false
        lastReceivedHash = hash
        suppressUntilMs = System.currentTimeMillis() + 1_000
        main.post {
            clipboard.setPrimaryClip(ClipData.newPlainText("Synand", text))
        }
        return true
    }

    /** Feature pronta para mandar o texto copiado aqui. */
    fun featureFor(text: String): Message = Message.Feature("clip-text", 0, 0, text.take(MAX_TEXT))

    private fun currentText(): String? = runCatching {
        val clip = clipboard.primaryClip?.takeIf { it.itemCount > 0 } ?: return@runCatching null
        // Quem copiou marcou como sensível (gerenciador de senhas, por exemplo):
        // não sai daqui, nem para pareado.
        val sensitive = clip.description?.extras
            ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        if (sensitive) return@runCatching null
        clip.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_TEXT }
    }.getOrNull()

    companion object {
        private const val KEY_ENABLED = "next_clip_auto"
        const val MAX_TEXT = 100_000
    }
}

// ---------------------------------------------------------------------- 164: copiar imagem

/**
 * Copiar imagem para a área de transferência: a imagem vira arquivo em cache/drag
 * (caminho que o FileProvider já compartilha no manifesto) e o ClipData leva a Uri.
 * Colar em outro app depende dele aceitar imagem colada — WhatsApp, Telegram, Gmail
 * e editores aceitam; alguns campos de texto simples, não.
 */
object ImageClipboard {
    /** Cola a imagem aqui. Devolve false se não deu para gravar/compartilhar. */
    fun copyBitmap(context: Context, bitmap: Bitmap, label: String = "Imagem do Synand"): Boolean {
        val folder = File(context.cacheDir, "drag").apply { mkdirs() }
        // Mantém só as últimas imagens: a área de transferência aponta para o arquivo.
        folder.listFiles()
            ?.filter { it.name.startsWith("synand-clip-") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(4)
            ?.forEach { runCatching { it.delete() } }
        val file = File(folder, "synand-clip-${System.currentTimeMillis()}.png")
        val written = runCatching {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.getOrDefault(false)
        if (!written) return false
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return false
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        Handler(Looper.getMainLooper()).post {
            clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, label, uri))
        }
        return true
    }

    /** Cola os bytes de imagem que chegaram pela Feature, dentro do teto de pixels. */
    fun copyBytes(context: Context, data: ByteArray): Boolean {
        val bitmap = decodeImageBounded(data) ?: return false
        return copyBitmap(context, bitmap)
    }

    /**
     * Feature pronta para mandar a imagem da tela remota ao outro aparelho colar lá.
     * Reduz e comprime para caber folgado no teto de 2 MiB do fio.
     */
    fun featureFor(bitmap: Bitmap, maxSide: Int = 1920): Message {
        val scale = minOf(1f, maxSide / maxOf(bitmap.width, bitmap.height).toFloat())
        val sized = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        var quality = 88
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            sized.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 18
        } while (bytes.size > 1_800_000 && quality >= 30)
        return Message.Feature("clip-image", sized.width.toLong(), sized.height.toLong(), "", bytes)
    }
}
