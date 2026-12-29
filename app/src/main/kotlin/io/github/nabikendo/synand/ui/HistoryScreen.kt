package io.github.nabikendo.synand.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import java.text.DateFormat
import java.util.Date
import synand.core.AccessEntry
import synand.core.LinkQuality
import synand.core.Route
import synand.core.SessionReport
import synand.core.TrafficSample

/** Como foi cada sessão aberta deste aparelho, e quem acessou o quê. */
@Composable
fun HistoryScreen() {
    val log = LocalContext.current.graph.accessLog
    val reports by log.reports.collectAsStateWithLifecycle()
    val entries by log.entries.collectAsStateWithLifecycle()
    val traffic by log.traffic.collectAsStateWithLifecycle()
    Page(stringResource(R.string.history), maxWidth = 1240.dp) { padding ->
        if (reports.isEmpty() && entries.isEmpty()) {
            Text(
                stringResource(R.string.history_empty),
                Modifier.align(Alignment.Center).padding(32.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
        LazyVerticalGrid(
            GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (traffic.isNotEmpty()) item("trafego") { TrafficCard(traffic) }
            items(reports, key = { it.startedAtMs }) { report ->
                ContentCard { ReportSummary(report, Modifier.padding(20.dp)) }
            }
            if (entries.isNotEmpty()) {
                item("acessos", span = { GridItemSpan(maxLineSpan) }) { AccessList(entries.take(15), log::clear) }
            }
        }
    }
}

@Composable
private fun AccessList(entries: List<AccessEntry>, onClear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        SectionTitle(R.string.access_log)
        entries.forEachIndexed { index, entry ->
            GroupItem(index, entries.size) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(if (entry.hosting) R.string.access_hosting else R.string.access_viewing, entry.peerName) +
                            if (entry.guest) stringResource(R.string.access_guest) else "",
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
        TextButton(onClear) { Text(stringResource(R.string.access_clear)) }
    }
}

/** Quanto passou pela rede na última sessão, ao longo do tempo. */
@Composable
private fun TrafficCard(traffic: List<TrafficSample>) {
    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.session_stats), style = MaterialTheme.typography.titleMediumEmphasized)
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
    }
}

@Composable
fun ReportSummary(report: SessionReport, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(report.peerName, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val start = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(report.startedAtMs))
                Text(
                    stringResource(R.string.access_duration, start, report.durationMin) + "\n" + stringResource(report.route.label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            report.quality?.let { QualityBadge(it) }
        }
        if (report.latency.size > 1) LatencyChart(report)
        BigNumbers(
            latencyNumbers(report) + bytesNumber(report.bytes, stringResource(R.string.number_data)) +
                batteryNumbers(report.batteryUsed, report.peerBatteryUsed),
        )
    }
}

@Composable
fun latencyNumbers(report: SessionReport) = if (report.latency.isEmpty()) {
    emptyList()
} else {
    listOf(
        BigNumber(report.averageLatencyMs.toString(), tr(R.string.ms), stringResource(R.string.number_delay_average)),
        BigNumber(report.worstLatencyMs.toString(), tr(R.string.ms), stringResource(R.string.number_delay_worst)),
    )
}

@Composable
fun batteryNumbers(here: Int?, there: Int?) = listOfNotNull(
    here?.let { BigNumber(it.toString(), "%", stringResource(R.string.number_battery_here)) },
    there?.let { BigNumber(it.toString(), "%", stringResource(R.string.number_battery_there)) },
)

/** Ícone e palavra, para não depender da cor. */
@Composable
private fun QualityBadge(quality: LinkQuality) {
    val poor = quality == LinkQuality.POOR
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = if (poor) colors.errorContainer else colors.secondaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(if (poor) R.drawable.ic_close else R.drawable.ic_wifi), null, Modifier.size(16.dp))
            val label = when (quality) {
                LinkQuality.GREAT -> R.string.quality_great
                LinkQuality.GOOD -> R.string.quality_good
                LinkQuality.FAIR -> R.string.quality_fair
                LinkQuality.POOR -> R.string.quality_poor
            }
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Atraso ao longo da sessão, do começo ao fim. Tocar num ponto mostra o valor dele. */
@Composable
private fun LatencyChart(report: SessionReport) {
    val colors = MaterialTheme.colorScheme
    val values = report.latency
    val top = values.max().coerceAtLeast(50)
    var picked by remember(report.startedAtMs) { mutableStateOf<Int?>(null) }
    val description = stringResource(R.string.history_chart, report.averageLatencyMs, report.worstLatencyMs)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shown = picked
        Text(
            if (shown == null) {
                stringResource(R.string.history_ms, top)
            } else {
                val seconds = (report.endedAtMs - report.startedAtMs) / 1000 * shown / (values.size - 1)
                stringResource(R.string.history_at, values[shown], "%d:%02d".format(seconds / 60, seconds % 60))
            },
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Box(
            Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = description }
                .pointerInput(values) {
                    detectTapGestures { place ->
                        val index = (place.x / size.width * (values.size - 1) + 0.5f).toInt().coerceIn(values.indices)
                        picked = if (picked == index) null else index
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                fun point(index: Int) = Offset(
                    size.width * index / (values.size - 1),
                    size.height * (1 - values[index].toFloat() / top),
                )
                val hair = 1.dp.toPx()
                drawLine(colors.outlineVariant, Offset(0f, 0f), Offset(size.width, 0f), hair)
                drawLine(colors.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), hair)
                val line = Path().apply {
                    values.indices.forEach { index ->
                        val at = point(index)
                        if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
                    }
                }
                drawPath(line, colors.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                shown?.let {
                    val at = point(it)
                    drawLine(colors.outline, Offset(at.x, 0f), Offset(at.x, size.height), hair)
                    drawCircle(colors.surface, 7.dp.toPx(), at)
                    drawCircle(colors.primary, 5.dp.toPx(), at)
                }
            }
        }
        Text(stringResource(R.string.history_ms, 0), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

private val Route.label
    get() = when (this) {
        Route.WIFI -> R.string.route_wifi
        Route.DIRECT -> R.string.route_direct
        Route.CABLE -> R.string.route_cable
        Route.BLUETOOTH -> R.string.route_bluetooth
    }
