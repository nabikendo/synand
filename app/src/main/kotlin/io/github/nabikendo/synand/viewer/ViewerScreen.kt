package io.github.nabikendo.synand.viewer

import android.Manifest
import android.graphics.Bitmap
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import android.view.MotionEvent
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.next.CaptionsBar
import io.github.nabikendo.synand.next.CinemaOverlay
import io.github.nabikendo.synand.next.ImageClipboard
import io.github.nabikendo.synand.next.MacroChip
import io.github.nabikendo.synand.next.MacroNameDialog
import io.github.nabikendo.synand.next.TalkButton
import io.github.nabikendo.synand.next.hasPermission
import io.github.nabikendo.synand.next.title
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.BigNumbers
import io.github.nabikendo.synand.ui.batteryNumbers
import io.github.nabikendo.synand.ui.bytesNumber
import io.github.nabikendo.synand.ui.DevicePicture
import io.github.nabikendo.synand.ui.LocalStyle
import io.github.nabikendo.synand.ui.MainButton
import io.github.nabikendo.synand.ui.clearGlass
import io.github.nabikendo.synand.ui.fileDrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import synand.core.CameraAction
import synand.core.Caps
import synand.core.Message
import synand.core.NotificationSharing
import synand.core.PointerAction
import synand.core.RemoteButton
import synand.core.Route
import synand.core.SessionAction
import synand.core.TextAction
import synand.core.ThreeFinger
import synand.core.ThreeFingerGesture
import synand.core.TouchAction
import synand.core.TouchpadCursor
import synand.core.TvKey
import synand.core.Zoom
import synand.core.SessionProfile
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ViewerScreen(
    state: ViewerState,
    model: ViewerModel,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onScreenshot: (Bitmap) -> Unit = {},
    onRecordToggle: () -> Unit = {},
    onPip: () -> Unit = {},
    inPip: Boolean = false,
    /** Um de dois aparelhos na mesma tela: sem gravar, sem janela flutuante e sem capturar o gesto de voltar. */
    compact: Boolean = false,
) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when (val phase = state.phase) {
            is ViewerPhase.Connecting -> Notice(
                stringResource(R.string.connecting_to, state.peerName), null,
                picture = { DevicePicture(state.peerKind, lit = false, it) { LoadingIndicator() } },
            ) { CancelButton(onClose) }
            is ViewerPhase.AwaitingConsent -> Notice(
                stringResource(R.string.confirm_on, state.peerName),
                if (state.mode == ViewerMode.CAMERA || state.mode == ViewerMode.COMMANDS) {
                    stringResource(R.string.confirm_there, state.peerName)
                } else {
                    stringResource(R.string.confirm_hint, state.peerName)
                },
                picture = {
                    DevicePicture(state.peerKind, lit = true, it) {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface) {
                            Icon(painterResource(R.drawable.ic_touch), null, Modifier.padding(12.dp))
                        }
                    }
                },
            ) { CancelButton(onClose) }
            is ViewerPhase.Showing -> Mirror(phase, state, model, onScreenshot, onRecordToggle, onPip, inPip, compact)
            is ViewerPhase.Listening -> Listening(state, model)
            is ViewerPhase.Commanding -> CommandsScreen(state, model)
            is ViewerPhase.Ended -> Ended(phase.ending, state, onRetry, onClose) {
                model.setMode(ViewerMode.COMMANDS)
                onRetry()
            }
        }
    }
}

@Composable
private fun Mirror(
    phase: ViewerPhase.Showing,
    state: ViewerState,
    model: ViewerModel,
    onScreenshot: (Bitmap) -> Unit,
    onRecordToggle: () -> Unit,
    onPip: () -> Unit,
    inPip: Boolean,
    compact: Boolean,
) {
    BackHandler(enabled = !compact) { if (state.canTouch) model.press(RemoteButton.BACK) else model.disconnect() }
    val ratio = phase.size.width.toFloat() / phase.size.height
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    val tools = remember { SessionTools() }
    val context = LocalContext.current
    val multiWindow = LocalActivity.current?.isInMultiWindowMode == true
    tools.capture = { textureView?.bitmap }
    tools.saveScreenshot = onScreenshot
    tools.toggleRecording = onRecordToggle

    // Última imagem para o cartão do aparelho, de tempos em tempos e ao sair.
    LaunchedEffect(phase) {
        while (true) {
            delay(20_000)
            textureView?.bitmap?.let(model::saveLastImage)
        }
    }
    DisposableEffect(Unit) {
        onDispose { textureView?.bitmap?.let(model::saveLastImage) }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val spaceAtSide = maxWidth / maxHeight > ratio
        val fill = if (tools.cinema && tools.cinemaFill) (maxWidth / maxHeight / ratio).let { maxOf(it, 1 / it) } else 1f
        RemoteSurface(
            model, state, tools,
            Modifier.scale(fill).aspectRatio(ratio, matchHeightConstraintsFirst = spaceAtSide).fileDrop(!state.guest) { uris ->
                model.currentLink()?.let { link -> context.graph.inbox.sendFiles(link, uris) }
            },
        ) { textureView = it }
        LaunchedEffect(tools.clip, state.recording) {
            if (!tools.clip || !state.recording) return@LaunchedEffect
            delay(30_000)
            tools.clip = false
            RecordingService.stop()
        }
        LaunchedEffect(state.reconnecting) {
            if (state.reconnecting) {
                tools.captions = false
                tools.talking = false
            }
        }
        FaceControl(state, model, tools)
        if (tools.captions && state.caption.isNotBlank()) {
            CaptionsBar(state.caption, Modifier.align(Alignment.BottomCenter).padding(bottom = if (inPip) 4.dp else 96.dp))
        }
        if (state.reconnecting) ReconnectingChip()
        if (!inPip && tools.cinema) {
            CinemaOverlay(state, model, tools)
        } else if (!inPip) {
            StatusChip(state)
            if (state.spectatorOf != null) {
                WatchingNotice(stringResource(R.string.spectator_notice, state.spectatorOf), MaterialTheme.colorScheme.secondaryContainer)
            } else if (!state.controlEnabled && !state.reconnecting && !state.guest && !state.mode.pictureOnly) {
                WatchingNotice(stringResource(R.string.control_disabled, state.peerName), MaterialTheme.colorScheme.errorContainer)
            }
            if (state.guest && state.spectatorOf == null) GuestNotice()
            if (state.mode.pictureOnly) {
                PictureControls(state, model, tools)
            } else {
                Controls(state, model, tools, vertical = spaceAtSide, screenWidth = maxWidth, onPip = onPip, compact = compact)
            }
            if (compact || multiWindow) DragHandle { tools.capture() }
            if (tools.talking) TalkButton(model, tools)
            MacroChip(state, model, tools)
            tools.macroDraft?.let { steps -> MacroNameDialog(steps) { tools.macroDraft = null } }
            if (state.mode == ViewerMode.REMOTE) RemotePad(state, model)
            SessionSheets(state, model, tools)
        }
    }
}

/** O rosto na frente deste aparelho comanda o outro (148). A imagem da câmera não sai daqui. */
@Composable
private fun FaceControl(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    if (!tools.face || !state.canTouch) return
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val voice = context.graph.nextVoice
        val on = voice.setFaceControl(true) { gesture ->
            gesture.key?.let(model::tvKey) ?: gesture.button?.let(model::press)
        }
        if (!on) tools.face = false
        onDispose { voice.setFaceControl(false) }
    }
}

/** A imagem parou porque a conexão caiu: sem isto, pareceria que o outro aparelho travou. */
@Composable
private fun BoxScope.ReconnectingChip() {
    Surface(Modifier.align(Alignment.Center), shape = CircleShape, color = Color.Black.copy(alpha = 0.7f), contentColor = Color.White) {
        Text(stringResource(R.string.reconnecting), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun BoxScope.StatusChip(state: ViewerState) {
    val parts = buildList {
        if (state.latencyMs >= 0) add(stringResource(R.string.latency_label, state.latencyMs))
        when (state.route) {
            Route.CABLE -> add(stringResource(R.string.route_cable))
            Route.DIRECT -> add(stringResource(R.string.route_direct))
            Route.BLUETOOTH -> add(stringResource(R.string.route_bluetooth))
            Route.WIFI -> Unit
        }
        state.profile?.let { add(it.title) }
        if (state.saving) add(stringResource(R.string.eco_on))
        if (state.fps > 0) add(stringResource(R.string.fps_label, state.fps))
        if (state.battery >= 0) add(stringResource(R.string.battery_level, state.battery))
        if (state.recording) add(stringResource(R.string.recording_now))
        if (state.audience.isNotEmpty()) add(stringResource(R.string.audience_count, state.audience.size))
    }
    if (parts.isEmpty()) return
    Surface(
        Modifier.align(Alignment.TopStart).padding(12.dp),
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (state.recording) {
                Box(Modifier.size(9.dp).background(Color(0xFFFF3B30), CircleShape))
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun BoxScope.GuestNotice() {
    Surface(
        Modifier.align(Alignment.TopCenter).padding(16.dp).widthIn(max = 480.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            stringResource(R.string.guest_active),
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun BoxScope.WatchingNotice(text: String, color: Color) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) return
    Surface(
        Modifier.align(Alignment.TopCenter).padding(16.dp).widthIn(max = 480.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = color,
    ) {
        Row(Modifier.padding(start = 20.dp, top = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton({ open = false }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close)) }
        }
    }
}

/**
 * Imagem remota com zoom local, touchpad, ponteiro e gestos de três dedos.
 * No modo normal os toques vão crus para o outro aparelho, já corrigidos pelo zoom.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RemoteSurface(
    model: ViewerModel,
    state: ViewerState,
    tools: SessionTools,
    modifier: Modifier,
    onTexture: (TextureView) -> Unit,
) {
    var zoom by remember { mutableStateOf(Zoom()) }
    val zoomMode = tools.zoom
    val pointerMode = tools.pointer
    val helpMode = tools.help && state.canTouch
    val scope = rememberCoroutineScope()
    val cursor = remember { TouchpadCursor() }
    var touchpadLast by remember { mutableStateOf(Offset.Zero) }
    var touchpadMoved by remember { mutableStateOf(false) }
    var touchpadPressed by remember { mutableStateOf(false) }
    var touchpadDownAt by remember { mutableStateOf(0L) }
    var touchpadScroll by remember { mutableStateOf(0f) }
    val touchpadHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var cursorPos by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    val strokes = remember { mutableStateListOf<InkStroke>() }
    var shownAt by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(shownAt) {
        if (shownAt != null) {
            delay(1_500)
            shownAt = null
        }
    }
    var currentStroke by remember { mutableStateOf<InkStroke?>(null) }
    val threeFinger = remember { ThreeFingerGesture() }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var threeFingerActive by remember { mutableStateOf(false) }

    // Zoom e ponteiro são ligados pela barra ou pelo painel e não combinam com touchpad e controle remoto.
    LaunchedEffect(state.mode) {
        if (state.mode != ViewerMode.CONTROL) {
            tools.zoom = false
            tools.pointer = false
            tools.help = false
        }
    }
    LaunchedEffect(zoomMode) { if (!zoomMode) zoom = Zoom() }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offsetX
                translationY = zoom.offsetY
            },
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: android.graphics.SurfaceTexture, w: Int, h: Int) {
                            model.decoder.attach(android.view.Surface(texture))
                        }

                        override fun onSurfaceTextureSizeChanged(texture: android.graphics.SurfaceTexture, w: Int, h: Int) = Unit
                        override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
                            model.decoder.detach()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) = Unit
                    }
                    onTexture(this)
                }
            },
        )
        // Camada de toques, sem transformação: as coordenadas são sempre as da caixa da imagem.
        val wheel = remember { MouseWheel(scope, model) }
        val withMouse = state.canTouch && !zoomMode && !pointerMode && !helpMode
        Box(
            Modifier.fillMaxSize().onSizeChanged { boxSize = it }
                .then(if (withMouse && state.mode == ViewerMode.CONTROL) Modifier.touchEcho() else Modifier)
                .then(
                    if (!withMouse) Modifier else Modifier.mouse(
                        onHover = { place ->
                            val (x, y) = zoom.toImage(place.x, place.y)
                            model.cursor(x / boxSize.width, y / boxSize.height)
                        },
                        onScroll = { place, amount ->
                            val (x, y) = zoom.toImage(place.x, place.y)
                            wheel.turn(x / boxSize.width, y / boxSize.height, amount)
                        },
                        onSecondary = { model.press(RemoteButton.BACK) },
                    ),
                )
                .then(
                    when {
                        helpMode -> Modifier.pointerInput(Unit) {
                            detectTapGestures { place ->
                                shownAt = place
                                val (x, y) = zoom.toImage(place.x, place.y)
                                model.highlight(x / size.width, y / size.height)
                            }
                        }
                        pointerMode -> Modifier.inkInput(
                            onBegin = { point ->
                                currentStroke = InkStroke(listOf(point), POINTER_COLOR)
                                val (x, y) = zoom.toPicture(point, boxSize)
                                model.pointer(PointerAction.BEGIN, x, y, point.pressure)
                            },
                            onMove = { point ->
                                currentStroke = currentStroke?.let { InkStroke(it.points + point, it.color) }
                                val (x, y) = zoom.toPicture(point, boxSize)
                                model.pointer(PointerAction.MOVE, x, y, point.pressure)
                            },
                            onEnd = {
                                val finished = currentStroke
                                currentStroke = null
                                model.pointer(PointerAction.END, 0f, 0f)
                                if (finished != null) {
                                    strokes += finished
                                    // Some daqui no mesmo tempo em que some lá.
                                    scope.launch {
                                        delay(3_000)
                                        strokes -= finished
                                    }
                                }
                            },
                        )
                        zoomMode || state.watchOnly -> Modifier
                            .pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = { zoom = Zoom() })
                            }
                            .pointerInput(Unit) {
                                detectTransformGestures { centroid, pan, zoomChange, _ ->
                                    zoom = zoom.pinch(
                                        centroid.x, centroid.y, zoomChange, pan.x, pan.y,
                                        size.width.toFloat(), size.height.toFloat(),
                                    )
                                }
                            }
                        state.mode == ViewerMode.TOUCHPAD -> Modifier.pointerInteropFilter { event ->
                            // Touchpad: um dedo move o cursor, toque clica, segurar arrasta
                            // e dois dedos rolam a tela do outro aparelho.
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    touchpadLast = Offset(event.x, event.y)
                                    touchpadMoved = false
                                    touchpadDownAt = event.eventTime
                                    touchpadScroll = 0f
                                    touchpadHandler.postDelayed({
                                        if (!touchpadMoved) {
                                            touchpadPressed = true
                                            model.syntheticTouch(TouchAction.DOWN, cursor.x, cursor.y)
                                        }
                                    }, 500)
                                }
                                MotionEvent.ACTION_POINTER_DOWN -> {
                                    touchpadHandler.removeCallbacksAndMessages(null)
                                    touchpadLast = Offset(
                                        (event.getX(0) + event.getX(1)) / 2f,
                                        (event.getY(0) + event.getY(1)) / 2f,
                                    )
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    if (event.pointerCount >= 2) {
                                        val centroidY = (event.getY(0) + event.getY(1)) / 2f
                                        touchpadScroll += centroidY - touchpadLast.y
                                        touchpadLast = Offset(touchpadLast.x, centroidY)
                                        if (kotlin.math.abs(touchpadScroll) > 56f) {
                                            val up = touchpadScroll < 0
                                            touchpadScroll = 0f
                                            val fromY = (cursor.y + if (up) 0.16f else -0.16f).coerceIn(0.02f, 0.98f)
                                            val toY = (cursor.y + if (up) -0.16f else 0.16f).coerceIn(0.02f, 0.98f)
                                            model.syntheticTouch(TouchAction.DOWN, cursor.x, fromY)
                                            model.syntheticTouch(TouchAction.MOVE, cursor.x, (fromY + toY) / 2f)
                                            model.syntheticTouch(TouchAction.MOVE, cursor.x, toY)
                                            model.syntheticTouch(TouchAction.UP, cursor.x, toY)
                                        }
                                    } else {
                                        val dx = event.x - touchpadLast.x
                                        val dy = event.y - touchpadLast.y
                                        if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 6f) {
                                            touchpadMoved = true
                                            touchpadHandler.removeCallbacksAndMessages(null)
                                        }
                                        touchpadLast = Offset(event.x, event.y)
                                        cursor.move(dx, dy, boxSize.width.toFloat(), boxSize.height.toFloat())
                                        cursorPos = Offset(cursor.x, cursor.y)
                                        model.cursor(cursor.x, cursor.y)
                                        if (touchpadPressed) {
                                            model.syntheticTouch(TouchAction.MOVE, cursor.x, cursor.y)
                                        }
                                    }
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    touchpadHandler.removeCallbacksAndMessages(null)
                                    when {
                                        touchpadPressed -> {
                                            model.syntheticTouch(TouchAction.UP, cursor.x, cursor.y)
                                            touchpadPressed = false
                                        }
                                        !touchpadMoved && event.eventTime - touchpadDownAt < 350 &&
                                            event.actionMasked == MotionEvent.ACTION_UP -> {
                                            model.syntheticTouch(TouchAction.DOWN, cursor.x, cursor.y)
                                            model.syntheticTouch(TouchAction.UP, cursor.x, cursor.y)
                                        }
                                    }
                                }
                            }
                            true
                        }
                        state.mode == ViewerMode.REMOTE -> Modifier
                        else -> Modifier.pointerInteropFilter { event ->
                            val width = boxSize.width
                            val height = boxSize.height
                            if (event.pointerCount >= 3) {
                                val cx = (0 until event.pointerCount).sumOf { event.getX(it).toDouble() }.toFloat() / event.pointerCount
                                val cy = (0 until event.pointerCount).sumOf { event.getY(it).toDouble() }.toFloat() / event.pointerCount
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_POINTER_DOWN -> {
                                        threeFingerActive = true
                                        threeFinger.begin(cx, cy)
                                        repeat(event.pointerCount) { model.syntheticTouch(TouchAction.UP, 0f, 0f, event.getPointerId(it)) }
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        threeFinger.move(cx, cy, width * 0.12f)?.let { gesture ->
                                            when (gesture) {
                                                ThreeFinger.BACK -> model.press(RemoteButton.BACK)
                                                ThreeFinger.HOME -> model.press(RemoteButton.HOME)
                                                ThreeFinger.RECENTS -> model.press(RemoteButton.RECENTS)
                                                ThreeFinger.NOTIFICATIONS -> model.press(RemoteButton.NOTIFICATIONS)
                                            }
                                        }
                                    }
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> threeFingerActive = false
                                }
                                return@pointerInteropFilter true
                            }
                            if (threeFingerActive) {
                                if (event.actionMasked == MotionEvent.ACTION_UP) threeFingerActive = false
                                return@pointerInteropFilter true
                            }
                            // Corrige o zoom: o toque na tela vira toque na imagem.
                            val mapped = MotionEvent.obtain(event)
                            if (zoom.isZoomed) {
                                val matrix = android.graphics.Matrix()
                                matrix.setScale(1f / zoom.scale, 1f / zoom.scale)
                                matrix.postTranslate(-zoom.offsetX / zoom.scale, -zoom.offsetY / zoom.scale)
                                mapped.transform(matrix)
                            }
                            model.touch(mapped, width, height)
                            mapped.recycle()
                            true
                        }
                    },
                ),
        )
        shownAt?.let { place ->
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.White, radius = 28.dp.toPx(), center = place, style = Stroke(6.dp.toPx()))
                drawCircle(Color(0xFFB3261E), radius = 28.dp.toPx(), center = place, style = Stroke(3.dp.toPx()))
            }
        }
        if (state.mode == ViewerMode.TOUCHPAD) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(cursorPos.x * size.width, cursorPos.y * size.height)
                drawCircle(Color.White, radius = 14.dp.toPx(), center = center, style = Stroke(2.5.dp.toPx()))
                drawCircle(Color(0xFF8E7CC3), radius = 4.dp.toPx(), center = center)
            }
        }
        if (currentStroke != null || strokes.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                val visible = strokes + listOfNotNull(currentStroke)
                drawIntoCanvas { drawInk(it.nativeCanvas, visible, size.width, size.height) }
            }
        }
    }
}

private const val POINTER_COLOR = 0xFFFF3B30.toInt()

/** Onde o ponto da tela cai na imagem, descontando o zoom. */
private fun Zoom.toPicture(point: InkPoint, box: IntSize) = Offset(
    (point.x - offsetX / box.width.coerceAtLeast(1)) / scale,
    (point.y - offsetY / box.height.coerceAtLeast(1)) / scale,
)

@Composable
private fun BoxScope.RemotePad(state: ViewerState, model: ViewerModel) {
    Surface(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White,
    ) {
        PadKeys(model)
    }
}

/** Setas, volume e mídia, como num controle de TV. */
@Composable
internal fun PadKeys(model: ViewerModel) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Control(R.drawable.ic_up, R.string.remote_up) { model.tvKey(TvKey.UP) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Control(R.drawable.ic_left, R.string.remote_left) { model.tvKey(TvKey.LEFT) }
            val ok = ButtonDefaults.MediumContainerHeight
            Button({ model.tvKey(TvKey.OK) }, ButtonDefaults.shapesFor(ok), Modifier.height(ok)) {
                Text(stringResource(R.string.remote_ok), style = MaterialTheme.typography.titleMediumEmphasized)
            }
            Control(R.drawable.ic_right, R.string.remote_right) { model.tvKey(TvKey.RIGHT) }
        }
        Control(R.drawable.ic_down, R.string.remote_down) { model.tvKey(TvKey.DOWN) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Control(R.drawable.ic_minus, R.string.remote_volume_down) { model.tvKey(TvKey.VOLUME_DOWN) }
            Control(R.drawable.ic_volume_off, R.string.remote_mute) { model.tvKey(TvKey.MUTE) }
            Control(R.drawable.ic_plus, R.string.remote_volume_up) { model.tvKey(TvKey.VOLUME_UP) }
            Control(R.drawable.ic_play, R.string.remote_play_pause) { model.tvKey(TvKey.PLAY_PAUSE) }
            Control(R.drawable.ic_notifications, R.string.remote_menu) { model.tvKey(TvKey.MENU) }
        }
    }
}

/** Câmera ou um só app: não há o que tocar, só guardar o que se vê. */
@Composable
private fun BoxScope.PictureControls(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    var torch by remember { mutableStateOf(false) }
    HorizontalFloatingToolbar(true, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) {
        if (state.mode == ViewerMode.CAMERA) {
            Control(R.drawable.ic_swap, R.string.camera_switch) {
                torch = false
                model.camera(CameraAction.SWITCH)
            }
            Control(R.drawable.ic_torch, R.string.camera_torch, torch) {
                torch = !torch
                model.camera(if (torch) CameraAction.TORCH_ON else CameraAction.TORCH_OFF)
            }
        }
        Control(R.drawable.ic_camera, if (state.mode == ViewerMode.CAMERA) R.string.camera_photo else R.string.screenshot) {
            tools.capture()?.let(tools.saveScreenshot)
        }
        Control(R.drawable.ic_record, if (state.recording) R.string.record_stop else R.string.record, state.recording) { tools.toggleRecording() }
        Control(R.drawable.ic_close, R.string.disconnect) { model.disconnect() }
    }
}

@Composable
private fun BoxScope.Controls(
    state: ViewerState,
    model: ViewerModel,
    tools: SessionTools,
    vertical: Boolean,
    screenWidth: Dp,
    onPip: () -> Unit,
    compact: Boolean,
) {
    val bar by LocalContext.current.graph.preferences.sessionBar.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(true) }
    var more by rememberSaveable { mutableStateOf(false) }
    val side = if (vertical) Alignment.CenterEnd else Alignment.BottomCenter

    val showMore = more && open
    if (showMore) {
        BackHandler { more = false }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { more = false } })
    }

    val buttons = @Composable {
        val actions = @Composable {
            if (!state.canTouch && state.controlEnabled) {
                Control(R.drawable.ic_touch, R.string.resume_touch) { model.setWatchOnly(false) }
            }
            bar.filter { it.available(state) && !(compact && it == SessionAction.RECORD) }.forEach { action ->
                Control(action.look.icon, action.look.label, action.isOn(state, tools)) { action.run(state, model, tools) }
            }
        }
        // Mais opções, fechar e recolher ficam sempre à vista; se faltar espaço, só os escolhidos rolam.
        if (vertical) {
            Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) { actions() }
        } else {
            Row(Modifier.widthIn(max = (screenWidth - 176.dp).coerceAtLeast(48.dp)).horizontalScroll(rememberScrollState())) { actions() }
        }
        Control(R.drawable.ic_more, R.string.more_options) { more = !more }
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
    // Guardado fora do painel: ele reabre no assunto em que estava.
    var group by rememberSaveable { mutableStateOf<PanelGroup?>(null) }
    val panel = @Composable {
        val motion = MaterialTheme.motionScheme
        val origin = if (vertical) TransformOrigin(1f, 0.5f) else TransformOrigin(0.5f, 1f)
        AnimatedVisibility(
            showMore,
            enter = scaleIn(motion.defaultSpatialSpec(), 0.9f, origin) + fadeIn(motion.fastEffectsSpec()),
            exit = scaleOut(motion.fastSpatialSpec(), 0.95f, origin) + fadeOut(motion.fastEffectsSpec()),
        ) { MorePanel(group, { group = it }, state, model, tools, onPip, compact) { more = false } }
    }
    if (vertical) {
        Row(Modifier.align(side).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            panel()
            androidx.compose.material3.VerticalFloatingToolbar(open, look, colors, leadingContent = { buttons() }) { toggle() }
        }
    } else {
        Column(Modifier.align(side).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            panel()
            HorizontalFloatingToolbar(open, look, colors, leadingContent = { buttons() }) { toggle() }
        }
    }
}

@Composable
private fun MorePanel(
    group: PanelGroup?,
    onGroup: (PanelGroup?) -> Unit,
    state: ViewerState,
    model: ViewerModel,
    tools: SessionTools,
    onPip: () -> Unit,
    compact: Boolean,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    var keyboardOpen by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val link = model.currentLink()
        if (uri != null && link != null) graph.inbox.sendFile(link, uri)
    }
    val peerNotifications by graph.preferences.peerNotifications.collectAsStateWithLifecycle()
    val cursorThere by graph.preferences.cursorThere.collectAsStateWithLifecycle()
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tools.face = it }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tools.talking = it }
    val open = @Composable { action: SessionAction ->
        if (action.available(state)) {
            PanelAction(action.look.icon, action.look.label) {
                action.run(state, model, tools)
                onDone()
            }
        }
    }
    Surface(
        Modifier.widthIn(max = 360.dp).heightIn(max = 640.dp),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            UsageLine(state)
            state.soundProblem?.let { problem ->
                Text(
                    stringResource(
                        if (problem == "permission") R.string.sound_permission else R.string.sound_blocked,
                        state.peerName,
                    ),
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.canTouch && state.offers(Caps.QUICK) && (state.remoteVolume >= 0 || state.remoteBrightness >= 0)) {
                Text(
                    stringResource(R.string.quick_on, state.peerName),
                    Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (state.remoteVolume >= 0) {
                    LevelSlider(R.drawable.ic_volume, R.string.quick_volume, state.remoteVolume, model::setRemoteVolume)
                }
                if (state.remoteBrightness >= 0) {
                    LevelSlider(R.drawable.ic_brightness_low, R.string.quick_brightness, state.remoteBrightness, model::setRemoteBrightness)
                }
            }
            if (state.mayAct) {
                PanelSwitch(R.drawable.ic_watch, R.string.watch_only, state.watchOnly, model::setWatchOnly)
            }
            if (state.canTouch) PanelAction(R.drawable.ic_lock, R.string.lock_and_leave, model::lockAndDisconnect)
            @Composable
            fun section(kind: PanelGroup, vararg on: Pair<Int, Boolean>, content: @Composable () -> Unit) = PanelSection(
                kind, on.filter { it.second }.map { stringResource(it.first) }, group == kind,
                { onGroup(if (group == kind) null else kind) }, content,
            )
            if (state.mayAct) {
                section(
                    PanelGroup.CONTROL,
                    R.string.touchpad to (state.mode == ViewerMode.TOUCHPAD), R.string.remote_control to (state.mode == ViewerMode.REMOTE),
                    R.string.help_mode to tools.help, R.string.pointer to tools.pointer, R.string.next_face to tools.face,
                ) {
                    open(SessionAction.APPS)
                    PanelAction(R.drawable.ic_keyboard, R.string.keyboard) { keyboardOpen = !keyboardOpen }
                    if (keyboardOpen) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.keyboard_hint), style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(
                                text, { text = it },
                                Modifier.widthIn(max = 320.dp),
                                label = { Text(stringResource(R.string.keyboard_type_here)) },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton({
                                    model.sendText(text)
                                    text = ""
                                }) { Text(stringResource(R.string.keyboard_send)) }
                                TextButton({ model.textKey(TextAction.BACKSPACE) }) { Text("⌫") }
                                TextButton({ model.textKey(TextAction.ENTER) }) { Text("⏎") }
                            }
                        }
                    }
                    PanelSwitch(
                        R.drawable.ic_touch, R.string.touchpad,
                        state.mode == ViewerMode.TOUCHPAD,
                        { model.setMode(if (it) ViewerMode.TOUCHPAD else ViewerMode.CONTROL) },
                        R.string.touchpad_help,
                    )
                    PanelSwitch(
                        R.drawable.ic_remote, R.string.remote_control,
                        state.mode == ViewerMode.REMOTE,
                        { model.setMode(if (it) ViewerMode.REMOTE else ViewerMode.CONTROL) },
                        R.string.remote_help,
                    )
                    if (state.canTouch) {
                        PanelAction(R.drawable.ic_notifications, R.string.notifications) {
                            model.press(RemoteButton.NOTIFICATIONS)
                            onDone()
                        }
                        PanelAction(R.drawable.ic_play, R.string.next_macros) {
                            tools.sheet = SessionSheet.Macros
                            onDone()
                        }
                        PanelAction(R.drawable.ic_volume, R.string.next_voice) {
                            tools.sheet = SessionSheet.Voice
                            onDone()
                        }
                        PanelSwitch(R.drawable.ic_person, R.string.next_face, tools.face, { on ->
                            if (on && !hasPermission(context, Manifest.permission.CAMERA)) askCamera.launch(Manifest.permission.CAMERA) else tools.face = on
                        }, R.string.next_face_help)
                    }
                    if (state.canTouch && state.offers(Caps.HELP)) {
                        PanelSwitch(R.drawable.ic_help, R.string.help_mode, tools.help, { tools.help = it }, R.string.help_mode_help)
                    }
                    PanelSwitch(R.drawable.ic_pointer, R.string.pointer, tools.pointer, { tools.pointer = it }, R.string.pointer_help)
                    if (tools.pointer) {
                        PanelAction(R.drawable.ic_close, R.string.pointer_clear) {
                            model.pointer(PointerAction.CLEAR, 0f, 0f)
                        }
                    }
                    if (state.canTouch && state.offers(Caps.CURSOR)) {
                        PanelSwitch(R.drawable.ic_touch, R.string.cursor_there, cursorThere, model::setCursorThere, R.string.cursor_there_help)
                    }
                }
            }
            section(
                PanelGroup.PICTURE,
                R.string.zoom to tools.zoom, R.string.dim to state.dimmed, R.string.blackout to state.blackout,
                R.string.orientation_lock to state.orientationLocked,
            ) {
                PanelSwitch(R.drawable.ic_zoom, R.string.zoom, tools.zoom, { tools.zoom = it }, R.string.zoom_help)
                PanelSwitch(R.drawable.ic_tv, R.string.next_cinema, tools.cinema, { tools.cinema = it; onDone() }, R.string.next_cinema_help)
                if (state.mayAct && !state.mode.pictureOnly) ProfileChoice(state, model)
                if (state.mayAct) {
                    PanelSwitch(R.drawable.ic_brightness_low, R.string.dim, state.dimmed, { model.toggleDim() })
                    PanelSwitch(R.drawable.ic_lock, R.string.blackout, state.blackout, model::setBlackout, R.string.blackout_help)
                    PanelSwitch(R.drawable.ic_rotate, R.string.orientation_lock, state.orientationLocked, {
                        model.setOrientationLocked(
                            it,
                            landscape = (state.phase as? ViewerPhase.Showing)?.let { phase -> phase.size.width > phase.size.height } ?: false,
                        )
                    })
                }
                if (!compact) PanelAction(R.drawable.ic_pip, R.string.pip) {
                    onPip()
                    onDone()
                }
            }
            if (state.spectatorOf == null) {
                section(
                    PanelGroup.SOUND,
                    R.string.sound to state.soundOn, R.string.next_captions to tools.captions, R.string.next_intercom to tools.talking,
                ) {
                    PanelSwitch(R.drawable.ic_volume, R.string.sound, state.soundOn, model::setSound, R.string.sound_help)
                    if (state.soundOn) {
                        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_volume_off), stringResource(R.string.mute))
                            Slider(state.volume, model::setVolume, Modifier.weight(1f))
                            Icon(painterResource(R.drawable.ic_volume), stringResource(R.string.volume))
                        }
                    }
                    open(SessionAction.MEDIA)
                    if (state.mayAct && state.offers(Caps.NEXT)) {
                        PanelSwitch(R.drawable.ic_notifications, R.string.next_captions, tools.captions, {
                            tools.captions = it
                            model.sendFeature(Message.Feature("voice-listen", if (it) 1 else 0))
                        }, R.string.next_captions_help)
                        PanelSwitch(R.drawable.ic_volume, R.string.next_intercom, tools.talking, { on ->
                            if (on && !hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
                                askMic.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                tools.talking = on
                                if (on) onDone()
                            }
                        }, R.string.next_intercom_help)
                    }
                }
            }
            section(PanelGroup.KEEP, R.string.record to state.recording) {
                open(SessionAction.SCREENSHOT)
                open(SessionAction.ANNOTATE)
                open(SessionAction.READ_SCREEN)
                if (!compact) PanelAction(R.drawable.ic_record, if (state.recording) R.string.record_stop else R.string.record) {
                    tools.clip = false
                    tools.toggleRecording()
                    onDone()
                }
                if (!compact && !state.recording) {
                    PanelAction(R.drawable.ic_record, R.string.next_clip) {
                        tools.clip = true
                        tools.toggleRecording()
                        onDone()
                    }
                }
                PanelAction(R.drawable.ic_clipboard, R.string.next_copy_image) {
                    tools.capture()?.let { ImageClipboard.copyBitmap(context, it) }
                    onDone()
                }
                PanelAction(R.drawable.ic_file, R.string.next_reading) {
                    tools.sheet = SessionSheet.Reader
                    onDone()
                }
                PanelAction(R.drawable.ic_file, R.string.send_file) { pickFile.launch("*/*") }
                PanelAction(R.drawable.ic_clipboard, R.string.clipboard_send) {
                    model.currentLink()?.let(graph.inbox::sendClipboard)
                }
                PanelAction(R.drawable.ic_clipboard, R.string.clipboard_ask) {
                    model.currentLink()?.let(graph.inbox::requestClipboard)
                }
            }
            section(PanelGroup.SESSION, R.string.peer_notifications to (peerNotifications && state.mayAct && state.offers(Caps.NOTIFICATIONS))) {
                if (state.canTouch) {
                    PanelAction(R.drawable.ic_swap, R.string.invert) { model.invert() }
                    if (state.offers(Caps.HANDOVER)) {
                        PanelAction(R.drawable.ic_send, R.string.hand_over) {
                            tools.sheet = SessionSheet.HandOver
                            onDone()
                        }
                    }
                }
                if (state.mayAct && state.offers(Caps.NOTIFICATIONS)) {
                    PanelSwitch(
                        R.drawable.ic_bell, R.string.peer_notifications, peerNotifications, model::setPeerNotifications,
                        when (state.notifications.takeIf { peerNotifications }) {
                            NotificationSharing.OFF_THERE -> R.string.peer_notifications_off
                            NotificationSharing.NEEDS_PERMISSION -> R.string.peer_notifications_permission
                            else -> R.string.peer_notifications_help
                        },
                    )
                }
                if (state.mayAct && state.offers(Caps.NEXT)) {
                    PanelAction(R.drawable.ic_help, R.string.next_help_button) {
                        model.sendFeature(Message.Feature("help", 1, 60, graph.deviceName()))
                        onDone()
                    }
                    PanelAction(R.drawable.ic_clock, R.string.next_timer) {
                        tools.sheet = SessionSheet.Timer
                        onDone()
                    }
                }
                PanelAction(R.drawable.ic_settings, R.string.bar_title) {
                    tools.sheet = SessionSheet.Bar
                    onDone()
                }
            }
        }
    }
}

/** Os assuntos do painel. Só um fica aberto por vez. */
private enum class PanelGroup(@param:DrawableRes val icon: Int, @param:StringRes val title: Int, @param:StringRes val help: Int) {
    CONTROL(R.drawable.ic_touch, R.string.group_control, R.string.group_control_help),
    PICTURE(R.drawable.ic_mirror, R.string.group_picture, R.string.group_picture_help),
    SOUND(R.drawable.ic_volume, R.string.group_sound, R.string.group_sound_help),
    KEEP(R.drawable.ic_send, R.string.group_keep, R.string.group_keep_help),
    SESSION(R.drawable.ic_settings, R.string.group_session, R.string.group_session_help),
}

/** Fechado, o grupo conta o que tem dentro ou, se houver algo ligado, o que é. */
@Composable
private fun PanelSection(kind: PanelGroup, on: List<String>, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val state = stringResource(if (open) R.string.menu_open else R.string.menu_closed)
    val whole = remember { BringIntoViewRequester() }
    LaunchedEffect(open) {
        if (open) {
            // Depois de abrir, para o tamanho já ser o final.
            delay(300)
            whole.bringIntoView()
        }
    }
    Column(Modifier.bringIntoViewRequester(whole)) {
        ListItem(
            onClick = onToggle,
            modifier = Modifier.semantics { stateDescription = state },
            leadingContent = { Icon(painterResource(kind.icon), null, tint = colors.primary) },
            trailingContent = { Icon(painterResource(if (open) R.drawable.ic_up else R.drawable.ic_down), null) },
            supportingContent = {
                if (on.isEmpty()) Text(stringResource(kind.help))
                else Text(stringResource(R.string.group_on, on.joinToString(", ")), color = colors.primary)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) { Text(stringResource(kind.title), style = MaterialTheme.typography.titleMediumEmphasized) }
        AnimatedVisibility(
            open,
            enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
            exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
        ) { Column(Modifier.background(colors.surfaceContainerLow)) { content() } }
    }
}

/** O perfil do grupo pode ser trocado só nesta sessão. */
@Composable
private fun ProfileChoice(state: ViewerState, model: ViewerModel) {
    Text(tr(R.string.perfil_da_sessao), Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        FilterChip(state.profile == null, { model.setProfile(null) }, { Text(tr(R.string.geral)) })
        SessionProfile.BUILTINS.forEach { profile ->
            FilterChip(state.profile?.id == profile.id, { model.setProfile(profile) }, { Text(profile.title) })
        }
    }
}

/** Dados e bateria desta sessão até agora. */
@Composable
private fun UsageLine(state: ViewerState) {
    BigNumbers(
        listOf(bytesNumber(state.bytes, stringResource(R.string.number_data))) + batteryNumbers(state.batteryUsed, state.peerBatteryUsed),
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        MaterialTheme.typography.titleLargeEmphasized,
    )
}

/** Alça para arrastar a imagem até a outra tela, ou até outro app na tela dividida. */
@Composable
private fun BoxScope.DragHandle(capture: () -> Bitmap?) {
    val context = LocalContext.current
    Surface(
        Modifier.align(Alignment.TopEnd).padding(12.dp).dragAndDropSource { _ ->
            capture()?.let { dragImage(context, it) }?.let {
                DragAndDropTransferData(it, flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
            }
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) { Icon(painterResource(R.drawable.ic_photo), stringResource(R.string.drag_image), Modifier.padding(12.dp)) }
}

/** Só o som: quem é e o volume. */
@Composable
private fun Listening(state: ViewerState, model: ViewerModel) {
    BackHandler { model.disconnect() }
    val problem = state.soundProblem
    Notice(
        stringResource(R.string.speaker_playing, state.peerName),
        if (problem == null) stringResource(R.string.speaker_help) else stringResource(
            if (problem == "permission") R.string.sound_permission else R.string.sound_blocked, state.peerName,
        ),
        picture = { DevicePicture(state.peerKind, lit = problem == null, it) },
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_volume), null, tint = Color.White)
            val name = stringResource(R.string.volume)
            Slider(state.volume, model::setVolume, Modifier.weight(1f).semantics { contentDescription = name })
        }
        MainButton(R.string.stop, model::disconnect)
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
private fun LevelSlider(@DrawableRes icon: Int, @StringRes label: Int, percent: Int, onChange: (Int) -> Unit) {
    val name = stringResource(label)
    Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(painterResource(icon), null)
        Slider(
            percent / 100f, { onChange((it * 100).roundToInt()) },
            Modifier.weight(1f).semantics { contentDescription = name },
        )
    }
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
internal fun Control(@DrawableRes icon: Int, @StringRes label: Int, on: Boolean = false, onClick: () -> Unit) {
    val colors = if (on) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()
    IconButton(onClick, IconButtonDefaults.shapes(), colors = colors) { Icon(painterResource(icon), stringResource(label)) }
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    TextButton(onClick) { Text(stringResource(R.string.cancel)) }
}

@Composable
private fun Ended(ending: Ending, state: ViewerState, onRetry: () -> Unit, onClose: () -> Unit, onCommands: () -> Unit) {
    val bluetooth by LocalContext.current.graph.preferences.bluetooth.collectAsStateWithLifecycle()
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
        picture = { DevicePicture(state.peerKind, lit = false, it) },
    ) {
        if (ending != Ending.NOT_PAIRED && ending != Ending.INCOMPATIBLE_VERSION) MainButton(R.string.retry, onRetry)
        val outOfReach = ending == Ending.UNREACHABLE || ending == Ending.CONNECTION_LOST
        if (outOfReach && bluetooth && !state.guest && state.offers(Caps.REMOTE_ONLY) && state.mode != ViewerMode.COMMANDS) {
            OutlinedButton(onCommands) { Text(stringResource(R.string.commands_bluetooth)) }
        }
        TextButton(onClose) { Text(stringResource(R.string.close)) }
    }
}

@Composable
private fun Notice(title: String, body: String?, picture: @Composable (Modifier) -> Unit, actions: @Composable () -> Unit) {
    Column(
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
