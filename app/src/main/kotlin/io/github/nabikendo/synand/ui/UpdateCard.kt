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

/**
 * Aviso de versão nova. Só aparece quando há uma e o "Mais tarde" não está valendo. Leva à tela de
 * novidades: baixar é decisão de lá, depois de ver o que muda.
 */
@Composable
fun UpdateCard(state: UpdateState, onNews: () -> Unit, modifier: Modifier = Modifier) {
    val offer = state.offer ?: return
    val updater = LocalContext.current.graph.updater
    ContentCard(modifier) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.update_available, offer.version),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            Text(
                stringResource(R.string.update_card_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UpdateProgress(state)
            Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                TextButton(updater::dismiss, enabled = !state.downloading) {
                    Text(stringResource(R.string.update_later))
                }
                Button(onNews, ButtonDefaults.shapes()) { Text(stringResource(R.string.update_news)) }
            }
        }
    }
}

/** Andamento do download e o que deu errado, no cartão e na tela de novidades. */
@Composable
fun UpdateProgress(state: UpdateState) {
    if (state.downloading) {
        LinearWavyProgressIndicator(progress = { state.progress ?: 0f }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodySmall)
    }
    state.message?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}
