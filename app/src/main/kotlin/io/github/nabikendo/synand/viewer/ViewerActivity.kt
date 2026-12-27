package io.github.nabikendo.synand.viewer

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.ui.SynandTheme
import synand.core.Size

class ViewerActivity : ComponentActivity() {
    private val model: ViewerModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        if (model.state.value.peerName.isEmpty()) connect()

        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val phase = state.phase
            LaunchedEffect(phase) {
                if (phase is ViewerPhase.Showing) matchOrientation(phase.size)
                if (phase == ViewerPhase.Ended(Ending.FINISHED)) finish()
            }
            SynandTheme(dark = true) {
                ViewerScreen(state, model, onRetry = ::connect, onClose = ::finish)
            }
        }
    }

    private fun connect() {
        val bounds = windowManager.maximumWindowMetrics.bounds
        model.connect(intent.getStringExtra(EXTRA_PEER).orEmpty(), Size(bounds.width(), bounds.height()))
    }

    /** Deita ou levanta a imagem para aproveitar a tela. No tablet o Android ignora e a imagem é só centralizada. */
    private fun matchOrientation(size: Size) {
        requestedOrientation = if (size.width > size.height) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    companion object {
        private const val EXTRA_PEER = "peer"

        fun intent(context: Context, fingerprint: String): Intent =
            Intent(context, ViewerActivity::class.java).putExtra(EXTRA_PEER, fingerprint)
    }
}
