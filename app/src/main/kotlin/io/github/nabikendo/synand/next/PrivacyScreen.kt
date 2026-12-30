package io.github.nabikendo.synand.next

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.ContentCard

/** O que o app faz com cada dado, em linguagem comum. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val parts = listOf(
        tr(R.string.direto_de_um_para_o_outro) to tr(R.string.a_tela_o_som_os_toques),
        tr(R.string.so_quem_voce_pareou) to tr(R.string.um_aparelho_entra_lendo_o_codigo),
        tr(R.string.sempre_a_vista) to tr(R.string.quem_esta_sendo_visto_tem_um),
        tr(R.string.o_que_usa_a_internet) to tr(R.string.o_app_consulta_o_github_para),
        tr(R.string.ver_pelo_navegador) to tr(R.string.essa_pagina_nao_e_criptografada_porque),
        tr(R.string.camera_microfone_e_localizacao) to tr(R.string.cada_um_e_pedido_quando_voce),
        tr(R.string.o_que_fica_guardado_aqui) to tr(R.string.aparelhos_pareados_ajustes_registro_de_acess),
        tr(R.string.privacy_backup_title) to tr(R.string.privacy_backup_text),
    )
    NextPage(tr(R.string.privacy_title), tr(R.string.o_que_o_synand_ve_e), onBack) {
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
