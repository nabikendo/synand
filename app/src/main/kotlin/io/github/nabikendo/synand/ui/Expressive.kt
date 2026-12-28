package io.github.nabikendo.synand.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import synand.core.formatBytes
import java.util.concurrent.ConcurrentHashMap

private const val PRESSED_WEIGHT = 900
private const val WEIGHT_STEP = 25

/** Uma fonte por peso, criada uma vez: montar outra a cada quadro da animação pesaria. */
private val pressedFonts = ConcurrentHashMap<Int, FontFamily>()

@OptIn(ExperimentalTextApi::class)
private fun systemFont(weight: Int) = pressedFonts.getOrPut(weight) {
    FontFamily(
        Font(
            DeviceFontFamilyName("sans-serif"), FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        ),
    )
}

/**
 * Nome de botão que engrossa enquanto é tocado. Usa a fonte do próprio aparelho; onde ela não tem pesos
 * intermediários, a troca é direta. Parado, é o texto de sempre.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LivelyLabel(@StringRes label: Int, touches: InteractionSource, style: TextStyle = LocalTextStyle.current, wrap: Boolean = false) {
    val pressed by touches.collectIsPressedAsState()
    val rest = (style.fontWeight ?: FontWeight.Medium).weight
    val weight by animateFloatAsState(
        (if (pressed) PRESSED_WEIGHT else rest).toFloat(), MaterialTheme.motionScheme.fastEffectsSpec(), label = "peso",
    )
    val step = (weight / WEIGHT_STEP).toInt().coerceIn(1, 1000 / WEIGHT_STEP) * WEIGHT_STEP
    Text(
        stringResource(label),
        style = if (step <= rest) style else style.copy(fontFamily = systemFont(step), fontWeight = FontWeight(step)),
        textAlign = TextAlign.Center,
        maxLines = if (wrap) Int.MAX_VALUE else 1,
        softWrap = wrap,
    )
}

/** Um número em destaque: "87" grande, "%" menor e embaixo o que ele é. */
class BigNumber(val value: String, val unit: String, val label: String, val alert: Boolean = false)

/** "76.3 MB" vira número e unidade. */
fun bytesNumber(bytes: Long, label: String): BigNumber {
    val text = formatBytes(bytes)
    return BigNumber(text.substringBeforeLast(' '), " " + text.substringAfterLast(' '), label)
}

/** Números lado a lado, que passam para a linha de baixo quando não cabem (letra grande, tela estreita). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BigNumbers(
    numbers: List<BigNumber>,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.headlineLargeEmphasized,
) {
    val colors = MaterialTheme.colorScheme
    FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp), Arrangement.spacedBy(12.dp)) {
        numbers.forEach { number ->
            // Lido de uma vez: "87%, Bateria".
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    buildAnnotatedString {
                        append(number.value)
                        withStyle(SpanStyle(fontSize = style.fontSize * 0.6f)) { append(number.unit) }
                    },
                    // Algarismos da mesma largura: o número muda sem sacudir o resto.
                    style = style.copy(fontFeatureSettings = "tnum"),
                    color = if (number.alert) colors.error else colors.primary,
                    maxLines = 1,
                )
                Text(number.label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun batteryNumber(level: Int, charging: Boolean) = BigNumber(
    level.toString(), "%",
    stringResource(if (charging) R.string.battery_now_charging else R.string.battery), alert = level <= 15 && !charging,
)

/** Um item de um grupo: as pontas do grupo são redondas e as emendas, quase retas. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GroupItem(index: Int, count: Int, content: @Composable () -> Unit) = Surface(
    Modifier.fillMaxWidth(),
    shape = ListItemDefaults.segmentedShapes(index, count).shape,
    color = MaterialTheme.colorScheme.card(),
    contentColor = MaterialTheme.colorScheme.onSurface,
    content = content,
)
