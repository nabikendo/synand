package io.github.nabikendo.synand.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.statusMessage
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.TextStyle

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

/** Este aparelho: como ele aparece para os outros, como está e quanto foi usado. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProfileScreen(onShowCode: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val chosenName by graph.preferences.deviceName.collectAsStateWithLifecycle()
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val usage by graph.accessLog.usage.collectAsStateWithLifecycle()
    val setup = rememberSetup()
    var own by remember { mutableStateOf(statusMessage(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(MINUTE_MS)
            own = statusMessage(context)
        }
    }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val frost = rememberFrost()

    Page(
        stringResource(R.string.profile),
        onBack = onBack,
        action = { BarButton(R.drawable.ic_edit, R.string.device_name_change) { renaming = true } },
        bottomBar = {
            ActionBar {
                TextButton(onShowCode, Modifier.height(48.dp).padding(horizontal = 12.dp)) {
                    Icon(painterResource(R.drawable.ic_qr), null)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.show_code), style = type.titleMediumEmphasized)
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("aparelho") {
                ContentCard(Modifier.frosted(frost)) {
                    Box(Modifier.fillMaxWidth().padding(top = 20.dp), Alignment.Center) {
                        Box(
                            Modifier.size(172.dp).background(colors.tertiaryContainer, MaterialShapes.Cookie9Sided.toShape()),
                            Alignment.Center,
                        ) { DevicePicture(graph.kind, lit = true, Modifier.height(if (graph.isTablet) 92.dp else 124.dp)) }
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            chosenName.ifEmpty { graph.androidName() },
                            Modifier.semantics { heading() },
                            style = type.headlineMediumEmphasized, textAlign = TextAlign.Center,
                        )
                        Text(
                            stringResource(if (setup.isComplete) R.string.profile_ready else R.string.profile_not_ready),
                            Modifier.padding(top = 4.dp),
                            style = type.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            item("numeros") {
                val numbers = listOfNotNull(
                    if (own.battery >= 0) batteryNumber(own.battery, own.charging) else null,
                    BigNumber(peers.size.toString(), "", stringResource(R.string.profile_devices)),
                    timeNumber(usage.totalMs, stringResource(R.string.profile_in_session)),
                )
                ContentCard(Modifier.frosted(frost)) {
                    val margin = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
                    if (LocalDensity.current.fontScale > 1.3f) {
                        BigNumbers(numbers, margin)
                    } else {
                        Row(margin, Arrangement.spacedBy(12.dp)) {
                            numbers.forEach { BigNumbers(listOf(it), Modifier.weight(1f)) }
                        }
                    }
                }
            }
            item("semana") { ContentCard(Modifier.frosted(frost)) { Week(usage.week(LocalDate.now())) } }
            if (!setup.isComplete) item("preparo") { SetupCards(setup, onlyPending = true) }
        }
    }

    if (renaming) RenameDialog(chosenName, graph.androidName(), graph.preferences::setDeviceName) { renaming = false }
}

@Composable
private fun RenameDialog(current: String, androidName: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(current.ifEmpty { androidName }) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.device_name)) },
        text = {
            OutlinedTextField(
                name, { name = it.take(48) },
                label = { Text(stringResource(R.string.device_name)) },
                supportingText = { Text(stringResource(R.string.device_name_help, androidName)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton({
                // Igual ao do Android não é escolha: continua acompanhando o de lá.
                onSave(name.trim().takeIf { it != androidName }.orEmpty())
                onClose()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Uma barra por dia, terminando hoje. Só o dia de maior uso leva cor forte e o valor escrito. */
@Composable
private fun Week(days: List<Pair<LocalDate, Long>>) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val top = days.maxOf { it.second }
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(stringResource(R.string.profile_week), Modifier.semantics { heading() }, style = type.titleMediumEmphasized)
        if (top < MINUTE_MS) {
            Text(
                stringResource(R.string.profile_week_empty), Modifier.padding(top = 8.dp),
                style = type.bodyMedium, color = colors.onSurfaceVariant,
            )
            return@Column
        }
        val best = days.indexOfLast { it.second == top }
        val locale = LocalConfiguration.current.locales[0]
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
            days.forEachIndexed { index, (day, ms) ->
                val spoken = day.dayOfWeek.getDisplayName(TextStyle.FULL, locale) + ": " + timeText(ms)
                Column(
                    Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (index == best) {
                        Text(timeText(ms), style = type.labelMedium, color = colors.onSurface, maxLines = 1, softWrap = false)
                    }
                    Box(
                        Modifier.width(30.dp).height((80f * ms / top).dp.coerceAtLeast(6.dp))
                            .background(if (index == best) colors.primary else colors.primaryContainer, CircleShape),
                    )
                    Text(
                        day.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
                        style = type.bodySmall, color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Minutos até uma hora, depois horas; com uma casa enquanto são poucas. */
@Composable
private fun timeNumber(ms: Long, label: String): BigNumber {
    if (ms < HOUR_MS) return BigNumber((ms / MINUTE_MS).toString(), " min", label)
    val hours = NumberFormat.getInstance().apply { maximumFractionDigits = if (ms < 10 * HOUR_MS) 1 else 0 }
    return BigNumber(hours.format(ms.toDouble() / HOUR_MS), " h", label)
}

@Composable
private fun timeText(ms: Long) = timeNumber(ms, "").let { it.value + it.unit }

/** O fundo da tela, já desfocado. É feito uma vez e cada cartão mostra o pedaço que tem atrás: rolar não refaz o desfoque. */
private class Frost(val layer: GraphicsLayer) {
    var drawnFor: Any? = null
}

@Composable
private fun rememberFrost(): Frost {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Frost(layer) }
}

/** Cartão fosco no estilo Vidro. No Expressivo, o cartão continua opaco. */
@Composable
private fun Modifier.frosted(frost: Frost): Modifier {
    if (LocalStyle.current != AppStyle.GLASS) return this
    val colors = MaterialTheme.colorScheme
    val window = LocalWindowInfo.current.containerSize
    var position by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { position = it.positionInRoot() }
        .clip(MaterialTheme.shapes.extraLargeIncreased)
        .drawBehind {
            val key = listOf(window, density, colors.surfaceContainer, colors.primaryContainer, colors.tertiaryContainer)
            if (frost.drawnFor != key) {
                val blur = 28.dp.toPx()
                frost.layer.renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
                frost.layer.record(size = window) {
                    drawGlassBackground(colors.surfaceContainer, colors.primaryContainer, colors.tertiaryContainer)
                }
                frost.drawnFor = key
            }
            translate(-position.x, -position.y) { drawLayer(frost.layer) }
        }
}
