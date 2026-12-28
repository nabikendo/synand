package io.github.nabikendo.synand.next

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import synand.core.Caps
import synand.core.Message
import synand.core.Peer

/**
 * Backup de fotos (24): manda as fotos deste aparelho para a gaveta de outro, na rede local. Lembra o
 * que cada aparelho já recebeu, então só as novas viajam.
 */
object NextBackup {
    const val PERMISSION = Manifest.permission.READ_MEDIA_IMAGES
    private const val ON = "photo_backup"
    private const val TARGET = "photo_backup_peer"
    private const val LAST = "photo_backup_last"

    /** Uma leva por vez, para o backup não prender a rede por horas. */
    private const val PER_RUN = 100
    private const val PART_BYTES = 1_500_000
    private const val MAX_PHOTO_BYTES = 100L * 1024 * 1024
    private const val AUTO_EVERY_MS = 12 * 60 * 60_000L

    private val running = Mutex()

    fun isOn(context: Context) = NextPrefs.getBoolean(context, ON, false)

    fun turnOn(context: Context, target: Peer) {
        NextPrefs.putString(context, TARGET, target.fingerprint)
        NextPrefs.putBoolean(context, ON, true)
    }

    fun turnOff(context: Context) = NextPrefs.putBoolean(context, ON, false)

    fun target(context: Context): Peer? = context.graph.peers.find(NextPrefs.getString(context, TARGET, ""))

    /** Ao abrir o app, no máximo duas vezes por dia. */
    suspend fun runIfDue(context: Context) {
        if (!isOn(context) || System.currentTimeMillis() - NextPrefs.getLong(context, LAST) < AUTO_EVERY_MS) return
        run(context)
    }

    private class Photo(val id: Long, val name: String, val size: Long, val uri: Uri)

    suspend fun run(context: Context): String {
        if (!isOn(context)) return tr(R.string.o_backup_de_fotos_esta_desligado)
        if (!hasPermission(context, PERMISSION)) return tr(R.string.falta_a_permissao_de_fotos_ligue)
        val peer = target(context) ?: return tr(R.string.o_aparelho_do_backup_nao_esta)
        if (!peer.has(Caps.NEXT)) return tr(R.string.esta_numa_versao_antiga_e_nao, peer.displayName)
        if (!running.tryLock()) return tr(R.string.o_backup_ja_esta_rodando)
        return try {
            withContext(Dispatchers.IO) { send(context, peer) }
        } finally {
            running.unlock()
        }
    }

    private suspend fun send(context: Context, peer: Peer): String {
        val key = "photo_sent_${peer.fingerprint}"
        val sent = NextPrefs.getStringSet(context, key).toMutableSet()
        val pending = photos(context).filter { it.id.toString() !in sent }
        if (pending.isEmpty()) return tr(R.string.nenhuma_foto_nova_para_mandar)
        var done = 0
        var large = 0
        var problem: String? = null
        for (photo in pending.take(PER_RUN)) {
            if (photo.size > MAX_PHOTO_BYTES) {
                large++
                continue
            }
            problem = upload(context, peer, photo)
            if (problem != null) break
            done++
            sent += photo.id.toString()
            NextPrefs.putStringSet(context, key, sent)
        }
        if (problem == null) NextPrefs.putLong(context, LAST, System.currentTimeMillis())
        val left = pending.size - done - large
        return buildString {
            append(tr(R.string.fotos_guardadas_em, done, peer.displayName))
            if (left > 0) append(tr(R.string.faltam, left))
            if (large > 0) append(tr(R.string.sao_grandes_demais, large))
            problem?.let { append(" $it") }
        }
    }

    /** null quando a foto chegou inteira; senão, o motivo para parar. */
    private suspend fun upload(context: Context, peer: Peer, photo: Photo): String? {
        val graph = context.graph
        val input = runCatching { context.contentResolver.openInputStream(photo.uri) }.getOrNull() ?: return null
        return input.use { stream ->
            val total = ((photo.size + PART_BYTES - 1) / PART_BYTES).coerceAtLeast(1)
            for (index in 0 until total) {
                val bytes = stream.readNBytes(PART_BYTES)
                // A foto de um pedaço só usa o pedido que a 0.8.0 já entende.
                val feature = if (total == 1L) {
                    Message.Feature("drawer-add", 0, 0, photo.name, bytes)
                } else {
                    Message.Feature("drawer-part", index, total, "${photo.id}|${photo.name}", bytes)
                }
                val answer = graph.askFor(peer, feature, 30_000)
                    ?: return@use if (total > 1 && index == 0L) {
                        tr(R.string.nao_respondeu_fotos_grandes_pedem_a, peer.displayName)
                    } else {
                        tr(R.string.a_conexao_com_caiu, peer.displayName)
                    }
                if (answer.b == 0L) return@use answer.text
            }
            null
        }
    }

    private fun photos(context: Context): List<Photo> {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE)
        val found = mutableListOf<Photo>()
        // O que veio da gaveta de outro aparelho não volta para ele.
        val where = "${MediaStore.Images.Media.RELATIVE_PATH} NOT LIKE ?"
        context.contentResolver.query(
            collection, columns, where, arrayOf("%${HomeDrawer.FOLDER}%"), "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                found += Photo(id, cursor.getString(1) ?: "foto-$id.jpg", cursor.getLong(2), ContentUris.withAppendedId(collection, id))
            }
        }
        return found
    }
}
