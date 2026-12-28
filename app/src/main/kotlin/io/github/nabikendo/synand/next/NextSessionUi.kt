package io.github.nabikendo.synand.next

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.clearGlass
import io.github.nabikendo.synand.viewer.ScreenReading
import io.github.nabikendo.synand.viewer.SessionTools
import io.github.nabikendo.synand.viewer.ViewerModel
import io.github.nabikendo.synand.viewer.ViewerState
import io.github.nabikendo.synand.viewer.readScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import synand.core.Caps
import synand.core.MediaAction
import synand.core.Message
import synand.core.TouchAction

/** Botão redondo por cima do vídeo. */
@Composable
private fun OverVideo(icon: Int, label: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.size(56.dp)
            .then(if (active) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape) else Modifier.clearGlass())
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, tint = if (active) MaterialTheme.colorScheme.onPrimary else Color.White)
    }
}

/**
 * Modo cinema (7): só o vídeo. Um toque mostra os controles, que somem sozinhos; o toque não passa
 * para o outro aparelho. Volume, brilho e player são os de lá, e só aparecem quando ele os informa.
 */
@Composable
fun CinemaOverlay(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    var controls by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableIntStateOf(0) }
    val withMedia = state.canTouch && state.offers(Caps.MEDIA)
    BackHandler { tools.cinema = false }
    LaunchedEffect(controls, touchedAt) {
        if (controls) {
            delay(4_000)
            controls = false
        }
    }
    DisposableEffect(withMedia) {
        if (withMedia) model.watchMedia(true)
        onDispose { if (withMedia) model.watchMedia(false) }
    }
    val media = state.media?.takeIf { it.access && it.app.isNotEmpty() }
    Box(
        Modifier.fillMaxSize().clickable(
            remember { MutableInteractionSource() }, indication = null,
            onClickLabel = if (controls) tr(R.string.esconder_os_controles) else tr(R.string.mostrar_os_controles),
        ) { controls = !controls },
    ) {
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.3f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f)),
                ).safeDrawingPadding().padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(
                        media?.title?.ifBlank { media.app } ?: state.peerName, Modifier.weight(1f), Color.White,
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    OverVideo(
                        if (tools.cinemaFill) R.drawable.ic_collapse else R.drawable.ic_zoom,
                        if (tools.cinemaFill) tr(R.string.mostrar_a_imagem_inteira) else tr(R.string.preencher_a_tela),
                    ) {
                        tools.cinemaFill = !tools.cinemaFill
                        touchedAt++
                    }
                    OverVideo(R.drawable.ic_close, tr(R.string.sair_do_modo_cinema)) { tools.cinema = false }
                }
                if (media != null) {
                    Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                        OverVideo(R.drawable.ic_rewind, tr(R.string.voltar_um_pouco)) { model.media(MediaAction.REWIND); touchedAt++ }
                        OverVideo(
                            if (media.playing) R.drawable.ic_pause else R.drawable.ic_play,
                            if (media.playing) tr(R.string.pausar) else tr(R.string.continuar),
                            Modifier.size(76.dp), active = true,
                        ) { model.media(MediaAction.PLAY_PAUSE); touchedAt++ }
                        OverVideo(R.drawable.ic_forward, tr(R.string.avancar_um_pouco)) { model.media(MediaAction.FORWARD); touchedAt++ }
                    }
                }
                Row(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
                    if (state.canTouch && state.remoteBrightness >= 0) {
                        Level(R.drawable.ic_brightness_low, tr(R.string.brilho), state.remoteBrightness, Modifier.weight(1f)) {
                            model.setRemoteBrightness(it)
                            touchedAt++
                        }
                    }
                    if (state.canTouch && state.remoteVolume >= 0) {
                        Level(R.drawable.ic_volume, tr(R.string.volume_2), state.remoteVolume, Modifier.weight(1f)) {
                            model.setRemoteVolume(it)
                            touchedAt++
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Level(icon: Int, label: String, percent: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(painterResource(icon), label, tint = Color.White)
        Slider(percent.toFloat(), { onChange(it.toInt()) }, Modifier.weight(1f), valueRange = 0f..100f)
    }
}

/** Legendas (38) por cima do vídeo. */
@Composable
fun CaptionsBar(text: String, modifier: Modifier = Modifier) {
    Surface(modifier.padding(horizontal = 24.dp).widthIn(max = 640.dp), MaterialTheme.shapes.large, Color.Black.copy(alpha = 0.75f), Color.White) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

/** Interfone (12): fala enquanto o dedo segura. Para leitor de tela, um toque liga e outro desliga. */
@Composable
fun BoxScope.TalkButton(model: ViewerModel, tools: SessionTools) {
    val context = LocalContext.current
    val intercom = context.graph.nextVoice.intercom
    var talking by remember { mutableStateOf(false) }
    fun talk(on: Boolean) {
        if (on == talking) return
        talking = on
        if (on) {
            model.sendFeature(Message.Feature("intercom", 1))
            if (!intercom.startRecording { chunk -> model.sendFeature(Message.Feature("intercom", 4, 0, "", chunk)) }) {
                talking = false
                context.graph.inbox.events.tryEmit(tr(R.string.nao_consegui_abrir_o_microfone_deste))
            }
        } else {
            intercom.stopRecording()
            model.sendFeature(Message.Feature("intercom", 2))
        }
    }
    val current by rememberUpdatedState(::talk)
    DisposableEffect(Unit) { onDispose { current(false) } }
    Row(Modifier.align(Alignment.CenterStart).padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(
            Modifier.size(76.dp).scale(if (talking) 1.08f else 1f)
                .then(if (talking) Modifier.background(MaterialTheme.colorScheme.error, CircleShape) else Modifier.clearGlass())
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        current(true)
                        tryAwaitRelease()
                        current(false)
                    })
                }
                .semantics {
                    role = Role.Button
                    contentDescription = if (talking) tr(R.string.falando) else tr(R.string.segure_para_falar)
                    onClick {
                        talk(!talking)
                        true
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_volume), null, tint = Color.White) }
        OverVideo(R.drawable.ic_close, tr(R.string.fechar_o_interfone), Modifier.size(48.dp)) { tools.talking = false }
    }
}

/** Gravação ou repetição de macro em andamento. */
@Composable
fun BoxScope.MacroChip(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    val recording = state.macroActions
    val playing = state.macroPlaying
    if (recording == null && playing == null) return
    Surface(
        Modifier.align(Alignment.TopCenter).padding(12.dp), CircleShape,
        MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text(
                if (recording != null) tr(R.string.gravando_a_macro_acoes, recording) else tr(R.string.repetindo, playing),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton({
                if (recording != null) tools.macroDraft = model.finishMacro() else model.stopReplay()
            }) { Text(if (recording != null) tr(R.string.concluir) else tr(R.string.parar)) }
        }
    }
}

/** Dá nome à macro que acabou de ser gravada. */
@Composable
fun MacroNameDialog(steps: List<MacroStep>, onClose: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (steps.isEmpty()) tr(R.string.nada_foi_gravado) else tr(R.string.de_um_nome_a_macro)) },
        text = {
            if (steps.isEmpty()) {
                Text(tr(R.string.toque_role_ou_escreva_no_outro))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text(tr(R.string.nome)) }, singleLine = true)
                    Text(
                        tr(R.string.fica_so_neste_aparelho_junto_com),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton({
                if (steps.isNotEmpty()) MacroStore(context).upsert(Macro(name.trim(), steps))
                onClose()
            }, enabled = steps.isEmpty() || name.isNotBlank()) { Text(if (steps.isEmpty()) tr(R.string.fechar) else tr(R.string.salvar)) }
        },
        dismissButton = if (steps.isEmpty()) null else ({ TextButton(onClose) { Text(tr(R.string.descartar)) } }),
    )
}

/** Macros guardadas (14): repetir, apagar ou gravar outra. */
@Composable
fun MacrosDialog(model: ViewerModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { MacroStore(context) }
    var macros by remember { mutableStateOf(store.load()) }
    var times by rememberSaveable { mutableIntStateOf(1) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr(R.string.next_macros)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(tr(R.string.grave_seus_toques_gestos_e_textos))
                if (macros.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (times == 1) tr(R.string.repetir_uma_vez) else tr(R.string.repetir_vezes, times), Modifier.weight(1f))
                        IconButton({ times-- }, enabled = times > 1) { Icon(painterResource(R.drawable.ic_minus), tr(R.string.menos_vezes)) }
                        IconButton({ times++ }, enabled = times < 20) { Icon(painterResource(R.drawable.ic_add), tr(R.string.mais_vezes)) }
                    }
                }
                macros.forEach { macro ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(macro.name, style = MaterialTheme.typography.titleMedium)
                            Text(tr(R.string.dura_s, (macro.totalDelayMs + 999) / 1000), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({
                            model.replay(macro, times)
                            onClose()
                        }) { Icon(painterResource(R.drawable.ic_play), tr(R.string.repetir, macro.name)) }
                        IconButton({ macros = store.remove(macro.name) }) { Icon(painterResource(R.drawable.ic_close), tr(R.string.apagar, macro.name)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                model.startMacro()
                onClose()
            }) { Text(tr(R.string.gravar_nova)) }
        },
        dismissButton = { TextButton(onClose) { Text(tr(R.string.fechar)) } },
    )
}

/** Temporizador (17): no fim, a tela de lá bloqueia e a sessão encerra. */
@Composable
fun TimerDialog(model: ViewerModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr(R.string.next_timer)) },
        text = {
            Column {
                Text(tr(R.string.no_fim_do_tempo_a_tela), Modifier.padding(bottom = 8.dp))
                listOf(10L, 30L, 60L, 120L).forEach { minutes ->
                    Text(
                        tr(R.string.minutos, minutes),
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            model.sendFeature(Message.Feature("timer-end", 1, minutes))
                            onClose()
                        }.padding(vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(tr(R.string.fechar)) } },
        dismissButton = {
            TextButton({
                model.sendFeature(Message.Feature("timer-end", 0))
                onClose()
            }) { Text(tr(R.string.cancelar_o_tempo)) }
        },
    )
}

/** Fale aqui, acontece lá (29). */
@Composable
fun VoiceDialog(model: ViewerModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val voice = context.graph.nextVoice.voice
    val listening by voice.listening.collectAsStateWithLifecycle()
    val heard by voice.heard.collectAsStateWithLifecycle()
    val problem by voice.problem.collectAsStateWithLifecycle()
    var answer by remember { mutableStateOf<String?>(null) }
    fun listen() {
        answer = null
        voice.startListening { answer = model.voice(VoiceCommands.understand(it, loadVoiceCommands(context))) }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { listen() }
    LaunchedEffect(Unit) {
        if (hasPermission(context, Manifest.permission.RECORD_AUDIO)) listen() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    DisposableEffect(Unit) { onDispose { voice.stopListening() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (listening) tr(R.string.pode_falar) else tr(R.string.next_voice)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (listening) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (heard.isNotBlank()) Text("“$heard”", style = MaterialTheme.typography.titleMedium)
                (answer ?: problem)?.let { Text(it) }
                Text(
                    tr(R.string.por_exemplo_voltar_inicio_abrir_youtube),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(::listen, enabled = !listening) { Text(tr(R.string.falar_de_novo)) } },
        dismissButton = { TextButton(onClose) { Text(tr(R.string.fechar)) } },
    )
}

/** As cores do modo leitura. */
fun NextReadingSettings.colors(): Pair<Color, Color> = when {
    highContrast -> Color.Black to Color(0xFFFFF59D)
    else -> {
        val warm = warmFilter.coerceIn(0f, 1f)
        Color(1f, 1f - 0.06f * warm, 1f - 0.22f * warm) to Color(0xFF1E1B16)
    }
}

/**
 * Modo leitura (50): lê o texto da imagem e o mostra grande, no espaçamento e nas cores da pessoa.
 * O texto sai da imagem neste aparelho, então vale para qualquer app do outro lado.
 */
@Composable
fun ReaderScreen(state: ViewerState, model: ViewerModel, capture: () -> Bitmap?, onClose: () -> Unit) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(loadReading(context)) }
    var reading by remember { mutableStateOf<Result<ScreenReading>?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var adjusting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    BackHandler(onBack = onClose)
    LaunchedEffect(page) {
        reading = null
        val picture = capture()
        reading = if (picture == null) Result.failure(IllegalStateException()) else runCatching { readScreen(picture) }
        scroll.scrollTo(0)
    }
    fun turn(forward: Boolean) = scope.launch {
        reading = null
        val from = if (forward) 0.78f else 0.25f
        val to = if (forward) 0.22f else 0.81f
        model.syntheticTouch(TouchAction.DOWN, 0.5f, from)
        repeat(12) { step ->
            delay(25)
            model.syntheticTouch(TouchAction.MOVE, 0.5f, from + (to - from) * (step + 1) / 12)
        }
        // Parado antes de soltar, a página não continua deslizando.
        delay(250)
        model.syntheticTouch(TouchAction.UP, 0.5f, to)
        delay(900)
        page++
    }
    val (paper, ink) = settings.colors()
    Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), tr(R.string.sair_da_leitura), tint = ink) }
                Spacer(Modifier.weight(1f))
                IconButton({ page++ }) { Icon(painterResource(R.drawable.ic_scan), tr(R.string.ler_a_tela_de_novo), tint = ink) }
                IconButton({ adjusting = !adjusting }) { Icon(painterResource(R.drawable.ic_settings), tr(R.string.ajustar_a_leitura), tint = ink) }
            }
            if (adjusting) {
                Surface(shape = MaterialTheme.shapes.extraLarge) {
                    ReadingControls(settings, Modifier.widthIn(max = 520.dp).padding(16.dp)) {
                        settings = it
                        saveReading(context, it)
                    }
                }
            }
            Column(
                Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                val found = reading
                when {
                    found == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    found.getOrNull()?.text.isNullOrBlank() -> Text(tr(R.string.nao_encontrei_texto_nesta_tela), style = MaterialTheme.typography.titleMedium)
                    else -> SelectionContainer {
                        val style = MaterialTheme.typography.bodyLarge
                        Text(
                            paragraphs(found.getOrThrow().text),
                            style = style.copy(fontSize = style.fontSize * settings.fontScale, lineHeight = settings.lineSpacing.em),
                        )
                    }
                }
            }
            if (state.canTouch) {
                Row(Modifier.navigationBarsPadding().padding(8.dp), Arrangement.spacedBy(16.dp)) {
                    TextButton({ turn(forward = false) }, enabled = reading != null) { Text(tr(R.string.trecho_anterior), color = ink) }
                    TextButton({ turn(forward = true) }, enabled = reading != null) { Text(tr(R.string.proximo_trecho), color = ink) }
                }
            }
        }
    }
}

/** A leitura devolve uma linha para cada linha da tela; juntas, o texto se ajeita na largura daqui. */
fun paragraphs(text: String): String = buildString {
    text.lines().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        val last = lastOrNull()
        when {
            last == null -> Unit
            last in ".!?:;…" || line.length < 24 && line.first().isUpperCase() -> append("\n\n")
            last == '-' && line.first().isLowerCase() -> deleteAt(length - 1)
            else -> append(' ')
        }
        append(line)
    }
}
