package io.github.nabikendo.synand.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** Usa as cores do papel de parede, como os apps do próprio aparelho. */
@Composable
fun SynandTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context), content = content)
}
