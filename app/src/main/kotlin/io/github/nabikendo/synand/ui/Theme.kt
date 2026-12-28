package io.github.nabikendo.synand.ui

import android.app.UiModeManager
import android.os.Build
import androidx.annotation.RequiresApi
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
import synand.core.LookSlot

/** Estilo que está valendo na tela. */
val LocalStyle = staticCompositionLocalOf { AppStyle.EXPRESSIVE }

val ColorScheme.isLight get() = surface.luminance() > 0.5f

/** Cor dos cartões. */
fun ColorScheme.card(): Color = surfaceBright

/** Com o papel de parede por horário ligado, o Synand segue o mesmo horário; sem ele, segue o Android. */
@Composable
private fun isNightNow(): Boolean {
    val look by LocalContext.current.graph.look.state.collectAsStateWithLifecycle()
    return if (look.on) look.slot == LookSlot.NIGHT else isSystemInDarkTheme()
}

/** Usa as cores do papel de parede, como os apps do próprio aparelho. */
@Composable
fun SynandTheme(dark: Boolean = isNightNow(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val chosen by context.graph.preferences.style.collectAsStateWithLifecycle()
    // Com o contraste aumentado, transparência atrapalha a leitura: fica o estilo opaco.
    // No emulador também: sem GPU de verdade, o desfoque do Vidro sai preto e leva segundos
    // por quadro. A escolha continua guardada e vale nos aparelhos de verdade.
    val style = if (rememberHighContrast() || isEmulator()) AppStyle.EXPRESSIVE else chosen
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

private fun isEmulator(): Boolean =
    Build.FINGERPRINT.startsWith("generic") ||
        Build.FINGERPRINT.startsWith("unknown") ||
        Build.MODEL.contains("google_sdk") ||
        Build.MODEL.contains("Emulator") ||
        Build.MODEL.contains("Android SDK built for") ||
        Build.MANUFACTURER.contains("Genymotion") ||
        (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic")) ||
        Build.PRODUCT in setOf(
            "google_sdk", "sdk", "sdk_x86", "sdk_gphone64_arm64", "sdk_gphone64_x86_64",
            "vbox86p", "emulator", "simulator",
        ) ||
        Build.HARDWARE in setOf("goldfish", "ranchu")

/** O ajuste de contraste só existe do Android 14 em diante. */
@Composable
private fun rememberHighContrast(): Boolean = if (Build.VERSION.SDK_INT >= 34) rememberSystemContrast() >= 0.5f else false

@RequiresApi(34)
@Composable
private fun rememberSystemContrast(): Float {
    val context = LocalContext.current
    val modes = remember { context.getSystemService(UiModeManager::class.java) }
    var contrast by remember { mutableFloatStateOf(modes.contrast) }
    DisposableEffect(modes) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        modes.addContrastChangeListener(context.mainExecutor, listener)
        onDispose { modes.removeContrastChangeListener(listener) }
    }
    return contrast
}
