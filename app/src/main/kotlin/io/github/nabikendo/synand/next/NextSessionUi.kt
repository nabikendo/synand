package io.github.nabikendo.synand.next

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.ui.GroupItem
import io.github.nabikendo.synand.ui.clearGlass
import kotlinx.coroutines.delay

/*
 * Controles de sessão da versão nova (ideias 7, 12, 14, 17, 29, 34, 38 e 43).
 *
 * Ficam por cima do vídeo, então usam o vidro claro do app (clearGlass): preto a 55%
 * com borda luminosa, legível sobre qualquer imagem — o vídeo não passa pelo app e
 * não dá para desfocá-lo. Estado local só de interface; toda ação chama callback.
 * Textos literais em pt-BR pelo mesmo motivo de NextScreens.kt (sem tocar em strings.xml).
 */

/** Botão redondo de vidro para cima do vídeo. */
@Composable
private fun SessionGlassButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    Box(
        modifier
            .size(52.dp)
            .then(if (active) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape) else Modifier.clearGlass())
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

/** Cápsula de vidro com texto, para selos e barras curtas sobre o vídeo. */
@Composable
private fun SessionGlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .clearGlass()
            .clip(CircleShape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) { content() }
}

// ---------------------------------------------------------------------------
// 7 — Modo cinema
// ---------------------------------------------------------------------------

/**
 * Modo cinema (7): escurece as bordas em volta do vídeo (o centro fica limpo),
 * toque mostra/esconde os controles, que somem sozinhos em 4 s.
 * Volume e brilho são do aparelho controlado: [onVolume]/[onBrightness] recebem 0–1.
 * Quem chama coloca isto por cima do vídeo e liga [onExit] para sair do modo.
 */
@Composable
fun CinemaOverlay(
    visible: Boolean,
    playing: Boolean,
    volume: Float,
    brightness: Float,
    onTogglePlay: () -> Unit,
    onVolume: (Float) -> Unit,
    onBrightness: (Float) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    if (!visible) return
    var controls by rememberSaveable { mutableStateOf(true) }
    // Controles somem sozinhos; qualquer toque traz de volta.
    LaunchedEffect(controls, playing) {
        if (controls) {
            delay(4_000)
            controls = false
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    0.55f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.88f),
                ),
            )
            .clickable(role = Role.Button) { controls = !controls }
            .semantics {
                contentDescription = if (controls) "Esconder controles do cinema" else "Mostrar controles do cinema"
            },
    ) {
        AnimatedVisibility(
            controls,
            Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                if (!title.isNullOrBlank()) {
                    SessionGlassPill(Modifier.weight(1f, fill = false)) {
                        Text(
                            title, color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                SessionGlassButton(R.drawable.ic_close, "Sair do modo cinema", onExit)
            }
        }

        AnimatedVisibility(
            controls,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterHorizontally,
            ) {
                SessionGlassButton(
                    if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                    if (playing) "Pausar" else "Continuar",
                    onTogglePlay,
                    Modifier.size(68.dp),
                    active = true,
                )
                Row(
                    Modifier.fillMaxWidth().clearGlass().clip(CircleShape)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_brightness_low), "Brilho", tint = Color.White)
                    Slider(
                        brightness.coerceIn(0f, 1f), onBrightness,
                        Modifier.weight(1f),
                    )
                    Icon(painterResource(R.drawable.ic_volume), "Volume", tint = Color.White)
                    Slider(
                        volume.coerceIn(0f, 1f), onVolume,
                        Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 12 — Intercomunicador (segurar para falar)
// ---------------------------------------------------------------------------

/**
 * Intercomunicador (12): segurar fala, soltar cala — [onTalkStart]/[onTalkEnd].
 * [talking] é a verdade de quem coordena (microfone aberto); o botão só reflete.
 * Para acessibilidade, o clique do leitor de tela alterna falar/calar.
 */
@Composable
fun IntercomButton(
    talking: Boolean,
    onTalkStart: () -> Unit,
    onTalkEnd: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var pressed by remember { mutableStateOf(false) }
    val active = talking || pressed
    Column(
        modifier,
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(76.dp)
                .scale(if (active) 1.08f else 1f)
                .then(
                    if (active) Modifier.background(MaterialTheme.colorScheme.error, CircleShape)
                    else Modifier.clearGlass(),
                )
                .clip(CircleShape)
                .alpha(if (enabled) 1f else 0.45f)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            onTalkStart()
                            try {
                                tryAwaitRelease()
                            } finally {
                                pressed = false
                                onTalkEnd()
                            }
                        },
                    )
                }
                .semantics {
                    contentDescription = if (active) "Falando. Toque para parar." else "Segure para falar"
                    onClick(label = if (active) "Parar de falar" else "Falar") {
                        if (!enabled) false
                        else {
                            if (talking) onTalkEnd() else onTalkStart()
                            true
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (active) R.drawable.ic_volume else R.drawable.ic_volume_off),
                null, tint = Color.White, modifier = Modifier.size(32.dp),
            )
        }
        SessionGlassPill {
            Text(
                when {
                    !enabled -> "Intercomunicador indisponível"
                    active -> "Falando… solte para calar"
                    else -> "Segure para falar"
                },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 14 — Macros: gravar toques e repetir
// ---------------------------------------------------------------------------

/**
 * Barra de macros (14). Gravando, mostra quantos passos já foram e pede o nome ao parar
 * ([onStopRecording] recebe o nome; vazio = quem coordena nomeia). Parado, repete
 * [macroName] de 1 a 20 vezes ([onReplay]) ou limpa ([onClear], se vier).
 */
@Composable
fun MacroBar(
    recording: Boolean,
    stepCount: Int,
    macroName: String?,
    onStartRecording: () -> Unit,
    onStopRecording: (name: String) -> Unit,
    onReplay: (repeatCount: Int) -> Unit,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    replaying: Boolean = false,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var repeats by rememberSaveable { mutableIntStateOf(1) }

    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_record), null,
                    tint = if (recording) MaterialTheme.colorScheme.error else Color.White,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            recording -> "Gravando macro"
                            macroName != null -> macroName
                            else -> "Macros"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            recording -> "$stepCount ${if (stepCount == 1) "passo gravado" else "passos gravados"} — toque no outro aparelho"
                            replaying -> "Repetindo…"
                            macroName != null -> "$stepCount ${if (stepCount == 1) "passo" else "passos"} prontos para repetir"
                            else -> "Grave uma sequência de toques e repita quando quiser"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.75f),
                    )
                }
            }

            if (recording) {
                OutlinedTextField(
                    name, { name = it.take(50) }, Modifier.fillMaxWidth(),
                    label = { Text("Nome da macro") },
                    placeholder = { Text("Abrir o banco e ver o saldo") },
                    singleLine = true,
                )
                FilledTonalButton(
                    onClick = {
                        onStopRecording(name.trim())
                        name = ""
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    enabled = stepCount > 0,
                ) {
                    Text(if (stepCount > 0) "Parar e guardar" else "Toque em algo para gravar")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = onStartRecording,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        enabled = !replaying,
                    ) { Text(if (macroName == null) "Gravar" else "Gravar outra") }

                    if (macroName != null) {
                        // Quantas vezes repetir, de 1 a 20.
                        SessionGlassButton(
                            R.drawable.ic_minus, "Repetir menos vezes",
                            { repeats = (repeats - 1).coerceAtLeast(1) },
                            enabled = repeats > 1 && !replaying,
                        )
                        Text(
                            "${repeats}×",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.width(40.dp),
                            textAlign = TextAlign.Center,
                        )
                        SessionGlassButton(
                            R.drawable.ic_plus, "Repetir mais vezes",
                            { repeats = (repeats + 1).coerceAtMost(20) },
                            enabled = repeats < 20 && !replaying,
                        )
                        FilledTonalButton(
                            onClick = { onReplay(repeats) },
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            enabled = !replaying && stepCount > 0,
                        ) { Text(if (replaying) "Repetindo…" else "Repetir") }
                    }
                }
                if (macroName != null && onClear != null) {
                    TextButton(onClick = onClear, enabled = !replaying) {
                        Text("Apagar esta macro", color = Color.White)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 17 — Temporizador da sessão
// ---------------------------------------------------------------------------

/**
 * Selo de tempo da sessão (17): conta sozinho a partir de [startedAtMs] (relógio de parede).
 * Com [limitMinutes], mostra o que falta e avisa em vermelho nos últimos 5 minutos.
 * Tocar abre as ações que existirem: [onExtend] (+15 min) e [onEnd] (encerrar).
 */
@Composable
fun SessionTimerChip(
    startedAtMs: Long,
    modifier: Modifier = Modifier,
    limitMinutes: Int? = null,
    onExtend: ((extraMinutes: Int) -> Unit)? = null,
    onEnd: (() -> Unit)? = null,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val elapsedMs = (nowMs - startedAtMs).coerceAtLeast(0)
    val remainingMs = limitMinutes?.let { it * 60_000L - elapsedMs }
    val urgent = remainingMs != null && remainingMs <= 5 * 60_000L

    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.End) {
        val toggle: (() -> Unit)? = if (onExtend != null || onEnd != null) {
            { expanded = !expanded }
        } else null
        SessionGlassPill(onClick = toggle) {
            Icon(
                painterResource(R.drawable.ic_clock), null,
                tint = if (urgent) MaterialTheme.colorScheme.error else Color.White,
                modifier = Modifier.size(18.dp),
            )
            Text(
                buildString {
                    append(sessionClock(elapsedMs))
                    if (remainingMs != null) {
                        append(
                            if (remainingMs > 0) " · faltam ${sessionClock(remainingMs)}"
                            else " · tempo esgotado",
                        )
                    }
                },
                color = if (urgent) MaterialTheme.colorScheme.error else Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        AnimatedVisibility(expanded, enter = fadeIn(), exit = fadeOut()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onExtend != null) {
                    SessionGlassPill(onClick = {
                        expanded = false
                        onExtend(15)
                    }) {
                        Text("+15 min", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (onEnd != null) {
                    SessionGlassPill(onClick = {
                        expanded = false
                        onEnd()
                    }) {
                        Text("Encerrar sessão", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

/** "1:02:03" ou "2:03", como o relógio das folhas de sessão. */
private fun sessionClock(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0) + 999) / 1000
    val hours = seconds / 3600
    return if (hours > 0) "%d:%02d:%02d".format(hours, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(seconds / 60, seconds % 60)
}

// ---------------------------------------------------------------------------
// 38 — Legendas ao vivo
// ---------------------------------------------------------------------------

/**
 * Barra de legendas (38): mostra a última frase ouvida e esmaece depois de 6 s sem
 * frase nova, sem sumir de repente. [visible] é de quem coordena; o botão de
 * mostrar/esconder só aparece com [onToggleVisible].
 */
@Composable
fun CaptionsBar(
    text: String?,
    visible: Boolean,
    modifier: Modifier = Modifier,
    speaker: String? = null,
    onToggleVisible: (() -> Unit)? = null,
) {
    // Guarda a última frase: legenda que pisca a cada pausa cansa a vista.
    var lastText by remember { mutableStateOf<String?>(null) }
    var lastSpeaker by remember { mutableStateOf<String?>(null) }
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(text, speaker) {
        if (!text.isNullOrBlank()) {
            lastText = text
            lastSpeaker = speaker
            fresh = true
            delay(6_000)
            fresh = false
        }
    }

    if (!visible) {
        if (onToggleVisible != null) {
            SessionGlassButton(
                R.drawable.ic_keyboard, "Mostrar legendas", onToggleVisible, modifier,
            )
        }
        return
    }

    Row(
        modifier.fillMaxWidth(),
        Arrangement.spacedBy(8.dp),
        Alignment.Bottom,
    ) {
        Surface(
            Modifier.weight(1f).alpha(if (fresh) 1f else 0.65f),
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.72f),
            contentColor = Color.White,
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(2.dp)) {
                if (!lastSpeaker.isNullOrBlank()) {
                    Text(
                        lastSpeaker!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                Text(
                    lastText ?: "Legendas ligadas — aguardando alguém falar…",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (onToggleVisible != null) {
            SessionGlassButton(R.drawable.ic_close, "Esconder legendas", onToggleVisible)
        }
    }
}

// ---------------------------------------------------------------------------
// 43 — Guardar os últimos 30 segundos
// ---------------------------------------------------------------------------

/**
 * Botão de clipe (43): guarda os últimos [bufferSeconds] segundos da sessão.
 * Enquanto [saving], gira e não aceita outro toque; ao terminar, confirma por 2,5 s.
 * [lastSavedLabel] (ex.: "guardado às 14:32") fica como legenda discreta.
 */
@Composable
fun ClipButton(
    saving: Boolean,
    onSaveClip: () -> Unit,
    modifier: Modifier = Modifier,
    bufferSeconds: Int = 30,
    lastSavedLabel: String? = null,
    enabled: Boolean = true,
) {
    var justSaved by remember { mutableStateOf(false) }
    var wasSaving by remember { mutableStateOf(false) }
    LaunchedEffect(saving) {
        if (saving) {
            wasSaving = true
            justSaved = false
        } else if (wasSaving) {
            wasSaving = false
            justSaved = true
            delay(2_500)
            justSaved = false
        }
    }

    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        SessionGlassPill(
            onClick = if (enabled && !saving) onSaveClip else null,
        ) {
            when {
                saving -> CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                justSaved -> Icon(
                    painterResource(R.drawable.ic_check), null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp),
                )
                else -> Icon(
                    painterResource(R.drawable.ic_record), null,
                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp),
                )
            }
            Text(
                when {
                    saving -> "Guardando clipe…"
                    justSaved -> "Clipe guardado"
                    else -> "Guardar últimos ${bufferSeconds}s"
                },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (!lastSavedLabel.isNullOrBlank() && !saving) {
            SessionGlassPill {
                Text(
                    lastSavedLabel,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 34 — Pedir ajuda
// ---------------------------------------------------------------------------

/**
 * Botão de ajuda (34): pede confirmação antes de chamar, para não disparar sem querer.
 * [waiting] mostra que o pedido já foi e está aguardando resposta.
 */
@Composable
fun HelpButton(
    onAskHelp: () -> Unit,
    modifier: Modifier = Modifier,
    waiting: Boolean = false,
    helperName: String? = null,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        SessionGlassButton(
            R.drawable.ic_help,
            if (waiting) "Ajuda pedida, aguardando" else "Pedir ajuda",
            { if (!waiting) confirming = true },
            active = waiting,
        )
        SessionGlassPill {
            Text(
                when {
                    waiting && helperName != null -> "Chamando $helperName…"
                    waiting -> "Ajuda pedida…"
                    else -> "Pedir ajuda"
                },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Pedir ajuda agora?") },
            text = {
                Text(
                    if (helperName != null) "$helperName recebe um aviso e pode entrar nesta sessão para ajudar."
                    else "Quem você escolheu para ajudar recebe um aviso e pode entrar nesta sessão.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onAskHelp()
                }) { Text("Pedir ajuda") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Agora não") } },
        )
    }
}

// ---------------------------------------------------------------------------
// 29 — Folha de comandos de voz da sessão
// ---------------------------------------------------------------------------

/**
 * Folha de voz da sessão (29): ouvir/parar, frase reconhecida e os comandos ativos
 * tocáveis (para quando falar não dá). Reusa [NextVoiceCommand] de NextScreens.kt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceCommandSheet(
    listening: Boolean,
    recognizedText: String?,
    commands: List<NextVoiceCommand>,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onPickCommand: (NextVoiceCommand) -> Unit,
    onClose: () -> Unit,
) {
    val active = commands.filter { it.enabled }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 24.dp).padding(bottom = 24.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Text("Comandos de voz", style = MaterialTheme.typography.titleLargeEmphasized)

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    Modifier.size(64.dp)
                        .clickable(role = Role.Button) { if (listening) onStopListening() else onStartListening() }
                        .semantics { contentDescription = if (listening) "Parar de ouvir" else "Começar a ouvir" },
                    shape = CircleShape,
                    color = if (listening) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (listening) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_volume), null, Modifier.size(28.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (listening) "Ouvindo… fale um comando" else "Toque no microfone e fale",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        when {
                            !recognizedText.isNullOrBlank() -> "“$recognizedText”"
                            active.isEmpty() -> "Nenhum comando ativo. Crie em Comandos de voz."
                            else -> "Ou toque num comando abaixo."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (active.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    active.forEachIndexed { index, command ->
                        GroupItem(index, active.size) {
                            Row(
                                Modifier.clickable(role = Role.Button) {
                                    onPickCommand(command)
                                    onClose()
                                }.padding(horizontal = 20.dp, vertical = 14.dp),
                                Arrangement.spacedBy(12.dp),
                                Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_volume), null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("“${command.phrase}”", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        command.actionLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(painterResource(R.drawable.ic_forward), "Executar ${command.phrase}")
                            }
                        }
                    }
                }
            }

            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) {
                Text("Fechar")
            }
        }
    }
}
