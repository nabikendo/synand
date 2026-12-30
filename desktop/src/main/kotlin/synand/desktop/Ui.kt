package synand.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import synand.core.DeviceKind
import synand.core.NotificationSharing
import synand.core.Peer
import synand.core.RemoteButton
import synand.core.TouchAction
import java.awt.FileDialog
import java.awt.Frame
import java.awt.image.BufferedImage
import java.io.File

private val SynandDark = darkColorScheme(
    primary = Color(0xFF7FD8C9),
    onPrimary = Color(0xFF00382F),
    secondary = Color(0xFFB7CCC5),
    background = Color(0xFF0E1514),
    surface = Color(0xFF141E1C),
    surfaceVariant = Color(0xFF22302C),
    onSurface = Color(0xFFE2E8E5),
    onSurfaceVariant = Color(0xFFBFC9C4),
)

private val SynandLight = lightColorScheme(
    primary = Color(0xFF006A5E),
    onPrimary = Color.White,
    secondary = Color(0xFF4A635C),
    background = Color(0xFFF4F7F5),
    surface = Color.White,
    surfaceVariant = Color(0xFFDCE8E2),
    onSurface = Color(0xFF161D1B),
    onSurfaceVariant = Color(0xFF3F4A46),
)

private val SynandAmoled = SynandDark.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF141414),
)

@Composable
fun SynandDesktopApp(graph: DesktopGraph, session: Session) {
    var theme by remember { mutableStateOf(graph.theme) }
    MaterialTheme(
        colorScheme = when (theme) {
            "claro" -> SynandLight
            "amoled" -> SynandAmoled
            else -> SynandDark
        },
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AppContent(graph, session) { theme = it }
        }
    }
}

@Composable
private fun AppContent(graph: DesktopGraph, session: Session, onTheme: (String) -> Unit) {
    val sessionState by session.state.collectAsState()
    var toast by remember { mutableStateOf<String?>(null) }
    var showPairing by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val offer by graph.inbox.offer.collectAsState()
    val transfer by graph.inbox.transfer.collectAsState()

    LaunchedEffect(Unit) {
        graph.events.collect { toast = it }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(5_000)
            toast = null
        }
    }
    LaunchedEffect(Unit) {
        graph.justPaired.collect { showPairing = false }
    }

    Box(Modifier.fillMaxSize()) {
        if (sessionState.phase == SessionPhase.ENDED || sessionState.peer == null) {
            HomeScreen(
                graph = graph,
                onPair = { showPairing = true },
                onSettings = { showSettings = true },
                onConnect = { peer, watchOnly ->
                    session.connect(peer, watchOnly)
                },
            )
            if (sessionState.phase == SessionPhase.ENDED && sessionState.ending.isNotEmpty()) {
                AlertDialog(
                    onDismissRequest = { session.disconnect() },
                    title = { Text("Sessão encerrada") },
                    text = { Text(sessionState.ending) },
                    confirmButton = {
                        TextButton(onClick = { session.disconnect() }) { Text("Entendi") }
                    },
                )
            }
        } else {
            SessionScreen(graph, session)
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            transfer?.takeIf { !it.done }?.let {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Text(
                        "${if (it.sending) "Enviando" else "Recebendo"} ${it.name} — ${(it.fraction * 100).toInt()}%",
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            toast?.let {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(it, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
        }
    }

    if (showPairing) {
        PairingDialog(graph, onClose = { showPairing = false })
    }
    if (showSettings) {
        SettingsDialog(graph, onTheme = onTheme, onClose = { showSettings = false })
    }
    offer?.let { incoming ->
        AlertDialog(
            onDismissRequest = { graph.inbox.rejectOffer() },
            title = { Text("Receber arquivo?") },
            text = {
                Text(
                    "${incoming.link.peer.displayName} quer enviar ${incoming.offer.name} " +
                        "(${formatBytes(incoming.offer.size)}). O arquivo fica na pasta Downloads/Synand.",
                )
            },
            confirmButton = {
                Button(onClick = { graph.inbox.acceptOffer() }) { Text("Receber") }
            },
            dismissButton = {
                TextButton(onClick = { graph.inbox.rejectOffer() }) { Text("Recusar") }
            },
        )
    }
}

@Composable
private fun HomeScreen(
    graph: DesktopGraph,
    onPair: () -> Unit,
    onSettings: () -> Unit,
    onConnect: (Peer, Boolean) -> Unit,
) {
    val peers by graph.peers.collectAsState()
    val latency by graph.latency.collectAsState()
    val online by graph.online.collectAsState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Synand", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Este computador: ${graph.deviceName} · versão $DESKTOP_VERSION",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = { graph.refreshPeers() }) { Text("Atualizar") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onSettings) { Text("Ajustes") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onPair) { Text("Parear aparelho") }
        }
        Spacer(Modifier.height(20.dp))
        if (peers.isEmpty()) {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nenhum aparelho pareado ainda", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Toque em \"Parear aparelho\" e leia o QR Code com o Synand do celular ou tablet. " +
                            "Os dois precisam estar na mesma rede de casa. Se o Windows perguntar sobre o " +
                            "firewall na primeira vez, permita o Synand na rede privada — sem isso, " +
                            "o celular não encontra este computador.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(peers, key = { it.fingerprint }) { peer ->
                    PeerCard(
                        peer = peer,
                        online = peer.fingerprint in online,
                        latencyMs = latency[peer.fingerprint],
                        onConnect = { watchOnly -> onConnect(peer, watchOnly) },
                        onSendFile = {
                            chooseFile()?.let { file ->
                                scope.launch {
                                    val link = graph.connectShort(peer)
                                    if (link == null) {
                                        graph.events.tryEmit("Não encontrei ${peer.displayName} na rede.")
                                    } else {
                                        graph.inbox.sendFile(link, file)
                                    }
                                }
                            }
                        },
                        onRename = { name -> graph.updatePeer(peer.fingerprint) { it.copy(nickname = name) } },
                        onFavorite = { graph.updatePeer(peer.fingerprint) { it.copy(favorite = !it.favorite) } },
                        onUnpair = { graph.unpair(peer.fingerprint) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PeerCard(
    peer: Peer,
    online: Boolean,
    latencyMs: Long?,
    onConnect: (Boolean) -> Unit,
    onSendFile: () -> Unit,
    onRename: (String) -> Unit,
    onFavorite: () -> Unit,
    onUnpair: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmingUnpair by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(14.dp).background(
                    if (online) Color(0xFF57D977) else MaterialTheme.colorScheme.onSurfaceVariant,
                    RoundedCornerShape(7.dp),
                ),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.displayName, style = MaterialTheme.typography.titleLarge)
                Text(
                    listOfNotNull(
                        kindName(peer.kind),
                        peer.appVersion.takeIf { it.isNotBlank() }?.let { "Synand $it" },
                        peer.battery.takeIf { it >= 0 }?.let { "bateria $it%${if (peer.charging) " (carregando)" else ""}" },
                        latencyMs?.let { "$it ms" },
                        if (online) null else "não respondeu agora",
                    ).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = { onConnect(false) }) { Text("Controlar") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { onConnect(true) }) { Text("Só ver") }
            Spacer(Modifier.width(8.dp))
            Box {
                OutlinedButton(onClick = { menu = true }) { Text("Mais") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Enviar arquivo") },
                        onClick = { menu = false; onSendFile() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (peer.favorite) "Tirar dos favoritos" else "Favoritar") },
                        onClick = { menu = false; onFavorite() },
                    )
                    DropdownMenuItem(
                        text = { Text("Renomear") },
                        onClick = { menu = false; renaming = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Esquecer aparelho") },
                        onClick = { menu = false; confirmingUnpair = true },
                    )
                }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(peer.nickname.ifBlank { peer.name }) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Renomear aparelho") },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text("Apelido") }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = { onRename(name.trim()); renaming = false }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancelar") } },
        )
    }
    if (confirmingUnpair) {
        AlertDialog(
            onDismissRequest = { confirmingUnpair = false },
            title = { Text("Esquecer ${peer.displayName}?") },
            text = { Text("Para conectar de novo, vai precisar parear pelo QR Code outra vez.") },
            confirmButton = {
                Button(onClick = { onUnpair(); confirmingUnpair = false }) { Text("Esquecer") }
            },
            dismissButton = { TextButton(onClick = { confirmingUnpair = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun PairingDialog(graph: DesktopGraph, onClose: () -> Unit) {
    var uri by remember { mutableStateOf(graph.pairingUri()) }
    var secondsLeft by remember { mutableLongStateOf(300) }
    LaunchedEffect(uri) {
        secondsLeft = 300
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
    }
    Dialog(onDismissRequest = { graph.revokePairing(); onClose() }) {
        Card(shape = RoundedCornerShape(28.dp)) {
            Column(
                Modifier.padding(28.dp).width(380.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Parear aparelho", style = MaterialTheme.typography.headlineSmall)
                if (uri == null) {
                    Text(
                        "Este computador não parece estar numa rede local. Conecte no Wi-Fi ou no cabo " +
                            "da mesma rede do celular e tente de novo.",
                    )
                } else {
                    Text(
                        "No celular ou tablet, abra o Synand, toque em parear e leia este código.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Image(
                        bitmap = remember(uri) { qrImage(uri!!).toComposeImageBitmap() },
                        contentDescription = "QR Code de pareamento",
                        modifier = Modifier.size(280.dp)
                            .background(Color.White, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    )
                    Text(
                        if (secondsLeft > 0) {
                            "O código vale por ${secondsLeft / 60}:${(secondsLeft % 60).toString().padStart(2, '0')} e uma vez só."
                        } else {
                            "O código venceu. Gere outro."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { uri = graph.pairingUri() }) { Text("Gerar outro código") }
                }
                TextButton(onClick = { graph.revokePairing(); onClose() }) { Text("Fechar") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(graph: DesktopGraph, onTheme: (String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(graph.deviceName) }
    var sound by remember { mutableStateOf(graph.soundOn) }
    var clipboard by remember { mutableStateOf(graph.clipboardSync) }
    var notifications by remember { mutableStateOf(graph.peerNotifications) }
    var quality by remember { mutableStateOf(graph.quality) }

    Dialog(onDismissRequest = onClose) {
        Card(shape = RoundedCornerShape(28.dp)) {
            Column(
                Modifier.padding(28.dp).width(460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Ajustes", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    name, { name = it },
                    label = { Text("Nome deste computador") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SettingSwitch("Som do outro aparelho na sessão", sound) {
                    sound = it
                    graph.soundOn = it
                }
                SettingSwitch("Copiar e colar entre aparelhos", clipboard) {
                    clipboard = it
                    graph.clipboardSync = it
                }
                SettingSwitch("Notificações do celular neste computador", notifications) {
                    notifications = it
                    graph.peerNotifications = it
                }
                Text("Qualidade da imagem", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Automática", "nitida" to "Nítida", "leve" to "Leve").forEach { (value, label) ->
                        FilterChip(
                            selected = quality == value,
                            onClick = {
                                quality = value
                                graph.quality = value
                            },
                            label = { Text(label) },
                        )
                    }
                }
                Text(
                    "Tudo acontece na rede de casa, sem conta e sem nuvem: a conexão entre os " +
                        "aparelhos é criptografada e só entra quem foi pareado. Se o Windows pedir " +
                        "permissão de firewall, permita o Synand na rede privada.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Tema", style = MaterialTheme.typography.titleMedium)
                var theme by remember { mutableStateOf(graph.theme) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("claro" to "Claro", "escuro" to "Escuro", "amoled" to "AMOLED").forEach { (value, label) ->
                        FilterChip(
                            selected = theme == value,
                            onClick = {
                                theme = value
                                graph.theme = value
                                onTheme(value)
                            },
                            label = { Text(label) },
                        )
                    }
                }
                Text("Sobre o Synand", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Veja e controle um aparelho Android por este computador, na rede de casa. " +
                        "Sem conta, sem servidor e sem nuvem. Desenvolvido por Nabi (nabikendo no GitHub).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Agradecimentos", style = MaterialTheme.typography.titleMedium)
                Text(
                    "A quem testa o Synand nos aparelhos de verdade e conta o que quebrou, e aos " +
                        "projetos abertos abaixo.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Licenças das bibliotecas", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Compose Desktop e JmDNS: Apache License 2.0. Kotlin e corrotinas: Apache " +
                        "License 2.0. ZXing: Apache License 2.0. Bouncy Castle: licença Bouncy " +
                        "Castle (estilo MIT). FFmpeg via Bytedeco, só decodificação: LGPL v3. " +
                        "O Synand em si ainda não declarou uma licença.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = {
                    runCatching {
                        java.awt.Desktop.getDesktop().browse(java.net.URI("https://github.com/nabikendo/synand"))
                    }
                }) { Text("Código no GitHub") }
                Text(
                    "Synand $DESKTOP_VERSION · identidade ${graph.identity.fingerprint.take(12)}…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = {
                        if (name.isNotBlank()) graph.deviceName = name
                        onClose()
                    }) { Text("Pronto") }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SessionScreen(graph: DesktopGraph, session: Session) {
    val state by session.state.collectAsState()
    val notifications by session.notifications.collectAsState()
    var showNotifications by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(0) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(state.phase) {
        if (state.phase == SessionPhase.SHOWING) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { }
            if (session.frameTick != tick) tick = session.frameTick
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { session.disconnect() }) { Text("Encerrar") }
            Column(Modifier.weight(1f)) {
                Text(state.peer?.displayName.orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(
                        state.latencyMs.takeIf { it >= 0 }?.let { "$it ms" },
                        state.fps.takeIf { it > 0 }?.let { "$it fps" },
                        state.battery.takeIf { it >= 0 }?.let { "bateria $it%" },
                        if (state.reconnecting) "reconectando…" else null,
                        state.spectatorOf?.let { "$it controla; você só assiste" },
                    ).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(onClick = { session.press(RemoteButton.BACK) }, enabled = state.canTouch) { Text("Voltar") }
            OutlinedButton(onClick = { session.press(RemoteButton.HOME) }, enabled = state.canTouch) { Text("Início") }
            OutlinedButton(onClick = { session.press(RemoteButton.RECENTS) }, enabled = state.canTouch) { Text("Recentes") }
            OutlinedButton(onClick = { session.press(RemoteButton.NOTIFICATIONS) }, enabled = state.canTouch) { Text("Avisos") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.soundOn,
                onClick = { session.setSound(!state.soundOn) },
                label = { Text("Som") },
            )
            FilterChip(
                selected = state.watchOnly,
                onClick = { session.setWatchOnly(!state.watchOnly) },
                label = { Text("Só ver") },
            )
            OutlinedButton(onClick = { session.sendClipboard() }) { Text("Colar lá") }
            OutlinedButton(onClick = { session.requestClipboard() }) { Text("Copiar de lá") }
            OutlinedButton(onClick = { chooseFile()?.let(session::sendFile) }) { Text("Enviar arquivo") }
            OutlinedButton(onClick = { showNotifications = !showNotifications }) {
                Text("Notificações (${notifications.size})")
            }
            state.soundProblem?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))

        Row(Modifier.weight(1f).fillMaxWidth()) {
            Box(
                Modifier.weight(1f).fillMaxSize()
                    .background(Color.Black)
                    .focusRequester(focus)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (event.isCtrlPressed && event.key == Key.V) {
                            if (event.isShiftPressed) session.requestClipboard() else session.sendClipboard()
                            return@onPreviewKeyEvent true
                        }
                        val typed = (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.keyChar
                            ?.takeIf { it != java.awt.event.KeyEvent.CHAR_UNDEFINED }
                        val name = event.key.toString().removePrefix("Key: ").trim()
                        when (val action = keyAction(name, typed)) {
                            is KeyAction.Insert -> session.sendText(action.text)
                            is KeyAction.Special -> session.textKey(action.action)
                            KeyAction.Back -> session.press(RemoteButton.BACK)
                            KeyAction.Home -> session.press(RemoteButton.HOME)
                            KeyAction.Recents -> session.press(RemoteButton.RECENTS)
                            KeyAction.None -> return@onPreviewKeyEvent false
                        }
                        true
                    }
                    .onSizeChanged { size ->
                        session.setPictureSize(
                            maxOf(size.width, size.height),
                            minOf(size.width, size.height),
                        )
                    }
                    .pointerInput(state.canTouch, state.videoWidth, state.videoHeight) {
                        var downAt: Offset? = null
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                val rect = pictureRect(
                                    size.width.toFloat(), size.height.toFloat(),
                                    state.videoWidth, state.videoHeight,
                                )
                                when (event.type) {
                                    PointerEventType.Press -> {
                                        runCatching { focus.requestFocus() }
                                        when (event.button) {
                                            PointerButton.Secondary -> session.press(RemoteButton.BACK)
                                            PointerButton.Primary -> {
                                                val fraction = rect.toFraction(change.position.x, change.position.y)
                                                if (fraction != null) {
                                                    downAt = change.position
                                                    session.touch(TouchAction.DOWN, fraction.first, fraction.second)
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                    PointerEventType.Move -> {
                                        if (downAt != null && change.pressed) {
                                            val fraction = rect.toFraction(change.position.x, change.position.y)
                                            if (fraction != null) {
                                                session.touch(TouchAction.MOVE, fraction.first, fraction.second)
                                            }
                                        }
                                    }
                                    PointerEventType.Release -> {
                                        if (downAt != null) {
                                            val fraction = rect.toFraction(change.position.x, change.position.y)
                                                ?: (0.5f to 0.5f)
                                            session.touch(TouchAction.UP, fraction.first, fraction.second)
                                            downAt = null
                                        }
                                    }
                                    PointerEventType.Scroll -> {
                                        val fraction = rect.toFraction(change.position.x, change.position.y)
                                        if (fraction != null) {
                                            scrollGesture(change.scrollDelta.y, fraction.second)?.let { (from, to) ->
                                                session.scroll(fraction.first, from, to)
                                            }
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val image = session.frame.value
                if (state.phase == SessionPhase.SHOWING && image != null && tick >= 0) {
                    Canvas(Modifier.fillMaxSize()) {
                        val rect = pictureRect(size.width, size.height, state.videoWidth, state.videoHeight)
                        drawImage(
                            image = image.toComposeImageBitmap(),
                            dstOffset = IntOffset(rect.left.toInt(), rect.top.toInt()),
                            dstSize = IntSize(rect.width.toInt(), rect.height.toInt()),
                        )
                    }
                    if (state.caption.isNotEmpty()) {
                        Card(
                            Modifier.align(Alignment.BottomCenter).padding(16.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(state.caption, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        Text(
                            when (state.phase) {
                                SessionPhase.AWAITING_CONSENT ->
                                    "Confirme no ${state.peer?.displayName} para compartilhar a tela."
                                else -> "Conectando com ${state.peer?.displayName}…"
                            },
                            color = Color.White,
                        )
                    }
                }
            }

            if (showNotifications) {
                Column(Modifier.width(320.dp).fillMaxSize().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Notificações", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(
                            checked = graph.peerNotifications,
                            onCheckedChange = { session.setPeerNotifications(it) },
                        )
                    }
                    when {
                        !graph.peerNotifications -> Text(
                            "Ligue para ver aqui as notificações do outro aparelho durante a sessão.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.notifications == NotificationSharing.NEEDS_PERMISSION -> Text(
                            "Falta permitir o acesso às notificações no outro aparelho.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.notifications == NotificationSharing.OFF_THERE -> Text(
                            "O compartilhamento de notificações está desligado no outro aparelho.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        notifications.isEmpty() -> Text(
                            "Nenhuma notificação por enquanto.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(notifications, key = { it.key }) { notification ->
                                Card(
                                    onClick = { session.openNotification(notification.key) },
                                    shape = RoundedCornerShape(16.dp),
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(notification.app, style = MaterialTheme.typography.labelMedium)
                                        if (notification.title.isNotBlank()) {
                                            Text(notification.title, fontWeight = FontWeight.SemiBold)
                                        }
                                        if (notification.text.isNotBlank()) {
                                            Text(
                                                notification.text,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(
            "Mouse: clique toca, arrastar move, roda rola a tela, botão direito volta. " +
                "Teclado físico digita lá; Esc volta, F1 início, F2 recentes, Ctrl+V cola lá.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun kindName(kind: DeviceKind): String = when (kind) {
    DeviceKind.PHONE -> "Celular"
    DeviceKind.TABLET -> "Tablet"
    DeviceKind.TV -> "TV"
    DeviceKind.COMPUTER -> "Computador"
    DeviceKind.UNKNOWN -> "Aparelho"
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
}

private fun qrImage(content: String): BufferedImage {
    val size = 560
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until size) {
        for (x in 0 until size) {
            image.setRGB(x, y, if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        }
    }
    return image
}

private fun chooseFile(): File? {
    val dialog = FileDialog(null as Frame?, "Escolher arquivo para enviar", FileDialog.LOAD)
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name).takeIf { it.isFile }
}
