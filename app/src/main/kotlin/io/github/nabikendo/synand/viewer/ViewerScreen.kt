package io.github.nabikendo.synand.viewer

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.nabikendo.synand.R
import synand.core.RemoteButton

@Composable
fun ViewerScreen(state: ViewerState, model: ViewerModel, onRetry: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when (val phase = state.phase) {
            is ViewerPhase.Connecting -> Waiting(stringResource(R.string.connecting_to, state.peerName), null, onClose)
            is ViewerPhase.AwaitingConsent -> Waiting(
                stringResource(R.string.confirm_on, state.peerName),
                stringResource(R.string.confirm_hint, state.peerName),
                onClose,
            )
            is ViewerPhase.Showing -> Mirror(phase, state, model)
            is ViewerPhase.Ended -> Ended(phase.ending, state.peerName, onRetry, onClose)
        }
    }
}

@Composable
private fun Mirror(phase: ViewerPhase.Showing, state: ViewerState, model: ViewerModel) {
    // O gesto de voltar vale para o aparelho espelhado; para sair existe o botão da barra.
    BackHandler { if (state.controlEnabled) model.press(RemoteButton.BACK) else model.disconnect() }
    val ratio = phase.size.width.toFloat() / phase.size.height

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val spaceAtSide = maxWidth / maxHeight > ratio
        RemoteSurface(model, Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = spaceAtSide))

        val bar = @Composable { Controls(state, model, vertical = spaceAtSide) }
        Box(Modifier.align(if (spaceAtSide) Alignment.CenterEnd else Alignment.BottomCenter).padding(8.dp)) { bar() }

        if (!state.controlEnabled) {
            Surface(
                Modifier.align(Alignment.TopCenter).padding(16.dp).widthIn(max = 480.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    stringResource(R.string.control_disabled, state.peerName),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility") // Os toques são repassados crus; não existe clique neste componente.
@Composable
private fun RemoteSurface(model: ViewerModel, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = model.decoder.attach(holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) = model.decoder.detach()
                })
                setOnTouchListener { view, event ->
                    // Recebe cada movimento na hora, em vez de esperar o próximo quadro da tela.
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) view.requestUnbufferedDispatch(event)
                    model.touch(event, view.width, view.height)
                    true
                }
            }
        },
    )
}

@Composable
private fun Controls(state: ViewerState, model: ViewerModel, vertical: Boolean) {
    var open by rememberSaveable { mutableStateOf(true) }
    val buttons = @Composable {
        if (open) {
            if (state.controlEnabled) {
                Control(R.drawable.ic_back, R.string.back) { model.press(RemoteButton.BACK) }
                Control(R.drawable.ic_home, R.string.home) { model.press(RemoteButton.HOME) }
                Control(R.drawable.ic_recents, R.string.recents) { model.press(RemoteButton.RECENTS) }
                Control(R.drawable.ic_notifications, R.string.notifications) { model.press(RemoteButton.NOTIFICATIONS) }
                Control(
                    if (state.dimmed) R.drawable.ic_brightness_low else R.drawable.ic_brightness,
                    if (state.dimmed) R.string.brightness_restore else R.string.brightness_dim,
                ) { model.toggleDim() }
            }
            Control(R.drawable.ic_close, R.string.disconnect) { model.disconnect() }
        }
        Control(
            if (open) R.drawable.ic_collapse else R.drawable.ic_more,
            if (open) R.string.hide_controls else R.string.show_controls,
        ) { open = !open }
    }
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
        // Uma cor com transparência não tem par no tema; sem isto os ícones ficam pretos.
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        if (vertical) Column { buttons() } else Row { buttons() }
    }
}

@Composable
private fun Control(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), stringResource(label)) }
}

@Composable
private fun Waiting(title: String, hint: String?, onCancel: () -> Unit) {
    Notice(title, hint) {
        CircularProgressIndicator()
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun Ended(ending: Ending, peerName: String, onRetry: () -> Unit, onClose: () -> Unit) {
    val message = when (ending) {
        Ending.FINISHED -> R.string.ended_finished
        Ending.UNREACHABLE -> R.string.ended_unreachable
        Ending.NOT_PAIRED -> R.string.ended_not_paired
        Ending.INCOMPATIBLE_VERSION -> R.string.ended_version
        Ending.CONSENT_DENIED -> R.string.ended_denied
        Ending.BUSY -> R.string.ended_busy
        Ending.CAPTURE_STOPPED -> R.string.ended_capture_stopped
        Ending.FAILED -> R.string.ended_failed
        Ending.CONNECTION_LOST -> R.string.ended_lost
    }
    Notice(stringResource(R.string.ended_title), stringResource(message, peerName)) {
        if (ending != Ending.NOT_PAIRED && ending != Ending.INCOMPATIBLE_VERSION) {
            Button(onRetry) { Text(stringResource(R.string.retry)) }
        }
        TextButton(onClose) { Text(stringResource(R.string.close)) }
    }
}

@Composable
private fun Notice(title: String, body: String?, actions: @Composable () -> Unit) {
    Column(
        Modifier.padding(32.dp).widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, textAlign = TextAlign.Center)
        if (body != null) {
            Text(body, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
        }
        actions()
    }
}
