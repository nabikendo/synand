package io.github.nabikendo.synand.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wexpa.liquidglass.Glass
import com.wexpa.liquidglass.LiquidGlassTheme
import com.wexpa.liquidglass.glassEffect
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R

/** Qual vidro a tela do piloto mostra. */
private enum class PilotMode { BOTH, CURRENT, LIQUID }

/**
 * Piloto da biblioteca LiquidGlass 2.0 (Apache 2.0), isolado nesta tela.
 *
 * O mesmo conteúdo aparece com o Vidro de hoje e com o LiquidGlass, lado a
 * lado ou um de cada vez. Nada aqui troca o vidro do resto do app: o
 * [LiquidGlassTheme] envolve só o painel dele, então o custo de GPU só existe
 * enquanto esta tela está aberta. A refração pede Android 13 (o minSdk já é
 * 33); abaixo disso a biblioteca desenharia uma superfície lisa.
 *
 * Só Android por enquanto: o desktop tem a própria tela (`desktop/Ui.kt`) e
 * não reusa esta, então levar o piloto para Windows/Linux seria duplicar a
 * tela e somar a biblioteca aos instaladores. Se o piloto convencer, aí sim
 * vale criar a tela compartilhada.
 */
@Composable
fun LiquidGlassPilotScreen(onBack: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(PilotMode.BOTH) }
    var moving by rememberSaveable { mutableStateOf(false) }
    var clarity by rememberSaveable { mutableFloatStateOf(0f) }
    val colors = MaterialTheme.colorScheme
    Page(stringResource(R.string.glass_pilot_title), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.glass_pilot_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                PilotMode.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = mode == option,
                        onClick = { mode = option },
                        shape = SegmentedButtonDefaults.itemShape(index, PilotMode.entries.size),
                    ) {
                        Text(
                            stringResource(
                                when (option) {
                                    PilotMode.BOTH -> R.string.glass_pilot_both
                                    PilotMode.CURRENT -> R.string.glass_pilot_current
                                    PilotMode.LIQUID -> R.string.glass_pilot_liquid
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(420.dp), Arrangement.spacedBy(12.dp)) {
                if (mode != PilotMode.LIQUID) {
                    PilotPane(
                        label = R.string.glass_pilot_current,
                        modifier = Modifier.weight(1f),
                    ) { CurrentGlassSample(moving) }
                }
                if (mode != PilotMode.CURRENT) {
                    PilotPane(
                        label = R.string.glass_pilot_liquid,
                        modifier = Modifier.weight(1f),
                    ) { LiquidGlassSample(moving, clarity) }
                }
            }
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.glass_pilot_move),
                                style = MaterialTheme.typography.titleMediumEmphasized,
                            )
                            Text(
                                stringResource(R.string.glass_pilot_move_help),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(moving, onCheckedChange = { moving = it })
                    }
                    Text(
                        stringResource(R.string.glass_pilot_clarity),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    Text(
                        stringResource(R.string.glass_pilot_clarity_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    // 0 é o vidro comum da biblioteca; 1, o transparente.
                    Slider(clarity, onValueChange = { clarity = it }, valueRange = 0f..1f)
                }
            }
        }
    }
}

/** Um lado da comparação, com o nome do vidro em cima. */
@Composable
private fun PilotPane(label: Int, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.titleSmallEmphasized,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp))) { key(label) { content() } }
    }
}

/** O Vidro de hoje, do mesmo jeito que as barras do app o usam. */
@Composable
private fun CurrentGlassSample(moving: Boolean) {
    val backdrop = rememberBackdrop()
    // Força o estilo Vidro só aqui: a comparação vale mesmo se o app estiver
    // no Expressivo. No emulador o desfoque sai preto e lento, como no resto
    // do app; o julgamento é no aparelho de verdade.
    CompositionLocalProvider(LocalStyle provides AppStyle.GLASS, LocalBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().behindGlass(backdrop)) { SampleScene(moving) }
            SampleControls(
                bar = { Modifier.glass() },
                button = { Modifier.glass() },
            )
        }
    }
}

/** O LiquidGlass da biblioteca, com o tema dela só neste painel. */
@Composable
private fun LiquidGlassSample(moving: Boolean, clarity: Float) {
    val colors = MaterialTheme.colorScheme
    LiquidGlassTheme(
        dark = !colors.isLight,
        background = colors.surfaceContainer,
        clarity = clarity,
    ) {
        Box(Modifier.fillMaxSize()) {
            SampleScene(moving)
            SampleControls(
                bar = { Modifier.glassEffect(Glass.Regular, CircleShape) },
                button = { Modifier.glassEffect(Glass.Regular.interactive(), CircleShape) },
            )
        }
    }
}

/**
 * Os mesmos controles flutuantes dos dois lados: uma cápsula no topo, o botão
 * + redondo e a barra de abas embaixo. Só o modificador do vidro muda.
 */
@Composable
private fun SampleControls(bar: @Composable () -> Modifier, button: @Composable () -> Modifier) {
    var taps by rememberSaveable { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(48.dp)
                .then(bar()).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp))
            Text(
                stringResource(R.string.search_title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding(bottom = 76.dp).size(56.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { taps++ }
                .then(button()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_plus), stringResource(R.string.glass_pilot_tap), Modifier.size(24.dp))
        }
        if (taps > 0) {
            Text(
                stringResource(R.string.glass_pilot_taps, taps),
                Modifier.align(Alignment.BottomEnd).padding(bottom = 140.dp),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(64.dp)
                .then(bar()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SampleTab(R.drawable.ic_home, R.string.connections, selected = true, Modifier.weight(1f))
            SampleTab(R.drawable.ic_apps, R.string.tab_tools, selected = false, Modifier.weight(1f))
            SampleTab(R.drawable.ic_person, R.string.profile, selected = false, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SampleTab(icon: Int, label: Int, selected: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            painterResource(icon),
            null,
            Modifier.size(22.dp),
            tint = if (selected) colors.primary else colors.onSurfaceVariant,
        )
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * O fundo igual dos dois lados: cores fortes e texto atrás dos controles,
 * para a refração ter o que entortar. Com [moving], as faixas andam devagar.
 */
@Composable
private fun SampleScene(moving: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shift = if (moving) {
        val transition = rememberInfiniteTransition(label = "fundo")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse),
            label = "faixas",
        )
        value
    } else {
        0f
    }
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(
                listOf(colors.primaryContainer, colors.tertiaryContainer, colors.secondaryContainer),
                start = Offset(0f, shift * 600f),
                end = Offset(600f, 900f - shift * 600f),
            ),
        ),
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 76.dp, bottom = 92.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            SampleDevice(R.drawable.ic_tablet, R.string.glass_pilot_device, R.string.glass_pilot_device_help)
            SampleDevice(R.drawable.ic_phone, R.string.glass_pilot_phone, R.string.glass_pilot_phone_help)
            SampleDevice(R.drawable.ic_tv, R.string.glass_pilot_tv, R.string.glass_pilot_tv_help)
        }
    }
}

@Composable
private fun SampleDevice(icon: Int, title: Int, help: Int) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceBright.copy(alpha = 0.85f)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(28.dp), tint = colors.primary)
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
            Text(
                stringResource(help),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
