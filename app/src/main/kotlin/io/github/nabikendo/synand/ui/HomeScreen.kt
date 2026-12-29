package io.github.nabikendo.synand.ui

import synand.core.EndReason
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.appVersion
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.net.Cable
import io.github.nabikendo.synand.net.Discovery
import io.github.nabikendo.synand.statusMessage
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.viewer.SideBySideActivity
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerMode
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.Caps
import synand.core.DetectedTv
import synand.core.DeviceKind
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Message
import synand.core.Peer
import synand.core.formatBytes
import synand.core.versionMismatch

private enum class DeviceFilter(val label: Int) {
    ALL(R.string.filter_all), ONLINE(R.string.filter_online), FAVORITES(R.string.filter_favorites), TVS(R.string.filter_tvs)
}

@Composable
fun HomeScreen(
    snackbar: SnackbarHostState,
    onSettings: () -> Unit,
    onHistory: () -> Unit,
    onNews: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val visible by graph.discovery.visible.collectAsStateWithLifecycle()
    val hosting by graph.host.state.collectAsStateWithLifecycle()
    val recording by graph.host.recording.collectAsStateWithLifecycle()
    val update by graph.updater.updates.collectAsStateWithLifecycle()
    val tvs by graph.tvDiscovery.found.collectAsStateWithLifecycle()
    val cable by graph.cable.state.collectAsStateWithLifecycle()
    val direct by graph.direct.reachable.collectAsStateWithLifecycle()
    val home by graph.home.items.collectAsStateWithLifecycle()
    val setup = rememberSetup()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(DeviceFilter.ALL) }
    val cableName = (cable as? Cable.State.Connected)?.serviceName
    fun isOnline(peer: Peer): Boolean {
        val name = Discovery.serviceName(peer.fingerprint)
        return name in visible || name == cableName || peer.fingerprint in direct
    }

    // Aparelho ao alcance: pergunta bateria/versão e mede a latência para o cartão.
    LaunchedEffect(visible.keys, cableName, direct.keys) {
        graph.tvDiscovery.search()
        peers.filter(::isOnline).forEach { peer ->
            launch { graph.probe(peer) }
        }
    }

    val online = peers.count(::isOnline)
    val shown = peers
        .filter { peer ->
            when (filter) {
                DeviceFilter.ALL -> true
                DeviceFilter.ONLINE -> isOnline(peer)
                DeviceFilter.FAVORITES -> peer.favorite
                DeviceFilter.TVS -> peer.kind == DeviceKind.TV
            } && (query.isBlank() || peer.displayName.contains(query, ignoreCase = true))
        }
        .sortedWith(
            compareByDescending<Peer> { it.favorite }
                .thenByDescending { isOnline(it) }
                .thenByDescending { it.lastSeenMs },
        )

    Page(
        stringResource(R.string.connections),
        // Com a barra lateral aberta, Configurações já está nela.
        action = { if (LocalNavPlacement.current != NavPlacement.SIDE) BarButton(R.drawable.ic_settings, R.string.settings, onSettings) },
        snackbar = snackbar,
        maxWidth = 1240.dp,
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 980.dp
            Row(Modifier.fillMaxSize()) {
                LazyVerticalStaggeredGrid(
                    StaggeredGridCells.Adaptive(300.dp),
                    Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = padding,
                    verticalItemSpacing = 16.dp,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item("sessao", span = StaggeredGridItemSpan.FullLine) {
                        HostingCard(hosting, recording, graph.host)
                    }
                    if (cable !is Cable.State.None) {
                        item("cabo", span = StaggeredGridItemSpan.FullLine) { CableCard(cable, peers) }
                    }
                    item("direta", span = StaggeredGridItemSpan.FullLine) { DirectCard() }
                    if (update.offer != null) {
                        item("atualizacao", span = StaggeredGridItemSpan.FullLine) {
                            UpdateCard(update, onNews, Modifier.animateItem())
                        }
                    }
                    item("busca", span = StaggeredGridItemSpan.FullLine) {
                        Column(Modifier.animateItem(), Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    query, { query = it },
                                    Modifier.weight(1f),
                                    placeholder = { Text(stringResource(R.string.search_devices)) },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                                    singleLine = true,
                                    shape = CircleShape,
                                )
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Row(
                                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                                    ) {
                                        StatusDot(online > 0)
                                        Text(
                                            stringResource(R.string.online_count, online, peers.size),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                            }
                            Filters(filter) { filter = it }
                        }
                    }
                    if (peers.isEmpty()) {
                        item("vazio", span = StaggeredGridItemSpan.FullLine) {
                            NoDevices(graph.isTablet, Modifier.animateItem())
                        }
                    }
                    items(shown, key = { it.fingerprint }) { peer ->
                        PeerCard(
                            peer,
                            isOnline(peer),
                            peers,
                            Modifier.animateItem(),
                        )
                    }
                    if (!wide && tvs.isNotEmpty()) {
                        item("tvs", span = StaggeredGridItemSpan.FullLine) { DetectedTvs(tvs) }
                    }
                    if (!wide) {
                        item("painel", span = StaggeredGridItemSpan.FullLine) { StatsPanel(onHistory) }
                    }
                    if (!wide && home.isNotEmpty()) {
                        item("casa", span = StaggeredGridItemSpan.FullLine) { HomePanel(home) }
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
                if (wide) {
                    Column(
                        Modifier.width(300.dp).fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(top = padding.calculateTopPadding(), end = 16.dp, bottom = 24.dp),
                        Arrangement.spacedBy(16.dp),
                    ) {
                        StatsPanel(onHistory)
                        if (tvs.isNotEmpty()) DetectedTvs(tvs)
                        if (home.isNotEmpty()) HomePanel(home)
                    }
                }
            }
        }
    }
}

/** Botões ligados: o escolhido muda de forma e de cor. */
@Composable
private fun Filters(current: DeviceFilter, onSelect: (DeviceFilter) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        DeviceFilter.entries.forEach { option ->
            ToggleButton(
                option == current, { onSelect(option) },
                Modifier.semantics { role = Role.RadioButton },
                shapes = when (option) {
                    DeviceFilter.entries.first() -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    DeviceFilter.entries.last() -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) { Text(stringResource(option.label), maxLines = 1) }
        }
    }
}

@Composable
private fun StatusDot(online: Boolean) {
    val transition = rememberInfiniteTransition(label = "pulso")
    val alpha by transition.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "alpha",
    )
    Box(
        Modifier.size(10.dp)
            .alpha(if (online) alpha else 0.5f)
            .background(if (online) Color(0xFF4CAF50) else MaterialTheme.colorScheme.outline, CircleShape),
    )
}

/** Painel lateral: este aparelho, tráfego da última sessão e acessos recentes. */
@Composable
private fun StatsPanel(onHistory: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val entries by graph.accessLog.entries.collectAsStateWithLifecycle()
    val reports by graph.accessLog.reports.collectAsStateWithLifecycle()
    val traffic by graph.accessLog.traffic.collectAsStateWithLifecycle()
    val own = remember { statusMessage(context) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    DevicePicture(graph.kind, lit = true, Modifier.height(64.dp))
                    Column(Modifier.weight(1f)) {
                        Text(graph.deviceName(), style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.this_device_card) + " · " + stringResource(R.string.synand_version, appVersion(context)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (own.battery >= 0) {
                    BigNumbers(listOf(batteryNumber(own.battery, own.charging)))
                    BatteryBar(own.battery, own.charging)
                }
                HealthLines(own)
            }
        }
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.session_stats), style = MaterialTheme.typography.titleMediumEmphasized)
                if (traffic.isEmpty()) {
                    // O tráfego só vale enquanto o app está aberto; o resumo da última sessão fica guardado.
                    if (reports.isEmpty()) {
                        Text(
                            stringResource(R.string.no_session_yet),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val peak = traffic.maxOf { it.bytesPerSecond }.coerceAtLeast(1)
                    val total = traffic.sumOf { it.bytesPerSecond }
                    val lineColor = MaterialTheme.colorScheme.primary
                    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                        val stepX = if (traffic.size > 1) size.width / (traffic.size - 1) else size.width
                        var previous: Offset? = null
                        traffic.forEachIndexed { index, sample ->
                            val point = Offset(
                                index * stepX,
                                size.height - (sample.bytesPerSecond.toFloat() / peak) * (size.height - 6.dp.toPx()) - 3.dp.toPx(),
                            )
                            previous?.let { drawLine(lineColor, it, point, strokeWidth = 3.dp.toPx()) }
                            previous = point
                        }
                    }
                    val fastest = bytesNumber(peak, stringResource(R.string.number_peak))
                    BigNumbers(
                        listOf(
                            bytesNumber(total, stringResource(R.string.number_data)),
                            BigNumber(fastest.value, fastest.unit + "/s", fastest.label),
                        ),
                    )
                }
                reports.firstOrNull()?.let { last ->
                    val numbers = latencyNumbers(last) + batteryNumbers(last.batteryUsed, null)
                    if (numbers.isNotEmpty()) BigNumbers(numbers)
                    FilledTonalButton(onHistory, ButtonDefaults.shapes()) { Text(stringResource(R.string.history_open)) }
                }
            }
        }
        if (entries.isNotEmpty()) {
            val recent = entries.take(5)
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                SectionTitle(R.string.access_log)
                recent.forEachIndexed { index, entry ->
                    GroupItem(index, recent.size) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                            Text(
                                stringResource(
                                    if (entry.hosting) R.string.access_hosting else R.string.access_viewing,
                                    entry.peerName,
                                ) + if (entry.guest) stringResource(R.string.access_guest) else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(
                                    R.string.access_duration,
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.startedAtMs)),
                                    entry.durationMin,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Espaço, memória e temperatura. O que o aparelho não informou não aparece. */
@Composable
private fun HealthLines(status: Message.Status) {
    if (status.storageFreeMb > 0) {
        StatLine(R.drawable.ic_file, stringResource(R.string.storage_free, formatBytes(status.storageFreeMb * 1024 * 1024)))
    }
    if (status.ramFreeMb > 0) {
        StatLine(R.drawable.ic_mirror, stringResource(R.string.ram_free, formatBytes(status.ramFreeMb * 1024 * 1024)))
    }
    status.temperatureTenths?.let { tenths ->
        // Acima disso o Android começa a reduzir brilho e desempenho.
        val hot = tenths >= 430
        StatLine(R.drawable.ic_temperature, stringResource(if (hot) R.string.temperature_hot else R.string.temperature, tenths / 10))
    }
}

/** A onda corre só enquanto carrega. */
@Composable
private fun BatteryBar(battery: Int, charging: Boolean) = LinearWavyProgressIndicator(
    progress = { battery / 100f },
    modifier = Modifier.fillMaxWidth(),
    color = if (battery <= 15 && !charging) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    amplitude = { if (charging) 1f else 0f },
)

@Composable
private fun StatLine(icon: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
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
private fun HostingCard(state: HostController.State, recording: String?, host: HostController) {
    val audience by host.audience.members.collectAsStateWithLifecycle()
    val asking by host.audience.asking.collectAsStateWithLifecycle()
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
                Triple(stringResource(shown.kind.request, shown.peerName), R.string.confirm, host::askConsent)
            is HostController.State.Mirroring ->
                Triple(stringResource(shown.kind.ongoing, shown.peerName), R.string.stop, host::stop)
        }
        Surface(shape = MaterialTheme.shapes.extraLargeIncreased, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMediumEmphasized)
                    Button(onClick, ButtonDefaults.shapes()) { Text(stringResource(action)) }
                }
                asking?.let { link ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.wants_to_watch, link.peer.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Button(host::askAudience, ButtonDefaults.shapes()) { Text(stringResource(R.string.confirm)) }
                    }
                }
                audience.forEach { member ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.also_watching, member.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        val remove = stringResource(R.string.stop_watching, member.name)
                        IconButton({ host.audience.remove(member.link, EndReason.FINISHED) }) { Icon(painterResource(R.drawable.ic_close), remove) }
                    }
                }
                if (recording != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(Color(0xFFFF3B30), CircleShape))
                        Text(
                            stringResource(R.string.recording_remote, recording),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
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
private fun PeerCard(peer: Peer, isVisible: Boolean, peers: List<Peer>, modifier: Modifier) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val graph = context.graph
    val latency by graph.peers.latency.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var mismatchOpen by remember { mutableStateOf(false) }
    var choosingPair by remember { mutableStateOf(false) }
    var photoTick by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }

    fun open(watchOnly: Boolean, mode: ViewerMode = ViewerMode.CONTROL) =
        context.startActivity(ViewerActivity.intent(context, peer.fingerprint, watchOnly, mode))

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        graph.peers.photoFile(peer.fingerprint).outputStream().use { input.copyTo(it) }
                    }
                }
                withContext(Dispatchers.Main) { photoTick++ }
            }
        }
    }
    fun sendFiles(uris: List<Uri>, print: Boolean = false) {
        if (uris.isNotEmpty()) {
            scope.launch {
                val link = graph.connectForFile(peer)
                if (link == null) {
                    graph.inbox.events.tryEmit(
                        resources.getString(R.string.ended_unreachable, peer.displayName),
                    )
                } else {
                    val ownLink = graph.sessionWith(peer.fingerprint) !== link
                    graph.inbox.sendFiles(link, uris, print) { if (ownLink) link.close() }
                }
            }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { sendFiles(it) }
    val pickPaper = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { sendFiles(listOfNotNull(it), print = true) }
    var extras by remember { mutableStateOf(false) }

    fun invite(mode: InviteMode) {
        val events = graph.inbox.events
        events.tryEmit(resources.getString(R.string.invite_sent, peer.displayName))
        scope.launch {
            val message = when (graph.invite(peer, mode)) {
                InviteAnswer.OPENED -> if (mode == InviteMode.SCAN) R.string.scan_opened else R.string.invite_opened
                InviteAnswer.NEEDS_TAP -> R.string.invite_needs_tap
                InviteAnswer.BUSY -> R.string.ended_busy
                InviteAnswer.UNKNOWN_DEVICE -> R.string.ended_not_paired
                null -> R.string.invite_not_supported
            }
            events.tryEmit(resources.getString(message, peer.displayName))
        }
    }
    val joinDirect = rememberDirectAccess {
        scope.launch {
            graph.inbox.events.tryEmit(resources.getString(R.string.direct_joining, peer.displayName))
            if (!graph.joinDirect(peer)) graph.inbox.events.tryEmit(resources.getString(R.string.direct_join_failed, peer.displayName))
        }
    }

    val health by graph.peers.health.collectAsStateWithLifecycle()
    val mismatch = versionMismatch(appVersion(context), peer.appVersion, peer.capabilities)
    ContentCard(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (focused) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraLargeIncreased)
                } else {
                    Modifier
                },
            )
            .focusable()
            .fileDrop(true) { sendFiles(it) },
    ) {
        // Cabeçalho com foto, última imagem ou desenho do aparelho sobre um fundo colorido.
        Box(
            Modifier.fillMaxWidth().height(190.dp)
                .background(if (LocalStyle.current == AppStyle.GLASS) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer),
        ) {
            val photo = remember(peer.fingerprint, photoTick) {
                graph.peers.photoFile(peer.fingerprint).takeIf { it.exists() }
                    ?: graph.peers.lastImageFile(peer.fingerprint).takeIf { it.exists() }
            }
            val bitmap = remember(photo?.path, photo?.lastModified()) {
                photo?.let { decodeDownsampled(it) }
            }
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(), null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))),
                    ),
                )
            } else {
                DeviceBackdrop(isVisible) {
                    DevicePicture(peer.kind, isVisible, Modifier.height(148.dp))
                }
            }
            Surface(
                Modifier.align(Alignment.TopStart).padding(14.dp),
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.45f),
                contentColor = Color.White,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
                ) {
                    StatusDot(isVisible)
                    Text(
                        stringResource(if (isVisible) R.string.online else R.string.offline),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (peer.favorite) {
                Icon(
                    painterResource(R.drawable.ic_star), stringResource(R.string.favorite),
                    Modifier.align(Alignment.TopEnd).padding(14.dp),
                    tint = Color(0xFFFFC107),
                )
            }
        }
        Row(Modifier.padding(start = 20.dp, top = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(peer.displayName, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append(
                            stringResource(
                                when (peer.kind) {
                                    DeviceKind.TV -> R.string.device_tv
                                    DeviceKind.TABLET -> R.string.device_tablet
                                    DeviceKind.PHONE -> R.string.device_phone
                                    DeviceKind.UNKNOWN -> R.string.device_unknown
                                },
                            ),
                        )
                        append(" · ")
                        append(
                            if (peer.appVersion.isNotBlank()) {
                                stringResource(R.string.synand_version, peer.appVersion)
                            } else {
                                stringResource(R.string.version_old)
                            },
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                if (!isVisible && peer.lastSeenMs > 0) {
                    Text(
                        stringResource(
                            R.string.last_seen,
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(peer.lastSeenMs)),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PeerMenu(
                peer = peer,
                onWatch = { open(watchOnly = true) },
                onTouchpad = { open(watchOnly = false, ViewerMode.TOUCHPAD) },
                onRemote = { open(watchOnly = false, ViewerMode.REMOTE) },
                onRename = { renaming = true },
                onFavorite = { graph.peers.update(peer.fingerprint) { it.copy(favorite = !it.favorite) } },
                onPhoto = { pickPhoto.launch("image/*") },
                onRemovePhoto = {
                    graph.peers.photoFile(peer.fingerprint).delete()
                    photoTick++
                },
                onRing = {
                    scope.launch {
                        graph.inbox.events.tryEmit(resources.getString(R.string.ring_sent, peer.displayName))
                        if (!graph.ring(peer)) {
                            graph.inbox.events.tryEmit(resources.getString(R.string.ended_unreachable, peer.displayName))
                        }
                    }
                },
                onExtras = { extras = true },
                onSendFile = { pickFile.launch("*/*") },
                onListen = { open(watchOnly = true, ViewerMode.SPEAKER) },
                onShowThere = { invite(InviteMode.WATCH) },
                onPlayThere = { invite(InviteMode.LISTEN) },
                onSideBySide = { choosingPair = true }.takeIf { peers.size > 1 },
                onDirect = joinDirect.takeIf { !isVisible && graph.direct.supported && graph.direct.networkOf(peer.fingerprint) != null },
                onUnpair = { confirming = true },
            )
        }
        val delay = latency[peer.fingerprint]
        if (peer.battery >= 0 || delay != null) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                BigNumbers(
                    listOfNotNull(
                        if (peer.battery >= 0) batteryNumber(peer.battery, peer.charging) else null,
                        delay?.let { BigNumber(it.toString(), tr(R.string.ms), stringResource(R.string.number_delay)) },
                    ),
                )
                if (peer.battery >= 0) BatteryBar(peer.battery, peer.charging)
            }
        }
        health[peer.fingerprint]?.let { status ->
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) { HealthLines(status) }
        }
        if (mismatch) {
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                    .clickable { mismatchOpen = true },
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    stringResource(R.string.version_mismatch),
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        PeerActions(
            isVisible,
            onControl = { open(watchOnly = false) },
            onWatch = { open(watchOnly = true) },
            onTouchpad = { open(watchOnly = false, ViewerMode.TOUCHPAD) },
        )
        if (peer.kind == DeviceKind.TV && peer.has(Caps.INVITE)) {
            MainButton(
                R.string.show_on_tv, { invite(InviteMode.WATCH) },
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            )
        }
        if (peer.kind == DeviceKind.TV) {
            OutlinedButton(
                { open(watchOnly = false, ViewerMode.REMOTE) },
                ButtonDefaults.shapes(),
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            ) {
                Icon(painterResource(R.drawable.ic_remote), null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.remote_control))
            }
        }
    }
    if (extras) {
        ExtrasSheet(
            peer,
            onOpen = { open(watchOnly = false, it) },
            onScan = { invite(InviteMode.SCAN) },
            onPrint = { pickPaper.launch(arrayOf("application/pdf", "image/*")) },
            onClose = { extras = false },
        )
    }
    if (choosingPair) {
        AlertDialog(
            onDismissRequest = { choosingPair = false },
            title = { Text(stringResource(R.string.side_by_side)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.side_by_side_help))
                    peers.filter { it.fingerprint != peer.fingerprint }.forEach { other ->
                        Text(
                            other.displayName,
                            Modifier.fillMaxWidth().clickable {
                                choosingPair = false
                                context.startActivity(SideBySideActivity.intent(context, peer.fingerprint, other.fingerprint))
                            }.padding(vertical = 16.dp),
                            style = MaterialTheme.typography.titleMediumEmphasized,
                        )
                    }
                }
            },
            confirmButton = { TextButton({ choosingPair = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.unpair_title, peer.displayName)) },
            text = { Text(stringResource(R.string.unpair_body)) },
            confirmButton = {
                TextButton({ graph.unpair(peer.fingerprint) }) { Text(stringResource(R.string.unpair)) }
            },
            dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (renaming) {
        var nickname by remember(peer.fingerprint) { mutableStateOf(peer.nickname) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.rename_title, peer.name)) },
            text = {
                OutlinedTextField(
                    nickname, { nickname = it },
                    label = { Text(stringResource(R.string.rename_hint)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton({
                    graph.peers.update(peer.fingerprint) { it.copy(nickname = nickname.trim().take(48)) }
                    renaming = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ renaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (mismatchOpen) {
        AlertDialog(
            onDismissRequest = { mismatchOpen = false },
            title = { Text(stringResource(R.string.version_mismatch_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.version_mismatch_body,
                        peer.displayName,
                        appVersion(context),
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    mismatchOpen = false
                    graph.updater.check(manual = true)
                }) { Text(stringResource(R.string.update_check)) }
            },
            dismissButton = { TextButton({ mismatchOpen = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

/** As três formas de abrir o aparelho. O botão tocado cresce e os vizinhos cedem espaço. */
@Composable
private fun PeerActions(isVisible: Boolean, onControl: () -> Unit, onWatch: () -> Unit, onTouchpad: () -> Unit) {
    val height = ButtonDefaults.MediumContainerHeight
    val touches = List(3) { remember { MutableInteractionSource() } }
    val padding = PaddingValues(horizontal = 8.dp)
    ButtonGroup(
        overflowIndicator = { menu ->
            IconButton({ menu.show() }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more_options)) }
        },
        Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 20.dp),
    ) {
        customItem(
            {
                Button(
                    onControl, ButtonDefaults.shapesFor(height), Modifier.weight(1.3f).animateWidth(touches[0]).heightIn(min = height),
                    colors = if (isVisible) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                    contentPadding = padding, interactionSource = touches[0],
                ) { LivelyLabel(R.string.control, touches[0], MaterialTheme.typography.titleMediumEmphasized) }
            },
            { menu -> DropdownMenuItem({ Text(stringResource(R.string.control)) }, { menu.dismiss(); onControl() }) },
        )
        customItem(
            {
                FilledTonalButton(
                    onWatch, ButtonDefaults.shapesFor(height), Modifier.weight(0.95f).animateWidth(touches[1]).heightIn(min = height),
                    contentPadding = padding, interactionSource = touches[1],
                ) { LivelyLabel(R.string.watch_only, touches[1]) }
            },
            { menu -> DropdownMenuItem({ Text(stringResource(R.string.watch_only)) }, { menu.dismiss(); onWatch() }) },
        )
        customItem(
            {
                FilledTonalButton(
                    onTouchpad, ButtonDefaults.shapesFor(height), Modifier.weight(1.3f).animateWidth(touches[2]).heightIn(min = height),
                    contentPadding = padding, interactionSource = touches[2],
                ) { LivelyLabel(R.string.touchpad, touches[2]) }
            },
            { menu -> DropdownMenuItem({ Text(stringResource(R.string.touchpad)) }, { menu.dismiss(); onTouchpad() }) },
        )
    }
}

internal fun decodeDownsampled(file: File) = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 720) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

@Composable
private fun PeerMenu(
    peer: Peer,
    onWatch: () -> Unit,
    onTouchpad: () -> Unit,
    onRemote: () -> Unit,
    onRename: () -> Unit,
    onFavorite: () -> Unit,
    onPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onRing: () -> Unit,
    onExtras: () -> Unit,
    onSendFile: () -> Unit,
    onListen: () -> Unit,
    onShowThere: () -> Unit,
    onPlayThere: () -> Unit,
    onSideBySide: (() -> Unit)?,
    onDirect: (() -> Unit)?,
    onUnpair: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more_options)) }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            @Composable
            fun item(icon: Int, label: Int, action: () -> Unit) {
                DropdownMenuItem(
                    { Text(stringResource(label)) },
                    { open = false; action() },
                    leadingIcon = { Icon(painterResource(icon), null) },
                )
            }
            item(R.drawable.ic_watch, R.string.watch_only, onWatch)
            item(R.drawable.ic_touch, R.string.touchpad, onTouchpad)
            item(R.drawable.ic_camera, R.string.extras, onExtras)
            if (peer.kind == DeviceKind.TV) item(R.drawable.ic_remote, R.string.remote_control, onRemote)
            if (onDirect != null) item(R.drawable.ic_wifi, R.string.direct_use, onDirect)
            if (peer.has(Caps.INVITE)) {
                item(R.drawable.ic_mirror, R.string.show_there, onShowThere)
                item(R.drawable.ic_volume, R.string.play_there, onPlayThere)
            }
            if (peer.has(Caps.SPEAKER)) item(R.drawable.ic_volume, R.string.listen_here, onListen)
            if (onSideBySide != null) item(R.drawable.ic_split, R.string.side_by_side, onSideBySide)
            item(R.drawable.ic_bell, R.string.ring_device, onRing)
            item(R.drawable.ic_file, R.string.send_file, onSendFile)
            item(R.drawable.ic_edit, R.string.rename, onRename)
            item(R.drawable.ic_star, if (peer.favorite) R.string.unfavorite else R.string.favorite, onFavorite)
            item(R.drawable.ic_photo, R.string.choose_photo, onPhoto)
            item(R.drawable.ic_close, R.string.remove_photo, onRemovePhoto)
            item(R.drawable.ic_close, R.string.unpair, onUnpair)
        }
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
