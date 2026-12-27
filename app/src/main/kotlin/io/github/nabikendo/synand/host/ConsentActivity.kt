package io.github.nabikendo.synand.host

import android.app.KeyguardManager
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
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
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            ask()
            return
        }
        // Com a tela bloqueada o Android não deixa capturar, então pede o desbloqueio antes.
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = ask()
            override fun onDismissCancelled() = answer(RESULT_CANCELED, null)
            override fun onDismissError() = answer(RESULT_CANCELED, null)
        })
    }

    private fun ask() {
        // Tela inteira: compartilhar um app só deslocaria os toques.
        question.launch(
            getSystemService(MediaProjectionManager::class.java)
                .createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()),
        )
    }

    private fun answer(resultCode: Int, data: Intent?) {
        graph.host.onConsent(resultCode, data)
        finish()
    }
}
