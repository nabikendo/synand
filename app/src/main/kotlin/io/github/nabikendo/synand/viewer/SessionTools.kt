package io.github.nabikendo.synand.viewer

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.next.MacroStep
import synand.core.Caps
import synand.core.RemoteButton
import synand.core.SessionAction

/** O que está aberto por cima da imagem. */
sealed interface SessionSheet {
    data object Apps : SessionSheet
    data object Media : SessionSheet
    data object Bar : SessionSheet
    data object HandOver : SessionSheet
    data object Macros : SessionSheet
    data object Timer : SessionSheet
    data object Voice : SessionSheet
    data object Reader : SessionSheet
    class Read(val picture: Bitmap) : SessionSheet
    class Annotate(val picture: Bitmap) : SessionSheet
}

/** Ferramentas da sessão usadas pela barra, pelo painel e pela imagem. */
@Stable
class SessionTools {
    var zoom by mutableStateOf(false)
    var pointer by mutableStateOf(false)

    /** Ajudar: tocar na imagem só mostra o lugar no outro aparelho. */
    var help by mutableStateOf(false)
    var cinema by mutableStateOf(false)
    var captions by mutableStateOf(false)
    var talking by mutableStateOf(false)

    /** No cinema, corta as sobras em vez de mostrar faixas pretas. */
    var cinemaFill by mutableStateOf(false)

    /** Gestos do rosto na frente deste aparelho comandam o outro. */
    var face by mutableStateOf(false)

    /** Grava por 30 segundos e para sozinho. */
    var clip by mutableStateOf(false)

    /** Macro gravada, à espera de um nome. */
    var macroDraft by mutableStateOf<List<MacroStep>?>(null)
    var sheet by mutableStateOf<SessionSheet?>(null)

    /** A imagem remota como está agora. */
    var capture: () -> Bitmap? = { null }
    var saveScreenshot: (Bitmap) -> Unit = {}
    var toggleRecording: () -> Unit = {}
}

class ActionLook(@DrawableRes val icon: Int, @StringRes val label: Int)

val SessionAction.look: ActionLook
    get() = when (this) {
        SessionAction.BACK -> ActionLook(R.drawable.ic_back, R.string.back)
        SessionAction.HOME -> ActionLook(R.drawable.ic_home, R.string.home)
        SessionAction.RECENTS -> ActionLook(R.drawable.ic_recents, R.string.recents)
        SessionAction.NOTIFICATIONS -> ActionLook(R.drawable.ic_notifications, R.string.notifications)
        SessionAction.TOUCHPAD -> ActionLook(R.drawable.ic_touch, R.string.touchpad)
        SessionAction.REMOTE -> ActionLook(R.drawable.ic_remote, R.string.remote_control)
        SessionAction.ZOOM -> ActionLook(R.drawable.ic_zoom, R.string.zoom)
        SessionAction.POINTER -> ActionLook(R.drawable.ic_pointer, R.string.pointer)
        SessionAction.WATCH_ONLY -> ActionLook(R.drawable.ic_watch, R.string.watch_only)
        SessionAction.SCREENSHOT -> ActionLook(R.drawable.ic_camera, R.string.screenshot)
        SessionAction.ANNOTATE -> ActionLook(R.drawable.ic_edit, R.string.annotate)
        SessionAction.READ_SCREEN -> ActionLook(R.drawable.ic_scan, R.string.read_screen)
        SessionAction.RECORD -> ActionLook(R.drawable.ic_record, R.string.record)
        SessionAction.SOUND -> ActionLook(R.drawable.ic_volume, R.string.sound)
        SessionAction.APPS -> ActionLook(R.drawable.ic_search, R.string.open_app)
        SessionAction.MEDIA -> ActionLook(R.drawable.ic_play, R.string.media)
        SessionAction.INVERT -> ActionLook(R.drawable.ic_swap, R.string.invert)
        SessionAction.LOCK -> ActionLook(R.drawable.ic_lock, R.string.lock_and_leave)
        SessionAction.HELP -> ActionLook(R.drawable.ic_help, R.string.help_mode)
    }

/** Dá para usar agora? Depende do controle e do que a versão do outro aparelho entende. */
fun SessionAction.available(state: ViewerState): Boolean = when {
    needsControl && !state.canTouch -> false
    this == SessionAction.APPS -> state.offers(Caps.QUICK)
    this == SessionAction.MEDIA -> state.offers(Caps.MEDIA)
    this == SessionAction.HELP -> state.offers(Caps.HELP)
    this in setOf(SessionAction.WATCH_ONLY, SessionAction.TOUCHPAD, SessionAction.REMOTE, SessionAction.POINTER) -> state.mayAct
    this == SessionAction.SOUND -> state.spectatorOf == null
    else -> true
}

fun SessionAction.isOn(state: ViewerState, tools: SessionTools): Boolean = when (this) {
    SessionAction.TOUCHPAD -> state.mode == ViewerMode.TOUCHPAD
    SessionAction.REMOTE -> state.mode == ViewerMode.REMOTE
    SessionAction.ZOOM -> tools.zoom
    SessionAction.POINTER -> tools.pointer
    SessionAction.HELP -> tools.help
    SessionAction.WATCH_ONLY -> state.watchOnly
    SessionAction.RECORD -> state.recording
    SessionAction.SOUND -> state.soundOn
    else -> false
}

fun SessionAction.run(state: ViewerState, model: ViewerModel, tools: SessionTools) {
    fun toggleMode(mode: ViewerMode) = model.setMode(if (state.mode == mode) ViewerMode.CONTROL else mode)
    when (this) {
        SessionAction.BACK -> model.press(RemoteButton.BACK)
        SessionAction.HOME -> model.press(RemoteButton.HOME)
        SessionAction.RECENTS -> model.press(RemoteButton.RECENTS)
        SessionAction.NOTIFICATIONS -> model.press(RemoteButton.NOTIFICATIONS)
        SessionAction.TOUCHPAD -> toggleMode(ViewerMode.TOUCHPAD)
        SessionAction.REMOTE -> toggleMode(ViewerMode.REMOTE)
        SessionAction.ZOOM -> tools.zoom = !tools.zoom
        SessionAction.POINTER -> tools.pointer = !tools.pointer
        SessionAction.HELP -> tools.help = !tools.help
        SessionAction.WATCH_ONLY -> model.setWatchOnly(!state.watchOnly)
        SessionAction.SCREENSHOT -> tools.capture()?.let(tools.saveScreenshot)
        SessionAction.ANNOTATE -> tools.capture()?.let { tools.sheet = SessionSheet.Annotate(it) }
        SessionAction.READ_SCREEN -> tools.capture()?.let { tools.sheet = SessionSheet.Read(it) }
        SessionAction.RECORD -> {
            tools.clip = false
            tools.toggleRecording()
        }
        SessionAction.SOUND -> model.setSound(!state.soundOn)
        SessionAction.APPS -> tools.sheet = SessionSheet.Apps
        SessionAction.MEDIA -> tools.sheet = SessionSheet.Media
        SessionAction.INVERT -> model.invert()
        SessionAction.LOCK -> model.lockAndDisconnect()
    }
}
