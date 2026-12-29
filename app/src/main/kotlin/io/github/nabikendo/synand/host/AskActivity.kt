package io.github.nabikendo.synand.host

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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

/** Pergunta do próprio Synand, para o que o Android não pergunta: usar a câmera, receber comandos ou mais alguém assistir. */
class AskActivity : ComponentActivity() {
    private class Question(
        @DrawableRes val icon: Int,
        val title: String,
        @StringRes val help: Int,
        val camera: Boolean,
        /** Termina quando foi respondida, ou o outro aparelho desistiu. */
        val over: suspend () -> Unit,
        val answer: (Boolean) -> Unit,
    )

    private var question: Question? = null
    private val askCamera = registerForActivityResult(RequestPermission()) { question?.answer?.invoke(it) }

    private fun current(): Question? {
        val host = graph.host
        val asked = host.state.value as? HostController.State.AwaitingConsent
        if (asked != null) {
            val camera = asked.kind == HostController.Kind.CAMERA
            return Question(
                if (camera) R.drawable.ic_camera else R.drawable.ic_remote,
                getString(asked.kind.request, asked.peerName),
                if (camera) R.string.camera_ask_help else R.string.commands_ask_help,
                camera,
                over = { host.state.first { it !is HostController.State.AwaitingConsent } },
                answer = host::onAnswer,
            )
        }
        val link = host.audience.asking.value ?: return null
        return Question(
            R.drawable.ic_watch, getString(R.string.wants_to_watch, link.peer.name), R.string.watch_ask_help, camera = false,
            over = { host.audience.asking.first { it !== link } },
            // A resposta só vale para quem estava na pergunta.
            answer = { if (host.audience.asking.value === link) host.onAudienceAnswer(it) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val asked = current()
        question = asked
        if (asked == null) {
            finishAndRemoveTask()
            return
        }
        lifecycleScope.launch {
            asked.over()
            finishAndRemoveTask()
        }
        whenUnlocked(onDenied = { asked.answer(false) }) {
            setContent {
                SynandTheme {
                    AlertDialog(
                        onDismissRequest = { asked.answer(false) },
                        icon = { Icon(painterResource(asked.icon), null) },
                        title = { Text(asked.title) },
                        text = { Text(stringResource(asked.help)) },
                        confirmButton = {
                            TextButton({
                                val needed = asked.camera && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                                if (needed) askCamera.launch(Manifest.permission.CAMERA) else asked.answer(true)
                            }) { Text(stringResource(R.string.allow)) }
                        },
                        dismissButton = { TextButton({ asked.answer(false) }) { Text(stringResource(R.string.file_reject)) } },
                    )
                }
            }
        }
    }
}
