package io.github.nabikendo.synand.ui

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.unit.dp

/** Aceita arquivos soltos aqui, vindos da outra tela ou de outro app, e marca o lugar enquanto eles passam por cima. */
@Composable
fun Modifier.fileDrop(enabled: Boolean, onFiles: (List<Uri>) -> Unit): Modifier {
    if (!enabled) return this
    val activity = LocalActivity.current
    val deliver by rememberUpdatedState(onFiles)
    var over by remember { mutableStateOf(false) }
    val target = remember(activity) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                over = true
            }

            override fun onExited(event: DragAndDropEvent) {
                over = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                over = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val drag = event.toAndroidDragEvent()
                val clip = drag.clipData ?: return false
                // A leitura vale enquanto esta tela existir.
                activity?.requestDragAndDropPermissions(drag)
                // Só conteúdo entregue pelo outro app: um endereço file:// poderia apontar para dados do próprio Synand.
                val files = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.filter { it.scheme == "content" }
                if (files.isEmpty()) return false
                deliver(files)
                return true
            }
        }
    }
    val marked = if (over) border(4.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraLargeIncreased) else this
    return marked.dragAndDropTarget(
        shouldStartDragAndDrop = { event ->
            // Texto e links têm caminho próprio; aqui só arquivos.
            val description = event.toAndroidDragEvent().clipDescription
            description != null && !(description.mimeTypeCount == 1 && description.hasMimeType("text/plain"))
        },
        target = target,
    )
}
