package io.github.nabikendo.synand.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.UpdateState
import io.github.nabikendo.synand.graph

/** Cartão de novidades na tela inicial. Só aparece quando há versão nova e o "Mais tarde" não está valendo. */
@Composable
fun UpdateCard(state: UpdateState, modifier: Modifier = Modifier) {
    val offer = state.offer ?: return
    val context = LocalContext.current
    val updater = context.graph.updater
    ContentCard(modifier) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.update_available, offer.version),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            val notes = offer.notes.lineSequence()
                .map { it.trim().removePrefix("#").trim() }
                .filter { it.isNotEmpty() && it != "Synand ${offer.version}" }
                .take(6)
                .joinToString("\n")
            if (notes.isNotEmpty()) {
                Text(notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                stringResource(R.string.update_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.downloading) {
                LinearWavyProgressIndicator(
                    progress = { state.progress ?: 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodySmall)
            }
            state.message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                TextButton(updater::dismiss, enabled = !state.downloading) {
                    Text(stringResource(R.string.update_later))
                }
                Button(
                    { updater.downloadAndInstall(context) },
                    ButtonDefaults.shapes(),
                    enabled = !state.downloading,
                ) { Text(stringResource(R.string.update_now)) }
            }
        }
    }
}
