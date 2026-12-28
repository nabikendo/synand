package io.github.nabikendo.synand.host

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.ui.SynandTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Pergunta do próprio Synand, para o que o Android não pergunta: usar a câmera ou receber comandos. */
class AskActivity : ComponentActivity() {
    private val askCamera = registerForActivityResult(RequestPermission()) { answer(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val asked = graph.host.state.value as? HostController.State.AwaitingConsent
        if (asked == null) {
            finishAndRemoveTask()
            return
        }
        lifecycleScope.launch {
            // Respondida, ou o outro aparelho desistiu.
            graph.host.state.first { it !is HostController.State.AwaitingConsent }
            finishAndRemoveTask()
        }
        val camera = asked.kind == HostController.Kind.CAMERA
        whenUnlocked(onDenied = { answer(false) }) {
            setContent {
                SynandTheme {
                    AlertDialog(
                        onDismissRequest = { answer(false) },
                        icon = { Icon(painterResource(if (camera) R.drawable.ic_camera else R.drawable.ic_remote), null) },
                        title = { Text(stringResource(asked.kind.request, asked.peerName)) },
                        text = { Text(stringResource(if (camera) R.string.camera_ask_help else R.string.commands_ask_help)) },
                        confirmButton = {
                            TextButton({
                                val needed = camera && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                                if (needed) askCamera.launch(Manifest.permission.CAMERA) else answer(true)
                            }) { Text(stringResource(R.string.allow)) }
                        },
                        dismissButton = { TextButton({ answer(false) }) { Text(stringResource(R.string.file_reject)) } },
                    )
                }
            }
        }
    }

    private fun answer(allowed: Boolean) = graph.host.onAnswer(allowed)
}
