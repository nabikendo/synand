package io.github.nabikendo.synand.viewer

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalFloatingToolbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.ui.DevicePicture
import io.github.nabikendo.synand.ui.LocalStyle
import io.github.nabikendo.synand.ui.MainButton
import io.github.nabikendo.synand.ui.clearGlass
import synand.core.RemoteButton

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ViewerScreen(state: ViewerState, model: ViewerModel, onRetry: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when (val phase = state.phase) {
            is ViewerPhase.Connecting -> Notice(
                stringResource(R.string.connecting_to, state.peerName), null,
                picture = { DevicePicture(state.peerIsTablet, lit = false, it) { LoadingIndicator() } },
            ) { CancelButton(onClose) }
            is ViewerPhase.AwaitingConsent -> Notice(
                stringResource(R.string.confirm_on, state.peerName),
                stringResource(R.string.confirm_hint, state.peerName),
                picture = {
                    DevicePicture(state.peerIsTablet, lit = true, it) {
                        // Mostra onde está o próximo passo: na tela do outro aparelho.
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface) {
                            Icon(painterResource(R.drawable.ic_touch), null, Modifier.padding(12.dp))
                        }
                    }
                },
            ) { CancelButton(onClose) }
            is ViewerPhase.Showing -> Mirror(phase, state, model)
            is ViewerPhase.Ended -> Ended(phase.ending, state, onRetry, onClose)
        }
    }
}

@Composable
private fun Mirror(phase: ViewerPhase.Showing, state: ViewerState, model: ViewerModel) {
    // O gesto de voltar vale para o aparelho espelhado; para sair existe o botão da barra.
    BackHandler { if (state.canTouch) model.press(RemoteButton.BACK) else model.disconnect() }
    val ratio = phase.size.width.toFloat() / phase.size.height

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val spaceAtSide = maxWidth / maxHeight > ratio
        RemoteSurface(model, Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = spaceAtSide))
        if (!state.controlEnabled) ControlOffNotice(state.peerName)
        Controls(state, model, vertical = spaceAtSide)
    }
}

@Composable
private fun BoxScope.ControlOffNotice(peerName: String) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) return
    Surface(
        Modifier.align(Alignment.TopCenter).padding(16.dp).widthIn(max = 480.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(Modifier.padding(start = 20.dp, top = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.control_disabled, peerName), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton({ open = false }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close)) }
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
private fun BoxScope.Controls(state: ViewerState, model: ViewerModel, vertical: Boolean) {
    var open by rememberSaveable { mutableStateOf(true) }
    var more by rememberSaveable { mutableStateOf(false) }
    val side = if (vertical) Alignment.CenterEnd else Alignment.BottomCenter

    val showMore = more && open && state.controlEnabled
    if (showMore) {
        BackHandler { more = false }
        // Enquanto o painel está aberto, tocar na imagem só fecha o painel.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { more = false } })
    }

    val buttons = @Composable {
        if (state.canTouch) {
            Control(R.drawable.ic_back, R.string.back) { model.press(RemoteButton.BACK) }
            Control(R.drawable.ic_home, R.string.home) { model.press(RemoteButton.HOME) }
            Control(R.drawable.ic_recents, R.string.recents) { model.press(RemoteButton.RECENTS) }
        } else if (state.controlEnabled) {
            Control(R.drawable.ic_touch, R.string.resume_touch) { model.setWatchOnly(false) }
        }
        if (state.controlEnabled) Control(R.drawable.ic_more, R.string.more_options) { more = !more }
        Control(R.drawable.ic_close, R.string.disconnect) { model.disconnect() }
    }
    val toggle = @Composable {
        Control(
            if (open) R.drawable.ic_collapse else R.drawable.ic_more,
            if (open) R.string.hide_controls else R.string.show_controls,
        ) { open = !open }
    }
    val glass = LocalStyle.current == AppStyle.GLASS
    val look = if (glass) Modifier.clearGlass() else Modifier
    val colors = if (glass) {
        FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = Color.Transparent, toolbarContentColor = Color.White)
    } else {
        FloatingToolbarDefaults.standardFloatingToolbarColors()
    }
    val panel = @Composable {
        val motion = MaterialTheme.motionScheme
        val origin = if (vertical) TransformOrigin(1f, 0.5f) else TransformOrigin(0.5f, 1f)
        AnimatedVisibility(
            showMore,
            enter = scaleIn(motion.defaultSpatialSpec(), 0.9f, origin) + fadeIn(motion.fastEffectsSpec()),
            exit = scaleOut(motion.fastSpatialSpec(), 0.95f, origin) + fadeOut(motion.fastEffectsSpec()),
        ) { MorePanel(state, model) { more = false } }
    }
    if (vertical) {
        Row(Modifier.align(side).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            panel()
            VerticalFloatingToolbar(open, look, colors, leadingContent = { buttons() }) { toggle() }
        }
    } else {
        Column(Modifier.align(side).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            panel()
            HorizontalFloatingToolbar(open, look, colors, leadingContent = { buttons() }) { toggle() }
        }
    }
}

/** O que se usa de vez em quando, com nome por extenso. Tem texto, então é opaco nos dois estilos. */
@Composable
private fun MorePanel(state: ViewerState, model: ViewerModel, onDone: () -> Unit) {
    Surface(
        Modifier.widthIn(max = 340.dp),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            PanelSwitch(R.drawable.ic_watch, R.string.watch_only, state.watchOnly, model::setWatchOnly, R.string.watch_only_help)
            PanelSwitch(R.drawable.ic_brightness_low, R.string.dim, state.dimmed, { model.toggleDim() })
            if (state.canTouch) PanelAction(R.drawable.ic_notifications, R.string.notifications) {
                model.press(RemoteButton.NOTIFICATIONS)
                onDone()
            }
            PanelAction(R.drawable.ic_lock, R.string.lock_and_leave, model::lockAndDisconnect)
        }
    }
}

@Composable
private fun PanelSwitch(@DrawableRes icon: Int, @StringRes label: Int, on: Boolean, onChange: (Boolean) -> Unit, @StringRes help: Int? = null) {
    ListItem(
        checked = on,
        onCheckedChange = onChange,
        leadingContent = { Icon(painterResource(icon), null) },
        trailingContent = { Switch(on, onCheckedChange = null) },
        supportingContent = help?.let { { Text(stringResource(it)) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(stringResource(label)) }
}

@Composable
private fun PanelAction(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        leadingContent = { Icon(painterResource(icon), null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(stringResource(label)) }
}

@Composable
private fun Control(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    IconButton(onClick, IconButtonDefaults.shapes()) { Icon(painterResource(icon), stringResource(label)) }
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    TextButton(onClick) { Text(stringResource(R.string.cancel)) }
}

@Composable
private fun Ended(ending: Ending, state: ViewerState, onRetry: () -> Unit, onClose: () -> Unit) {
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
    Notice(
        stringResource(R.string.ended_title), stringResource(message, state.peerName),
        picture = { DevicePicture(state.peerIsTablet, lit = false, it) },
    ) {
        if (ending != Ending.NOT_PAIRED && ending != Ending.INCOMPATIBLE_VERSION) MainButton(R.string.retry, onRetry)
        TextButton(onClose) { Text(stringResource(R.string.close)) }
    }
}

@Composable
private fun Notice(title: String, body: String?, picture: @Composable (Modifier) -> Unit, actions: @Composable () -> Unit) {
    Column(
        // Com o celular deitado ou letras grandes, rola em vez de cortar.
        Modifier.verticalScroll(rememberScrollState()).padding(32.dp).widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        picture(Modifier.padding(bottom = 8.dp).height(140.dp))
        Text(title, style = MaterialTheme.typography.headlineSmallEmphasized, color = Color.White, textAlign = TextAlign.Center)
        if (body != null) {
            Text(body, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
        }
        actions()
    }
}
