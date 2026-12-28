package io.github.nabikendo.synand.viewer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.next.MacrosDialog
import io.github.nabikendo.synand.next.ReaderScreen
import io.github.nabikendo.synand.next.TimerDialog
import io.github.nabikendo.synand.next.VoiceDialog
import synand.core.Caps
import synand.core.MediaAction
import synand.core.SessionAction

@Composable
fun SessionSheets(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    val close = { tools.sheet = null }
    when (val sheet = tools.sheet) {
        null -> Unit
        SessionSheet.Apps -> if (state.canTouch) AppsDialog(state, model, close)
        SessionSheet.Media -> if (state.canTouch) MediaDialog(state, model, close)
        SessionSheet.Bar -> BarDialog(close)
        SessionSheet.HandOver -> if (state.canTouch) HandOverDialog(state, model, close)
        SessionSheet.Macros -> if (state.canTouch) MacrosDialog(model, close)
        SessionSheet.Timer -> TimerDialog(model, close)
        SessionSheet.Voice -> if (state.canTouch) VoiceDialog(model, close)
        SessionSheet.Reader -> ReaderScreen(state, model, { tools.capture() }, close)
        is SessionSheet.Read -> ReadDialog(sheet.picture, close)
        is SessionSheet.Annotate -> AnnotateScreen(sheet.picture, tools.saveScreenshot, close)
    }
}

/** Aparelhos que podem continuar esta sessão. */
@Composable
private fun HandOverDialog(state: ViewerState, model: ViewerModel, onClose: () -> Unit) {
    val peers by LocalContext.current.graph.peers.all.collectAsStateWithLifecycle()
    val choices = peers.filter { it.fingerprint != model.currentLink()?.peer?.fingerprint && it.has(Caps.INVITE) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hand_over)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (choices.isEmpty()) R.string.hand_over_none else R.string.hand_over_help, state.peerName))
                choices.forEach { peer ->
                    Text(
                        peer.displayName,
                        Modifier.fillMaxWidth().clickable {
                            model.handOver(peer)
                            onClose()
                        }.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun AppsDialog(state: ViewerState, model: ViewerModel, onClose: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { model.askApps() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.open_app_on, state.peerName)) },
        text = {
            val apps = state.apps
            if (apps == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val found = apps.filter { search.isBlank() || it.label.contains(search.trim(), ignoreCase = true) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true)
                    if (found.isEmpty()) Text(stringResource(R.string.open_app_none))
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(found, key = { it.packageName }) { app ->
                            Text(
                                app.label,
                                Modifier.fillMaxWidth().clickable {
                                    model.openApp(app.packageName)
                                    onClose()
                                }.padding(vertical = 14.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun MediaDialog(state: ViewerState, model: ViewerModel, onClose: () -> Unit) {
    DisposableEffect(Unit) {
        model.watchMedia(true)
        onDispose { model.watchMedia(false) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.media)) },
        text = {
            val media = state.media
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                when {
                    media == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    !media.access -> Text(stringResource(R.string.media_no_access, state.peerName))
                    media.app.isEmpty() -> Text(stringResource(R.string.media_nothing))
                    else -> Column {
                        Text(media.title.ifBlank { media.app }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            media.artist.ifBlank { media.app },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (media != null && media.durationMs > 0) {
                    // Enquanto a pessoa arrasta, vale o dedo; ao soltar, volta a valer o player.
                    var dragged by remember { mutableStateOf<Float?>(null) }
                    val position = dragged ?: media.positionMs.toFloat()
                    Slider(
                        position.coerceIn(0f, media.durationMs.toFloat()), { dragged = it },
                        onValueChangeFinished = {
                            dragged?.let { model.media(MediaAction.SEEK, it.toLong()) }
                            dragged = null
                        },
                        enabled = media.canSeek,
                        valueRange = 0f..media.durationMs.toFloat(),
                    )
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Text(clock(position.toLong()), style = MaterialTheme.typography.labelMedium)
                        Text(clock(media.durationMs), style = MaterialTheme.typography.labelMedium)
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    MediaButton(R.drawable.ic_previous, R.string.media_previous) { model.media(MediaAction.PREVIOUS) }
                    MediaButton(R.drawable.ic_rewind, R.string.media_rewind) { model.media(MediaAction.REWIND) }
                    if (media?.playing == true) {
                        MediaButton(R.drawable.ic_pause, R.string.media_pause) { model.media(MediaAction.PLAY_PAUSE) }
                    } else {
                        MediaButton(R.drawable.ic_play, R.string.media_play) { model.media(MediaAction.PLAY_PAUSE) }
                    }
                    MediaButton(R.drawable.ic_forward, R.string.media_forward) { model.media(MediaAction.FORWARD) }
                    MediaButton(R.drawable.ic_next, R.string.media_next) { model.media(MediaAction.NEXT) }
                }
                if (!media?.extras.isNullOrEmpty()) {
                    Text(stringResource(R.string.media_extras), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        media.extras.forEach { extra ->
                            FilledTonalButton({ model.media(MediaAction.EXTRA, extra = extra.id) }) { Text(extra.label) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun MediaButton(icon: Int, label: Int, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), stringResource(label)) }
}

private fun clock(ms: Long): String {
    val seconds = ms / 1000
    val hours = seconds / 3600
    return if (hours > 0) "%d:%02d:%02d".format(hours, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
private fun ReadDialog(picture: Bitmap, onClose: () -> Unit) {
    val context = LocalContext.current
    val reading by produceState<Result<ScreenReading>?>(null, picture) { value = runCatching { readScreen(picture) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.read_screen)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                val result = reading
                val found = result?.getOrNull()
                when {
                    result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    found == null -> Text(stringResource(R.string.read_failed))
                    found.text.isBlank() && found.links.isEmpty() && found.codes.isEmpty() -> Text(stringResource(R.string.read_nothing))
                    else -> {
                        if (found.links.isNotEmpty()) {
                            Text(stringResource(R.string.read_links), style = MaterialTheme.typography.labelLarge)
                            // O endereço inteiro fica à vista: a pessoa decide sabendo para onde vai.
                            found.links.forEach { link -> FilledTonalButton({ openLink(context, link) }) { Text(link) } }
                        }
                        if (found.codes.isNotEmpty()) {
                            Text(stringResource(R.string.read_codes), style = MaterialTheme.typography.labelLarge)
                            found.codes.forEach { SelectionContainer { Text(it) } }
                        }
                        if (found.text.isNotBlank()) {
                            Text(stringResource(R.string.read_text), style = MaterialTheme.typography.labelLarge)
                            SelectionContainer { Text(found.text) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val text = reading?.getOrNull()?.let { it.text.ifBlank { (it.codes + it.links).joinToString("\n") } }.orEmpty()
            TextButton({
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Synand", text))
                onClose()
            }, enabled = text.isNotEmpty()) { Text(stringResource(R.string.read_copy)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

private fun openLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        context.graph.inbox.events.tryEmit(context.getString(R.string.no_browser))
    }
}

/** Escolha dos botões da barra: os de cima já estão nela, na ordem em que aparecem. */
@Composable
private fun BarDialog(onClose: () -> Unit) {
    val preferences = LocalContext.current.graph.preferences
    val chosen by preferences.sessionBar.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.bar_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.bar_help, SessionAction.MAX_IN_BAR),
                    Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                chosen.forEachIndexed { index, action ->
                    BarRow(action) {
                        IconButton({
                            preferences.setSessionBar(chosen.toMutableList().apply { add(index - 1, removeAt(index)) })
                        }, enabled = index > 0) { Icon(painterResource(R.drawable.ic_up), stringResource(R.string.bar_up, stringResource(action.look.label))) }
                        IconButton({ preferences.setSessionBar(chosen - action) }) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.bar_remove, stringResource(action.look.label)))
                        }
                    }
                }
                Text(
                    stringResource(R.string.bar_more),
                    Modifier.padding(top = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
                (SessionAction.entries - chosen.toSet()).forEach { action ->
                    BarRow(action) {
                        IconButton({ preferences.setSessionBar(chosen + action) }, enabled = chosen.size < SessionAction.MAX_IN_BAR) {
                            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.bar_add, stringResource(action.look.label)))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.done_action)) } },
        dismissButton = {
            TextButton({ preferences.setSessionBar(SessionAction.DEFAULT_BAR) }) { Text(stringResource(R.string.bar_reset)) }
        },
    )
}

@Composable
private fun BarRow(action: SessionAction, buttons: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(painterResource(action.look.icon), null)
        Text(stringResource(action.look.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        buttons()
    }
}
