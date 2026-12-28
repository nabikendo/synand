package io.github.nabikendo.synand.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.net.Cable
import io.github.nabikendo.synand.net.Discovery
import synand.core.HomeItem
import synand.core.HomeKind
import synand.core.Peer

/** Um caminho de conexão além do Wi-Fi: ícone, situação e o que dá para fazer. */
@Composable
private fun LinkCard(icon: Int, title: Int, text: String, busy: Boolean = false, action: @Composable () -> Unit = {}) {
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (busy) Wave()
            action()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Wave() = LinearWavyProgressIndicator(Modifier.fillMaxWidth())

/** Só aparece com um cabo ligado a outro aparelho. */
@Composable
fun CableCard(state: Cable.State, peers: List<Peer>) {
    val cable = LocalContext.current.graph.cable
    when (state) {
        is Cable.State.None -> Unit
        is Cable.State.Plugged -> LinkCard(R.drawable.ic_cable, R.string.cable, stringResource(R.string.cable_plugged, state.name)) {
            Button(cable::connect, ButtonDefaults.shapes()) { Text(stringResource(R.string.cable_connect)) }
        }
        is Cable.State.Connecting -> LinkCard(R.drawable.ic_cable, R.string.cable, stringResource(R.string.cable_connecting), busy = true)
        is Cable.State.Connected -> {
            val peer = peers.find { Discovery.serviceName(it.fingerprint) == state.serviceName }
            val text = if (peer == null) stringResource(R.string.cable_unpaired) else stringResource(R.string.cable_connected, peer.displayName)
            LinkCard(R.drawable.ic_cable, R.string.cable, text)
        }
        is Cable.State.Failed -> LinkCard(R.drawable.ic_cable, R.string.cable, stringResource(R.string.cable_failed)) {
            FilledTonalButton(cable::connect, ButtonDefaults.shapes()) { Text(stringResource(R.string.retry)) }
        }
    }
}

/** Só aparece com a ligação sem roteador em uso. */
@Composable
fun DirectCard() {
    val direct = LocalContext.current.graph.direct
    val hosting by direct.hosting.collectAsStateWithLifecycle()
    val reachable by direct.reachable.collectAsStateWithLifecycle()
    if (!hosting && reachable.isEmpty()) return
    LinkCard(R.drawable.ic_wifi, R.string.direct_title, stringResource(if (hosting) R.string.direct_hosting else R.string.direct_joined)) {
        FilledTonalButton(direct::stop, ButtonDefaults.shapes()) { Text(stringResource(R.string.direct_stop)) }
    }
}

/** Pede a permissão de aparelhos por perto, se faltar, e só então faz [action]. */
@Composable
fun rememberDirectAccess(action: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) action() else context.graph.inbox.events.tryEmit(resources.getString(R.string.direct_permission))
    }
    return { if (context.graph.direct.allowed) action() else ask.launch(Manifest.permission.NEARBY_WIFI_DEVICES) }
}

/** Roteador, impressora e o que mais a rede anunciar. */
@Composable
fun HomePanel(items: List<HomeItem>) {
    val context = LocalContext.current
    val resources = LocalResources.current
    ContentCard {
        Column(Modifier.padding(vertical = 20.dp)) {
            Text(stringResource(R.string.home_network), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMediumEmphasized)
            Text(
                stringResource(R.string.home_network_help),
                Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            items.forEach { item ->
                val kind = stringResource(item.kind.label)
                ListItem(
                    leadingContent = { Icon(painterResource(item.kind.icon), null, tint = MaterialTheme.colorScheme.primary) },
                    supportingContent = {
                        val details = listOf(kind, item.host).drop(if (item.name.isBlank()) 1 else 0).filter(String::isNotBlank)
                        if (details.isNotEmpty()) Text(details.joinToString(", "))
                    },
                    trailingContent = {
                        val page = item.page
                        if (page != null) {
                            TextButton({
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, page.toUri()))
                                } catch (_: ActivityNotFoundException) {
                                    context.graph.inbox.events.tryEmit(resources.getString(R.string.no_browser))
                                }
                            }, ButtonDefaults.shapes()) { Text(stringResource(R.string.home_network_open)) }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) { Text(item.name.ifBlank { kind }, maxLines = 1) }
            }
        }
    }
}

private val HomeKind.label
    get() = when (this) {
        HomeKind.ROUTER -> R.string.kind_router
        HomeKind.PRINTER -> R.string.kind_printer
        HomeKind.SCANNER -> R.string.kind_scanner
        HomeKind.CAST -> R.string.kind_cast
        HomeKind.SPEAKER -> R.string.kind_speaker
        HomeKind.SMART_HOME -> R.string.kind_smart
        HomeKind.STORAGE -> R.string.kind_storage
    }

private val HomeKind.icon
    get() = when (this) {
        HomeKind.ROUTER -> R.drawable.ic_router
        HomeKind.PRINTER, HomeKind.SCANNER -> R.drawable.ic_printer
        HomeKind.CAST -> R.drawable.ic_tv
        HomeKind.SPEAKER -> R.drawable.ic_volume
        HomeKind.SMART_HOME -> R.drawable.ic_home
        HomeKind.STORAGE -> R.drawable.ic_file
    }
