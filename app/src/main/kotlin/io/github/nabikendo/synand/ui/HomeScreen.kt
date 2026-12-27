package io.github.nabikendo.synand.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.net.Discovery
import io.github.nabikendo.synand.viewer.ViewerActivity
import synand.core.Peer

@Composable
fun HomeScreen(snackbar: SnackbarHostState, onShowCode: () -> Unit, onScan: () -> Unit) {
    val graph = LocalContext.current.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val visible by graph.discovery.visible.collectAsStateWithLifecycle()
    val hosting by graph.host.state.collectAsStateWithLifecycle()
    val control by ControlService.current.collectAsStateWithLifecycle()

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                    Text(
                        stringResource(R.string.this_device, remember { graph.deviceName() }),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HostingCard(hosting, graph.host)

                Text(stringResource(R.string.my_devices), style = MaterialTheme.typography.titleMedium)
                if (peers.isEmpty()) {
                    Text(stringResource(R.string.no_devices), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                for (peer in peers) {
                    PeerCard(peer, Discovery.serviceName(peer.fingerprint) in visible) { graph.peers.remove(peer.fingerprint) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PairButton(R.drawable.ic_qr, R.string.show_code, onShowCode, Modifier.weight(1f))
                    PairButton(R.drawable.ic_scan, R.string.scan_code, onScan, Modifier.weight(1f))
                }

                Text(stringResource(R.string.to_be_controlled), style = MaterialTheme.typography.titleMedium)
                ControlCard(enabled = control != null)
                NotificationCard()
            }
        }
    }
}

@Composable
private fun HostingCard(state: HostController.State, host: HostController) {
    val (title, action, onClick) = when (state) {
        is HostController.State.Idle -> return
        is HostController.State.AwaitingConsent ->
            Triple(stringResource(R.string.wants_to_see, state.peerName), R.string.confirm, host::askConsent)
        is HostController.State.Mirroring ->
            Triple(stringResource(R.string.mirroring_to, state.peerName), R.string.stop, host::stop)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Button(onClick) { Text(stringResource(action)) }
        }
    }
}

@Composable
private fun PeerCard(peer: Peer, isVisible: Boolean, onRemove: () -> Unit) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Column {
                Text(peer.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (isVisible) R.string.device_available else R.string.device_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ context.startActivity(ViewerActivity.intent(context, peer.fingerprint)) }) {
                    Text(stringResource(R.string.see_and_control))
                }
                TextButton({ confirming = true }) { Text(stringResource(R.string.unpair)) }
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.unpair_title, peer.name)) },
            text = { Text(stringResource(R.string.unpair_body)) },
            confirmButton = { TextButton(onRemove) { Text(stringResource(R.string.unpair)) } },
            dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PairButton(icon: Int, label: Int, onClick: () -> Unit, modifier: Modifier) {
    OutlinedButton(onClick, modifier) {
        Icon(painterResource(icon), null, Modifier.padding(end = 8.dp))
        Text(stringResource(label))
    }
}

@Composable
private fun ControlCard(enabled: Boolean) {
    val context = LocalContext.current
    SetupCard(R.string.control_title, if (enabled) R.string.control_on else R.string.control_off, enabled) {
        Button({ context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
            Text(stringResource(R.string.open_accessibility))
        }
        Text(stringResource(R.string.restricted_help), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }) { Text(stringResource(R.string.open_app_info)) }
    }
}

@Composable
private fun NotificationCard() {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    SetupCard(R.string.notifications, if (granted) R.string.notifications_on else R.string.notifications_off, granted) {
        Button({ ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text(stringResource(R.string.allow)) }
    }
}

/** Mostra só o estado quando está pronto e o passo a passo quando falta algo. */
@Composable
private fun SetupCard(title: Int, body: Int, done: Boolean, steps: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (done) Icon(painterResource(R.drawable.ic_check), stringResource(R.string.done), tint = MaterialTheme.colorScheme.primary)
            }
            if (!done) steps()
        }
    }
}
