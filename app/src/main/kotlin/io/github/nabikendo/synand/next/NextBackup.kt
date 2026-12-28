package io.github.nabikendo.synand.next

import android.content.Context
import android.provider.MediaStore
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import synand.core.Caps
import synand.core.Message

/**
 * Backup de fotos entre aparelhos (24): copia as fotos recentes deste aparelho para a
 * gaveta da casa e manda para os pareados novos (drawer-add, até 2 MiB por foto —
 * foto maior fica só na gaveta local e vai pelo envio de arquivos normal).
 * Só roda com o opt-in "photo_backup" ligado neste aparelho.
 */
object NextBackup {
    suspend fun run(context: Context): String = withContext(Dispatchers.IO) {
        if (!NextPrefs.getBoolean(context, "photo_backup", false)) {
            return@withContext "Backup de fotos desligado neste aparelho."
        }
        val graph = context.graph
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
        )
        var copied = 0
        var sent = 0
        var skipped = 0
        val peers = graph.peers.all.value.filter { it.has(Caps.NEXT) && !it.guest }
        runCatching {
            resolver.query(
                collection, projection, null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && count < 50) {
                    count++
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1) ?: "foto-$id.jpg"
                    val size = cursor.getLong(2)
                    val uri = android.content.ContentUris.withAppendedId(collection, id)
                    val bytes = runCatching {
                        resolver.openInputStream(uri)?.use { it.readBytes() }
                    }.getOrNull()
                    if (bytes == null) { skipped++; continue }
                    if (graph.nextNet.drawer.addBytes(name, bytes) != null) copied++
                    if (size in 1..2_000_000 && peers.isNotEmpty()) {
                        for (peer in peers) {
                            val result = graph.askFeature(
                                peer, Message.Feature("drawer-add", 0, 0, name, bytes),
                            )
                            if (result != null) sent++
                        }
                    } else if (size > 2_000_000) skipped++
                }
            }
        }
        "Backup: $copied foto(s) na gaveta, $sent envio(s) para pareados" +
            if (skipped > 0) ", $skipped pulada(s) (grande demais ou ilegível)." else "."
    }
}
