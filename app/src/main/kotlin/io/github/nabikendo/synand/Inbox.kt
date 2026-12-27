package io.github.nabikendo.synand

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.FILE_CHUNK_BYTES
import synand.core.FILE_WINDOW
import synand.core.FileState
import synand.core.Link
import synand.core.MAX_FILE_BYTES
import synand.core.Message
import synand.core.safeFileName
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

data class IncomingOffer(val link: Link, val offer: Message.FileOffer)
data class Transfer(val id: Long, val name: String, val progress: Float, val sending: Boolean, val done: Boolean = false, val error: String? = null)

/**
 * Arquivos e área de transferência entre aparelhos. Arquivo só entra com confirmação de quem recebe
 * e vai para Downloads/Synand. A área de transferência só anda com a opção ligada nos dois lados.
 */
class Inbox(private val context: Context, private val preferences: Preferences) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val offerState = MutableStateFlow<IncomingOffer?>(null)
    val incomingOffer: StateFlow<IncomingOffer?> = offerState
    private val transferState = MutableStateFlow<Transfer?>(null)
    val transfer: StateFlow<Transfer?> = transferState
    /** Avisos para mostrar na tela (snackbar), já em texto pronto. */
    val events = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private class Receiving(val offer: Message.FileOffer, val uri: Uri, val output: OutputStream) {
        var nextOffset = 0L
    }

    private class Sending(val id: Long, val name: String, val size: Long) {
        @Volatile var accepted = false
        @Volatile var acked = 0L
        @Volatile var failed: String? = null
    }

    private val receiving = mutableMapOf<Long, Receiving>()
    private val sending = mutableMapOf<Long, Sending>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    /** Devolve true se a mensagem era daqui (arquivo/área de transferência). */
    fun handle(link: Link, message: Message): Boolean {
        when (message) {
            is Message.FileOffer -> {
                if (link.peer.guest || message.size !in 1..MAX_FILE_BYTES) {
                    link.send(Message.FileResult(message.id, FileState.REJECTED, ""))
                } else {
                    offerState.value = IncomingOffer(link, message)
                }
            }
            is Message.FileChunk -> receiveChunk(link, message)
            is Message.FileAck -> sending[message.id]?.acked = message.nextOffset
            is Message.FileResult -> onResult(message)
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
                link.send(Message.Clipboard(text.orEmpty().take(60_000)))
            }
            else -> return false
        }
        return true
    }

    fun acceptOffer() {
        val incoming = offerState.value ?: return
        offerState.value = null
        scope.launch {
            val uri = createDownload(incoming.offer)
            if (uri == null) {
                incoming.link.send(Message.FileResult(incoming.offer.id, FileState.ERROR, ""))
                return@launch
            }
            val output = context.contentResolver.openOutputStream(uri)
            if (output == null) {
                incoming.link.send(Message.FileResult(incoming.offer.id, FileState.ERROR, ""))
                return@launch
            }
            synchronized(receiving) { receiving[incoming.offer.id] = Receiving(incoming.offer, uri, output) }
            transferState.value = Transfer(incoming.offer.id, incoming.offer.name, 0f, sending = false)
            incoming.link.send(Message.FileResult(incoming.offer.id, FileState.ACCEPTED, ""))
            incoming.link.send(Message.FileAck(incoming.offer.id, 0))
        }
    }

    fun rejectOffer() {
        val incoming = offerState.value ?: return
        offerState.value = null
        incoming.link.send(Message.FileResult(incoming.offer.id, FileState.REJECTED, ""))
    }

    private fun receiveChunk(link: Link, chunk: Message.FileChunk) {
        scope.launch {
            val current = synchronized(receiving) { receiving[chunk.id] } ?: return@launch
            if (chunk.offset != current.nextOffset) {
                // Fora de ordem: pede de novo a partir do que falta.
                link.send(Message.FileAck(chunk.id, current.nextOffset))
                return@launch
            }
            try {
                current.output.write(chunk.data)
                current.nextOffset += chunk.data.size
            } catch (_: Exception) {
                finishReceiving(chunk.id, link, FileState.ERROR)
                return@launch
            }
            transferState.value = Transfer(
                chunk.id, current.offer.name,
                (current.nextOffset.toFloat() / current.offer.size).coerceIn(0f, 1f), sending = false,
            )
            link.send(Message.FileAck(chunk.id, current.nextOffset))
            if (current.nextOffset >= current.offer.size) finishReceiving(chunk.id, link, FileState.DONE)
        }
    }

    private fun finishReceiving(id: Long, link: Link, state: FileState) {
        val current = synchronized(receiving) { receiving.remove(id) } ?: return
        runCatching { current.output.close() }
        if (state == FileState.DONE) {
            markDownloadReady(current.uri)
            events.tryEmit(context.getString(R.string.file_received, current.offer.name))
        } else {
            runCatching { context.contentResolver.delete(current.uri, null, null) }
            events.tryEmit(context.getString(R.string.file_failed, current.offer.name))
        }
        transferState.value = Transfer(id, current.offer.name, 1f, sending = false, done = true, error = if (state == FileState.DONE) null else "erro")
        link.send(Message.FileResult(id, state, ""))
    }

    /** Envia um arquivo escolhido pela pessoa. Espera a confirmação do outro lado antes de mandar os dados. */
    fun sendFile(link: Link, uri: Uri, onDone: () -> Unit = {}) {
        scope.launch {
            val name = queryName(uri) ?: "arquivo"
            val size = querySize(uri)
            if (size !in 1..MAX_FILE_BYTES) {
                events.tryEmit(context.getString(R.string.file_too_big, name))
                onDone()
                return@launch
            }
            val id = nextId.incrementAndGet()
            val state = Sending(id, name, size)
            synchronized(sending) { sending[id] = state }
            transferState.value = Transfer(id, name, 0f, sending = true)
            link.send(
                Message.FileOffer(id, safeFileName(name), size, context.contentResolver.getType(uri) ?: "application/octet-stream"),
            )
            // Espera aceitar (ou recusar) por até 2 minutos.
            val deadline = System.currentTimeMillis() + 120_000
            while (!state.accepted && state.failed == null && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(100)
            }
            if (!state.accepted) {
                synchronized(sending) { sending.remove(id) }
                transferState.value = Transfer(id, name, 0f, sending = true, done = true, error = "recusado")
                events.tryEmit(context.getString(R.string.file_refused, link.peer.displayName))
                onDone()
                return@launch
            }
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(FILE_CHUNK_BYTES)
                    var offset = 0L
                    while (offset < size) {
                        if (state.failed != null) break
                        // Janela de fluxo: no máximo FILE_WINDOW pedaços sem confirmação.
                        while (offset - state.acked >= FILE_WINDOW * FILE_CHUNK_BYTES && state.failed == null) {
                            kotlinx.coroutines.delay(20)
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        link.send(Message.FileChunk(id, offset, buffer.copyOf(read)))
                        offset += read
                        transferState.value = Transfer(id, name, (offset.toFloat() / size).coerceIn(0f, 1f), sending = true)
                    }
                } ?: error("sem leitura")
                // Espera o outro lado confirmar que gravou tudo.
                val doneDeadline = System.currentTimeMillis() + 60_000
                while (state.failed == null && synchronized(sending) { sending.containsKey(id) } &&
                    System.currentTimeMillis() < doneDeadline
                ) {
                    kotlinx.coroutines.delay(100)
                }
                if (state.failed == null) events.tryEmit(context.getString(R.string.file_sent, name))
            } catch (_: Exception) {
                link.send(Message.FileResult(id, FileState.CANCELLED, ""))
                events.tryEmit(context.getString(R.string.file_failed, name))
            } finally {
                synchronized(sending) { sending.remove(id) }
                transferState.value = transferState.value?.copy(done = true)
                onDone()
            }
        }
    }

    private fun onResult(result: Message.FileResult) {
        val state = synchronized(sending) { sending[result.id] } ?: return
        when (result.state) {
            FileState.ACCEPTED -> state.accepted = true
            FileState.DONE -> synchronized(sending) { sending.remove(result.id) }
            else -> {
                state.failed = result.state.name
                synchronized(sending) { sending.remove(result.id) }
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
        link.send(Message.Clipboard(text.take(60_000)))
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

    private suspend fun createDownload(offer: Message.FileOffer): Uri? = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeFileName(offer.name))
            put(MediaStore.Downloads.MIME_TYPE, offer.mime.ifBlank { "application/octet-stream" })
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Synand")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        runCatching {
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
