package io.github.nabikendo.synand.viewer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.ui.InboxOverlay
import io.github.nabikendo.synand.ui.LockGate
import io.github.nabikendo.synand.ui.SynandTheme
import synand.core.Size

/** Dois aparelhos ao mesmo tempo, cada um com a própria sessão. Fechar um deixa o outro na tela inteira. */
class SideBySideActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val peers = intent.getStringArrayExtra(EXTRA_PEERS)?.take(2).orEmpty()
        if (peers.size < 2) {
            finish()
            return
        }
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val models = peers.map { ViewModelProvider(this)[it, ViewerModel::class.java] }
        fun connect(index: Int) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            models[index].connect(peers[index], Size(bounds.width(), bounds.height()), watchOnly = models[index].state.value.watchOnly)
        }
        setContent {
            val locked by graph.lock.locked.collectAsStateWithLifecycle()
            LaunchedEffect(locked) {
                if (!locked) models.forEachIndexed { index, model -> if (model.state.value.peerName.isEmpty()) connect(index) }
            }
            LaunchedEffect(Unit) {
                graph.inbox.events.collect { Toast.makeText(this@SideBySideActivity, it, Toast.LENGTH_LONG).show() }
            }
            SynandTheme(dark = true) {
                LockGate {
                    val states = models.map { it.state.collectAsStateWithLifecycle().value }
                    val open = states.indices.filter { states[it].phase != ViewerPhase.Ended(Ending.FINISHED) }
                    LaunchedEffect(open.isEmpty()) { if (open.isEmpty()) finish() }
                    // Voltar encerra as duas: mandar o gesto para um dos lados seria adivinhar.
                    BackHandler { models.forEach { it.disconnect() } }
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        Panes(open) { index ->
                            ViewerScreen(
                                states[index], models[index],
                                onRetry = { connect(index) },
                                onClose = { models[index].disconnect() },
                                onScreenshot = {
                                    saveScreenshot(this@SideBySideActivity, it)
                                    models[index].saveLastImage(it)
                                },
                                compact = true,
                            )
                        }
                        Box(Modifier.align(Alignment.BottomCenter)) { InboxOverlay() }
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_PEERS = "peers"

        fun intent(context: Context, first: String, second: String): Intent =
            Intent(context, SideBySideActivity::class.java).putExtra(EXTRA_PEERS, arrayOf(first, second))
    }
}

/** Lado a lado na tela deitada, um em cima do outro na tela em pé. */
@Composable
private fun Panes(open: List<Int>, content: @Composable (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(6.dp)) {
                open.forEach { key(it) { Box(Modifier.weight(1f).fillMaxHeight()) { content(it) } } }
            }
        } else {
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(6.dp)) {
                open.forEach { key(it) { Box(Modifier.weight(1f).fillMaxWidth()) { content(it) } } }
            }
        }
    }
}
