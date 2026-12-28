package io.github.nabikendo.synand.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.WebService
import io.github.nabikendo.synand.host.WebState
import io.github.nabikendo.synand.host.wholeScreenRequest

/** Liga e desliga o acesso a esta tela por um navegador da rede. */
@Composable
fun WebScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val graph = context.graph
    val state by graph.web.state.collectAsStateWithLifecycle()
    val control by graph.web.control.collectAsStateWithLifecycle()
    val touches by ControlService.current.collectAsStateWithLifecycle()
    val consent = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) WebService.start(context, result.resultCode, data)
    }
    Page(stringResource(R.string.web_title), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.web_help), style = MaterialTheme.typography.bodyLarge)
            state?.let { Address(it) }
            ToggleItem(0, 1, R.drawable.ic_touch, R.string.web_control, R.string.web_control_help, control) { graph.web.control.value = it }
            if (control && touches == null) {
                Text(stringResource(R.string.web_control_needs), style = MaterialTheme.typography.bodyMedium)
            }
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.tertiaryContainer) {
                Text(stringResource(R.string.web_warning), Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (state == null) {
                MainButton(
                    R.string.web_start,
                    {
                        if (graph.host.isBusy) graph.inbox.events.tryEmit(resources.getString(R.string.web_busy)) else consent.launch(wholeScreenRequest(context))
                    },
                    Modifier.fillMaxWidth(),
                )
            } else {
                MainButton(R.string.stop, graph.web::stop, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Address(state: WebState) = ContentCard {
    Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(4.dp)) {
        if (state.address.isEmpty()) {
            Text(stringResource(R.string.web_no_network), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        Text(stringResource(R.string.web_address), style = MaterialTheme.typography.labelLarge)
        SelectionContainer { Text(state.address, style = MaterialTheme.typography.titleLargeEmphasized, color = MaterialTheme.colorScheme.primary) }
        Text(stringResource(R.string.web_code), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
        Text(
            state.code.chunked(3).joinToString(" "),
            style = MaterialTheme.typography.displaySmallEmphasized.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.primary,
        )
        Text(
            when {
                state.blocked -> stringResource(R.string.web_blocked)
                state.viewer != null -> stringResource(R.string.web_viewing, state.viewer)
                else -> stringResource(R.string.web_waiting)
            },
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
