package io.github.nabikendo.synand.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.launch
import synand.core.DetectedTv
import synand.core.DeviceKind

/** O Wi-Fi em uso, as TVs e o que mais a rede anuncia. */
@Composable
fun NetworkScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val tvs by graph.tvDiscovery.found.collectAsStateWithLifecycle()
    val home by graph.home.items.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { graph.tvDiscovery.search() }
    Page(stringResource(R.string.network_title), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            WifiDiagnostics()
            if (tvs.isNotEmpty()) DetectedTvs(tvs)
            if (home.isNotEmpty()) HomePanel(home)
            if (tvs.isEmpty() && home.isEmpty()) {
                Text(
                    stringResource(R.string.network_empty), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DetectedTvs(tvs: List<DetectedTv>) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    var macFor by remember { mutableStateOf<DetectedTv?>(null) }
    var macText by remember { mutableStateOf("") }
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.detected_tvs), style = MaterialTheme.typography.titleMediumEmphasized)
            Text(
                stringResource(R.string.detected_tv_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            tvs.forEach { tv ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    DevicePicture(DeviceKind.TV, lit = true, Modifier.height(44.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tv.name, style = MaterialTheme.typography.titleSmallEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(tv.manufacturer, tv.model, tv.host).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            if (tv.canWake) {
                                scope.launch {
                                    if (graph.tvDiscovery.wake(tv)) {
                                        graph.inbox.events.tryEmit(resources.getString(R.string.wake_sent, tv.name))
                                    }
                                }
                            } else {
                                macFor = tv
                                macText = ""
                            }
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.wake_tv)) }
                }
            }
        }
    }
    macFor?.let { tv ->
        AlertDialog(
            onDismissRequest = { macFor = null },
            title = { Text(tv.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.wake_no_mac))
                    OutlinedTextField(macText, { macText = it }, label = { Text(stringResource(R.string.tv_mac)) }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton({
                    graph.tvDiscovery.setManualMac(tv.host, macText.trim())
                    macFor = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ macFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun WifiDiagnostics() {
    val context = LocalContext.current
    val graph = context.graph
    val visible by graph.discovery.visible.collectAsStateWithLifecycle()
    val latency by graph.peers.latency.collectAsStateWithLifecycle()
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val wifi = remember {
        val manager = context.getSystemService(android.net.wifi.WifiManager::class.java)
        @Suppress("DEPRECATION")
        manager.connectionInfo
    }
    Column {
        SectionTitle(R.string.wifi_diagnostics)
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
                val ssid = wifi?.ssid?.trim('"')
                if (!ssid.isNullOrBlank() && ssid != "<unknown ssid>") {
                    Text(stringResource(R.string.wifi_network, ssid), style = MaterialTheme.typography.titleSmallEmphasized)
                }
                wifi?.let {
                    Text(
                        stringResource(R.string.wifi_signal, it.rssi, it.linkSpeed),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val ghz = it.frequency / 1000.0
                    Text(
                        stringResource(R.string.wifi_band, "%.1f".format(ghz)) +
                            if (it.frequency < 4000) stringResource(R.string.wifi_band_tip) else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    stringResource(R.string.wifi_devices, visible.size, peers.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
                peers.forEach { peer ->
                    latency[peer.fingerprint]?.let { ms ->
                        Text(
                            peer.displayName + ": " + stringResource(R.string.latency_ms, ms),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Text(
                    stringResource(R.string.wifi_same_network),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
