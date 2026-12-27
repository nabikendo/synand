package io.github.nabikendo.synand.viewer

import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.ui.DevicePicture
import io.github.nabikendo.synand.ui.LocalStyle
import io.github.nabikendo.synand.ui.MainButton
import io.github.nabikendo.synand.ui.clearGlass
import kotlinx.coroutines.delay
import synand.core.PointerAction
import synand.core.RemoteButton
import synand.core.TextAction
import synand.core.ThreeFinger
import synand.core.ThreeFingerGesture
import synand.core.TouchAction
import synand.core.TouchpadCursor
import synand.core.TvKey
import synand.core.Zoom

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
) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when (val phase = state.phase) {
            is ViewerPhase.Connecting -> Notice(
                stringResource(R.string.connecting_to, state.peerName), null,
                picture = { DevicePicture(state.peerKind, lit = false, it) { LoadingIndicator() } },
            ) { CancelButton(onClose) }
            is ViewerPhase.AwaitingConsent -> Notice(
                stringResource(R.string.confirm_on, state.peerName),
                stringResource(R.string.confirm_hint, state.peerName),
                picture = {
                    DevicePicture(state.peerKind, lit = true, it) {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface) {
                            Icon(painterResource(R.drawable.ic_touch), null, Modifier.padding(12.dp))
                        }
                    }
                },
            ) { CancelButton(onClose) }
            is ViewerPhase.Showing -> Mirror(phase, state, model, onScreenshot, onRecordToggle, onPip, inPip)
            is ViewerPhase.Ended -> Ended(phase.ending, state, onRetry, onClose)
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
) {
    BackHandler { if (state.canTouch) model.press(RemoteButton.BACK) else model.disconnect() }
    val ratio = phase.size.width.toFloat() / phase.size.height
    var textureView by remember { mutableStateOf<TextureView?>(null) }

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
        RemoteSurface(
            model, state,
            Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = spaceAtSide),
        ) { textureView = it }
        if (!inPip) {
            StatusChip(state)
            if (!state.controlEnabled && !state.guest) ControlOffNotice(state.peerName)
            if (state.guest) GuestNotice()
            Controls(
                state, model, vertical = spaceAtSide,
                onScreenshot = { textureView?.bitmap?.let(onScreenshot) },
                onRecordToggle = onRecordToggle,
                onPip = onPip,
            )
            if (state.mode == ViewerMode.REMOTE) RemotePad(state, model)
        }
    }
}

@Composable
private fun BoxScope.StatusChip(state: ViewerState) {
    val parts = buildList {
        if (state.latencyMs >= 0) add(stringResource(R.string.latency_label, state.latencyMs))
        if (state.fps > 0) add(stringResource(R.string.fps_label, state.fps))
        if (state.battery >= 0) add(stringResource(R.string.battery_level, state.battery))
        if (state.recording) add(stringResource(R.string.recording_now))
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

/**
 * Imagem remota com zoom local, touchpad, ponteiro e gestos de três dedos.
 * No modo normal os toques vão crus para o outro aparelho, já corrigidos pelo zoom.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RemoteSurface(
    model: ViewerModel,
    state: ViewerState,
    modifier: Modifier,
    onTexture: (TextureView) -> Unit,
) {
    var zoom by remember { mutableStateOf(Zoom()) }
    var zoomMode by rememberSaveable { mutableStateOf(false) }
    var pointerMode by rememberSaveable { mutableStateOf(false) }
    val cursor = remember { TouchpadCursor() }
    var touchpadLast by remember { mutableStateOf(Offset.Zero) }
    var touchpadMoved by remember { mutableStateOf(false) }
    var touchpadPressed by remember { mutableStateOf(false) }
    var touchpadDownAt by remember { mutableStateOf(0L) }
    var touchpadScroll by remember { mutableStateOf(0f) }
    val touchpadHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var cursorPos by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val threeFinger = remember { ThreeFingerGesture() }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var threeFingerActive by remember { mutableStateOf(false) }

    // O painel "Mais opções" liga/desliga zoom e ponteiro por estes sinais simples.
    LaunchedEffect(state.mode) {
        if (state.mode != ViewerMode.CONTROL) {
            zoomMode = false
            pointerMode = false
        }
    }
    ViewerToggles.zoomMode = zoomMode
    ViewerToggles.setZoomMode = { zoomMode = it; if (!it) zoom = Zoom() }
    ViewerToggles.pointerMode = pointerMode
    ViewerToggles.setPointerMode = { pointerMode = it }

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
        Box(
            Modifier.fillMaxSize().onSizeChanged { boxSize = it }
                .then(
                    when {
                        pointerMode -> Modifier.pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val x = offset.x / size.width
                                    val y = offset.y / size.height
                                    currentStroke = listOf(Offset(x, y))
                                    model.pointer(PointerAction.BEGIN, x, y)
                                },
                                onDrag = { change, _ ->
                                    val x = change.position.x / size.width
                                    val y = change.position.y / size.height
                                    currentStroke = currentStroke + Offset(x, y)
                                    model.pointer(PointerAction.MOVE, x, y)
                                },
                                onDragEnd = {
                                    strokes += currentStroke
                                    currentStroke = emptyList()
                                    model.pointer(PointerAction.END, 0f, 0f)
                                },
                            )
                        }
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
        if (state.mode == ViewerMode.TOUCHPAD) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(cursorPos.x * size.width, cursorPos.y * size.height)
                drawCircle(Color.White, radius = 14.dp.toPx(), center = center, style = Stroke(2.5.dp.toPx()))
                drawCircle(Color(0xFF8E7CC3), radius = 4.dp.toPx(), center = center)
            }
        }
        if (pointerMode || strokes.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                for (stroke in strokes + listOf(currentStroke)) {
                    if (stroke.size < 2) continue
                    val path = Path().apply {
                        moveTo(stroke.first().x * size.width, stroke.first().y * size.height)
                        stroke.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                    }
                    drawPath(path, Color(0xFFFF3B30), style = Stroke(4.dp.toPx()))
                }
            }
        }
    }
}

/** Sinais simples entre a superfície e o painel de opções, sem estado global de verdade. */
object ViewerToggles {
    var zoomMode = false
    var setZoomMode: (Boolean) -> Unit = {}
    var pointerMode = false
    var setPointerMode: (Boolean) -> Unit = {}
}

@Composable
private fun BoxScope.RemotePad(state: ViewerState, model: ViewerModel) {
    Surface(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White,
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Control(R.drawable.ic_back, R.string.remote_up) { model.tvKey(TvKey.UP) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Control(R.drawable.ic_back, R.string.remote_left) { model.tvKey(TvKey.LEFT) }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    TextButton({ model.tvKey(TvKey.OK) }) {
                        Text(stringResource(R.string.remote_ok), color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Control(R.drawable.ic_back, R.string.remote_right) { model.tvKey(TvKey.RIGHT) }
            }
            Control(R.drawable.ic_back, R.string.remote_down) { model.tvKey(TvKey.DOWN) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Control(R.drawable.ic_volume, R.string.remote_volume_down) { model.tvKey(TvKey.VOLUME_DOWN) }
                Control(R.drawable.ic_volume_off, R.string.remote_mute) { model.tvKey(TvKey.MUTE) }
                Control(R.drawable.ic_volume, R.string.remote_volume_up) { model.tvKey(TvKey.VOLUME_UP) }
                Control(R.drawable.ic_watch, R.string.remote_play_pause) { model.tvKey(TvKey.PLAY_PAUSE) }
                Control(R.drawable.ic_notifications, R.string.remote_menu) { model.tvKey(TvKey.MENU) }
            }
        }
    }
}

@Composable
private fun BoxScope.Controls(
    state: ViewerState,
    model: ViewerModel,
    vertical: Boolean,
    onScreenshot: () -> Unit,
    onRecordToggle: () -> Unit,
    onPip: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(true) }
    var more by rememberSaveable { mutableStateOf(false) }
    val side = if (vertical) Alignment.CenterEnd else Alignment.BottomCenter

    val showMore = more && open
    if (showMore) {
        BackHandler { more = false }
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
    val panel = @Composable {
        val motion = MaterialTheme.motionScheme
        val origin = if (vertical) TransformOrigin(1f, 0.5f) else TransformOrigin(0.5f, 1f)
        AnimatedVisibility(
            showMore,
            enter = scaleIn(motion.defaultSpatialSpec(), 0.9f, origin) + fadeIn(motion.fastEffectsSpec()),
            exit = scaleOut(motion.fastSpatialSpec(), 0.95f, origin) + fadeOut(motion.fastEffectsSpec()),
        ) { MorePanel(state, model, onScreenshot, onRecordToggle, onPip) { more = false } }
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
    state: ViewerState,
    model: ViewerModel,
    onScreenshot: () -> Unit,
    onRecordToggle: () -> Unit,
    onPip: () -> Unit,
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
    Surface(
        Modifier.widthIn(max = 360.dp).heightIn(max = 560.dp),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            PanelSwitch(R.drawable.ic_watch, R.string.watch_only, state.watchOnly, model::setWatchOnly, R.string.watch_only_help)
            if (state.canTouch) {
                PanelAction(R.drawable.ic_swap, R.string.invert) { model.invert() }
                PanelAction(R.drawable.ic_notifications, R.string.notifications) {
                    model.press(RemoteButton.NOTIFICATIONS)
                    onDone()
                }
                PanelAction(R.drawable.ic_lock, R.string.lock_and_leave, model::lockAndDisconnect)
            }
            PanelSwitch(R.drawable.ic_zoom, R.string.zoom, ViewerToggles.zoomMode, { ViewerToggles.setZoomMode(it) }, R.string.zoom_help)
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
            PanelSwitch(R.drawable.ic_pointer, R.string.pointer, ViewerToggles.pointerMode, { ViewerToggles.setPointerMode(it) }, R.string.pointer_help)
            if (ViewerToggles.pointerMode) {
                PanelAction(R.drawable.ic_close, R.string.pointer_clear) {
                    model.pointer(PointerAction.CLEAR, 0f, 0f)
                }
            }
            PanelSwitch(R.drawable.ic_volume, R.string.sound, state.soundOn, model::setSound, R.string.sound_help)
            if (state.soundOn) {
                Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_volume_off), stringResource(R.string.mute))
                    Slider(state.volume, model::setVolume, Modifier.weight(1f))
                    Icon(painterResource(R.drawable.ic_volume), stringResource(R.string.volume))
                }
            }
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
            PanelSwitch(R.drawable.ic_brightness_low, R.string.dim, state.dimmed, { model.toggleDim() })
            PanelSwitch(R.drawable.ic_lock, R.string.blackout, state.blackout, model::setBlackout, R.string.blackout_help)
            PanelSwitch(R.drawable.ic_rotate, R.string.orientation_lock, state.orientationLocked, {
                model.setOrientationLocked(
                    it,
                    landscape = (state.phase as? ViewerPhase.Showing)?.let { phase -> phase.size.width > phase.size.height } ?: false,
                )
            })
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
            PanelAction(R.drawable.ic_camera, R.string.screenshot) {
                onScreenshot()
                onDone()
            }
            PanelAction(R.drawable.ic_record, if (state.recording) R.string.record_stop else R.string.record) {
                onRecordToggle()
                onDone()
            }
            PanelAction(R.drawable.ic_pip, R.string.pip) {
                onPip()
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
        picture = { DevicePicture(state.peerKind, lit = false, it) },
    ) {
        if (ending != Ending.NOT_PAIRED && ending != Ending.INCOMPATIBLE_VERSION) MainButton(R.string.retry, onRetry)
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
