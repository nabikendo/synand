package io.github.nabikendo.synand.next

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.ui.DeviceBackdrop
import io.github.nabikendo.synand.ui.DevicePicture
import synand.core.DeviceKind

/** Primeira abertura (56): três telas, e a última já pareia. */
@Composable
fun NextOnboarding(onShowCode: () -> Unit, onScan: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    fun finish(then: () -> Unit = {}) {
        NextPrefs.putBoolean(context, "onboarding_done", true)
        onDone()
        then()
    }
    BackHandler(page > 0) { page-- }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer), Alignment.Center) {
        AnimatedContent(
            page,
            transitionSpec = {
                val side = if (targetState > initialState) 1 else -1
                slideInHorizontally { it / 4 * side } + fadeIn() togetherWith slideOutHorizontally { -it / 4 * side } + fadeOut()
            },
            label = "apresentação",
        ) { current ->
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxSize().safeDrawingPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${current + 1} de 3", Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    if (current < 2) TextButton({ finish() }) { Text("Pular") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                    Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                        DeviceBackdrop(lit = true) {
                            when (current) {
                                0 -> Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(20.dp), Alignment.Bottom) {
                                    DevicePicture(DeviceKind.PHONE, true, Modifier.height(130.dp))
                                    DevicePicture(DeviceKind.TABLET, true, Modifier.height(110.dp))
                                }
                                else -> Icon(
                                    painterResource(if (current == 1) R.drawable.ic_lock else R.drawable.ic_qr), null,
                                    Modifier.align(Alignment.Center).size(88.dp), MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    Text(
                        when (current) {
                            0 -> "Use um aparelho pelo outro"
                            1 -> "Fica tudo em casa"
                            else -> "Junte o primeiro par"
                        },
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        when (current) {
                            0 -> "Veja a tela do celular no tablet, toque nela, mande arquivos e continue de onde parou."
                            1 -> "Os aparelhos falam direto um com o outro, com criptografia. Não há conta nem servidor, e o outro lado sempre vê quando a tela está sendo vista."
                            else -> "Instale o Synand nos dois, no mesmo Wi-Fi. Um mostra o código, o outro lê. É só uma vez."
                        },
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    if (current < 2) {
                        NextMainButton("Continuar", { page++ }, Modifier.fillMaxWidth())
                    } else {
                        NextMainButton("Mostrar meu código", { finish(onShowCode) }, Modifier.fillMaxWidth())
                        NextMainButton("Ler o código do outro", { finish(onScan) }, Modifier.fillMaxWidth())
                        TextButton({ finish() }) { Text("Fazer isso depois") }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}
