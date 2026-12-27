package io.github.nabikendo.synand.ui

import android.app.UiModeManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.graph

/** Estilo que está valendo na tela. */
val LocalStyle = staticCompositionLocalOf { AppStyle.EXPRESSIVE }

val ColorScheme.isLight get() = surface.luminance() > 0.5f

/** Cor dos cartões. No Vidro eles são translúcidos, mas sem desfoque: isso fica reservado aos controles. */
@Composable
fun ColorScheme.card(style: AppStyle = LocalStyle.current): Color =
    if (style == AppStyle.GLASS) surfaceBright.copy(alpha = 0.6f) else surfaceBright

/** Usa as cores do papel de parede, como os apps do próprio aparelho. */
@Composable
fun SynandTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val chosen by context.graph.preferences.style.collectAsStateWithLifecycle()
    // Com o contraste aumentado, transparência atrapalha a leitura: fica o estilo opaco.
    val style = if (rememberHighContrast()) AppStyle.EXPRESSIVE else chosen
    CompositionLocalProvider(LocalStyle provides style) {
        MaterialExpressiveTheme(
            colorScheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
            motionScheme = when (style) {
                AppStyle.EXPRESSIVE -> MotionScheme.expressive()
                // Vidro é um material calmo: as molas assentam sem passar do ponto.
                AppStyle.GLASS -> MotionScheme.standard()
            },
            content = content,
        )
    }
}

@Composable
private fun rememberHighContrast(): Boolean {
    val context = LocalContext.current
    val modes = remember { context.getSystemService(UiModeManager::class.java) }
    var contrast by remember { mutableFloatStateOf(modes.contrast) }
    DisposableEffect(modes) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        modes.addContrastChangeListener(context.mainExecutor, listener)
        onDispose { modes.removeContrastChangeListener(listener) }
    }
    return contrast >= 0.5f
}
