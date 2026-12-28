package io.github.nabikendo.synand.next

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.Graph
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.appVersion
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.ui.ContentCard
import io.github.nabikendo.synand.ui.GroupItem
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

private enum class HubPage { MENU, DIAGNOSTICS, GROUPS, AUTOMATION, DRAWER, BATTERIES, SPEED, LATENCY, KIOSK, READING, VOICE }

/** Manda o pedido e conta o que voltou; nada é dado como feito sem resposta. */
private suspend fun Graph.request(peer: Peer?, feature: Message.Feature): String = when {
    peer == null -> "Nenhum aparelho pareado ainda."
    !peer.has(Caps.NEXT) -> "${peer.displayName} está numa versão antiga. Atualize o Synand lá."
    else -> {
        val answer = askFor(peer, feature)
        when {
            answer == null -> "${peer.displayName} não respondeu. Veja se está ligado e na mesma rede."
            answer.text.isNotBlank() -> answer.text
            answer.b == 0L -> "${peer.displayName} não conseguiu fazer isso."
            else -> "Feito em ${peer.displayName}."
        }
    }
}

/** Liga as telas de NextScreens aos aparelhos e às preferências. */
@Composable
fun NextHubScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val latency by graph.peers.latency.collectAsStateWithLifecycle()
    val health by graph.peers.health.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(HubPage.MENU) }
    var chosen by rememberSaveable { mutableStateOf("") }
    val peer = peers.firstOrNull { it.fingerprint == chosen } ?: peers.singleOrNull() ?: peers.firstOrNull()
    val menu = { page = HubPage.MENU }
    fun say(text: String) = graph.inbox.events.tryEmit(text)
    fun send(to: Peer?, feature: Message.Feature) = scope.launch { say(graph.request(to, feature)) }

    if (page != HubPage.MENU) BackHandler(onBack = menu)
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
                onFix = { fixDiagnostic(context, it.id) }, onBack = menu,
            )
        }
        HubPage.GROUPS -> {
            var groups by remember { mutableStateOf(loadGroups(context)) }
            var assign by remember { mutableStateOf(loadAssign(context)) }
            var profiles by remember { mutableStateOf(loadGroupProfiles(context)) }
            GroupsScreen(
                groups,
                peers.map { NextGroupDevice(it.fingerprint, it.displayName, kindName(it), it.fingerprint in latency, assign[it.fingerprint]) },
                onAssign = { device, group ->
                    assign = if (group == null) assign - device else assign + (device to group)
                    saveAssign(context, assign)
                },
                onCreateGroup = { name ->
                    groups = groups + NextDeviceGroup("g${System.currentTimeMillis()}", name)
                    saveGroups(context, groups)
                },
                onBack = menu, profiles = profiles,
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
                say(if (granted) "Pronto: a regra já vale." else "Sem a localização, o Android não diz o nome da rede, e a regra de Wi-Fi não dispara.")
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
                onBack = menu,
            )
        }
        HubPage.DRAWER -> DrawerPage(peers, ::say, menu)
        HubPage.BATTERIES -> BatteryCompareScreen(
            peers.filter { (health[it.fingerprint]?.battery ?: it.battery) >= 0 }.map { peer ->
                val status = health[peer.fingerprint]
                NextBatteryDevice(
                    peer.displayName, status?.battery ?: peer.battery, status?.charging ?: peer.charging,
                    status?.temperatureTenths?.takeIf { it > 0 }?.div(10f),
                )
            },
            onRefresh = { scope.launch { peers.forEach { graph.probe(it) } } }, onBack = menu,
        )
        HubPage.SPEED -> {
            var job by remember { mutableStateOf<Job?>(null) }
            var history by remember { mutableStateOf<List<NextSpeedResult>>(emptyList()) }
            SpeedTestScreen(
                peer?.displayName.orEmpty(), job != null, history.firstOrNull(), history.drop(1),
                onStart = {
                    if (peer?.has(Caps.NEXT) != true) say(if (peer == null) "Nenhum aparelho pareado ainda." else "${peer.displayName} está numa versão antiga. Atualize o Synand lá.")
                    else job = scope.launch {
                        try {
                            val result = graph.measureSpeed(peer)
                            if (result == null) say("${peer.displayName} não respondeu. Veja se está ligado e na mesma rede.")
                            else history = listOf(NextSpeedResult(result.roundTripMbps, result.latencyMs.toInt(), System.currentTimeMillis(), peer.displayName)) + history
                        } finally {
                            job = null
                        }
                    }
                },
                onCancel = { job?.cancel() }, onBack = menu,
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
                    if (peer?.has(Caps.NEXT) != true) say(if (peer == null) "Nenhum aparelho pareado ainda." else "${peer.displayName} está numa versão antiga. Atualize o Synand lá.")
                    else scope.launch {
                        measuring = true
                        val pings = graph.measureSpeed(peer, rounds = 0)?.pings
                        if (pings == null) say("${peer.displayName} não respondeu. Veja se está ligado e na mesma rede.")
                        else measured = measured + pings.map { NextLatencySample(System.currentTimeMillis(), it.toInt()) }
                        measuring = false
                    }
                },
                onBack = menu,
            )
        }
        HubPage.KIOSK -> {
            var apps by remember { mutableStateOf<List<NextKioskApp>?>(null) }
            var active by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(peer) {
                apps = null
                val answer = peer?.takeIf { it.has(Caps.NEXT) }?.let { graph.askFor(it, Message.Feature("app-list")) }
                apps = answer?.text?.lines().orEmpty().filter { '|' in it }.map { NextKioskApp(it.substringBefore('|'), it.substringAfter('|')) }
                if (answer == null) say("Não consegui a lista de apps. Os dois aparelhos precisam da mesma versão do Synand.")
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
                onBack = menu,
            )
        }
        HubPage.READING -> {
            var settings by remember { mutableStateOf(loadReading(context)) }
            ReadingScreen(settings, {
                settings = it
                saveReading(context, it)
            }, menu)
        }
        HubPage.VOICE -> VoicePage(peer, menu)
        HubPage.MENU -> NextPage(stringResource(R.string.next_title), stringResource(R.string.next_subtitle), onBack) {
            if (peers.size > 1) NextDropdown("Aparelho", peer?.displayName.orEmpty(), peers.map { it.displayName }, { name -> chosen = peers.first { it.displayName == name }.fingerprint })
            val rows = listOf(
                HubEntry(HubPage.DIAGNOSTICS, R.drawable.ic_check, "Diagnóstico", "O que pode derrubar a conexão, com o ajuste certo de cada um"),
                HubEntry(HubPage.GROUPS, R.drawable.ic_home, "Grupos e perfis", "Como a sessão abre em cada lugar"),
                HubEntry(HubPage.AUTOMATION, R.drawable.ic_clock, "Automação e tarefas", "Por Wi-Fi, horário, bateria ou carregador"),
                HubEntry(HubPage.DRAWER, R.drawable.ic_file, "Gaveta da casa", "Arquivos à mão e backup de fotos"),
                HubEntry(HubPage.VOICE, R.drawable.ic_volume, "Comandos de voz", "Fale aqui e acontece lá"),
                HubEntry(HubPage.READING, R.drawable.ic_zoom, "Modo leitura", "Letra, espaço e cores do texto"),
                HubEntry(HubPage.BATTERIES, R.drawable.ic_battery, "Baterias", "Todos os aparelhos lado a lado"),
                HubEntry(HubPage.SPEED, R.drawable.ic_swap, "Velocidade da rede", "Quanto passa entre os aparelhos"),
                HubEntry(HubPage.LATENCY, R.drawable.ic_chart, "Atraso da conexão", "Nas sessões e agora"),
                HubEntry(HubPage.KIOSK, R.drawable.ic_lock, "Prender em um app", "Para emprestar o aparelho"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                rows.forEachIndexed { index, row ->
                    GroupItem(index, rows.size) {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { page = row.page }.padding(horizontal = 20.dp, vertical = 14.dp),
                            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(row.icon), null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.titleMedium)
                                Text(row.help, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (peer != null) QuickActions(peer, peers, ::say) { send(peer, it) }
            HubSwitches(peer) { send(peer, it) }
            if (peers.isNotEmpty()) CompatibilityCard(peers)
        }
    }
}

private class HubEntry(val page: HubPage, val icon: Int, val title: String, val help: String)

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
            if (answer == null) say("${remote.displayName} não respondeu. Veja se está ligado e na mesma rede.")
            answer?.text?.lines().orEmpty().mapNotNull { line ->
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
        if (granted) enable() else say("O backup precisa ver suas fotos. Sem a permissão, ele fica desligado.")
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) { graph.nextNet.drawer.add(uri) }
            say(if (saved != null) "Guardado na gaveta." else "Não deu para guardar. Veja se a gaveta está cheia.")
            refresh++
        }
    }
    HomeDrawerScreen(
        owners = listOf("Este aparelho") + others.map { it.displayName }, owner = owner, onOwner = { owner = it },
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
                say("Baixando ${file.name}…")
                say(if (download(graph, remote, file)) "${file.name} está na gaveta deste aparelho, em Downloads." else "Não deu para baixar ${file.name}.")
            }
        },
        onShare = { file ->
            scope.launch {
                val item = withContext(Dispatchers.IO) { graph.nextNet.drawer.list() }.firstOrNull { it.id.toString() == file.id } ?: return@launch
                val share = Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(share, "Compartilhar"))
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
        VoiceAction.UNKNOWN -> return "Não entendi. Tente de outro jeito."
        VoiceAction.BACKUP -> return NextBackup.run(context)
        VoiceAction.CONNECT -> {
            if (peer == null) return "Nenhum aparelho pareado ainda."
            NextScheduler.runAction(context, NextAction.CONNECT, peer.displayName, peer.displayName)
            return "Conectando em ${peer.displayName}."
        }
        VoiceAction.BATTERY -> {
            if (peer == null || !graph.probe(peer)) return "Não consegui falar com o outro aparelho."
            val level = graph.peers.health.value[peer.fingerprint]?.battery ?: peer.battery
            return if (level >= 0) "${peer.displayName}: $level%." else "O outro aparelho não informa a bateria."
        }
        VoiceAction.HELP -> Message.Feature("help", 1, 60, graph.deviceName())
        VoiceAction.ALARM -> Message.Feature("alarm", 1, System.currentTimeMillis() + 5_000, "Alarme do Synand")
        VoiceAction.LOCK -> NextScheduler.featureFor(NextAction.LOCK, "")
        VoiceAction.MUTE -> NextScheduler.featureFor(NextAction.MUTE, "")
        VoiceAction.UNMUTE -> NextScheduler.featureFor(NextAction.UNMUTE, "")
        VoiceAction.VIBRATE -> NextScheduler.featureFor(NextAction.WAKE, "")
        VoiceAction.END_SESSION -> NextScheduler.featureFor(NextAction.DISCONNECT, "")
        VoiceAction.OPEN_APP -> if (command.argument.isBlank()) return "Diga também o nome do app." else task(NextHost.TASK_OPEN_APP, 0, command.argument)
        VoiceAction.TORCH_ON -> task(NextHost.TASK_TORCH, 1)
        VoiceAction.TORCH_OFF -> task(NextHost.TASK_TORCH, 0)
        VoiceAction.VOLUME_UP -> task(NextHost.TASK_VOLUME_UP)
        VoiceAction.VOLUME_DOWN -> task(NextHost.TASK_VOLUME_DOWN)
        else -> return "Este comando só vale com a sessão aberta."
    } ?: return "Este comando só vale com a sessão aberta."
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
            if (value == null) say("Nenhum código legível nessa foto.") else send(Message.Feature("barcode", 0, 0, value))
        }
    }
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text("Pedir a ${peer.displayName}", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable
                fun ask(label: String, onClick: () -> Unit) = FilledTonalButton(onClick) { Text(label) }
                ask("Pedir ajuda") { send(Message.Feature("help", 1, 60, graph.deviceName())) }
                ask("Onde está?") { send(Message.Feature("location-report")) }
                ask("QR do Wi-Fi") { wifi = true }
                ask("Mandar código de barras") { pickCode.launch("image/*") }
                ask("Aparelhos da rede de lá") { send(Message.Feature("smart-home")) }
                ask("Acesso fora de casa") { send(Message.Feature("vpn-info")) }
                ask("Abrir economia de bateria") { send(Message.Feature("battery-saver-sync", 1)) }
                ask("Ligar a TV por infravermelho") { send(Message.Feature("ir", 0, 0, "samsung-tv:power")) }
                ask("Mostrar no monitor ligado lá") { send(Message.Feature("second-screen", 1, 0, "Synand")) }
                ask("Procurar versão nova às 3 h") { send(Message.Feature("update-check", 2)) }
                if (peers.size > 1) ask("Procurar versão nova em todos") {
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
        title = { Text("QR do Wi-Fi") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("O código aparece na tela do outro aparelho, para uma visita apontar a câmera. O Android não conta a senha da rede, então escreva-a aqui.")
                OutlinedTextField(ssid, { ssid = it.take(32) }, label = { Text("Nome da rede") }, singleLine = true)
                OutlinedTextField(
                    password, { password = it.take(63) }, label = { Text("Senha") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), supportingText = { Text("Deixe vazia só se a rede for aberta.") },
                )
            }
        },
        confirmButton = {
            TextButton({
                onSend(ssid.trim(), password)
                onClose()
            }, enabled = ssid.isNotBlank() && (password.isEmpty() || password.length >= 8)) { Text("Mostrar lá") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } },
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
        title = { Text("Entrar no Wi-Fi") },
        text = {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Image(picture.asImageBitmap(), "QR Code do Wi-Fi", Modifier.size(260.dp))
                Text("Aponte a câmera do celular que vai entrar na rede.")
            }
        },
        confirmButton = { TextButton({ shown.value = null }) { Text("Fechar") } },
    )
}

/** O que os outros aparelhos podem fazer aqui. Tudo começa desligado. */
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
            if (!granted) graph.inbox.events.tryEmit("Sem a permissão, isto fica desligado.")
        }
        NextToggleRow(title, help, on, { if (it && permission != null && !hasPermission(context, permission)) ask.launch(permission) else set(it) })
    }
    ContentCard {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text("Neste aparelho", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            var clipboard by remember { mutableStateOf(graph.nextNet.clipboard.enabled) }
            NextToggleRow("Copiar aqui, colar lá", "Com o Synand na tela, o texto copiado vai para os seus aparelhos que também ligaram isto. Senhas e códigos ficam de fora.", clipboard, {
                clipboard = it
                graph.nextNet.clipboard.setEnabled(it)
            })
            Switch("low_latency", "Resposta antes da nitidez", "Sessões com imagem menor e mais leve. Um perfil de grupo tem preferência.")
            Switch("voice_listen_opt_in", "Permitir legendas e voz", "Outro aparelho seu pode ouvir o que se fala perto deste, para escrever legendas, e mandar comandos de voz.", Manifest.permission.RECORD_AUDIO)
            Switch("intercom_opt_in", "Permitir interfone", "Outro aparelho seu pode falar pelo alto-falante deste.")
            Switch("a11y_cam_opt_in", "Permitir gestos do rosto", "Outro aparelho seu pode ligar os gestos pela câmera frontal deste, com o Synand na tela.", Manifest.permission.CAMERA)
            Switch("location_opt_in", "Permitir “Onde está?”", "Outro aparelho seu pode pedir o lugar deste. Usa a localização só na hora do pedido.", Manifest.permission.ACCESS_FINE_LOCATION)
            Switch("home_discovery_opt_in", "Mostrar a rede daqui", "Outro aparelho seu pode ver as TVs e impressoras desta rede.")
            if (peer != null) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ send(Message.Feature("brightness-ambient", 1)) }) { Text("Brilho pela luz em ${peer.displayName}") }
                    TextButton({ send(Message.Feature("brightness-ambient", 0)) }) { Text("Parar") }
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
            Text("Compatibilidade", style = MaterialTheme.typography.titleMedium)
            peers.forEach { peer ->
                val report = compatibility(appVersion(context), Caps.ALL, DeviceInfo(peer.name, peer.isTablet, peer.kind, peer.appVersion, peer.capabilities))
                val missing = report.missing.mapNotNull(::capName)
                Column {
                    Text("${peer.displayName} ${peer.appVersion}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when (report.level) {
                            CompatLevel.FULL -> "Tudo funciona."
                            CompatLevel.BASIC -> "Versão antiga: só espelhar e controlar."
                            CompatLevel.PARTIAL -> when {
                                missing.isNotEmpty() -> "Falta lá: ${missing.joinToString(", ")}."
                                report.newerHere == true -> "Funciona, mas lá está uma versão mais antiga. Atualize para ter tudo."
                                else -> "Funciona, mas a versão mais nova está lá. Atualize este aparelho."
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
    Caps.STATUS -> "estado do aparelho"
    Caps.AUDIO -> "som"
    Caps.FILES -> "arquivos"
    Caps.CLIPBOARD -> "copiar e colar"
    Caps.KEYBOARD -> "teclado"
    Caps.POINTER -> "apontador"
    Caps.GUEST -> "convidados"
    Caps.TV_REMOTE -> "controle de TV"
    Caps.INVERT -> "inverter papéis"
    Caps.QUICK -> "ações rápidas"
    Caps.MEDIA -> "mídia"
    Caps.NOTIFICATIONS -> "notificações"
    Caps.CURSOR -> "cursor"
    Caps.HELP -> "ajuda guiada"
    Caps.SPEAKER -> "caixa de som"
    Caps.INVITE -> "convites"
    Caps.HANDOVER -> "passar a sessão"
    Caps.SINGLE_APP -> "um app só"
    Caps.CAMERA -> "câmera"
    Caps.REMOTE_ONLY -> "só comandos"
    Caps.PRINT -> "impressão"
    Caps.SCAN -> "escanear"
    Caps.FOCUS -> "Não Perturbe"
    Caps.LOOK -> "papel de parede"
    Caps.NEXT -> "casa e continuidade"
    else -> null
}

private fun kindName(peer: Peer) = when (peer.kind) {
    synand.core.DeviceKind.TV -> "TV"
    synand.core.DeviceKind.TABLET -> "Tablet"
    else -> "Celular"
}

private fun diagnosticChecks(context: Context, peers: List<Peer>, latency: Map<String, Long>): List<NextDiagnosticCheck> {
    fun check(id: String, title: String, ok: Boolean, good: String, bad: String, fix: String?, severity: NextCheckStatus = NextCheckStatus.ATTENTION) =
        NextDiagnosticCheck(id, title, if (ok) good else bad, if (ok) NextCheckStatus.OK else severity, fix)
    val unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    val network = context.graph.nextNet.let { NextScheduler.onWifi(context) }
    return buildList {
        add(check("acessibilidade", "Toques à distância", ControlService.current.value != null, "Ligados.", "Desligados: ninguém controla este aparelho.", "Abrir acessibilidade", NextCheckStatus.PROBLEM))
        add(check("notificacoes", "Notificações", hasPermission(context, Manifest.permission.POST_NOTIFICATIONS), "Permitidas.", "Bloqueadas: um pedido de conexão pode passar despercebido.", "Permitir"))
        add(check("rede", "Wi-Fi", network, "Conectado.", "Fora do Wi-Fi, os aparelhos só se acham pelo cabo ou pela conexão direta.", "Abrir o Wi-Fi"))
        add(check("bateria", "Economia de bateria", unrestricted, "O Android deixa o Synand rodar.", "O Android pode suspender o Synand e derrubar a sessão. " + makerHint(), "Abrir ajuste"))
        add(check("pareados", "Aparelhos pareados", peers.isNotEmpty(), peers.joinToString(", ") { it.displayName } + ".", "Nenhum ainda. Pareie pela tela inicial.", null).let { if (peers.isEmpty()) it.copy(status = NextCheckStatus.UNKNOWN) else it })
        peers.forEach { peer ->
            val ms = latency[peer.fingerprint]
            add(
                NextDiagnosticCheck(
                    "latencia-${peer.fingerprint}", peer.displayName,
                    if (ms == null) "Não respondeu. Veja se está ligado, na mesma rede e com o Synand aberto uma vez depois de reiniciar." else "Respondeu em $ms ms.",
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
    "samsung" -> "No Samsung: Bateria > Limites de uso em segundo plano > Apps que nunca são suspensos."
    "xiaomi", "redmi", "poco" -> "No Xiaomi: Informações do app > Economia de bateria > Sem restrições, e ligue o Início automático."
    "motorola" -> "No Motorola: Informações do app > Bateria > Sem restrições."
    "huawei", "honor" -> "No Huawei: Bateria > Inicialização de apps > gerencie o Synand manualmente."
    "oppo", "realme", "oneplus" -> "Neste aparelho: Informações do app > Uso da bateria > permitir atividade em segundo plano."
    "vivo" -> "No vivo: Bateria > Consumo em segundo plano > permitir o Synand."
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
