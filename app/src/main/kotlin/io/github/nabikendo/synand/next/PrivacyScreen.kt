package io.github.nabikendo.synand.next

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.ui.ContentCard

/** O que o app faz com cada dado, em linguagem comum. Precisa acompanhar docs/PRIVACIDADE.md. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val parts = listOf(
        "Direto de um para o outro" to "A tela, o som, os toques e os arquivos vão de um aparelho ao outro, criptografados, sem passar por servidor nosso. Não há conta, anúncio nem estatística de uso.",
        "Só quem você pareou" to "Um aparelho entra lendo o código na sua mão. Remova-o na tela inicial e ele perde o acesso na hora.",
        "Sempre à vista" to "Quem está sendo visto tem um aviso o tempo todo e pode encerrar com um toque. O registro de acessos fica no Histórico.",
        "O que usa a internet" to "O app consulta o GitHub para saber se há versão nova. O reconhecimento de voz é o do Android e pode mandar a fala ao serviço dele, como no teclado.",
        "Ver pelo navegador" to "Essa página não é criptografada, porque um navegador não aceita o certificado do app. Use só numa rede de confiança.",
        "Câmera, microfone e localização" to "Cada um é pedido quando você liga o recurso que precisa dele. A imagem da câmera usada nos gestos do rosto não é guardada nem enviada.",
        "O que fica guardado aqui" to "Aparelhos pareados, ajustes, registro de acessos, macros e comandos de voz. Uma macro guarda também os textos digitados. Desinstalar apaga tudo isso; os arquivos da gaveta ficam em Downloads.",
    )
    NextPage("Privacidade", "O que o Synand vê e para onde vai", onBack) {
        parts.forEach { (title, text) ->
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
