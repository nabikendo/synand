package io.github.nabikendo.synand.viewer

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R

private val PENS = listOf(
    0xFFFF3B30.toInt() to R.string.color_red,
    0xFFFFCC00.toInt() to R.string.color_yellow,
    0xFF34C759.toInt() to R.string.color_green,
    0xFF0A84FF.toInt() to R.string.color_blue,
    0xFF000000.toInt() to R.string.color_black,
    0xFFFFFFFF.toInt() to R.string.color_white,
)

/** Riscar por cima de uma imagem parada da tela remota. A sessão continua por baixo. */
@Composable
fun AnnotateScreen(picture: Bitmap, onSave: (Bitmap) -> Unit, onClose: () -> Unit) {
    val strokes = remember { mutableStateListOf<InkStroke>() }
    var drawing by remember { mutableStateOf<InkStroke?>(null) }
    var color by remember { mutableIntStateOf(PENS.first().first) }
    val currentColor by rememberUpdatedState(color)
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.safeDrawingPadding().padding(12.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                TextButton(onClose) { Text(stringResource(R.string.cancel)) }
                TextButton({ strokes.removeAt(strokes.lastIndex) }, enabled = strokes.isNotEmpty()) {
                    Text(stringResource(R.string.annotate_undo))
                }
                Button({
                    onSave(annotated(picture, strokes))
                    onClose()
                }) { Text(stringResource(R.string.save)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                Box(Modifier.aspectRatio(picture.width.toFloat() / picture.height)) {
                    Image(picture.asImageBitmap(), stringResource(R.string.screenshot), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(
                        Modifier.fillMaxSize().inkInput(
                            onBegin = { drawing = InkStroke(listOf(it), currentColor) },
                            onMove = { point -> drawing = drawing?.let { InkStroke(it.points + point, it.color) } },
                            onEnd = {
                                drawing?.let(strokes::add)
                                drawing = null
                            },
                        ),
                    ) {
                        val visible = strokes + listOfNotNull(drawing)
                        drawIntoCanvas { drawInk(it.nativeCanvas, visible, size.width, size.height) }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()).selectableGroup(),
                Arrangement.spacedBy(4.dp),
            ) {
                for ((pen, name) in PENS) {
                    val label = stringResource(name)
                    val selected = pen == color
                    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .selectable(selected, role = Role.RadioButton) { color = pen }
                            .semantics { contentDescription = label },
                        Alignment.Center,
                    ) {
                        Box(Modifier.size(34.dp).background(Color(pen), CircleShape).border(if (selected) 4.dp else 1.dp, outline, CircleShape))
                    }
                }
            }
        }
    }
}
