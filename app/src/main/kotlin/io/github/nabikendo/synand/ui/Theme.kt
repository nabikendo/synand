package io.github.nabikendo.synand.ui

import android.app.UiModeManager
import android.os.Build
import android.provider.Settings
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.ThemeMode
import io.github.nabikendo.synand.graph
import synand.core.LookSlot

/** Estilo que está valendo na tela. */
val LocalStyle = staticCompositionLocalOf { AppStyle.EXPRESSIVE }

/** Animações reduzidas valendo na tela (ajuste do app ou do Android). */
val LocalReduceAnimations = staticCompositionLocalOf { false }

val ColorScheme.isLight get() = surface.luminance() > 0.5f

/** Cor dos cartões. */
fun ColorScheme.card(): Color = surfaceBright

/** Com o papel de parede por horário ligado, o Synand segue o mesmo horário; sem ele, segue o Android. */
@Composable
private fun isNightNow(): Boolean {
    val look by LocalContext.current.graph.look.state.collectAsStateWithLifecycle()
    return if (look.on) look.slot == LookSlot.NIGHT else isSystemInDarkTheme()
}

/**
 * Usa as cores do papel de parede, como os apps do próprio aparelho. [dark] forçado (sessão,
 * relógio) continua escuro; sem forçar, vale a escolha da pessoa: claro, escuro, AMOLED
 * (preto puro) ou o Android com o papel de parede por horário.
 */
@Composable
fun SynandTheme(dark: Boolean? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = context.graph.preferences
    val chosen by preferences.style.collectAsStateWithLifecycle()
    val themeMode by preferences.themeMode.collectAsStateWithLifecycle()
    val textSize by preferences.textSize.collectAsStateWithLifecycle()
    val reduceChosen by preferences.reduceAnimations.collectAsStateWithLifecycle()
    val contrastChosen by preferences.highContrast.collectAsStateWithLifecycle()
    val night = isNightNow()
    val amoled = themeMode == ThemeMode.AMOLED && dark != false
    val isDark = dark ?: when (themeMode) {
        ThemeMode.SYSTEM -> night
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val highContrast = contrastChosen || rememberHighContrast()
    // Com o contraste aumentado, transparência atrapalha a leitura: fica o estilo opaco.
    // No emulador também: sem GPU de verdade, o desfoque do Vidro sai preto e leva segundos
    // por quadro. A escolha continua guardada e vale nos aparelhos de verdade.
    val style = if (highContrast || isEmulator()) AppStyle.EXPRESSIVE else chosen
    // O Android também pode pedir animações desligadas (escala zero nas opções do sistema).
    val reduceAnimations = reduceChosen || remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val base = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    val scheme = base.let { if (amoled) it.amoled() else it }
        .let { if (highContrast) it.highContrast() else it }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalStyle provides style,
        LocalReduceAnimations provides reduceAnimations,
        LocalDensity provides Density(density.density, density.fontScale * textSize.scale),
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = when {
                reduceAnimations -> MotionScheme.standard()
                style == AppStyle.EXPRESSIVE -> MotionScheme.expressive()
                // Vidro é um material calmo: as molas assentam sem passar do ponto.
                else -> MotionScheme.standard()
            },
            content = content,
        )
    }
}

/** Preto puro nos fundos: numa tela AMOLED o pixel apagado não gasta bateria. */
private fun ColorScheme.amoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color.Black,
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    surfaceBright = Color(0xFF161616),
)

/** Texto secundário e contornos no máximo, para quem precisa de contraste. */
private fun ColorScheme.highContrast(): ColorScheme = copy(
    onSurfaceVariant = onSurface,
    outline = onSurface,
    outlineVariant = onSurface.copy(alpha = 0.6f),
)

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
