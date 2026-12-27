package io.github.nabikendo.synand.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp

/**
 * Desenho do outro aparelho. A tela acende quando ele está ao alcance; quem usa a imagem também escreve o
 * estado em texto. [onScreen] aparece no centro da tela desenhada.
 */
@Composable
fun DevicePicture(isTablet: Boolean, lit: Boolean, modifier: Modifier = Modifier, onScreen: @Composable BoxScope.() -> Unit = {}) =
    DevicePicture(
        if (isTablet) synand.core.DeviceKind.TABLET else synand.core.DeviceKind.PHONE,
        lit, modifier, onScreen,
    )

@Composable
fun DevicePicture(kind: synand.core.DeviceKind, lit: Boolean, modifier: Modifier = Modifier, onScreen: @Composable BoxScope.() -> Unit = {}) {
    val isTablet = kind == synand.core.DeviceKind.TABLET
    val isTv = kind == synand.core.DeviceKind.TV
    val colors = MaterialTheme.colorScheme
    val light by animateFloatAsState(if (lit) 1f else 0f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "luz")
    val scale by animateFloatAsState(if (lit) 1f else 0.94f, MaterialTheme.motionScheme.slowSpatialSpec(), label = "tamanho")
    val ratio = when { isTv -> 16f / 9f; isTablet -> 16f / 10.5f; else -> 9f / 18.5f }
    Box(
        modifier.aspectRatio(ratio, matchHeightConstraintsFirst = true)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                val corner = size.minDimension * if (isTv) 0.04f else if (isTablet) 0.09f else 0.17f
                val bezel = size.minDimension * if (isTv) 0.03f else if (isTablet) 0.045f else 0.05f
                drawRoundRect(lerp(colors.outline, colors.inverseSurface, light), cornerRadius = CornerRadius(corner))
                val screen = RoundRect(size.toRect().deflate(bezel), CornerRadius(corner - bezel))
                clipPath(Path().apply { addRoundRect(screen) }) {
                    drawRect(if (colors.isLight) colors.inverseSurface else colors.surfaceContainerLowest)
                    if (light > 0f) {
                        drawWallpaper(colors.primaryContainer, colors.primary, colors.tertiary, light)
                    }
                }
                if (isTv) {
                    val standWidth = size.width * 0.34f
                    drawRoundRect(
                        lerp(colors.outline, colors.inverseSurface, light),
                        topLeft = Offset((size.width - standWidth) / 2, size.height - size.minDimension * 0.035f),
                        size = Size(standWidth, size.minDimension * 0.035f),
                        cornerRadius = CornerRadius(size.minDimension * 0.02f),
                    )
                }
            },
        contentAlignment = Alignment.Center,
        content = onScreen,
    )
}

/** Fundo do estilo Vidro: os dois aparelhos, enormes, com as cores do papel de parede. */
fun DrawScope.drawGlassBackground(base: Color, first: Color, second: Color) {
    drawRect(base)
    val unit = size.maxDimension
    rotate(-18f, pivot = Offset(size.width, 0f)) {
        silhouette(Offset(size.width - unit * 0.42f, -unit * 0.06f), Size(unit * 0.62f, unit * 0.4f), first, second)
    }
    rotate(14f, pivot = Offset(0f, size.height)) {
        silhouette(Offset(-unit * 0.04f, size.height - unit * 0.5f), Size(unit * 0.27f, unit * 0.54f), second, first)
    }
}

private fun DrawScope.silhouette(topLeft: Offset, size: Size, from: Color, to: Color) = drawRoundRect(
    Brush.linearGradient(listOf(from, to), topLeft, topLeft + Offset(size.width, size.height)),
    topLeft, size, CornerRadius(size.minDimension * 0.16f),
)

/** Papel de parede em miniatura: um horizonte simples, que lê bem até em tamanho pequeno. */
private fun DrawScope.drawWallpaper(sky: Color, near: Color, far: Color, alpha: Float) {
    drawRect(sky, alpha = alpha)
    drawCircle(far, size.minDimension * 0.17f, Offset(size.width * 0.68f, size.height * 0.36f), alpha)
    val hill = Path().apply {
        moveTo(0f, size.height * 0.66f)
        quadraticTo(size.width * 0.32f, size.height * 0.4f, size.width * 0.62f, size.height * 0.7f)
        quadraticTo(size.width * 0.82f, size.height * 0.86f, size.width, size.height * 0.68f)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(hill, near, alpha)
}
