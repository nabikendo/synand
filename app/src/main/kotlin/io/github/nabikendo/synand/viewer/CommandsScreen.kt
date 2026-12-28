package io.github.nabikendo.synand.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.ui.MainButton
import synand.core.RemoteButton
import synand.core.Route
import synand.core.TextAction

/** Controle sem imagem: serve quando só há Bluetooth, ou quando não é preciso ver a tela. */
@Composable
fun CommandsScreen(state: ViewerState, model: ViewerModel) {
    BackHandler { model.disconnect() }
    val inbox = LocalContext.current.graph.inbox
    var text by rememberSaveable { mutableStateOf("") }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().imePadding().padding(24.dp),
            Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.commands_title, state.peerName), style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = TextAlign.Center)
            val details = listOfNotNull(
                stringResource(R.string.route_bluetooth).takeIf { state.route == Route.BLUETOOTH },
                if (state.battery >= 0) stringResource(R.string.battery_level, state.battery) else null,
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            if (!state.controlEnabled) {
                Text(stringResource(R.string.control_disabled, state.peerName), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Control(R.drawable.ic_back, R.string.back) { model.press(RemoteButton.BACK) }
                Control(R.drawable.ic_home, R.string.home) { model.press(RemoteButton.HOME) }
                Control(R.drawable.ic_recents, R.string.recents) { model.press(RemoteButton.RECENTS) }
                Control(R.drawable.ic_notifications, R.string.notifications) { model.press(RemoteButton.NOTIFICATIONS) }
            }
            Surface(shape = MaterialTheme.shapes.extraLargeIncreased, color = MaterialTheme.colorScheme.surfaceContainerHighest) { PadKeys(model) }
            OutlinedTextField(text, { text = it }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(stringResource(R.string.commands_text)) })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({
                    model.sendText(text)
                    text = ""
                }) { Text(stringResource(R.string.keyboard_send)) }
                TextButton({ model.textKey(TextAction.BACKSPACE) }) { Text("⌫") }
                TextButton({ model.textKey(TextAction.ENTER) }) { Text("⏎") }
                TextButton({ model.currentLink()?.let(inbox::sendClipboard) }) { Text(stringResource(R.string.clipboard_send)) }
            }
            Text(stringResource(R.string.keyboard_hint), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            MainButton(R.string.stop, model::disconnect)
        }
    }
}
