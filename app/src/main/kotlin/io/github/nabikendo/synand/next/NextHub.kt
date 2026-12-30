package io.github.nabikendo.synand.next

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.Graph
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.appVersion
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.PeerPermissionsDialog
import io.github.nabikendo.synand.ui.ContentCard
import io.github.nabikendo.synand.ui.LinkItem
import io.github.nabikendo.synand.ui.NetworkScreen
import io.github.nabikendo.synand.ui.Page
import io.github.nabikendo.synand.ui.SectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.Caps
import synand.core.CompatLevel
import synand.core.DeviceInfo
import synand.core.Message
import synand.core.Peer
import synand.core.compatibility
import java.util.Calendar

/** As páginas abertas pela aba Recursos. */
enum class HubPage { NETWORK, REQUESTS, PERMISSIONS, COMPATIBILITY, DIAGNOSTICS, GROUPS, AUTOMATION, DRAWER, BATTERIES, SPEED, LATENCY, KIOSK, READING, VOICE }

/** Manda o pedido e conta o que voltou; nada é dado como feito sem resposta. */
private suspend fun Graph.request(peer: Peer?, feature: Message.Feature): String = when {
    peer == null -> tr(R.string.nenhum_aparelho_pareado_ainda)
    !peer.has(Caps.NEXT) -> tr(R.string.esta_numa_versao_antiga_atualize_o, peer.displayName)
    else -> {
        val answer = askFor(peer, feature)
        when {
            answer == null -> tr(R.string.nao_respondeu_veja_se_esta_ligado, peer.displayName)
            answer.text.isNotBlank() -> answer.text
            answer.b == 0L -> tr(R.string.nao_conseguiu_fazer_isso, peer.displayName)
            else -> tr(R.string.feito_em, peer.displayName)
        }
    }
}

/** Liga as telas de NextScreens aos aparelhos e às preferências. */
@Composable
fun NextHubScreen(page: HubPage, chosen: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val latency by graph.peers.latency.collectAsStateWithLifecycle()
    val health by graph.peers.health.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val peer = peers.firstOrNull { it.fingerprint == chosen } ?: peers.firstOrNull()
    fun say(text: String) = graph.inbox.events.tryEmit(text)
    fun send(to: Peer?, feature: Message.Feature) = scope.launch { say(graph.request(to, feature)) }

    when (page) {
        HubPage.DIAGNOSTICS -> {
            var checks by remember { mutableStateOf(diagnosticChecks(context, peers, latency)) }
            var running by remember { mutableStateOf(false) }
            // Quem voltou dos ajustes já vê o resultado.
            LifecycleResumeEffect(peers, latency) {
                checks = diagnosticChecks(context, peers, latency)
                onPauseOrDispose {}
            }
            DiagnosticsScreen(
                checks, running,
                onRunAll = {
                    scope.launch {
                        running = true
                        peers.forEach { graph.probe(it) }
                        checks = diagnosticChecks(context, peers, graph.peers.latency.value)
                        running = false
                    }
                },
                onFix = { fixDiagnostic(context, it.id) }, onBack = onBack,
                onExport = {
                    // Só o estado de cada checagem, sem nome de aparelho nem detalhe pessoal.
                    val states = checks
                        .filter { !it.id.startsWith("latencia-") }
                        .map { "check_${it.id}" to it.status.name }
                    io.github.nabikendo.synand.shareText(
                        context,
                        io.github.nabikendo.synand.tr(R.string.diag_title),
                        io.github.nabikendo.synand.diagnosticReport(context, states),
                    )
                },
            )
        }
        HubPage.GROUPS -> {
            var groups by remember { mutableStateOf(loadGroups(context)) }
            var assign by remember { mutableStateOf(loadAssign(context)) }
            var profiles by remember { mutableStateOf(loadGroupProfiles(context)) }
            GroupsScreen(
                groups,
                peers.map { NextGroupDevice(it.fingerprint, it.displayName, kindName(it), it.fingerprint in latency, assign[it.fingerprint], kindIcon(it)) },
                onAssign = { device, group ->
                    assign = if (group == null) assign - device else assign + (device to group)
                    saveAssign(context, assign)
                },
                onCreateGroup = { name ->
                    groups = groups + NextDeviceGroup("g${System.currentTimeMillis()}", name)
                    saveGroups(context, groups)
                },
                onBack = onBack, profiles = profiles,
                onProfile = { group, profile ->
                    profiles = if (profile == null) profiles - group else profiles + (group to profile.id)
                    saveGroupProfiles(context, profiles)
                },
                onRenameGroup = { id, name ->
                    groups = groups.map { if (it.id == id) it.copy(name = name) else it }
                    saveGroups(context, groups)
                },
                onDeleteGroup = { id ->
                    deleteGroup(context, id)
                    groups = loadGroups(context)
                    assign = loadAssign(context)
                    profiles = loadGroupProfiles(context)
                },
            )
        }
        HubPage.AUTOMATION -> {
            var rules by remember { mutableStateOf(loadRules(context)) }
            var tasks by remember { mutableStateOf(loadTasks(context)) }
            val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                say(if (granted) tr(R.string.pronto_a_regra_ja_vale) else tr(R.string.sem_a_localizacao_o_android_nao))
            }
            fun update(new: List<NextAutomationRule>) {
                rules = new
                saveRules(context, new)
                NextScheduler.arm(context)
                val wifi = new.any { it.enabled && (it.trigger == NextTrigger.WIFI_CONNECTED || it.trigger == NextTrigger.WIFI_LEFT) }
                if (wifi && !hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)) askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            fun update(new: List<NextScheduledTask>, @Suppress("UNUSED_PARAMETER") marker: Unit = Unit) {
                tasks = new
                saveTasks(context, new)
                NextScheduler.arm(context)
            }
            AutomationScreen(
                rules, tasks, peers.map { it.displayName },
                onSaveRule = { rule -> update(rules.filterNot { it.id == rule.id } + rule) },
                onDeleteRule = { id -> update(rules.filterNot { it.id == id }) },
                onToggleRule = { id, on -> update(rules.map { if (it.id == id) it.copy(enabled = on) else it }) },
                onSaveTask = { task -> update(tasks.filterNot { it.id == task.id } + task, Unit) },
                onDeleteTask = { id -> update(tasks.filterNot { it.id == id }, Unit) },
                onToggleTask = { id, on -> update(tasks.map { if (it.id == id) it.copy(enabled = on) else it }, Unit) },
                onSendAlarm = { name, hour, minute, label ->
                    val at = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, hour)
                        set(Calendar.MINUTE, minute)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                    }
                    send(peerNamed(context, name), Message.Feature("alarm", 1, at.timeInMillis, label))
                },
                onBack = onBack,
            )
        }
        HubPage.DRAWER -> DrawerPage(peers, ::say, onBack)
        HubPage.BATTERIES -> BatteryCompareScreen(
            peers.filter { (health[it.fingerprint]?.battery ?: it.battery) >= 0 }.map { peer ->
                val status = health[peer.fingerprint]
                NextBatteryDevice(
                    peer.displayName, status?.battery ?: peer.battery, status?.charging ?: peer.charging,
                    status?.temperatureTenths?.takeIf { it > 0 }?.div(10f),
                )
            },
            onRefresh = { scope.launch { peers.forEach { graph.probe(it) } } }, onBack = onBack,
        )
        HubPage.SPEED -> {
            var job by remember { mutableStateOf<Job?>(null) }
            var history by remember { mutableStateOf<List<NextSpeedResult>>(emptyList()) }
            SpeedTestScreen(
                peer?.displayName.orEmpty(), job != null, history.firstOrNull(), history.drop(1),
                onStart = {
                    if (peer?.has(Caps.NEXT) != true) say(if (peer == null) tr(R.string.nenhum_aparelho_pareado_ainda) else tr(R.string.esta_numa_versao_antiga_atualize_o, peer.displayName))
                    else job = scope.launch {
                        try {
                            val result = graph.measureSpeed(peer)
                            if (result == null) say(tr(R.string.nao_respondeu_veja_se_esta_ligado, peer.displayName))
                            else history = listOf(NextSpeedResult(result.roundTripMbps, result.latencyMs.toInt(), System.currentTimeMillis(), peer.displayName)) + history
                        } finally {
                            job = null
                        }
                    }
                },
                onCancel = { job?.cancel() }, onBack = onBack,
            )
        }
        HubPage.LATENCY -> {
            val reports by graph.accessLog.reports.collectAsStateWithLifecycle()
            var measured by remember { mutableStateOf<List<NextLatencySample>>(emptyList()) }
            var measuring by remember { mutableStateOf(false) }
            val sessions = remember(reports, peer) {
                reports.filter { it.peerName == peer?.name || it.peerName == peer?.displayName }.sortedBy { it.startedAtMs }.flatMap { report ->
                    val step = (report.endedAtMs - report.startedAtMs) / report.latency.size.coerceAtLeast(1)
                    report.latency.mapIndexed { index, ms -> NextLatencySample(report.startedAtMs + index * step, ms) }
                }
            }
            LatencyScreen(
                sessions + measured, measured.lastOrNull()?.pingMs, measuring,
                onMeasure = {
                    if (peer?.has(Caps.NEXT) != true) say(if (peer == null) tr(R.string.nenhum_aparelho_pareado_ainda) else tr(R.string.esta_numa_versao_antiga_atualize_o, peer.displayName))
                    else scope.launch {
                        measuring = true
                        val pings = graph.measureSpeed(peer, rounds = 0)?.pings
                        if (pings == null) say(tr(R.string.nao_respondeu_veja_se_esta_ligado, peer.displayName))
                        else measured = measured + pings.map { NextLatencySample(System.currentTimeMillis(), it.toInt()) }
                        measuring = false
                    }
                },
                onBack = onBack,
            )
        }
        HubPage.KIOSK -> {
            var apps by remember { mutableStateOf<List<NextKioskApp>?>(null) }
            var active by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(peer) {
                apps = null
                val answer = peer?.takeIf { it.has(Caps.NEXT) }?.let { graph.askFor(it, Message.Feature("app-list")) }
                apps = answer?.takeIf { it.b != 0L }?.text?.lines().orEmpty().filter { '|' in it }.map { NextKioskApp(it.substringBefore('|'), it.substringAfter('|')) }
                if (answer == null) say(tr(R.string.nao_consegui_a_lista_de_apps)) else if (answer.b == 0L) say(answer.text)
            }
            KioskScreen(
                peer?.displayName.orEmpty(), apps, active,
                onStart = { app ->
                    active = app
                    send(peer, Message.Feature("kiosk", 1, 0, app))
                },
                onStop = {
                    active = null
                    send(peer, Message.Feature("kiosk", 0))
                },
                onBack = onBack,
            )
        }
        HubPage.READING -> {
            var settings by remember { mutableStateOf(loadReading(context)) }
            ReadingScreen(settings, {
                settings = it
                saveReading(context, it)
            }, onBack)
        }
        HubPage.VOICE -> VoicePage(peer, onBack)
        HubPage.NETWORK -> NetworkScreen(onBack)
        HubPage.REQUESTS -> NextPage(stringResource(R.string.requests_title), peer?.displayName, onBack) {
            if (peer != null) QuickActions(peer, peers, ::say) { send(peer, it) }
        }
        HubPage.PERMISSIONS -> NextPage(stringResource(R.string.permissions_title), stringResource(R.string.permissions_help), onBack) {
            HubSwitches(peer) { send(peer, it) }
        }
        HubPage.COMPATIBILITY -> NextPage(stringResource(R.string.compatibilidade), null, onBack) { CompatibilityCard(peers) }
    }
}

private class Tool(val icon: Int, val title: Int, val help: Int, val open: () -> Unit)

/** A aba Recursos: tudo o que não é abrir um aparelho, separado por assunto. */
@Composable
fun ToolsScreen(chosen: String, onChoose: (String) -> Unit, onOpen: (HubPage) -> Unit, onWeb: () -> Unit, onLook: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val peer = peers.firstOrNull { it.fingerprint == chosen } ?: peers.firstOrNull()
    val dream = {
        try {
            context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            graph.inbox.events.tryEmit(tr(R.string.dream_missing))
        }
    }
    fun page(icon: Int, title: Int, help: Int, page: HubPage) = Tool(icon, title, help) { onOpen(page) }
    val together = listOfNotNull(
        page(R.drawable.ic_file, R.string.gaveta_da_casa, R.string.arquivos_a_mao_e_backup_de, HubPage.DRAWER),
        page(R.drawable.ic_send, R.string.requests_title, R.string.requests_help, HubPage.REQUESTS).takeIf { peer != null },
        page(R.drawable.ic_volume, R.string.comandos_de_voz, R.string.fale_aqui_e_acontece_la, HubPage.VOICE),
        page(R.drawable.ic_lock, R.string.prender_em_um_app, R.string.para_emprestar_o_aparelho, HubPage.KIOSK),
        page(R.drawable.ic_home, R.string.grupos_e_perfis, R.string.como_a_sessao_abre_em_cada, HubPage.GROUPS),
        page(R.drawable.ic_clock, R.string.automacao_e_tarefas, R.string.por_wi_fi_horario_bateria_ou, HubPage.AUTOMATION),
    )
    val here = listOf(
        page(R.drawable.ic_key, R.string.permissions_title, R.string.permissions_help, HubPage.PERMISSIONS),
        Tool(R.drawable.ic_web, R.string.web_title, R.string.web_row_help, onWeb),
        Tool(R.drawable.ic_photo, R.string.look_title, R.string.look_row_help, onLook),
        Tool(R.drawable.ic_moon, R.string.dream_title, R.string.dream_row_help) { dream() },
        page(R.drawable.ic_zoom, R.string.next_reading, R.string.letra_espaco_e_cores_do_texto, HubPage.READING),
    )
    val connection = listOfNotNull(
        page(R.drawable.ic_check, R.string.diagnostico, R.string.o_que_pode_derrubar_a_conexao, HubPage.DIAGNOSTICS),
        page(R.drawable.ic_router, R.string.network_title, R.string.network_help, HubPage.NETWORK),
        page(R.drawable.ic_swap, R.string.velocidade_da_rede, R.string.quanto_passa_entre_os_aparelhos, HubPage.SPEED),
        page(R.drawable.ic_chart, R.string.atraso_da_conexao, R.string.nas_sessoes_e_agora, HubPage.LATENCY),
        page(R.drawable.ic_battery, R.string.baterias, R.string.todos_os_aparelhos_lado_a_lado, HubPage.BATTERIES),
        page(R.drawable.ic_mirror, R.string.compatibilidade, R.string.compatibility_help, HubPage.COMPATIBILITY).takeIf { peers.isNotEmpty() },
    )
    Page(stringResource(R.string.tab_tools), maxWidth = 1240.dp) { padding ->
        LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = padding,
            verticalItemSpacing = 16.dp, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("juntos") {
                ToolGroup(R.string.tools_together, together) {
                    if (peers.size > 1) {
                        Box(Modifier.padding(bottom = 10.dp)) {
                            NextDropdown(
                                tr(R.string.aparelho_2), peer?.displayName.orEmpty(), peers.map { it.displayName },
                                { name -> onChoose(peers.first { it.displayName == name }.fingerprint) },
                            )
                        }
                    }
                }
            }
            item("aqui") { ToolGroup(R.string.tools_here, here) }
            item("conexao") { ToolGroup(R.string.tools_connection, connection) }
        }
    }
}

@Composable
private fun ToolGroup(title: Int, tools: List<Tool>, header: @Composable () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        SectionTitle(title)
        header()
        tools.forEachIndexed { index, tool -> LinkItem(index, tools.size, tool.icon, tool.title, tool.help, tool.open) }
    }
}

@Composable
private fun DrawerPage(peers: List<Peer>, say: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val others = peers.filter { it.has(Caps.NEXT) }
    var owner by rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var files by remember { mutableStateOf<List<NextDrawerFile>?>(null) }
    var backupOn by remember { mutableStateOf(NextBackup.isOn(context)) }
    var target by remember { mutableStateOf(NextBackup.target(context) ?: others.firstOrNull()) }
    var backingUp by remember { mutableStateOf(false) }
    val remote = others.getOrNull(owner - 1)

    LaunchedEffect(owner, refresh) {
        files = null
        files = if (remote == null) {
            withContext(Dispatchers.IO) { graph.nextNet.drawer.list() }
                .map { NextDrawerFile(it.id.toString(), it.name, it.size, it.modifiedMs, graph.deviceName(), fileKind(it.mime)) }
        } else {
            val answer = graph.askFor(remote, Message.Feature("drawer-list"))
            if (answer == null) say(tr(R.string.nao_respondeu_veja_se_esta_ligado, remote.displayName)) else if (answer.b == 0L) say(answer.text)
            answer?.takeIf { it.b != 0L }?.text?.lines().orEmpty().mapNotNull { line ->
                // O nome pode ter "|": id na frente, tamanho e tipo no fim.
                val parts = line.split('|')
                if (parts.size < 4) null
                else NextDrawerFile(parts[0], parts.drop(1).dropLast(2).joinToString("|"), parts[parts.size - 2].toLongOrNull() ?: 0, 0, remote.displayName, fileKind(parts.last()))
            }
        }
    }
    fun backUp() {
        scope.launch {
            backingUp = true
            say(NextBackup.run(context))
            backingUp = false
        }
    }
    fun enable() {
        target?.let { NextBackup.turnOn(context, it) } ?: return
        backupOn = true
        backUp()
    }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enable() else say(tr(R.string.o_backup_precisa_ver_suas_fotos))
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) { graph.nextNet.drawer.add(uri) }
            say(if (saved != null) tr(R.string.guardado_na_gaveta) else tr(R.string.nao_deu_para_guardar_veja_se))
            refresh++
        }
    }
    HomeDrawerScreen(
        owners = listOf(tr(R.string.este_aparelho)) + others.map { it.displayName }, owner = owner, onOwner = { owner = it },
        files = files, quotaBytes = HomeDrawer.MAX_DRAWER_BYTES,
        backupOn = backupOn, backupDevices = others.map { it.displayName }, backupDevice = target?.displayName, backupRunning = backingUp,
        onBackup = { on ->
            if (!on) {
                NextBackup.turnOff(context)
                backupOn = false
            } else if (hasPermission(context, NextBackup.PERMISSION)) {
                enable()
            } else {
                askPhotos.launch(NextBackup.PERMISSION)
            }
        },
        onBackupDevice = { name ->
            target = others.first { it.displayName == name }.also { if (backupOn) NextBackup.turnOn(context, it) }
        },
        onBackupNow = ::backUp,
        onUpload = { pick.launch("*/*") },
        onDownload = { file ->
            if (remote != null) scope.launch {
                say(tr(R.string.baixando, file.name))
                say(if (download(graph, remote, file)) tr(R.string.esta_na_gaveta_deste_aparelho_em, file.name) else tr(R.string.nao_deu_para_baixar, file.name))
            }
        },
        onShare = { file ->
            scope.launch {
                val item = withContext(Dispatchers.IO) { graph.nextNet.drawer.list() }.firstOrNull { it.id.toString() == file.id } ?: return@launch
                val share = Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(share, tr(R.string.compartilhar)))
            }
        },
        onDelete = { file ->
            scope.launch {
                withContext(Dispatchers.IO) { graph.nextNet.drawer.remove(file.id.toLong()) }
                refresh++
            }
        },
        onBack = onBack,
        onDeleteMany = if (owner != 0) null else { gone ->
            scope.launch {
                withContext(Dispatchers.IO) { gone.forEach { graph.nextNet.drawer.remove(it.id.toLong()) } }
                refresh++
            }
        },
    )
}

/** Traz o arquivo em partes para a gaveta daqui. */
private suspend fun download(graph: Graph, peer: Peer, file: NextDrawerFile): Boolean {
    val whole = java.io.ByteArrayOutputStream()
    do {
        val part = graph.askFor(peer, Message.Feature("drawer-get", file.id.toLongOrNull() ?: return false, whole.size().toLong()), 30_000) ?: return false
        if (part.b == 0L || part.data.isEmpty()) return false
        whole.write(part.data)
    } while (whole.size() < part.a)
    return withContext(Dispatchers.IO) { graph.nextNet.drawer.addBytes(file.name, whole.toByteArray()) != null }
}

private fun fileKind(mime: String) = when {
    mime.startsWith("image") -> NextFileKind.PHOTO
    mime.startsWith("video") -> NextFileKind.VIDEO
    mime.startsWith("application") || mime.startsWith("text") -> NextFileKind.DOCUMENT
    else -> NextFileKind.OTHER
}

@Composable
private fun VoicePage(peer: Peer?, onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val voice = graph.nextVoice.voice
    val scope = rememberCoroutineScope()
    val listening by voice.listening.collectAsStateWithLifecycle()
    val heard by voice.heard.collectAsStateWithLifecycle()
    val problem by voice.problem.collectAsStateWithLifecycle()
    var commands by remember { mutableStateOf(loadVoiceCommands(context)) }
    var answer by remember { mutableStateOf<String?>(null) }
    fun run(command: VoiceCommand) {
        answer = null
        scope.launch { answer = remoteVoice(context, peer, command) }
    }
    fun listen() {
        answer = null
        voice.startListening { run(VoiceCommands.understand(it, commands)) }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { listen() }
    DisposableEffect(Unit) { onDispose { voice.stopListening() } }
    fun save(new: List<NextVoiceCommand>) {
        commands = new
        saveVoiceCommands(context, new)
    }
    VoiceAccessScreen(
        listening, heard.ifBlank { null }, answer ?: problem, commands,
        onToggleListening = { on ->
            when {
                !on -> voice.stopListening()
                hasPermission(context, Manifest.permission.RECORD_AUDIO) -> listen()
                else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onSaveCommand = { new -> save(if (commands.any { it.phrase == new.phrase }) commands.map { if (it.phrase == new.phrase) new else it } else commands + new) },
        onDeleteCommand = { phrase -> save(commands.filterNot { it.phrase == phrase }) },
        onTestCommand = { run(VoiceCommand(it.action, it.argument, it.phrase)) },
        onBack = onBack,
    )
}

/** Fora da sessão vão as ordens que não dependem de ver a tela. */
private suspend fun remoteVoice(context: Context, peer: Peer?, command: VoiceCommand): String {
    val graph = context.graph
    fun task(id: Long, value: Long = 0, text: String = "") = Message.Feature("task", id, value, text)
    val feature = when (command.action) {
        VoiceAction.UNKNOWN -> return tr(R.string.nao_entendi_tente_de_outro_jeito)
        VoiceAction.BACKUP -> return NextBackup.run(context)
        VoiceAction.CONNECT -> {
            if (peer == null) return tr(R.string.nenhum_aparelho_pareado_ainda)
            NextScheduler.runAction(context, NextAction.CONNECT, peer.displayName, peer.displayName)
            return tr(R.string.conectando_em, peer.displayName)
        }
        VoiceAction.BATTERY -> {
            if (peer == null || !graph.probe(peer)) return tr(R.string.nao_consegui_falar_com_o_outro)
            val level = graph.peers.health.value[peer.fingerprint]?.battery ?: peer.battery
            return if (level >= 0) "${peer.displayName}: $level%." else tr(R.string.o_outro_aparelho_nao_informa_a)
        }
        VoiceAction.HELP -> Message.Feature("help", 1, 60, graph.deviceName())
        VoiceAction.ALARM -> Message.Feature("alarm", 1, System.currentTimeMillis() + 5_000, tr(R.string.alarme_do_synand))
        VoiceAction.LOCK -> NextScheduler.featureFor(NextAction.LOCK, "")
        VoiceAction.MUTE -> NextScheduler.featureFor(NextAction.MUTE, "")
        VoiceAction.UNMUTE -> NextScheduler.featureFor(NextAction.UNMUTE, "")
        VoiceAction.VIBRATE -> NextScheduler.featureFor(NextAction.WAKE, "")
        VoiceAction.END_SESSION -> NextScheduler.featureFor(NextAction.DISCONNECT, "")
        VoiceAction.OPEN_APP -> if (command.argument.isBlank()) return tr(R.string.diga_tambem_o_nome_do_app) else task(NextHost.TASK_OPEN_APP, 0, command.argument)
        VoiceAction.TORCH_ON -> task(NextHost.TASK_TORCH, 1)
        VoiceAction.TORCH_OFF -> task(NextHost.TASK_TORCH, 0)
        VoiceAction.VOLUME_UP -> task(NextHost.TASK_VOLUME_UP)
        VoiceAction.VOLUME_DOWN -> task(NextHost.TASK_VOLUME_DOWN)
        else -> return tr(R.string.este_comando_so_vale_com_a)
    } ?: return tr(R.string.este_comando_so_vale_com_a)
    return graph.request(peer, feature)
}

@Composable
private fun QuickActions(peer: Peer, peers: List<Peer>, say: (String) -> Unit, send: (Message.Feature) -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    var wifi by rememberSaveable { mutableStateOf(false) }
    val pickCode = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val value = withContext(Dispatchers.IO) { decodeBarcode(context, uri) }
            if (value == null) say(tr(R.string.nenhum_codigo_legivel_nessa_foto)) else send(Message.Feature("barcode", 0, 0, value))
        }
    }
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(tr(R.string.pedir_a, peer.displayName), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable
                fun ask(label: String, onClick: () -> Unit) = FilledTonalButton(onClick) { Text(label) }
                ask(tr(R.string.next_help_button)) { send(Message.Feature("help", 1, 60, graph.deviceName())) }
                ask(tr(R.string.onde_esta)) { send(Message.Feature("location-report")) }
                ask(tr(R.string.qr_do_wi_fi)) { wifi = true }
                ask(tr(R.string.mandar_codigo_de_barras)) { pickCode.launch("image/*") }
                ask(tr(R.string.aparelhos_da_rede_de_la)) { send(Message.Feature("smart-home")) }
                ask(tr(R.string.acesso_fora_de_casa)) { send(Message.Feature("vpn-info")) }
                ask(tr(R.string.abrir_economia_de_bateria)) { send(Message.Feature("battery-saver-sync", 1)) }
                ask(tr(R.string.ligar_a_tv_por_infravermelho)) { send(Message.Feature("ir", 0, 0, "samsung-tv:power")) }
                ask(tr(R.string.mostrar_no_monitor_ligado_la)) { send(Message.Feature("second-screen", 1, 0, "Synand")) }
                ask(tr(R.string.procurar_versao_nova_as_3_h)) { send(Message.Feature("update-check", 2)) }
                if (peers.size > 1) ask(tr(R.string.procurar_versao_nova_em_todos)) {
                    scope.launch { peers.filter { it.has(Caps.NEXT) }.forEach { say("${it.displayName}: ${graph.request(it, Message.Feature("update-check", 1))}") } }
                }
            }
        }
    }
    if (wifi) WifiDialog({ wifi = false }) { ssid, password -> send(Message.Feature("wifi-qr", 0, 0, "$ssid\n$password")) }
}

@Composable
private fun WifiDialog(onClose: () -> Unit, onSend: (String, String) -> Unit) {
    val context = LocalContext.current
    var ssid by rememberSaveable { mutableStateOf(NextScheduler.currentSsid(context).orEmpty()) }
    // Fora do estado salvo: a senha não vai para o disco.
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr(R.string.qr_do_wi_fi)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr(R.string.o_codigo_aparece_na_tela_do))
                OutlinedTextField(ssid, { ssid = it.take(32) }, label = { Text(tr(R.string.nome_da_rede)) }, singleLine = true)
                OutlinedTextField(
                    password, { password = it.take(63) }, label = { Text(tr(R.string.senha)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), supportingText = { Text(tr(R.string.deixe_vazia_so_se_a_rede)) },
                )
            }
        },
        confirmButton = {
            TextButton({
                onSend(ssid.trim(), password)
                onClose()
            }, enabled = ssid.isNotBlank() && (password.isEmpty() || password.length >= 8)) { Text(tr(R.string.mostrar_la)) }
        },
        dismissButton = { TextButton(onClose) { Text(tr(R.string.cancelar)) } },
    )
}

/** O QR pedido pelo outro aparelho, por cima de qualquer tela do app. */
@Composable
fun WifiQrOverlay() {
    val shown = LocalContext.current.graph.wifiQr
    val payload by shown.collectAsStateWithLifecycle()
    val picture: Bitmap = payload?.let { remember(it) { NextHost.qrBitmap(it) } } ?: return
    AlertDialog(
        onDismissRequest = { shown.value = null },
        title = { Text(tr(R.string.entrar_no_wi_fi)) },
        text = {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Image(picture.asImageBitmap(), tr(R.string.qr_code_do_wi_fi), Modifier.size(260.dp))
                Text(tr(R.string.aponte_a_camera_do_celular_que))
            }
        },
        confirmButton = { TextButton({ shown.value = null }) { Text(tr(R.string.fechar)) } },
    )
}

/** O que os outros aparelhos podem fazer aqui: as opções gerais, desligadas no começo, e as de cada um. */
@Composable
private fun HubSwitches(peer: Peer?, send: (Message.Feature) -> Unit) {
    val context = LocalContext.current
    val graph = context.graph

    @Composable
    fun Switch(key: String, title: String, help: String, permission: String? = null, onChange: (Boolean) -> Unit = {}) {
        var on by remember { mutableStateOf(NextPrefs.getBoolean(context, key, false) && (permission == null || hasPermission(context, permission))) }
        fun set(value: Boolean) {
            on = value
            NextPrefs.putBoolean(context, key, value)
            onChange(value)
        }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            set(granted)
            if (!granted) graph.inbox.events.tryEmit(tr(R.string.sem_a_permissao_isto_fica_desligado))
        }
        NextToggleRow(title, help, on, { if (it && permission != null && !hasPermission(context, permission)) ask.launch(permission) else set(it) })
    }
    ContentCard {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(tr(R.string.neste_aparelho), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            var clipboard by remember { mutableStateOf(graph.nextNet.clipboard.enabled) }
            NextToggleRow(tr(R.string.copiar_aqui_colar_la), tr(R.string.com_o_synand_na_tela_o), clipboard, {
                clipboard = it
                graph.nextNet.clipboard.setEnabled(it)
            })
            Switch("low_latency", tr(R.string.resposta_antes_da_nitidez), tr(R.string.sessoes_com_imagem_menor_e_mais))
            Switch("voice_listen_opt_in", tr(R.string.permitir_legendas_e_voz), tr(R.string.outro_aparelho_seu_pode_ouvir_o), Manifest.permission.RECORD_AUDIO)
            Switch("intercom_opt_in", tr(R.string.permitir_interfone), tr(R.string.outro_aparelho_seu_pode_falar_pelo))
            Switch("a11y_cam_opt_in", tr(R.string.permitir_gestos_do_rosto), tr(R.string.outro_aparelho_seu_pode_ligar_os), Manifest.permission.CAMERA)
            Switch("location_opt_in", tr(R.string.permitir_onde_esta), tr(R.string.outro_aparelho_seu_pode_pedir_o), Manifest.permission.ACCESS_FINE_LOCATION)
            Switch("home_discovery_opt_in", tr(R.string.mostrar_a_rede_daqui), tr(R.string.outro_aparelho_seu_pode_ver_as))
            graph.peers.all.collectAsStateWithLifecycle().value.forEach { other ->
                var open by remember(other.fingerprint) { mutableStateOf(false) }
                TextButton({ open = true }, Modifier.padding(horizontal = 12.dp)) { Text(tr(R.string.peer_permissions_of, other.displayName)) }
                if (open) PeerPermissionsDialog(other) { open = false }
            }
            if (peer != null) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ send(Message.Feature("brightness-ambient", 1)) }) { Text(tr(R.string.brilho_pela_luz_em, peer.displayName)) }
                    TextButton({ send(Message.Feature("brightness-ambient", 0)) }) { Text(tr(R.string.parar)) }
                }
            }
        }
    }
}

@Composable
private fun CompatibilityCard(peers: List<Peer>) {
    val context = LocalContext.current
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(tr(R.string.compatibilidade), style = MaterialTheme.typography.titleMedium)
            peers.forEach { peer ->
                val report = compatibility(appVersion(context), Caps.ALL, DeviceInfo(peer.name, peer.isTablet, peer.kind, peer.appVersion, peer.capabilities))
                val missing = report.missing.mapNotNull(::capName)
                Column {
                    Text("${peer.displayName} ${peer.appVersion}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when (report.level) {
                            CompatLevel.FULL -> tr(R.string.tudo_funciona)
                            CompatLevel.BASIC -> tr(R.string.versao_antiga_so_espelhar_e_controlar)
                            CompatLevel.PARTIAL -> when {
                                missing.isNotEmpty() -> tr(R.string.falta_la, missing.joinToString(", "))
                                report.newerHere == true -> tr(R.string.funciona_mas_la_esta_uma_versao)
                                else -> tr(R.string.funciona_mas_a_versao_mais_nova)
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun capName(cap: Int): String? = when (cap) {
    Caps.STATUS -> tr(R.string.estado_do_aparelho)
    Caps.AUDIO -> tr(R.string.som)
    Caps.FILES -> tr(R.string.arquivos)
    Caps.CLIPBOARD -> tr(R.string.copiar_e_colar)
    Caps.KEYBOARD -> tr(R.string.teclado)
    Caps.POINTER -> tr(R.string.apontador)
    Caps.GUEST -> tr(R.string.convidados)
    Caps.TV_REMOTE -> tr(R.string.controle_de_tv)
    Caps.INVERT -> tr(R.string.inverter_papeis)
    Caps.QUICK -> tr(R.string.acoes_rapidas)
    Caps.MEDIA -> tr(R.string.midia)
    Caps.NOTIFICATIONS -> tr(R.string.notificacoes)
    Caps.CURSOR -> tr(R.string.cursor)
    Caps.HELP -> tr(R.string.ajuda_guiada)
    Caps.SPEAKER -> tr(R.string.caixa_de_som)
    Caps.INVITE -> tr(R.string.convites)
    Caps.HANDOVER -> tr(R.string.passar_a_sessao)
    Caps.SINGLE_APP -> tr(R.string.um_app_so)
    Caps.CAMERA -> tr(R.string.camera)
    Caps.REMOTE_ONLY -> tr(R.string.so_comandos)
    Caps.PRINT -> tr(R.string.impressao)
    Caps.SCAN -> tr(R.string.escanear)
    Caps.FOCUS -> tr(R.string.nao_perturbe)
    Caps.LOOK -> tr(R.string.papel_de_parede)
    Caps.NEXT -> tr(R.string.casa_e_continuidade)
    else -> null
}

private fun kindName(peer: Peer) = when (peer.kind) {
    synand.core.DeviceKind.TV -> "TV"
    synand.core.DeviceKind.TABLET -> tr(R.string.tablet)
    synand.core.DeviceKind.COMPUTER -> tr(R.string.computador)
    else -> tr(R.string.celular)
}

private fun kindIcon(peer: Peer) = when (peer.kind) {
    synand.core.DeviceKind.TV -> R.drawable.ic_tv
    synand.core.DeviceKind.TABLET -> R.drawable.ic_tablet
    else -> R.drawable.ic_phone
}

private fun diagnosticChecks(context: Context, peers: List<Peer>, latency: Map<String, Long>): List<NextDiagnosticCheck> {
    fun check(id: String, title: String, ok: Boolean, good: String, bad: String, fix: String?, severity: NextCheckStatus = NextCheckStatus.ATTENTION) =
        NextDiagnosticCheck(id, title, if (ok) good else bad, if (ok) NextCheckStatus.OK else severity, fix)
    val unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    val network = context.graph.nextNet.let { NextScheduler.onWifi(context) }
    return buildList {
        add(check("acessibilidade", tr(R.string.toques_a_distancia), ControlService.current.value != null, tr(R.string.ligados), tr(R.string.desligados_ninguem_controla_este_aparelho), tr(R.string.abrir_acessibilidade), NextCheckStatus.PROBLEM))
        add(check("notificacoes", tr(R.string.notificacoes_2), hasPermission(context, Manifest.permission.POST_NOTIFICATIONS), tr(R.string.permitidas), tr(R.string.bloqueadas_um_pedido_de_conexao_pode), tr(R.string.permitir)))
        add(check("rede", tr(R.string.wi_fi_2), network, tr(R.string.conectado), tr(R.string.fora_do_wi_fi_os_aparelhos), tr(R.string.abrir_o_wi_fi)))
        add(check("bateria", tr(R.string.economia_de_bateria), unrestricted, tr(R.string.o_android_deixa_o_synand_rodar), tr(R.string.o_android_pode_suspender_o_synand) + makerHint(), tr(R.string.abrir_ajuste)))
        add(check("pareados", tr(R.string.aparelhos_pareados), peers.isNotEmpty(), peers.joinToString(", ") { it.displayName } + ".", tr(R.string.nenhum_ainda_pareie_pela_tela_inicial), null).let { if (peers.isEmpty()) it.copy(status = NextCheckStatus.UNKNOWN) else it })
        peers.forEach { peer ->
            val ms = latency[peer.fingerprint]
            add(
                NextDiagnosticCheck(
                    "latencia-${peer.fingerprint}", peer.displayName,
                    if (ms == null) tr(R.string.nao_respondeu_veja_se_esta_ligado_2) else tr(R.string.respondeu_em_ms, ms),
                    when {
                        ms == null -> NextCheckStatus.UNKNOWN
                        ms <= 400 -> NextCheckStatus.OK
                        else -> NextCheckStatus.ATTENTION
                    },
                ),
            )
        }
    }
}

/** Cada fabricante esconde esse ajuste num lugar. */
private fun makerHint(): String = when (Build.MANUFACTURER.lowercase()) {
    "samsung" -> tr(R.string.no_samsung_bateria_limites_de_uso)
    "xiaomi", "redmi", "poco" -> tr(R.string.no_xiaomi_informacoes_do_app_economia)
    "motorola" -> tr(R.string.no_motorola_informacoes_do_app_bateria)
    "huawei", "honor" -> tr(R.string.no_huawei_bateria_inicializacao_de_apps)
    "oppo", "realme", "oneplus" -> tr(R.string.neste_aparelho_informacoes_do_app_uso)
    "vivo" -> tr(R.string.no_vivo_bateria_consumo_em_segundo)
    else -> ""
}

private fun fixDiagnostic(context: Context, id: String) {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    val intent = when (id) {
        "acessibilidade" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notificacoes" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        "bateria" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        "rede" -> Intent(Settings.ACTION_WIFI_SETTINGS)
        else -> details
    }
    runCatching { context.startActivity(intent) }.onFailure { runCatching { context.startActivity(details) } }
}

/** Decodifica código de barras/QR de uma foto escolhida (71), com ZXing. */
private fun decodeBarcode(context: android.content.Context, uri: android.net.Uri): String? = runCatching {
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        android.graphics.BitmapFactory.decodeStream(it)
    } ?: return null
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = com.google.zxing.RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    val reader = com.google.zxing.MultiFormatReader()
    val hints = mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)
    runCatching {
        reader.decode(
            com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source)), hints,
        ).text
    }.getOrElse {
        reader.decode(
            com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source.invert())), hints,
        ).text
    }
}.getOrNull()
