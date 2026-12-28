package io.github.nabikendo.synand

import android.service.dreams.DreamService
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.nabikendo.synand.ui.SynandTheme
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Protetor de tela: relógio, aparelhos pareados que estão online e o que se anuncia na rede de casa. */
class ClockDream : DreamService(), SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    private var searching = false

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        moveTo(Lifecycle.State.CREATED)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        setContentView(
            ComposeView(this).apply {
                setContent { SynandTheme(dark = true) { ClockFace() } }
            }.also {
                // O Compose procura o dono do ciclo de vida a partir da raiz da janela.
                window.decorView.setViewTreeLifecycleOwner(this)
                window.decorView.setViewTreeSavedStateRegistryOwner(this)
            },
        )
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        if (moveTo(Lifecycle.State.RESUMED)) search(true)
    }

    override fun onDreamingStopped() {
        search(false)
        moveTo(Lifecycle.State.CREATED)
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        super.onDestroy()
        search(false)
        moveTo(Lifecycle.State.DESTROYED)
    }

    /** O Android pode avisar que o protetor começou ou parou depois de já o ter encerrado; aí não há o que fazer. */
    private fun moveTo(state: Lifecycle.State): Boolean {
        if (registry.currentState == Lifecycle.State.DESTROYED) return false
        registry.currentState = state
        return true
    }

    private fun search(on: Boolean) {
        if (on == searching) return
        searching = on
        if (on) {
            graph.discovery.startSearch()
            graph.home.start()
        } else {
            graph.discovery.stopSearch()
            graph.home.stop()
        }
    }
}

@Composable
fun ClockFace() {
    val context = LocalContext.current
    val graph = context.graph
    val peers by graph.peers.all.collectAsStateWithLifecycle()
    val visible by graph.discovery.visible.collectAsStateWithLifecycle()
    val home by graph.home.items.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(60_000L - now.second * 1_000L - now.nano / 1_000_000)
        }
    }
    // Muda de lugar a cada minuto: imagem parada por horas marca telas OLED.
    val step = now.minute
    val online = peers.filter { it.fingerprint in visible }
    val devices = home.map { it.name }.filter(String::isNotBlank)
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(
            Modifier.offset(x = ((step * 7) % 49 - 24).dp, y = ((step * 11) % 65 - 32).dp).padding(48.dp).widthIn(max = 640.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            Text(
                now.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", locale)),
                style = MaterialTheme.typography.displayLargeEmphasized.copy(fontSize = 112.sp, lineHeight = 120.sp, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            Text(
                now.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", locale)),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (online.isEmpty()) stringResource(R.string.dream_none) else online.joinToString("\n") { peer ->
                    if (peer.battery >= 0) "${peer.displayName}  ${peer.battery}%" else peer.displayName
                },
                Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
            )
            if (devices.isNotEmpty()) {
                Text(
                    stringResource(R.string.dream_home, devices.take(4).joinToString(", ")),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
