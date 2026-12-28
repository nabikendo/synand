package io.github.nabikendo.synand.host

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.lifecycle.lifecycleScope
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Tela transparente que só existe para mostrar a pergunta do Android e devolver a resposta. */
class ConsentActivity : ComponentActivity() {
    private val question = registerForActivityResult(StartActivityForResult()) { answer(it.resultCode, it.data) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            // O outro aparelho desistiu ou caiu: tira a pergunta da tela.
            graph.host.state.first { it !is HostController.State.AwaitingConsent }
            finishAndRemoveTask()
        }
        if (savedInstanceState != null) return
        // Com a tela bloqueada o Android não deixa capturar.
        whenUnlocked(onDenied = { answer(RESULT_CANCELED, null) }, onUnlocked = ::ask)
    }

    private fun ask() {
        // Tela inteira, a não ser que o outro aparelho só vá ver: compartilhar um app deslocaria os toques.
        val asked = graph.host.state.value as? HostController.State.AwaitingConsent
        question.launch(if (asked?.kind == HostController.Kind.ONE_APP) oneAppRequest(this) else wholeScreenRequest(this))
    }

    private fun answer(resultCode: Int, data: Intent?) {
        graph.host.onConsent(resultCode, data)
        finish()
    }
}
