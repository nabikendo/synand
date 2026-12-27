package io.github.nabikendo.synand.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.PictureQuality
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = context.graph.preferences
    val style by preferences.style.collectAsStateWithLifecycle()
    val quality by preferences.quality.collectAsStateWithLifecycle()
    val update by context.graph.updater.updates.collectAsStateWithLifecycle()

    Page(stringResource(R.string.settings), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            Column {
                SectionTitle(R.string.appearance)
                val options = @Composable { modifier: Modifier ->
                    StyleOption(AppStyle.EXPRESSIVE, style, R.string.style_expressive, R.string.style_expressive_help, preferences::setStyle, modifier)
                    StyleOption(AppStyle.GLASS, style, R.string.style_glass, R.string.style_glass_help, preferences::setStyle, modifier)
                }
                if (LocalDensity.current.fontScale > 1.3f) {
                    // Lado a lado, letras grandes quebrariam as palavras no meio.
                    Column(Modifier.selectableGroup(), Arrangement.spacedBy(12.dp)) { options(Modifier) }
                } else {
                    Row(Modifier.height(IntrinsicSize.Min).selectableGroup(), Arrangement.spacedBy(12.dp)) {
                        options(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
            Column {
                SectionTitle(R.string.picture_quality)
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    QualityOption(PictureQuality.SHARP, quality, R.string.quality_sharp, R.string.quality_sharp_help, preferences::setQuality)
                    QualityOption(PictureQuality.LIGHT, quality, R.string.quality_light, R.string.quality_light_help, preferences::setQuality)
                }
            }
            Column {
                SectionTitle(R.string.to_be_controlled)
                SetupCards(rememberSetup(), onlyPending = false)
            }
            Column {
                SectionTitle(R.string.update_title)
                if (update.offer != null) {
                    UpdateCard(update)
                } else {
                    ContentCard {
                        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                            Text(
                                update.message ?: stringResource(R.string.update_check_help),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MainButton(
                                if (update.checking) R.string.update_checking else R.string.update_check,
                                { context.graph.updater.check(manual = true) },
                                Modifier.fillMaxWidth(),
                                enabled = !update.checking,
                            )
                        }
                    }
                }
            }
            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            Text(
                stringResource(R.string.version, version),
                Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StyleOption(
    option: AppStyle,
    current: AppStyle,
    @StringRes title: Int,
    @StringRes help: Int,
    onSelect: (AppStyle) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val selected = option == current
    val outline by animateColorAsState(
        if (selected) colors.primary else Color.Transparent, MaterialTheme.motionScheme.fastEffectsSpec(), label = "contorno",
    )
    val shape = MaterialTheme.shapes.extraLargeIncreased
    val card = colors.card(option)
    ContentCard(
        modifier.border(3.dp, outline, shape).clip(shape)
            .selectable(selected, role = Role.RadioButton) { onSelect(option) },
    ) {
        Box(
            Modifier.fillMaxWidth().padding(12.dp).height(116.dp).clip(MaterialTheme.shapes.large).drawBehind {
                if (option == AppStyle.GLASS) {
                    drawGlassBackground(colors.surfaceContainer, colors.primaryContainer, colors.tertiaryContainer)
                } else {
                    drawRect(colors.surfaceContainer)
                }
                drawSample(
                    card = card,
                    bar = if (option == AppStyle.GLASS) colors.surfaceBright.copy(alpha = 0.45f) else colors.primaryContainer,
                    rim = if (option == AppStyle.GLASS) Color.White.copy(alpha = 0.8f) else Color.Transparent,
                    accent = colors.primary,
                )
            },
        )
        Row(Modifier.padding(start = 20.dp, end = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(stringResource(help), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            RadioButton(selected, onClick = null, Modifier.padding(end = 8.dp))
        }
    }
}

/** Miniatura da tela inicial: um cartão com botão e a barra flutuante. */
private fun DrawScope.drawSample(card: Color, bar: Color, rim: Color, accent: Color) {
    val side = 14.dp.toPx()
    val width = size.width - side * 2
    drawRoundRect(card, Offset(side, side), Size(width, 56.dp.toPx()), CornerRadius(14.dp.toPx()))
    drawRoundRect(accent, Offset(side * 1.7f, 44.dp.toPx()), Size(width - side * 1.4f, 16.dp.toPx()), CornerRadius(8.dp.toPx()))
    val barTopLeft = Offset(size.width * 0.22f, size.height - 34.dp.toPx())
    val barSize = Size(size.width * 0.56f, 22.dp.toPx())
    drawRoundRect(bar, barTopLeft, barSize, CornerRadius(11.dp.toPx()))
    drawRoundRect(rim, barTopLeft, barSize, CornerRadius(11.dp.toPx()), Stroke(1.dp.toPx()))
}

@Composable
private fun QualityOption(
    option: PictureQuality,
    current: PictureQuality,
    @StringRes title: Int,
    @StringRes help: Int,
    onSelect: (PictureQuality) -> Unit,
) {
    SegmentedListItem(
        selected = option == current,
        onClick = { onSelect(option) },
        shapes = ListItemDefaults.segmentedShapes(option.ordinal, PictureQuality.entries.size),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
        trailingContent = { RadioButton(option == current, onClick = null) },
        supportingContent = { Text(stringResource(help)) },
    ) { Text(stringResource(title)) }
}
