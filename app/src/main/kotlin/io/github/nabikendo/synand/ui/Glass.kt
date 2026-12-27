package io.github.nabikendo.synand.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** O que está atrás do vidro. Guarda o desenho do conteúdo para as barras flutuantes o mostrarem desfocado. */
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/**
 * Marca o conteúdo que o vidro deixa ver. As barras precisam ficar fora dele.
 *
 * O conteúdo é desenhado direto na tela e só depois guardado numa camada para as barras
 * desfocarem. Se a camada falhasse e fosse ela a desenhar a tela, o resultado seria uma tela
 * preta; assim, no pior caso, só o desfoque das barras fica errado.
 */
fun Modifier.behindGlass(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        drawContent()
        backdrop.layer.record { this@drawWithContent.drawContent() }
    }

/**
 * Vidro das barras e botões flutuantes: desfoca o que está atrás, entorta a imagem perto da borda como uma
 * lente e clareia o contorno. Sempre em forma de cápsula. Fica só nos controles, nunca no conteúdo.
 */
@Composable
fun Modifier.glass(shadow: Dp = 18.dp): Modifier {
    val backdrop = LocalBackdrop.current ?: return this
    val lens = rememberGraphicsLayer()
    val shader = remember { RuntimeShader(LENS) }
    var position by remember { mutableStateOf(Offset.Zero) }
    var lensSize by remember { mutableStateOf(Size.Zero) }
    val colors = MaterialTheme.colorScheme
    // O mais transparente que mantém o texto acima de 4,5:1 com um botão ou a tela apagada do desenho atrás.
    val fill = if (colors.isLight) colors.surfaceBright.copy(alpha = 0.52f) else colors.surfaceContainerHigh.copy(alpha = 0.64f)
    val rim = rimBrush(if (colors.isLight) 1f else 0.5f)
    val shade = if (colors.isLight) 0.16f else 0.4f
    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .dropShadow(CircleShape, Shadow(shadow, Color.Black, offset = DpOffset(0.dp, shadow / 4), alpha = shade))
        .drawWithContent {
            if (lensSize != size) {
                lensSize = size
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("depth", 16.dp.toPx())
                shader.setFloatUniform("bend", 36.dp.toPx())
                val blur = 7.dp.toPx()
                val soft = RenderEffect.createChainEffect(
                    RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
                    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.4f) })),
                )
                lens.renderEffect = RenderEffect
                    .createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"), soft)
                    .asComposeRenderEffect()
            }
            lens.record {
                val offset = backdrop.origin - position
                translate(offset.x, offset.y) { drawLayer(backdrop.layer) }
            }
            val capsule = Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(size.minDimension / 2))) }
            clipPath(capsule) {
                drawLayer(lens)
                drawRect(fill)
            }
            drawContent()
        }
        .border(1.dp, rim, CircleShape)
}

/**
 * Vidro para cima do vídeo. O vídeo vai direto para a tela, sem passar pelo app, para não atrasar; por isso
 * não dá para desfocá-lo. O preto a 55% garante ícones legíveis até sobre uma imagem toda branca (4,7:1).
 */
fun Modifier.clearGlass(): Modifier =
    background(Color.Black.copy(alpha = 0.55f), CircleShape).border(1.dp, rimBrush(0.5f), CircleShape)

/** Luz que bate de cima, à esquerda, e escapa do outro lado. */
private fun rimBrush(strength: Float): Brush = Brush.linearGradient(
    0f to Color.White.copy(alpha = strength),
    0.45f to Color.White.copy(alpha = 0.15f * strength),
    1f to Color.White.copy(alpha = 0.65f * strength),
)

/** Perto da borda, cada ponto mostra o que está mais para dentro, como na beirada de uma lente. */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float depth;
uniform float bend;

half4 main(float2 p) {
    float radius = min(size.x, size.y) * 0.5;
    float2 c = p - size * 0.5;
    float2 outward = max(abs(c) - (size * 0.5 - radius), 0.0);
    float reach = length(outward);
    if (reach <= 0.0) return content.eval(p);
    float edge = clamp(1.0 - (radius - reach) / depth, 0.0, 1.0);
    float curve = 1.0 - sqrt(1.0 - edge * edge);
    return content.eval(p - outward / reach * sign(c) * curve * bend);
}
"""
