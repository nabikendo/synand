package io.github.nabikendo.synand.next

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Primeira abertura em 3 telas, sem jargão (plano nível Apple/Huawei, rodada 4),
 * terminando na página de privacidade: 100% local, sem conta, sem nuvem.
 * Só aparece uma vez; [onDone] grava e fecha.
 */
@Composable
fun NextOnboarding(onDone: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    val pages = listOf(
        "Seus aparelhos, juntos" to
            "O Synand liga seu celular, tablet e TV na rede da sua casa. " +
            "Você controla um aparelho pelo outro, manda arquivos e continua de onde parou.",
        "Encostou, conectou" to
            "Pareie uma vez pelo código QR (ou encostando os aparelhos, com NFC). " +
            "Depois é um toque no cartão do aparelho — sem procurar na lista toda vez.",
        "Privacidade de verdade" to
            "Tudo fica na sua rede: sem conta, sem nuvem, sem servidor. " +
            "Nada sai de casa, e cada recurso sensível (área de transferência, localização, " +
            "câmera de acessibilidade) só liga se você ligar, neste aparelho.",
    )
    AlertDialog(
        onDismissRequest = {
            NextPrefs.putBoolean(context, "onboarding_done", true); onDone()
        },
        title = { Text(pages[page].first) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(pages[page].second, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.indices.forEach { index ->
                        Text(
                            if (index == page) "●" else "○",
                            color = if (index == page) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (page < pages.lastIndex) page++ else {
                    NextPrefs.putBoolean(context, "onboarding_done", true); onDone()
                }
            }) { Text(if (page < pages.lastIndex) "Continuar" else "Começar") }
        },
        dismissButton = {
            if (page > 0) TextButton(onClick = { page-- }) { Text("Voltar") }
            else TextButton(onClick = {
                NextPrefs.putBoolean(context, "onboarding_done", true); onDone()
            }) { Text("Pular") }
        },
        modifier = Modifier.fillMaxWidth().padding(8.dp),
    )
}
