package synand.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import synand.core.FileState
import synand.core.Link
import synand.core.Message
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class IncomingOffer(val link: Link, val offer: Message.FileOffer)
data class Transfer(val name: String, val fraction: Float, val sending: Boolean, val done: Boolean = false)

/**
 * O que chega dos outros aparelhos fora da sessão: texto copiado e arquivos.
 * Arquivo só entra com confirmação na tela; texto só com o interruptor ligado.
 */
class Inbox(
    private val store: Store,
    private val clipboardOn: () -> Boolean,
    private val events: (String) -> Unit,
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val offerState = MutableStateFlow<IncomingOffer?>(null)
    val offer: StateFlow<IncomingOffer?> = offerState
    private val transferState = MutableStateFlow<Transfer?>(null)
    val transfer: StateFlow<Transfer?> = transferState

    private class Receiving(val link: Link, val offer: Message.FileOffer, val file: File, val output: FileOutputStream) {
        var nextOffset = 0L
    }

    private class Sending(val link: Link) {
        @Volatile var acked = -1L
        @Volatile var finished = false
        @Volatile var ok = false
    }

    private val receiving = ConcurrentHashMap<Long, Receiving>()
    private val sending = ConcurrentHashMap<Long, Sending>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    /** Devolve true se a mensagem era daqui (arquivo/área de transferência). */
    fun handle(link: Link, message: Message): Boolean {
        if (link.peer.guest && (message is Message.Clipboard || message is Message.ClipboardRequest)) return true
        when (message) {
            is Message.FileOffer -> {
                if (link.peer.guest || message.size !in 1..MAX_FILE_BYTES || offerState.value != null) {
                    link.send(Message.FileResult(message.id, FileState.REJECTED, ""))
                } else {
                    offerState.value = IncomingOffer(link, message)
                }
            }
            is Message.FileChunk -> receiveChunk(link, message)
            is Message.FileAck -> sending[message.id]?.takeIf { it.link === link }?.acked = message.nextOffset
            is Message.FileResult -> onResult(link, message)
            is Message.Clipboard -> {
                if (clipboardOn() && message.text.isNotEmpty()) {
                    runCatching {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(message.text), null)
                    }.onSuccess { events("Texto copiado de ${link.peer.displayName}.") }
                } else if (message.text.isEmpty()) {
                    events("${link.peer.displayName} não tinha texto copiado.")
                }
            }
            is Message.ClipboardRequest -> {
                val text = if (clipboardOn()) {
                    runCatching {
                        Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
                    }.getOrNull()
                } else {
                    null
                }
                link.send(Message.Clipboard(text.orEmpty()))
            }
            else -> return false
        }
        return true
    }

    fun acceptOffer() {
        val incoming = offerState.value ?: return
        offerState.value = null
        scope.launch {
            val file = uniqueFile(store.downloadsDir(), safeName(incoming.offer.name))
            val output = runCatching { FileOutputStream(file) }.getOrNull()
            if (output == null) {
                incoming.link.send(Message.FileResult(incoming.offer.id, FileState.ERROR, ""))
                events("Não deu para guardar ${incoming.offer.name} neste computador.")
                return@launch
            }
            receiving[incoming.offer.id] = Receiving(incoming.link, incoming.offer, file, output)
            transferState.value = Transfer(incoming.offer.name, 0f, sending = false)
            incoming.link.send(Message.FileResult(incoming.offer.id, FileState.ACCEPTED, ""))
            incoming.link.send(Message.FileAck(incoming.offer.id, 0))
            if (incoming.link.isClosed) finishReceiving(incoming.offer.id, FileState.ERROR)
        }
    }

    fun rejectOffer() {
        val incoming = offerState.value ?: return
        offerState.value = null
        incoming.link.send(Message.FileResult(incoming.offer.id, FileState.REJECTED, ""))
    }

    fun onLinkClosed(link: Link) {
        if (offerState.value?.link === link) offerState.value = null
        receiving.values.filter { it.link === link }.forEach { finishReceiving(it.offer.id, FileState.ERROR) }
        sending.values.filter { it.link === link }.forEach { it.finished = true }
    }

    private fun receiveChunk(link: Link, chunk: Message.FileChunk) {
        scope.launch {
            val current = receiving[chunk.id]?.takeIf { it.link === link } ?: return@launch
            // A conexão entrega na ordem; pedaço fora do lugar é erro do outro lado.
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
                current.offer.name,
                (current.nextOffset.toFloat() / current.offer.size).coerceIn(0f, 1f),
                sending = false,
            )
            link.send(Message.FileAck(chunk.id, current.nextOffset))
            if (current.nextOffset == current.offer.size) finishReceiving(chunk.id, FileState.DONE)
        }
    }

    private fun finishReceiving(id: Long, wanted: FileState) {
        val current = receiving.remove(id) ?: return
        val closed = runCatching { current.output.close() }.isSuccess
        val state = if (wanted == FileState.DONE && !closed) FileState.ERROR else wanted
        if (state == FileState.DONE) {
            events("Arquivo recebido: ${current.file.name} (em ${current.file.parent}).")
        } else {
            runCatching { current.file.delete() }
            events("O arquivo ${current.offer.name} não chegou inteiro.")
        }
        transferState.value = Transfer(current.offer.name, 1f, sending = false, done = true)
        current.link.send(Message.FileResult(id, state, ""))
    }

    /** Envia um arquivo escolhido; [done] recebe se o outro lado confirmou que gravou tudo. */
    fun sendFile(link: Link, file: File, done: (Boolean) -> Unit = {}) {
        scope.launch {
            if (!file.isFile || file.length() !in 1..MAX_FILE_BYTES) {
                events("Esse arquivo é grande demais para enviar (limite de 2 GB).")
                done(false)
                return@launch
            }
            val id = nextId.incrementAndGet()
            val state = Sending(link)
            sending[id] = state
            transferState.value = Transfer(file.name, 0f, sending = true)
            link.send(Message.FileOffer(id, file.name, file.length(), mimeOf(file)))
            // Espera o aceite (FileAck 0) antes de mandar os pedaços.
            var waitedMs = 0L
            while (state.acked < 0 && !state.finished && waitedMs < ACCEPT_TIMEOUT_MS) {
                Thread.sleep(50)
                waitedMs += 50
            }
            if (state.acked < 0) {
                sending.remove(id)
                transferState.value = Transfer(file.name, 1f, sending = true, done = true)
                events(if (state.finished) "O outro aparelho recusou ${file.name}." else "O outro aparelho não respondeu sobre ${file.name}.")
                done(false)
                return@launch
            }
            var sent = 0L
            val ok = runCatching {
                file.inputStream().use { input ->
                    val buffer = ByteArray(CHUNK_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        // Não adianta enfileirar o arquivo inteiro: espera o outro lado acompanhar.
                        while (sent - state.acked > WINDOW_BYTES && !state.finished) Thread.sleep(20)
                        if (state.finished && !state.ok) error("recusado no meio")
                        link.send(Message.FileChunk(id, sent, buffer.copyOf(read)))
                        sent += read
                        transferState.value = Transfer(file.name, (sent.toFloat() / file.length()).coerceIn(0f, 1f), sending = true)
                    }
                }
                // Só diz que enviou depois da confirmação de que gravou tudo.
                var waited = 0L
                while (!state.finished && waited < ACCEPT_TIMEOUT_MS) {
                    Thread.sleep(50)
                    waited += 50
                }
                state.ok
            }.getOrDefault(false)
            sending.remove(id)
            transferState.value = Transfer(file.name, 1f, sending = true, done = true)
            events(if (ok) "Arquivo enviado: ${file.name}." else "Não deu para enviar ${file.name}.")
            done(ok)
        }
    }

    private fun onResult(link: Link, result: Message.FileResult) {
        val state = sending[result.id]?.takeIf { it.link === link } ?: return
        when (result.state) {
            FileState.DONE -> {
                state.ok = true
                state.finished = true
            }
            FileState.REJECTED, FileState.ERROR, FileState.CANCELLED -> state.finished = true
            FileState.ACCEPTED -> Unit
        }
    }

    private fun safeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() }
            .trim().ifEmpty { "arquivo" }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        var count = 1
        while (candidate.exists()) {
            val dot = name.lastIndexOf('.')
            val renamed = if (dot > 0) "${name.substring(0, dot)} ($count)${name.substring(dot)}" else "$name ($count)"
            candidate = File(dir, renamed)
            count++
        }
        return candidate
    }

    private fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    private companion object {
        const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024
        const val CHUNK_BYTES = 256 * 1024
        const val WINDOW_BYTES = 4L * 1024 * 1024
        const val ACCEPT_TIMEOUT_MS = 120_000L
    }
}
