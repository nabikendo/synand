package io.github.nabikendo.synand.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.statusMessage
import io.github.nabikendo.synand.tr
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.TextStyle
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

/** Este aparelho: como ele aparece para os outros, como está e quanto foi usado. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProfileScreen() {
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

    Page(
        stringResource(R.string.profile),
        action = { BarButton(R.drawable.ic_edit, R.string.device_name_change) { renaming = true } },
        maxWidth = 1000.dp,
    ) { padding ->
        val hero = @Composable {
            ContentCard {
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
        val details = @Composable {
            val numbers = listOfNotNull(
                if (own.battery >= 0) batteryNumber(own.battery, own.charging) else null,
                BigNumber(peers.size.toString(), "", stringResource(R.string.profile_devices)),
                timeNumber(usage.totalMs, stringResource(R.string.profile_in_session)),
            )
            ContentCard {
                val margin = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
                if (LocalDensity.current.fontScale > 1.3f) {
                    BigNumbers(numbers, margin)
                } else {
                    Row(margin, Arrangement.spacedBy(12.dp)) {
                        numbers.forEach { BigNumbers(listOf(it), Modifier.weight(1f)) }
                    }
                }
            }
            if (own.storageFreeMb > 0 || own.ramFreeMb > 0 || own.temperatureTenths != null) {
                ContentCard { Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) { HealthLines(own) } }
            }
            ContentCard { Week(usage.week(LocalDate.now())) }
            if (!setup.isComplete) SetupCards(setup, onlyPending = true)
        }
        BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
            if (maxWidth >= 720.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1f)) { hero() }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { details() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    hero()
                    details()
                }
            }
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
    if (ms < HOUR_MS) return BigNumber((ms / MINUTE_MS).toString(), tr(R.string.min), label)
    val hours = NumberFormat.getInstance().apply { maximumFractionDigits = if (ms < 10 * HOUR_MS) 1 else 0 }
    return BigNumber(hours.format(ms.toDouble() / HOUR_MS), tr(R.string.h), label)
}

@Composable
private fun timeText(ms: Long) = timeNumber(ms, "").let { it.value + it.unit }
