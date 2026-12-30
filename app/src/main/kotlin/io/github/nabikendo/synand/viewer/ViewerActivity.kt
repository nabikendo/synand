package io.github.nabikendo.synand.viewer

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.applyHighRefresh
import io.github.nabikendo.synand.applyScreenPrivacy
import io.github.nabikendo.synand.eventFeedback
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.wholeScreenRequest
import io.github.nabikendo.synand.ui.LockGate
import io.github.nabikendo.synand.ui.SynandTheme
import kotlinx.coroutines.delay
import synand.core.Endpoint
import synand.core.RemoteButton
import synand.core.Size
import synand.core.TvKey

class ViewerActivity : ComponentActivity() {
    private val model: ViewerModel by viewModels()
    private var inPip by mutableStateOf(false)

    private val recordConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            RecordingService.start(this, result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.hasExtra(EXTRA_OPEN_NOTIFICATION)) {
            // Aviso de uma sessão que já acabou: não há mais onde abrir.
            finish()
            return
        }
        enableEdgeToEdge()
        applyScreenPrivacy(window, graph.preferences.screenPrivacy.value)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        registerReceiver(pipReceiver, IntentFilter(PIP_ACTION), RECEIVER_NOT_EXPORTED)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val phase = state.phase
            val locked by graph.lock.locked.collectAsStateWithLifecycle()
            // Widget, atalho e botão rápido chegam direto aqui: com a trava ligada, só conecta depois de liberar.
            LaunchedEffect(locked) {
                if (!locked && model.state.value.peerName.isEmpty()) connect()
            }
            LaunchedEffect(Unit) {
                RecordingService.active.collect { if (it != model.state.value.recording) model.setRecording(it) }
            }
            // O vídeo acaba no último quadro, e a captura só manda quadros quando a tela muda: com a imagem parada,
            // a gravação sairia mais curta que a sessão. Redesenhar sem mudar nada mantém os quadros chegando.
            LaunchedEffect(state.recording) {
                while (state.recording) {
                    window.decorView.invalidate()
                    delay(500)
                }
            }
            // Ir para a tela inicial durante a sessão já a leva para a janela flutuante.
            LaunchedEffect(phase, state.soundOn, state.canTouch) { setPictureInPictureParams(pipParams(state)) }
            LaunchedEffect(phase) {
                if (phase is ViewerPhase.Showing && !inPip) {
                    matchOrientation(phase.size)
                    // Tela rápida para a sessão e um toque curto ao conectar, conforme os ajustes.
                    applyHighRefresh(this@ViewerActivity)
                    eventFeedback(this@ViewerActivity)
                }
                if (phase is ViewerPhase.Ended) RecordingService.stop()
                if (phase == ViewerPhase.Ended(Ending.FINISHED)) finish()
                // Só som: a tela pode apagar à vontade.
                if (phase is ViewerPhase.Listening) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            SynandTheme(dark = true) {
                LockGate {
                    Box {
                        ViewerScreen(
                            state, model,
                            onRetry = { connect() },
                            onClose = ::finish,
                            onScreenshot = {
                                saveScreenshot(this@ViewerActivity, it)
                                model.saveLastImage(it)
                            },
                            onRecordToggle = ::toggleRecording,
                            onPip = ::enterPip,
                            inPip = inPip,
                        )
                        Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                            io.github.nabikendo.synand.ui.InboxOverlay()
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                graph.inbox.events.collect { message ->
                    android.widget.Toast.makeText(this@ViewerActivity, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_PEER)) {
            // Outro pedido com a tela de uma sessão encerrada ainda aberta: ele ocupa o lugar dela.
            val replaces = model.state.value.phase is ViewerPhase.Ended
            if (replaces) {
                setIntent(intent)
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (!graph.lock.locked.value) connect(fresh = true)
            }
            return
        }
        val key = intent.getStringExtra(EXTRA_OPEN_NOTIFICATION) ?: return
        if (!graph.lock.locked.value) model.openNotification(key)
    }

    private fun connect(fresh: Boolean = false) {
        val bounds = windowManager.maximumWindowMetrics.bounds
        val last = model.state.value
        val first = fresh || last.peerName.isEmpty()
        val watchOnly = if (first) intent.getBooleanExtra(EXTRA_WATCH_ONLY, false) else last.watchOnly
        val mode = ViewerMode.entries.getOrElse(intent.getIntExtra(EXTRA_MODE, 0)) { ViewerMode.CONTROL }
        val guestHost = intent.getStringExtra(EXTRA_GUEST_HOST)
        val guestEndpoint = guestHost?.let { Endpoint(it, intent.getIntExtra(EXTRA_GUEST_PORT, 0)) }
        model.connect(
            fingerprint = intent.getStringExtra(EXTRA_PEER).orEmpty(),
            screen = Size(bounds.width(), bounds.height()),
            watchOnly = watchOnly,
            mode = if (first) mode else last.mode,
            guestEndpoint = guestEndpoint,
            guestToken = intent.getByteArrayExtra(EXTRA_GUEST_TOKEN),
            guestName = intent.getStringExtra(EXTRA_GUEST_NAME).orEmpty(),
        )
    }

    private fun matchOrientation(size: Size) {
        requestedOrientation = if (size.width > size.height) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    /** Teclas de verdade (controle de TV, teclado) viram comandos para o outro aparelho. */
    // O botão voltar físico vai para o aparelho controlado, de propósito:
    // sair da sessão é pelo botão de fechar na tela.
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val state = model.state.value
        if ((state.phase !is ViewerPhase.Showing && state.phase !is ViewerPhase.Commanding) || graph.lock.locked.value) return super.onKeyDown(keyCode, event)
        if (state.phase is ViewerPhase.Showing && keyboard.onKey(keyCode, event)) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> model.tvKey(TvKey.UP)
            KeyEvent.KEYCODE_DPAD_DOWN -> model.tvKey(TvKey.DOWN)
            KeyEvent.KEYCODE_DPAD_LEFT -> model.tvKey(TvKey.LEFT)
            KeyEvent.KEYCODE_DPAD_RIGHT -> model.tvKey(TvKey.RIGHT)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> model.tvKey(TvKey.OK)
            KeyEvent.KEYCODE_VOLUME_UP -> model.tvKey(TvKey.VOLUME_UP)
            KeyEvent.KEYCODE_VOLUME_DOWN -> model.tvKey(TvKey.VOLUME_DOWN)
            KeyEvent.KEYCODE_MUTE -> model.tvKey(TvKey.MUTE)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> model.tvKey(TvKey.PLAY_PAUSE)
            KeyEvent.KEYCODE_MENU -> model.tvKey(TvKey.MENU)
            // Gamepad Bluetooth (18): botões viram navegação/mídia no outro aparelho.
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START -> model.tvKey(TvKey.OK)
            KeyEvent.KEYCODE_BUTTON_B -> onBackPressedDispatcher.onBackPressed()
            KeyEvent.KEYCODE_BUTTON_X -> model.tvKey(TvKey.PLAY_PAUSE)
            KeyEvent.KEYCODE_BUTTON_Y -> model.tvKey(TvKey.MENU)
            KeyEvent.KEYCODE_BUTTON_L1 -> model.press(RemoteButton.RECENTS)
            KeyEvent.KEYCODE_BUTTON_R1 -> model.press(RemoteButton.NOTIFICATIONS)
            KeyEvent.KEYCODE_BUTTON_L2 -> model.tvKey(TvKey.VOLUME_DOWN)
            KeyEvent.KEYCODE_BUTTON_R2 -> model.tvKey(TvKey.VOLUME_UP)
            KeyEvent.KEYCODE_BUTTON_SELECT -> model.press(RemoteButton.HOME)
            // Passa pelo mesmo caminho do gesto: fecha o que estiver aberto por cima antes de voltar no outro aparelho.
            KeyEvent.KEYCODE_BACK -> onBackPressedDispatcher.onBackPressed()
            KeyEvent.KEYCODE_HOME -> model.press(RemoteButton.HOME)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private val keyboard by lazy { HardKeyboard(model) }
    private var stickAt = 0L
    override fun onGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        val state = model.state.value
        if (state.phase is ViewerPhase.Showing &&
            event.source and android.view.InputDevice.SOURCE_JOYSTICK == android.view.InputDevice.SOURCE_JOYSTICK &&
            event.action == android.view.MotionEvent.ACTION_MOVE
        ) {
            val x = event.getAxisValue(android.view.MotionEvent.AXIS_X)
            val y = event.getAxisValue(android.view.MotionEvent.AXIS_Y)
            val now = android.os.SystemClock.uptimeMillis()
            if (now - stickAt > 220) {
                when {
                    x > 0.6f -> { model.tvKey(TvKey.RIGHT); stickAt = now }
                    x < -0.6f -> { model.tvKey(TvKey.LEFT); stickAt = now }
                    y > 0.6f -> { model.tvKey(TvKey.DOWN); stickAt = now }
                    y < -0.6f -> { model.tvKey(TvKey.UP); stickAt = now }
                }
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    /** O Android só aceita janelas entre 1:2,39 e 2,39:1; além disso, a imagem ganha faixas. */
    private fun pipParams(state: ViewerState): PictureInPictureParams {
        val size = (state.phase as? ViewerPhase.Showing)?.size
        val ratio = if (size == null) 0.5f else (size.width.toFloat() / size.height).coerceIn(0.42f, 2.38f)
        val actions = buildList {
            if (state.canTouch) {
                add(pipAction(R.drawable.ic_back, R.string.back, PIP_BACK))
                add(pipAction(R.drawable.ic_home, R.string.home, PIP_HOME))
            }
            add(
                if (state.soundOn) pipAction(R.drawable.ic_volume, R.string.mute, PIP_SOUND)
                else pipAction(R.drawable.ic_volume_off, R.string.sound, PIP_SOUND),
            )
        }
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setActions(actions.take(maxNumPictureInPictureActions))
            .setAutoEnterEnabled(size != null)
            .setSeamlessResizeEnabled(true)
            .setTitle(state.peerName)
            .build()
    }

    private fun pipAction(icon: Int, label: Int, id: Int): RemoteAction {
        val text = getString(label)
        val pending = PendingIntent.getBroadcast(
            this, id, Intent(PIP_ACTION).setPackage(packageName).putExtra(PIP_ACTION, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return RemoteAction(Icon.createWithResource(this, icon), text, text, pending)
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PIP_ACTION, 0)) {
                PIP_BACK -> model.press(RemoteButton.BACK)
                PIP_HOME -> model.press(RemoteButton.HOME)
                PIP_SOUND -> model.setSound(!model.state.value.soundOn)
            }
        }
    }

    private fun enterPip() {
        val state = model.state.value
        if (state.phase is ViewerPhase.Showing) runCatching { enterPictureInPictureMode(pipParams(state)) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    private fun toggleRecording() {
        if (RecordingService.active.value) {
            RecordingService.stop()
            return
        }
        recordConsent.launch(wholeScreenRequest(this))
    }

    override fun onDestroy() {
        if (isFinishing) RecordingService.stop()
        unregisterReceiver(pipReceiver)
        super.onDestroy()
    }

    companion object {
        private const val PIP_ACTION = "io.github.nabikendo.synand.PIP"
        private const val PIP_BACK = 1
        private const val PIP_HOME = 2
        private const val PIP_SOUND = 3
        private const val EXTRA_PEER = "peer"
        private const val EXTRA_WATCH_ONLY = "watchOnly"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_GUEST_HOST = "guestHost"
        private const val EXTRA_GUEST_PORT = "guestPort"
        private const val EXTRA_GUEST_TOKEN = "guestToken"
        private const val EXTRA_GUEST_NAME = "guestName"
        private const val EXTRA_OPEN_NOTIFICATION = "openNotification"

        /** Volta para a sessão em andamento e abre no outro aparelho a notificação tocada aqui. */
        fun openNotificationIntent(context: Context, key: String): Intent =
            Intent(context, ViewerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_NOTIFICATION, key)

        fun intent(
            context: Context,
            fingerprint: String,
            watchOnly: Boolean = false,
            mode: ViewerMode = ViewerMode.CONTROL,
        ): Intent =
            Intent(context, ViewerActivity::class.java)
                .putExtra(EXTRA_PEER, fingerprint)
                .putExtra(EXTRA_WATCH_ONLY, watchOnly)
                .putExtra(EXTRA_MODE, mode.ordinal)

        fun guestIntent(
            context: Context,
            fingerprint: String,
            host: String,
            port: Int,
            token: ByteArray,
            name: String,
        ): Intent =
            Intent(context, ViewerActivity::class.java)
                .putExtra(EXTRA_PEER, fingerprint)
                .putExtra(EXTRA_WATCH_ONLY, true)
                .putExtra(EXTRA_GUEST_HOST, host)
                .putExtra(EXTRA_GUEST_PORT, port)
                .putExtra(EXTRA_GUEST_TOKEN, token)
                .putExtra(EXTRA_GUEST_NAME, name)
    }
}
