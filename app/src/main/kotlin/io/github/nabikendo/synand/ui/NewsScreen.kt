package io.github.nabikendo.synand.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import synand.core.NoteBlock
import synand.core.NoteSpan
import synand.core.ReleaseNotes
import synand.core.formatBytes

/** O que muda na versão nova, para ler antes de baixar. É a única tela que começa o download. */
@Composable
fun NewsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val updater = context.graph.updater
    val state by updater.updates.collectAsStateWithLifecycle()
    // Guarda a última oferta para a tela não ficar vazia enquanto sai.
    var shown by remember { mutableStateOf(state.offer) }
    LaunchedEffect(state.offer) {
        // "Mais tarde", ou o app reaberto já atualizado: não há mais o que mostrar.
        if (state.offer == null) onBack() else shown = state.offer
    }
    val offer = shown ?: return
    val blocks = remember(offer) { ReleaseNotes.parse(offer.notes, offer.version) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Page(
        stringResource(R.string.news_title, offer.version),
        subtitle = stringResource(R.string.news_subtitle, updater.installedVersion, formatBytes(offer.apkSize)),
        onBack = onBack,
        bottomBar = {
            ActionBar {
                TextButton(updater::dismiss, Modifier.height(48.dp), enabled = !state.downloading) {
                    Text(stringResource(R.string.update_later))
                }
                Button(
                    { updater.downloadAndInstall(context) },
                    ButtonDefaults.shapes(),
                    Modifier.height(48.dp),
                    enabled = !state.downloading,
                ) { Text(stringResource(R.string.update_now)) }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.downloading || state.message != null) {
                item("andamento") {
                    ContentCard { Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) { UpdateProgress(state) } }
                }
            }
            if (blocks.isEmpty()) {
                item("vazio") {
                    ContentCard { Text(stringResource(R.string.news_empty), Modifier.padding(20.dp), style = type.bodyLarge) }
                }
            }
            items(sections(blocks)) { section ->
                ContentCard {
                    Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                        section.forEach { block ->
                            when (block) {
                                is NoteBlock.Heading ->
                                    Text(block.text, Modifier.semantics { heading() }, style = type.titleLargeEmphasized)
                                is NoteBlock.Paragraph -> Text(styled(block.text), style = type.bodyLarge)
                                is NoteBlock.Item -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.padding(top = 9.dp).size(6.dp).background(colors.primary, CircleShape))
                                    Text(styled(block.text), style = type.bodyLarge)
                                }
                            }
                        }
                    }
                }
            }
            item("explicacao") {
                Text(
                    stringResource(R.string.update_explanation),
                    Modifier.padding(horizontal = 16.dp),
                    style = type.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** Cada título abre um cartão novo. */
private fun sections(blocks: List<NoteBlock>): List<List<NoteBlock>> {
    val sections = mutableListOf<MutableList<NoteBlock>>()
    for (block in blocks) {
        if (block is NoteBlock.Heading || sections.isEmpty()) sections += mutableListOf<NoteBlock>()
        sections.last() += block
    }
    return sections
}

private fun styled(spans: List<NoteSpan>) = buildAnnotatedString {
    spans.forEach { span ->
        if (span.bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) } else append(span.text)
    }
}
