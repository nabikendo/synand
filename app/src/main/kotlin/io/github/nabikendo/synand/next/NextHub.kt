package io.github.nabikendo.synand.next

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.ui.ContentCard
import io.github.nabikendo.synand.ui.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.Caps
import synand.core.Message
import synand.core.Peer
import java.io.File

/** Tela-hub da versão nova: liga as telas de NextScreens aos aparelhos e às preferências reais. */
@Composable
fun NextHubScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val latency by graph.peers.latency.collectAsStateWithLifecycle()
    val health by graph.peers.health.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf("menu") }
    var notice by remember { mutableStateOf<String?>(null) }

    fun peerByName(name: String): Peer? = peers.firstOrNull { it.displayName == name } ?: peers.firstOrNull()
    fun send(name: String, feature: Message.Feature) {
        val peer = peerByName(name)
        if (peer == null) { notice = "Nenhum aparelho pareado ainda."; return }
        if (!peer.has(Caps.NEXT)) { notice = "${peer.displayName} ainda está numa versão antiga; atualize os dois aparelhos."; return }
        scope.launch {
            val result = graph.askFeature(peer, feature)
            notice = result?.ifBlank { "Feito em ${peer.displayName}." }
                ?: "Pedido enviado para ${peer.displayName} (sem resposta ainda)."
        }
    }

    when (page) {
        "diagnostico" -> DiagnosticsScreen(
            checks = remember(peers, latency) { diagnosticChecks(context, peers.size, latency.values.minOrNull()) },
            running = false,
            onRunAll = { scope.launch { peers.forEach { graph.probe(it) } } },
            onFix = { check -> fixDiagnostic(context, check.id) },
            onBack = { page = "menu" },
        )
        "grupos" -> {
            var groups by remember { mutableStateOf(loadGroups(context)) }
            var assign by remember { mutableStateOf(loadAssign(context)) }
            GroupsScreen(
                groups = groups,
                devices = peers.map { NextGroupDevice(it.fingerprint, it.displayName, it.kind.name.lowercase(), latency.containsKey(it.fingerprint), assign[it.fingerprint]) },
                onAssign = { device, group -> assign = assign + (device to group); saveAssign(context, assign) },
                onCreateGroup = { name -> groups = groups + NextDeviceGroup("g${System.currentTimeMillis()}", name); saveGroups(context, groups) },
                onBack = { page = "menu" },
                onRenameGroup = { id, name -> groups = groups.map { if (it.id == id) it.copy(name = name) else it }; saveGroups(context, groups) },
                onDeleteGroup = { id -> groups = groups.filterNot { it.id == id }; saveGroups(context, groups) },
            )
        }
        "automacao" -> {
            var rules by remember { mutableStateOf(loadRules(context)) }
            var tasks by remember { mutableStateOf(loadTasks(context)) }
            AutomationScreen(
                rules = rules, tasks = tasks, deviceNames = peers.map { it.displayName },
                onSaveRule = { rule -> rules = (rules.filterNot { it.id == rule.id } + rule); saveRules(context, rules) },
                onDeleteRule = { id -> rules = rules.filterNot { it.id == id }; saveRules(context, rules) },
                onToggleRule = { id, on -> rules = rules.map { if (it.id == id) it.copy(enabled = on) else it }; saveRules(context, rules) },
                onSaveTask = { task ->
                    tasks = (tasks.filterNot { it.id == task.id } + task); saveTasks(context, tasks)
                    NextScheduler.arm(context)
                    notice = "Tarefa agendada: roda no horário marcado, sem precisar abrir o app."
                },
                onDeleteTask = { id -> tasks = tasks.filterNot { it.id == id }; saveTasks(context, tasks); NextScheduler.arm(context) },
                onToggleTask = { id, on -> tasks = tasks.map { if (it.id == id) it.copy(enabled = on) else it }; saveTasks(context, tasks); NextScheduler.arm(context) },
                onSendAlarm = { name, hour, minute, label ->
                    val cal = java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, minute)
                        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                        if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
                    }
                    send(name, Message.Feature("alarm", 1, cal.timeInMillis, label))
                },
                onBack = { page = "menu" },
            )
        }
        "gaveta" -> {
            var files by remember { mutableStateOf<List<NextDrawerFile>>(emptyList()) }
            var backup by remember { mutableStateOf(NextPrefs.getBoolean(context, "photo_backup", false)) }
            LaunchedEffect(Unit) {
                files = withContext(Dispatchers.IO) {
                    graph.nextNet.drawer.list().map {
                        NextDrawerFile(it.id.toString(), it.name, it.size, it.modifiedMs, graph.deviceName(),
                            when { it.mime.startsWith("image") -> NextFileKind.PHOTO; it.mime.startsWith("video") -> NextFileKind.VIDEO; it.mime.startsWith("application") || it.mime.startsWith("text") -> NextFileKind.DOCUMENT; else -> NextFileKind.OTHER }, true)
                    }
                }
            }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) scope.launch(Dispatchers.IO) {
                    graph.nextNet.drawer.add(uri)
                    withContext(Dispatchers.Main) { notice = "Arquivo guardado na gaveta da casa."; page = "menu" }
                }
            }
            HomeDrawerScreen(
                files = files, usedBytes = files.sumOf { it.sizeBytes }, totalBytes = File(context.filesDir.path).totalSpace,
                photoBackupEnabled = backup, photoBackupDevice = peers.firstOrNull()?.displayName,
                onTogglePhotoBackup = { on ->
                    backup = on; NextPrefs.putBoolean(context, "photo_backup", on)
                    if (on) scope.launch { notice = NextBackup.run(context) }
                },
                onUpload = { pick.launch("*/*") },
                onDownload = { notice = "O arquivo já está neste aparelho, em Downloads/Synand-Casa." },
                onShare = { file ->
                    val item = graph.nextNet.drawer.list().firstOrNull { it.id.toString() == file.id }
                    if (item != null) context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartilhar"))
                },
                onDelete = { file -> scope.launch(Dispatchers.IO) { graph.nextNet.drawer.remove(file.id.toLongOrNull() ?: -1); withContext(Dispatchers.Main) { files = files.filterNot { it.id == file.id } } } },
                onBack = { page = "menu" },
            )
        }
        "baterias" -> BatteryCompareScreen(
            devices = peers.map { peer ->
                val status = health[peer.fingerprint]
                NextBatteryDevice(peer.displayName, status?.battery ?: peer.battery, status?.charging ?: peer.charging,
                    status?.temperatureTenths?.div(10f))
            },
            onRefresh = { scope.launch { peers.forEach { graph.probe(it) } } },
            onBack = { page = "menu" },
        )
        "velocidade" -> {
            var running by remember { mutableStateOf(false) }
            var result by remember { mutableStateOf<NextSpeedResult?>(null) }
            SpeedTestScreen(
                peerName = peers.firstOrNull()?.displayName ?: "outro aparelho", running = running,
                progress = if (running) 0.5f else 0f, phaseLabel = if (running) "Medindo…" else null,
                lastResult = result, history = listOfNotNull(result),
                onStart = {
                    val peer = peers.firstOrNull()
                    if (peer == null) notice = "Nenhum aparelho pareado ainda." else scope.launch {
                        running = true
                        val started = System.currentTimeMillis()
                        val ok = graph.probe(peer)
                        val ms = (System.currentTimeMillis() - started).toInt()
                        // Vazão real pelo canal de recurso quando o outro aparelho já é novo.
                        val measured = if (peer.has(Caps.NEXT)) graph.measureSpeed(peer) else null
                        result = NextSpeedResult(measured?.roundTripMbps?.toFloat() ?: 0f, measured?.roundTripMbps?.toFloat() ?: 0f,
                            measured?.latencyMs?.toInt() ?: ms, 0, "agora", peer.displayName)
                        if (!ok) notice = "Não consegui falar com ${peer.displayName}."
                        running = false
                    }
                },
                onCancel = { running = false }, onBack = { page = "menu" },
            )
        }
        "latencia" -> LatencyScreen(
            samples = latency.entries.map { NextLatencySample(System.currentTimeMillis(), it.value.toInt()) },
            currentPingMs = latency.values.minOrNull()?.toInt(), measuring = false,
            onMeasure = { scope.launch { peers.forEach { graph.probe(it) } } },
            onBack = { page = "menu" },
        )
        "quiosque" -> {
            val apps = remember { launcherApps(context) }
            KioskScreen(
                deviceName = peers.firstOrNull()?.displayName ?: "outro aparelho", apps = apps,
                activePackage = NextPrefs.getString(context, "kiosk_package", "").ifBlank { null },
                pinSet = NextPrefs.getString(context, "kiosk_pin_hash", "").isNotBlank(),
                onStart = { pkg, pin ->
                    NextPrefs.putString(context, "kiosk_package", pkg)
                    // PIN nunca em claro: guarda e envia só o hash com sal do aparelho.
                    val hash = if (!pin.isNullOrBlank()) {
                        synand.core.kioskPinHash(pin, android.provider.Settings.Secure.getString(
                            context.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "synand")
                            .also { NextPrefs.putString(context, "kiosk_pin_hash", it) }
                    } else NextPrefs.getString(context, "kiosk_pin_hash", "")
                    NextPrefs.putString(context, "kiosk_pin", "") // apaga PIN puro de versões de teste
                    send(peers.firstOrNull()?.displayName.orEmpty(),
                        Message.Feature("kiosk", 1, 0, if (hash.isBlank()) pkg else "$pkg|$hash"))
                },
                onStop = { NextPrefs.putString(context, "kiosk_package", ""); send(peers.firstOrNull()?.displayName.orEmpty(), Message.Feature("kiosk", 0)) },
                onBack = { page = "menu" },
            )
        }
        "leitura" -> ReadingScreen(
            deviceName = peers.firstOrNull()?.displayName ?: "outro aparelho",
            current = NextReadingSettings(
                NextPrefs.getBoolean(context, "reading_on", false),
                NextPrefs.getString(context, "reading_font", "1.15").toFloatOrNull() ?: 1.15f,
                NextPrefs.getString(context, "reading_spacing", "1.3").toFloatOrNull() ?: 1.3f,
                NextPrefs.getBoolean(context, "reading_contrast", false),
                NextPrefs.getString(context, "reading_warm", "0.3").toFloatOrNull() ?: 0.3f,
            ),
            onApply = { settings ->
                NextPrefs.putBoolean(context, "reading_on", settings.enabled)
                NextPrefs.putString(context, "reading_font", settings.fontScale.toString())
                NextPrefs.putString(context, "reading_spacing", settings.lineSpacing.toString())
                NextPrefs.putBoolean(context, "reading_contrast", settings.highContrast)
                NextPrefs.putString(context, "reading_warm", settings.warmFilter.toString())
                notice = "Modo leitura guardado para a próxima sessão."
            },
            onBack = { page = "menu" },
        )
        "voz" -> {
            var listening by remember { mutableStateOf(false) }
            val captionText by graph.nextVoice.caption.collectAsStateWithLifecycle()
            var heard by remember(captionText) { mutableStateOf(captionText.ifBlank { null }) }
            var commands by remember { mutableStateOf(loadVoiceCommands(context)) }
            val voice = graph.nextVoice
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { voice.voice.stopListening() }
            }
            VoiceAccessScreen(
                listening = listening, recognizedText = heard, commands = commands,
                onToggleListening = { on ->
                    listening = on
                    if (on) voice.voice.startListening() else voice.voice.stopListening()
                },
                onSaveCommand = { cmd -> commands = commands.filterNot { it.phrase == cmd.phrase } + cmd; saveVoiceCommands(context, commands) },
                onDeleteCommand = { phrase -> commands = commands.filterNot { it.phrase == phrase }; saveVoiceCommands(context, commands) },
                onTestCommand = { cmd ->
                    // Testa de verdade: manda a frase como comando de voz para o outro aparelho.
                    send(peers.firstOrNull()?.displayName.orEmpty(), Message.Feature("voice-cmd", 0, 0, cmd.phrase))
                },
                onBack = { page = "menu" },
            )
        }
        else -> Page("Casa e continuidade", "Recursos novos entre os aparelhos pareados", onBack) { padding ->
          Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            HubRow("Diagnóstico guiado", "Permissões, acessibilidade, bateria e rede, corrigindo com um toque") { page = "diagnostico" }
            HubRow("Grupos Casa/Trabalho", "Organize os aparelhos e perfis por grupo") { page = "grupos" }
            HubRow("Automação e tarefas", "Regras por Wi-Fi, tarefas agendadas e alarme remoto") { page = "automacao" }
            HubRow("Gaveta da casa", "Arquivos compartilhados e backup de fotos na rede local") { page = "gaveta" }
            HubRow("Baterias da casa", "Todos os aparelhos lado a lado") { page = "baterias" }
            HubRow("Teste de velocidade", "Vazão e atraso entre os aparelhos") { page = "velocidade" }
            HubRow("Atraso da conexão", "Latência medida e nota da conexão") { page = "latencia" }
            HubRow("Modo quiosque", "Um app só no outro aparelho, com tempo e PIN") { page = "quiosque" }
            HubRow("Modo leitura", "Texto confortável na tela remota") { page = "leitura" }
            HubRow("Comandos de voz e acessibilidade", "Fale e o Synand faz; acesso por câmera") { page = "voz" }
            NextToggles(peers) { name, feature -> send(name, feature) }
          }
        }
    }
}

@Composable
private fun HubRow(title: String, help: String, onClick: () -> Unit) {
    ContentCard {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(18.dp), Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(help, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Interruptores e ações rápidas dos itens que não precisam de tela própria. */
@Composable
private fun NextToggles(peers: List<Peer>, send: (String, Message.Feature) -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val first = peers.firstOrNull()?.displayName.orEmpty()
    var clipboardAuto by remember { mutableStateOf(graph.nextNet.clipboard.enabled) }
    var locationOptIn by remember { mutableStateOf(NextPrefs.getBoolean(context, "location_opt_in", false)) }
    var ambient by remember { mutableStateOf(NextPrefs.getBoolean(context, "ambient_brightness", false)) }
    var lowLatency by remember { mutableStateOf(NextPrefs.getBoolean(context, "low_latency", false)) }
    var voiceListen by remember { mutableStateOf(NextPrefs.getBoolean(context, "voice_listen_opt_in", false)) }
    var a11yCam by remember { mutableStateOf(NextPrefs.getBoolean(context, "a11y_cam_opt_in", false)) }
    var intercom by remember { mutableStateOf(NextPrefs.getBoolean(context, "intercom_opt_in", false)) }
    var homeDiscovery by remember { mutableStateOf(NextPrefs.getBoolean(context, "home_discovery_opt_in", false)) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        locationOptIn = granted; NextPrefs.putBoolean(context, "location_opt_in", granted)
    }
    ContentCard {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
            Text("Continuidade", style = MaterialTheme.typography.titleMedium)
            ToggleLine("Área de transferência automática", "Copiou aqui, cola lá. Desligado por padrão; senhas e códigos não vão.", clipboardAuto) {
                clipboardAuto = it; graph.nextNet.clipboard.setEnabled(it)
            }
            ToggleLine("Brilho pelo ambiente", "Este aparelho mede a luz e ajusta os outros.", ambient) {
                ambient = it; NextPrefs.putBoolean(context, "ambient_brightness", it)
                send(first, Message.Feature("brightness-ambient", if (it) 1 else 0))
            }
            ToggleLine("Modo baixa latência", "Velocidade antes de qualidade nas próximas sessões.", lowLatency) {
                lowLatency = it; NextPrefs.putBoolean(context, "low_latency", it)
            }
            ToggleLine("Compartilhar localização se perder", "Só com este opt-in o outro aparelho pode pedir a última rede/localização.", locationOptIn) {
                if (it && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                } else { locationOptIn = it; NextPrefs.putBoolean(context, "location_opt_in", it) }
            }
            ToggleLine("Legendas ouvindo aqui", "O outro aparelho pode ligar as legendas do que se fala perto deste. Desligado por padrão.", voiceListen) {
                voiceListen = it; NextPrefs.putBoolean(context, "voice_listen_opt_in", it)
            }
            ToggleLine("Acessibilidade por câmera", "Piscada, cabeça e sopro pela câmera frontal, quando o outro aparelho pedir. Desligado por padrão.", a11yCam) {
                a11yCam = it; NextPrefs.putBoolean(context, "a11y_cam_opt_in", it)
            }
            ToggleLine("Interfone", "O outro aparelho pode falar no alto-falante deste durante a sessão. Desligado por padrão.", intercom) {
                intercom = it; NextPrefs.putBoolean(context, "intercom_opt_in", it)
            }
            ToggleLine("Descoberta da casa", "O outro aparelho pode listar TVs, impressoras e itens da rede daqui. Desligado por padrão.", homeDiscovery) {
                homeDiscovery = it; NextPrefs.putBoolean(context, "home_discovery_opt_in", it)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { send(first, Message.Feature("help", 1, 60, graph.deviceName())) }) { Text("Pedir ajuda") }
                TextButton(onClick = { send(first, Message.Feature("wifi-qr")) }) { Text("Wi-Fi por QR") }
                TextButton(onClick = {
                    // Atualizar todos (23): pede a consulta em cada aparelho novo, um de cada vez.
                    peers.filter { it.has(Caps.NEXT) }.forEach { send(it.displayName, Message.Feature("update-check", 1)) }
                }) { Text("Atualizar todos") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { send(first, Message.Feature("smart-home")) }) { Text("Casa inteligente") }
                TextButton(onClick = { send(first, Message.Feature("location-report")) }) { Text("Onde está?") }
                TextButton(onClick = { send(first, Message.Feature("vpn-info")) }) { Text("Fora de casa") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { send(first, Message.Feature("ir", 0, 0, "samsung-tv:power")) }) { Text("IR: ligar TV") }
                TextButton(onClick = { send(first, Message.Feature("second-screen", 1, 0, "Synand")) }) { Text("Segunda tela") }
                TextButton(onClick = { send(first, Message.Feature("battery-saver-sync", 1)) }) { Text("Sincronizar economia") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { send(first, Message.Feature("airplane-sync", 1)) }) { Text("Modo avião lá") }
                TextButton(onClick = { send(first, Message.Feature("update-check", 2)) }) { Text("Atualizar de madrugada") }
            }
            val pickBarcode = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) {
                    val scope2 = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
                    scope2.launch {
                        val value = decodeBarcode(context, uri)
                        withContext(Dispatchers.Main) {
                            if (value == null) {
                                // sem código legível na foto
                            } else send(first, Message.Feature("barcode", 0, 0, value))
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { pickBarcode.launch("image/*") }) { Text("Ler código de barras") }
                TextButton(onClick = { send(first, Message.Feature("a11y-cam", 1)) }) { Text("Acessibilidade por câmera lá") }
                TextButton(onClick = { send(first, Message.Feature("drawer-list")) }) { Text("Gaveta do outro") }
            }
            // Compatibilidade (52): relatório por aparelho, com o que falta em cada um.
            peers.forEach { peer ->
                val report = synand.core.compatibility(
                    io.github.nabikendo.synand.appVersion(context), Caps.ALL,
                    synand.core.DeviceInfo(peer.name, peer.isTablet, peer.kind, peer.appVersion, peer.capabilities),
                )
                Text(
                    "${peer.displayName} (${peer.appVersion.ifBlank { "versão antiga" }}): " +
                        when (report.level) {
                            synand.core.CompatLevel.FULL -> "tudo liberado."
                            synand.core.CompatLevel.PARTIAL -> "quase tudo. " + report.notes.joinToString(" ")
                            synand.core.CompatLevel.BASIC -> "só espelhar e controlar. " + report.notes.joinToString(" ")
                            synand.core.CompatLevel.INCOMPATIBLE -> "incompatível."
                        } + if (report.missingHere.isNotEmpty())
                            " Falta lá: ${report.missingHere.take(4).joinToString(", ")}." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "NFC: encoste os aparelhos com o Synand aberto para parear/conectar. " +
                    "Infravermelho e segunda tela funcionam nos aparelhos que têm o hardware. " +
                    "Modo avião: o Android não deixa um app comum alternar; o Synand sincroniza economia de bateria e abre o ajuste certo.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ToggleLine(title: String, help: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(help, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange)
    }
}

private fun diagnosticChecks(context: android.content.Context, peerCount: Int, latencyMs: Long?): List<NextDiagnosticCheck> {
    val notifications = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val accessibility = ControlService.current.value != null
    return listOf(
        NextDiagnosticCheck("acessibilidade", "Toques à distância", if (accessibility) "Ligado" else "Desligado: sem ele ninguém controla este aparelho", if (accessibility) NextCheckStatus.OK else NextCheckStatus.PROBLEM, "Abrir acessibilidade"),
        NextDiagnosticCheck("notificacoes", "Notificações", if (notifications) "Permitidas" else "Bloqueadas: pedidos de conexão podem passar despercebidos", if (notifications) NextCheckStatus.OK else NextCheckStatus.ATTENTION, "Permitir"),
        NextDiagnosticCheck("pareados", "Aparelhos pareados", "$peerCount aparelho(s)", if (peerCount > 0) NextCheckStatus.OK else NextCheckStatus.ATTENTION),
        NextDiagnosticCheck("latencia", "Atraso da rede", latencyMs?.let { "$it ms" } ?: "Ainda não medido", when { latencyMs == null -> NextCheckStatus.UNKNOWN; latencyMs <= 90 -> NextCheckStatus.OK; latencyMs <= 180 -> NextCheckStatus.ATTENTION; else -> NextCheckStatus.PROBLEM }),
        NextDiagnosticCheck("bateria", "Economia de bateria", "Se o Android suspender o Synand, a sessão cai", NextCheckStatus.ATTENTION, "Abrir bateria"),
    )
}

private fun fixDiagnostic(context: android.content.Context, id: String) {
    val intent = when (id) {
        "acessibilidade" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notificacoes" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        "bateria" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }
    runCatching { context.startActivity(intent) }
}

private fun launcherApps(context: android.content.Context): List<NextKioskApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return context.packageManager.queryIntentActivities(intent, 0)
        .map { NextKioskApp(it.activityInfo.packageName, it.loadLabel(context.packageManager).toString()) }
        .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
}

// Persistência simples das telas do hub (linhas separadas por |, escapando o separador).
private fun enc(s: String) = s.replace("\\", "\\\\").replace("|", "\\p").replace("\n", " ")
private fun dec(s: String) = s.replace("\\p", "|").replace("\\\\", "\\")

private fun loadGroups(c: android.content.Context): List<NextDeviceGroup> =
    NextPrefs.getString(c, "groups", "casa|Casa\ntrabalho|Trabalho").lines().filter { it.contains('|') }
        .map { NextDeviceGroup(it.substringBefore('|'), dec(it.substringAfter('|'))) }
private fun saveGroups(c: android.content.Context, v: List<NextDeviceGroup>) =
    NextPrefs.putString(c, "groups", v.joinToString("\n") { "${it.id}|${enc(it.name)}" })
private fun loadAssign(c: android.content.Context): Map<String, String?> =
    NextPrefs.getString(c, "group_assign", "").lines().filter { it.contains('|') }
        .associate { it.substringBefore('|') to it.substringAfter('|').ifBlank { null } }
private fun saveAssign(c: android.content.Context, v: Map<String, String?>) =
    NextPrefs.putString(c, "group_assign", v.entries.joinToString("\n") { "${it.key}|${it.value.orEmpty()}" })

private fun loadRules(c: android.content.Context): List<NextAutomationRule> =
    NextPrefs.getString(c, "rules", "").lines().mapNotNull { line ->
        val p = line.split('|'); if (p.size < 7) null else runCatching {
            NextAutomationRule(p[0], dec(p[1]), NextTrigger.valueOf(p[2]), dec(p[3]), NextAction.valueOf(p[4]), dec(p[5]), p[6] == "1")
        }.getOrNull()
    }
private fun saveRules(c: android.content.Context, v: List<NextAutomationRule>) =
    NextPrefs.putString(c, "rules", v.joinToString("\n") { "${it.id}|${enc(it.name)}|${it.trigger}|${enc(it.triggerValue)}|${it.action}|${enc(it.deviceName)}|${if (it.enabled) 1 else 0}" })

private fun loadTasks(c: android.content.Context): List<NextScheduledTask> =
    NextPrefs.getString(c, "tasks", "").lines().mapNotNull { line ->
        val p = line.split('|'); if (p.size < 8) null else runCatching {
            NextScheduledTask(p[0], dec(p[1]), dec(p[2]), p[3].toInt(), p[4].toInt(),
                p[5].split(',').mapNotNull { it.toIntOrNull() }.toSet(), NextAction.valueOf(p[6]), p[7] == "1")
        }.getOrNull()
    }
private fun saveTasks(c: android.content.Context, v: List<NextScheduledTask>) =
    NextPrefs.putString(c, "tasks", v.joinToString("\n") { "${it.id}|${enc(it.title)}|${enc(it.deviceName)}|${it.hour}|${it.minute}|${it.days.joinToString(",")}|${it.action}|${if (it.enabled) 1 else 0}" })

private fun loadVoiceCommands(c: android.content.Context): List<NextVoiceCommand> =
    NextPrefs.getString(c, "voice_commands", "").lines().mapNotNull { line ->
        val p = line.split('|'); if (p.size < 3) null else NextVoiceCommand(dec(p[0]), dec(p[1]), p[2] == "1")
    }
private fun saveVoiceCommands(c: android.content.Context, v: List<NextVoiceCommand>) =
    NextPrefs.putString(c, "voice_commands", v.joinToString("\n") { "${enc(it.phrase)}|${enc(it.actionLabel)}|${if (it.enabled) 1 else 0}" })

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
