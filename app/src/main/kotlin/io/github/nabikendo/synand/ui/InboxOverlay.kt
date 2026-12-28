package io.github.nabikendo.synand.ui

import io.github.nabikendo.synand.next.WifiQrOverlay
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.paper.print
import synand.core.formatBytes

/** Confirmação de arquivo recebido e progresso da transferência, em qualquer tela. */
@Composable
fun InboxOverlay() {
    WifiQrOverlay()
    val graph = LocalContext.current.graph
    val offer by graph.inbox.incomingOffer.collectAsStateWithLifecycle()
    val transfer by graph.inbox.transfer.collectAsStateWithLifecycle()

    val toPrint by graph.inbox.toPrint.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    LaunchedEffect(toPrint) {
        val request = toPrint ?: return@LaunchedEffect
        graph.inbox.printed()
        activity?.let { print(it, request) }
    }

    offer?.let { incoming ->
        val printing = incoming.offer.print
        AlertDialog(
            onDismissRequest = graph.inbox::rejectOffer,
            title = { Text(stringResource(if (printing) R.string.print_incoming_title else R.string.file_incoming_title, incoming.link.peer.displayName)) },
            text = {
                Text(
                    stringResource(
                        if (printing) R.string.print_incoming_body else R.string.file_incoming_body,
                        incoming.offer.name,
                        formatBytes(incoming.offer.size),
                    ),
                )
            },
            confirmButton = {
                TextButton(graph.inbox::acceptOffer) { Text(stringResource(R.string.file_accept)) }
            },
            dismissButton = {
                TextButton(graph.inbox::rejectOffer) { Text(stringResource(R.string.file_reject)) }
            },
        )
    }
    transfer?.takeIf { !it.done }?.let { current ->
        Surface(
            Modifier.padding(16.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    stringResource(
                        if (current.sending) R.string.transfer_sending else R.string.transfer_receiving,
                        current.name,
                    ),
                    style = MaterialTheme.typography.titleSmallEmphasized,
                )
                LinearWavyProgressIndicator(
                    progress = { current.progress },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}
