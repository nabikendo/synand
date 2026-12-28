package io.github.nabikendo.synand

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.host.isAppVisible
import io.github.nabikendo.synand.paper.PrintRequest
import io.github.nabikendo.synand.paper.isPrintable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import synand.core.FILE_CHUNK_BYTES
import synand.core.FILE_WINDOW
import synand.core.FileState
import synand.core.Link
import synand.core.MAX_FILE_BYTES
import synand.core.Message
import synand.core.safeFileName
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class IncomingOffer(val link: Link, val offer: Message.FileOffer)
data class Transfer(val id: Long, val name: String, val progress: Float, val sending: Boolean, val done: Boolean = false, val error: String? = null)

/**
 * Arquivos e área de transferência entre aparelhos. Arquivo só entra com confirmação de quem recebe
 * e vai para Downloads/Synand. A área de transferência só anda com a opção ligada nos dois lados.
 */
class Inbox(private val context: Context, private val preferences: Preferences) {
    private val scope = CoroutineScope(Dispatchers.IO)

    /** Os pedaços de um arquivo são gravados um por vez, na ordem em que chegam. */
    private val receiveScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    private val offerState = MutableStateFlow<IncomingOffer?>(null)
    val incomingOffer: StateFlow<IncomingOffer?> = offerState
    private val transferState = MutableStateFlow<Transfer?>(null)
    val transfer: StateFlow<Transfer?> = transferState
    /** Avisos para mostrar na tela (snackbar), já em texto pronto. */
    val events = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private class Receiving(val link: Link, val offer: Message.FileOffer, val uri: Uri, val output: OutputStream) {
        var nextOffset = 0L
    }

    private class Sending(val link: Link) {
        @Volatile var accepted = false
        @Volatile var refused = false
        @Volatile var done = false
        @Volatile var acked = 0L
        @Volatile var failed = false
        val stopped get() = failed || link.isClosed
    }

    /** Só é usado dentro de [receiveScope]. */
    private val receiving = mutableMapOf<Long, Receiving>()
    private val sending = ConcurrentHashMap<Long, Sending>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    /** Devolve true se a mensagem era daqui (arquivo/área de transferência). */
    fun handle(link: Link, message: Message): Boolean {
        // Convidado só vê: não lê nem troca o texto copiado e não manda arquivo.
        if (link.peer.guest && (message is Message.Clipboard || message is Message.ClipboardRequest)) return true
        when (message) {
            is Message.FileOffer -> {
                if (link.peer.guest || message.size !in 1..MAX_FILE_BYTES) {
                    link.send(Message.FileResult(message.id, FileState.REJECTED, ""))
                } else {
                    offerState.value = IncomingOffer(link, message)
                    if (!isAppVisible()) {
                        val title = if (message.print) R.string.print_incoming_title else R.string.file_incoming_title
                        Notifications.showOffer(context, context.getString(title, link.peer.displayName))
                    }
                }
            }
            is Message.FileChunk -> receiveChunk(link, message)
            is Message.FileAck -> sending[message.id]?.takeIf { it.link === link }?.acked = message.nextOffset
            is Message.FileResult -> onResult(link, message)
            is Message.Clipboard -> {
                if (preferences.clipboardSync.value && message.text.isNotEmpty()) {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("Synand", message.text))
                    events.tryEmit(context.getString(R.string.clipboard_received, link.peer.displayName))
                } else if (message.text.isEmpty()) {
                    events.tryEmit(context.getString(R.string.clipboard_unavailable, link.peer.displayName))
                }
            }
            is Message.ClipboardRequest -> {
                val text = if (preferences.clipboardSync.value) {
                    context.getSystemService(ClipboardManager::class.java)
                        .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                } else {
                    null
                }
                link.send(Message.Clipboard(text.orEmpty()))
            }
            else -> return false
        }
        return true
    }

    /** Chegou inteiro e é para imprimir: quem estiver com a tela aberta mostra a impressão e chama [printed]. */
    private val printState = MutableStateFlow<PrintRequest?>(null)
    val toPrint: StateFlow<PrintRequest?> = printState

    fun printed() {
        printState.value = null
    }

    fun acceptOffer() {
        val incoming = offerState.value ?: return
        Notifications.cancelOffer(context)
        offerState.value = null
        receiveScope.launch {
            val link = incoming.link
            val offer = incoming.offer
            val uri = createDownload(offer)
            val output = uri?.let { runCatching { context.contentResolver.openOutputStream(it) }.getOrNull() }
            if (uri == null || output == null) {
                uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                link.send(Message.FileResult(offer.id, FileState.ERROR, ""))
                events.tryEmit(context.getString(R.string.file_failed, offer.name))
                return@launch
            }
            receiving[offer.id] = Receiving(link, offer, uri, output)
            transferState.value = Transfer(offer.id, offer.name, 0f, sending = false)
            link.send(Message.FileResult(offer.id, FileState.ACCEPTED, ""))
            link.send(Message.FileAck(offer.id, 0))
            // Caiu enquanto a pessoa decidia: o aviso de queda já passou.
            if (link.isClosed) finishReceiving(offer.id, FileState.ERROR)
        }
    }

    fun rejectOffer() {
        val incoming = offerState.value ?: return
        Notifications.cancelOffer(context)
        offerState.value = null
        incoming.link.send(Message.FileResult(incoming.offer.id, FileState.REJECTED, ""))
    }

    /** A conexão caiu: desiste do que estava chegando por ela, sem deixar arquivo pela metade. */
    fun onLinkClosed(link: Link) {
        offerState.update { if (it?.link === link) null else it }
        receiveScope.launch {
            receiving.filterValues { it.link === link }.keys.forEach { finishReceiving(it, FileState.ERROR) }
        }
    }

    private fun receiveChunk(link: Link, chunk: Message.FileChunk) {
        receiveScope.launch {
            val current = receiving[chunk.id]?.takeIf { it.link === link } ?: return@launch
            // A conexão entrega na ordem; pedaço fora do lugar ou além do tamanho combinado é erro do outro lado.
            if (chunk.offset != current.nextOffset || chunk.data.size > current.offer.size - current.nextOffset) {
                finishReceiving(chunk.id, FileState.ERROR)
                return@launch
            }
            try {
                current.output.write(chunk.data)
                current.nextOffset += chunk.data.size
            } catch (_: Exception) {
                finishReceiving(chunk.id, FileState.ERROR)
                return@launch
            }
            transferState.value = Transfer(
                chunk.id, current.offer.name,
                (current.nextOffset.toFloat() / current.offer.size).coerceIn(0f, 1f), sending = false,
            )
            link.send(Message.FileAck(chunk.id, current.nextOffset))
            if (current.nextOffset == current.offer.size) finishReceiving(chunk.id, FileState.DONE)
        }
    }

    private fun finishReceiving(id: Long, wanted: FileState) {
        val current = receiving.remove(id) ?: return
        // Fechar também grava: se falhar, o arquivo não está inteiro.
        val closed = runCatching { current.output.close() }.isSuccess
        val state = if (wanted == FileState.DONE && !closed) FileState.ERROR else wanted
        if (state == FileState.DONE) {
            markDownloadReady(current.uri)
            if (current.offer.print && isPrintable(current.offer.mime)) {
                printState.value = PrintRequest(current.uri, current.offer.name, current.offer.mime)
            } else {
                events.tryEmit(context.getString(R.string.file_received, current.offer.name))
            }
        } else {
            runCatching { context.contentResolver.delete(current.uri, null, null) }
            events.tryEmit(context.getString(R.string.file_failed, current.offer.name))
        }
        transferState.value = Transfer(id, current.offer.name, 1f, sending = false, done = true, error = if (state == FileState.DONE) null else "erro")
        current.link.send(Message.FileResult(id, state, ""))
    }

    /** Um de cada vez: quem recebe confirma cada arquivo. */
    fun sendFiles(link: Link, uris: List<Uri>, print: Boolean = false, onDone: () -> Unit = {}) {
        val next = uris.firstOrNull() ?: return onDone()
        sendFile(link, next, print) { if (link.isClosed) onDone() else sendFiles(link, uris.drop(1), print, onDone) }
    }

    /**
     * Envia um arquivo escolhido pela pessoa. Só diz que enviou depois que o outro lado confirma que gravou tudo;
     * [done] recebe se deu certo. Com [print], o outro aparelho abre a impressão em vez de só guardar.
     */
    fun sendFile(link: Link, uri: Uri, print: Boolean = false, done: (Boolean) -> Unit = {}) {
        scope.launch {
            val name = queryName(uri) ?: "arquivo"
            val size = querySize(uri)
            if (size !in 1..MAX_FILE_BYTES) {
                events.tryEmit(context.getString(R.string.file_too_big, name))
                done(false)
                return@launch
            }
            val id = nextId.incrementAndGet()
            val state = Sending(link)
            sending[id] = state
            transferState.value = Transfer(id, name, 0f, sending = true)
            try {
                link.send(
                    Message.FileOffer(id, safeFileName(name), size, context.contentResolver.getType(uri) ?: "application/octet-stream", print),
                )
                // Espera a pessoa aceitar (ou recusar) por até 2 minutos.
                waitFor(state, 120_000) { state.accepted }
                sendChunks(state, id, name, uri, size)
                waitFor(state, 60_000) { state.done }
                events.tryEmit(context.getString(R.string.file_sent, name))
            } catch (e: Exception) {
                Log.w("Synand", "Arquivo não enviado", e)
                link.send(Message.FileResult(id, FileState.CANCELLED, ""))
                events.tryEmit(
                    if (state.refused) {
                        context.getString(R.string.file_refused, link.peer.displayName)
                    } else {
                        context.getString(R.string.file_failed, name)
                    },
                )
            } finally {
                sending.remove(id)
                transferState.value = Transfer(id, name, 1f, sending = true, done = true, error = if (state.done) null else "erro")
                done(state.done)
            }
        }
    }

    private suspend fun sendChunks(state: Sending, id: Long, name: String, uri: Uri, size: Long) {
        val source = context.contentResolver.openInputStream(uri) ?: throw IOException("Sem leitura")
        source.use { input ->
            val buffer = ByteArray(FILE_CHUNK_BYTES)
            var offset = 0L
            while (offset < size) {
                // Janela de fluxo: no máximo FILE_WINDOW pedaços sem confirmação.
                val sent = offset
                waitFor(state, 30_000) { sent - state.acked < FILE_WINDOW * FILE_CHUNK_BYTES }
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), size - offset).toInt())
                if (read <= 0) throw IOException("O arquivo acabou antes do tamanho informado")
                state.link.send(Message.FileChunk(id, offset, buffer.copyOf(read)))
                offset += read
                transferState.value = Transfer(id, name, offset.toFloat() / size, sending = true)
            }
        }
    }

    /** Espera [ready]. Desiste se o outro lado recusar, a conexão cair ou o prazo passar. */
    private suspend fun waitFor(state: Sending, timeoutMs: Long, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!ready()) {
            if (state.stopped) throw IOException("Transferência interrompida")
            if (SystemClock.elapsedRealtime() > deadline) throw IOException("O outro aparelho não respondeu")
            delay(20)
        }
    }

    private fun onResult(link: Link, result: Message.FileResult) {
        if (result.state == FileState.CANCELLED) {
            offerState.update { if (it?.link === link && it.offer.id == result.id) null else it }
            receiveScope.launch {
                if (receiving[result.id]?.link === link) finishReceiving(result.id, FileState.ERROR)
            }
        }
        val state = sending[result.id]?.takeIf { it.link === link } ?: return
        when (result.state) {
            FileState.ACCEPTED -> state.accepted = true
            FileState.DONE -> state.done = true
            else -> {
                state.refused = result.state == FileState.REJECTED
                state.failed = true
            }
        }
    }

    fun sendClipboard(link: Link) {
        if (!preferences.clipboardSync.value) {
            events.tryEmit(context.getString(R.string.clipboard_off))
            return
        }
        val text = context.getSystemService(ClipboardManager::class.java)
            .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isEmpty()) {
            events.tryEmit(context.getString(R.string.clipboard_empty))
            return
        }
        link.send(Message.Clipboard(text))
        events.tryEmit(context.getString(R.string.clipboard_sent, link.peer.displayName))
    }

    fun requestClipboard(link: Link) {
        if (!preferences.clipboardSync.value) {
            events.tryEmit(context.getString(R.string.clipboard_off))
            return
        }
        link.send(Message.ClipboardRequest)
    }

    private fun queryName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun querySize(uri: Uri): Long =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1
        } ?: -1

    private fun createDownload(offer: Message.FileOffer): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeFileName(offer.name))
            put(MediaStore.Downloads.MIME_TYPE, offer.mime.ifBlank { "application/octet-stream" })
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Synand")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        return runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    private fun markDownloadReady(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            }
        }
    }
}
