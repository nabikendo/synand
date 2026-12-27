package io.github.nabikendo.synand.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
fun HomeScreen(snackbar: SnackbarHostState, onShowCode: () -> Unit, onScan: () -> Unit, onSettings: () -> Unit) {
    val graph = LocalContext.current.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val visible by graph.discovery.visible.collectAsStateWithLifecycle()
    val hosting by graph.host.state.collectAsStateWithLifecycle()
    val update by graph.updater.updates.collectAsStateWithLifecycle()
    val setup = rememberSetup()

    Page(
        stringResource(R.string.my_devices),
        subtitle = stringResource(R.string.this_device, remember { graph.deviceName() }),
        action = { BarButton(R.drawable.ic_settings, R.string.settings, onSettings) },
        bottomBar = {
            ActionBar {
                PairButton(R.drawable.ic_qr, R.string.show_code, onShowCode)
                PairButton(R.drawable.ic_scan, R.string.scan_code, onScan)
            }
        },
        snackbar = snackbar,
        maxWidth = 880.dp,
    ) { padding ->
        // No celular fica uma coluna; no tablet, duas.
        LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(320.dp),
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalItemSpacing = 16.dp,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("sessao", span = StaggeredGridItemSpan.FullLine) { HostingCard(hosting, graph.host) }
            if (update.offer != null) {
                item("atualizacao", span = StaggeredGridItemSpan.FullLine) { UpdateCard(update, Modifier.animateItem()) }
            }
            if (peers.isEmpty()) {
                item("vazio", span = StaggeredGridItemSpan.FullLine) { NoDevices(graph.isTablet, Modifier.animateItem()) }
            }
            // O usado por último vem primeiro.
            items(peers.asReversed(), key = { it.fingerprint }) { peer ->
                PeerCard(peer, Discovery.serviceName(peer.fingerprint) in visible, Modifier.animateItem()) {
                    graph.peers.remove(peer.fingerprint)
                }
            }
            if (!setup.isComplete) {
                item("preparo") {
                    Column(Modifier.animateItem()) {
                        SectionTitle(R.string.to_be_controlled)
                        SetupCards(setup, onlyPending = true)
                    }
                }
            }
        }
    }
}

/** Aparece quando outro aparelho pede ou está vendo esta tela. */
@Composable
private fun HostingCard(state: HostController.State, host: HostController) {
    // Guarda o último estado ativo, para o cartão não ficar vazio enquanto some.
    var last by remember { mutableStateOf(state) }
    LaunchedEffect(state) { if (state !is HostController.State.Idle) last = state }
    val shown = if (state is HostController.State.Idle) last else state
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        state !is HostController.State.Idle,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) {
        val (title, action, onClick) = when (shown) {
            is HostController.State.Idle -> return@AnimatedVisibility
            is HostController.State.AwaitingConsent ->
                Triple(stringResource(R.string.wants_to_see, shown.peerName), R.string.confirm, host::askConsent)
            is HostController.State.Mirroring ->
                Triple(stringResource(R.string.mirroring_to, shown.peerName), R.string.stop, host::stop)
        }
        Surface(shape = MaterialTheme.shapes.extraLargeIncreased, color = MaterialTheme.colorScheme.primaryContainer) {
            Row(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMediumEmphasized)
                Button(onClick, ButtonDefaults.shapes()) { Text(stringResource(action)) }
            }
        }
    }
}

@Composable
private fun NoDevices(thisIsTablet: Boolean, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 24.dp),
        Arrangement.spacedBy(24.dp),
        Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            DevicePicture(thisIsTablet, lit = true, Modifier.height(if (thisIsTablet) 128.dp else 152.dp))
            DevicePicture(!thisIsTablet, lit = false, Modifier.height(if (thisIsTablet) 152.dp else 128.dp))
        }
        Text(
            stringResource(R.string.no_devices),
            Modifier.widthIn(max = 420.dp),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PeerCard(peer: Peer, isVisible: Boolean, modifier: Modifier, onRemove: () -> Unit) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    fun open(watchOnly: Boolean) = context.startActivity(ViewerActivity.intent(context, peer.fingerprint, watchOnly))

    ContentCard(modifier) {
        Box(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 12.dp), Alignment.Center) {
            DevicePicture(peer.isTablet, isVisible, Modifier.height(148.dp))
        }
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(peer.name, style = MaterialTheme.typography.titleLargeEmphasized)
                Text(
                    stringResource(if (isVisible) R.string.device_available else R.string.device_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PeerMenu(onWatch = { open(watchOnly = true) }, onUnpair = { confirming = true })
        }
        MainButton(
            R.string.see_and_control,
            { open(watchOnly = false) },
            Modifier.fillMaxWidth().padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 20.dp),
            // Longe do Wi-Fi a tentativa ainda é possível, só não é o mais provável de funcionar.
            colors = if (isVisible) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
        )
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
private fun PeerMenu(onWatch: () -> Unit, onUnpair: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more_options)) }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            DropdownMenuItem(
                { Text(stringResource(R.string.watch_only)) },
                { open = false; onWatch() },
                leadingIcon = { Icon(painterResource(R.drawable.ic_watch), null) },
            )
            DropdownMenuItem(
                { Text(stringResource(R.string.unpair)) },
                { open = false; onUnpair() },
                leadingIcon = { Icon(painterResource(R.drawable.ic_close), null) },
            )
        }
    }
}

@Composable
private fun RowScope.PairButton(icon: Int, label: Int, onClick: () -> Unit) {
    // Com letras grandes, o texto quebra em duas linhas em vez de sair da barra.
    TextButton(
        onClick,
        ButtonDefaults.shapes(),
        Modifier.weight(1f, fill = false),
        colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
    ) {
        Icon(painterResource(icon), null, Modifier.padding(end = 8.dp))
        Text(stringResource(label))
    }
}

/** O que falta para este aparelho poder ser controlado. */
class Setup(val controlOn: Boolean, val notificationsOn: Boolean, val askNotifications: () -> Unit) {
    val isComplete get() = controlOn && notificationsOn
}

@Composable
fun rememberSetup(): Setup {
    val context = LocalContext.current
    val control by ControlService.current.collectAsStateWithLifecycle()
    var granted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    return Setup(control != null, granted) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
fun SetupCards(setup: Setup, onlyPending: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!setup.controlOn || !onlyPending) ControlCard(setup.controlOn)
        if (!setup.notificationsOn || !onlyPending) NotificationCard(setup)
    }
}

@Composable
private fun ControlCard(enabled: Boolean) {
    val context = LocalContext.current
    SetupCard(R.string.control_title, if (enabled) R.string.control_on else R.string.control_off, enabled) {
        Button({ context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, ButtonDefaults.shapes()) {
            Text(stringResource(R.string.open_accessibility))
        }
        Text(stringResource(R.string.restricted_help), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }, ButtonDefaults.shapes()) { Text(stringResource(R.string.open_app_info)) }
    }
}

@Composable
private fun NotificationCard(setup: Setup) {
    val done = setup.notificationsOn
    SetupCard(R.string.notifications, if (done) R.string.notifications_on else R.string.notifications_off, done) {
        Button(setup.askNotifications, ButtonDefaults.shapes()) { Text(stringResource(R.string.allow)) }
    }
}

/** Mostra só o estado quando está pronto e o passo a passo quando falta algo. */
@Composable
private fun SetupCard(title: Int, body: Int, done: Boolean, steps: @Composable () -> Unit) {
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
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
