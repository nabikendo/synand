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
import io.github.nabikendo.synand.tr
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
                    Text(tr(R.string.de_3, current + 1), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    if (current < 2) TextButton({ finish() }) { Text(tr(R.string.pular)) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                    Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                        DeviceBackdrop(lit = true, whole = true) {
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
                            0 -> tr(R.string.use_um_aparelho_pelo_outro)
                            1 -> tr(R.string.fica_tudo_em_casa)
                            else -> tr(R.string.junte_o_primeiro_par)
                        },
                        Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        when (current) {
                            0 -> tr(R.string.veja_a_tela_do_celular_no)
                            1 -> tr(R.string.os_aparelhos_falam_direto_um_com)
                            else -> tr(R.string.instale_o_synand_nos_dois_no)
                        },
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    if (current < 2) {
                        NextMainButton(tr(R.string.continuar), { page++ }, Modifier.fillMaxWidth())
                    } else {
                        NextMainButton(tr(R.string.mostrar_meu_codigo), { finish(onShowCode) }, Modifier.fillMaxWidth())
                        NextMainButton(tr(R.string.ler_o_codigo_do_outro), { finish(onScan) }, Modifier.fillMaxWidth())
                        TextButton({ finish() }) { Text(tr(R.string.fazer_isso_depois)) }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}
