package io.github.nabikendo.synand.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.next.NextToggleRow
import synand.core.Peer
import synand.core.PeerPermission

/** O que este aparelho pareado pode fazer aqui sem perguntar. Vale na hora, até com ele conectado. */
@Composable
internal fun PeerPermissionsDialog(peer: Peer, onClose: () -> Unit) {
    val store = LocalContext.current.graph.peers
    val peers by store.all.collectAsStateWithLifecycle()
    val current = peers.firstOrNull { it.fingerprint == peer.fingerprint } ?: return
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.peer_permissions_of, current.displayName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.peer_permissions_intro), Modifier.padding(bottom = 8.dp))
                PeerPermission.entries.forEach { permission ->
                    val (title, help) = when (permission) {
                        PeerPermission.COMMAND -> R.string.peer_command to R.string.peer_command_help
                        PeerPermission.READ_DRAWER -> R.string.peer_read_drawer to R.string.peer_read_drawer_help
                        PeerPermission.ADD_TO_DRAWER -> R.string.peer_add_drawer to R.string.peer_add_drawer_help
                    }
                    NextToggleRow(stringResource(title), stringResource(help), permission in current.permissions, { on ->
                        store.update(peer.fingerprint) { it.copy(permissions = if (on) it.permissions + permission else it.permissions - permission) }
                    })
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}
