package io.github.nabikendo.synand.ui

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.LookState
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.launch
import synand.core.LookSchedule
import synand.core.LookSlot
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Papel de parede do dia e da noite, e o envio dele aos outros aparelhos. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LookScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val graph = LocalContext.current.graph
    val state by graph.look.state.collectAsStateWithLifecycle()
    val receive by graph.preferences.lookSync.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    val ready = remember(state.version) { graph.look.isReady }
    Page(stringResource(R.string.look_title), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.look_help), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SlotCard(LookSlot.DAY, state, Modifier.weight(1f))
                SlotCard(LookSlot.NIGHT, state, Modifier.weight(1f))
            }
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                ToggleItem(0, 2, R.drawable.ic_clock, R.string.look_on, R.string.look_on_help, state.on) {
                    if (ready) graph.look.setOn(it) else graph.inbox.events.tryEmit(resources.getString(R.string.look_help))
                }
                ToggleItem(1, 2, R.drawable.ic_swap, R.string.look_sync, R.string.look_sync_help, receive, graph.preferences::setLookSync)
            }
            MainButton(
                if (sending) R.string.look_sending else R.string.look_send,
                {
                    sending = true
                    scope.launch {
                        val count = graph.sendLook()
                        sending = false
                        graph.inbox.events.tryEmit(
                            if (count == 0) resources.getString(R.string.look_sent_none) else resources.getQuantityString(R.plurals.look_sent, count, count),
                        )
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = ready && !sending,
            )
        }
    }
}

@Composable
private fun SlotCard(slot: LookSlot, state: LookState, modifier: Modifier) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                if (!graph.look.setImage(slot, uri)) graph.inbox.events.tryEmit(resources.getString(R.string.look_bad_image))
            }
        }
    }
    val picture = remember(state.version) { graph.look.file(slot).takeIf { it.exists() }?.let { decodeDownsampled(it) }?.asImageBitmap() }
    val start = if (slot == LookSlot.DAY) state.schedule.dayStart else state.schedule.nightStart
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    val time = LocalTime.of(start / 60, start % 60).format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
    val name = stringResource(if (slot == LookSlot.DAY) R.string.look_day else R.string.look_night)
    ContentCard(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            if (picture != null) {
                Image(picture, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(painterResource(if (slot == LookSlot.DAY) R.drawable.ic_photo else R.drawable.ic_moon), null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(name, style = MaterialTheme.typography.titleMediumEmphasized)
            TextButton({
                TimePickerDialog(context, { _, hour, minute ->
                    val chosen = hour * 60 + minute
                    val schedule = if (slot == LookSlot.DAY) {
                        LookSchedule.of(chosen, state.schedule.nightStart)
                    } else {
                        LookSchedule.of(state.schedule.dayStart, chosen)
                    }
                    if (schedule != null) graph.look.setSchedule(schedule) else graph.inbox.events.tryEmit(resources.getString(R.string.look_same_time))
                }, start / 60, start % 60, DateFormat.is24HourFormat(context)).show()
            }) { Text(stringResource(R.string.look_from, time)) }
            FilledTonalButton({ pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, ButtonDefaults.shapes(), Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.look_choose))
            }
        }
    }
}
