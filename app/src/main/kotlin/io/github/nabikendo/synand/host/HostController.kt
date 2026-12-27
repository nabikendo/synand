package io.github.nabikendo.synand.host

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import synand.core.EndReason
import synand.core.Link
import synand.core.Message

/**
 * Lado de quem é espelhado. Recebe o pedido do outro aparelho, busca a confirmação na tela, transmite a
 * imagem e repassa os toques. Atende um aparelho por vez. O estado só muda na thread principal.
 */
class HostController(private val context: Context) {
    sealed interface State {
        data object Idle : State
        data class AwaitingConsent(val peerName: String) : State
        data class Mirroring(val peerName: String) : State
    }

    private class Session(val link: Link, val request: Message.StartMirror) {
        var encoder: ScreenEncoder? = null
        var projection: MediaProjection? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val status = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = status
    private var session: Session? = null

    /** Sessão já confirmada na tela. Antes disso, nenhum toque é aceito. */
    @Volatile
    private var confirmed: Session? = null

    @Suppress("DEPRECATION") // FLAG_KEEP_SCREEN_ON exigiria uma janela visível neste aparelho.
    private val screenOn = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "synand:espelhamento")
        .apply { setReferenceCounted(false) }

    init {
        MainScope().launch {
            ControlService.current.collect { session?.sendState() }
        }
    }

    /** Chamado fora da thread principal para cada conexão autenticada. */
    fun accept(link: Link) {
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                if (message is Message.Touch) {
                    if (confirmed?.link === link) ControlService.current.value?.touch(message)
                } else {
                    main.post { handle(link, message) }
                }
            }

            override fun onCongestion() {
                confirmed?.takeIf { it.link === link }?.encoder?.onCongestion()
            }

            override fun onClosed() {
                main.post { session?.takeIf { it.link === link }?.let { finish(it, null) } }
            }
        })
    }

    /** Encerra pelo lado de cá: botão no app ou na notificação. */
    fun stop() {
        session?.let { finish(it, EndReason.FINISHED) }
    }

    /** Abre a pergunta do Android "Compartilhar a tela?". */
    fun askConsent() {
        val intent = Intent(context, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val control = ControlService.current.value
        when {
            // Um serviço de Acessibilidade pode abrir telas mesmo com o app fechado.
            control != null -> control.startActivity(intent)
            isAppVisible() -> context.startActivity(intent)
            else -> Notifications.showRequest(context, intent, session?.link?.peer?.name ?: return)
        }
    }

    fun onConsent(resultCode: Int, data: Intent?) {
        val session = session ?: return
        if (session === confirmed) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            finish(session, EndReason.CONSENT_DENIED)
        } else {
            context.startForegroundService(MirrorService.startIntent(context, resultCode, data))
        }
    }

    /** O serviço em primeiro plano está no ar e a captura foi liberada. */
    fun onProjectionReady(projection: MediaProjection) {
        val session = session?.takeIf { it !== confirmed }
        if (session == null) {
            // O outro aparelho desistiu enquanto a confirmação estava na tela.
            projection.stop()
            context.stopService(Intent(context, MirrorService::class.java))
            return
        }
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = finish(session, EndReason.SCREEN_CAPTURE_STOPPED)
        }, main)
        session.projection = projection
        session.encoder = ScreenEncoder(context, projection, session.request, session.link::send) {
            main.post { finish(session, EndReason.FAILED) }
        }
        confirmed = session
        screenOn.acquire()
        Notifications.cancelRequest(context)
        status.value = State.Mirroring(session.link.peer.name)
        session.sendState()
        session.encoder?.start()
    }

    fun onProjectionFailed() {
        session?.let { finish(it, EndReason.FAILED) }
    }

    private fun handle(link: Link, message: Message) {
        if (message is Message.StartMirror) {
            begin(link, message)
            return
        }
        val session = session?.takeIf { it.link === link } ?: return
        when (message) {
            is Message.End -> finish(session, null)
            is Message.RequestKeyFrame -> session.encoder?.refresh()
            is Message.Press -> if (session === confirmed) ControlService.current.value?.press(message.button)
            is Message.Dim -> if (session === confirmed) ControlService.current.value?.dim(message.on)
            is Message.Lock -> if (session === confirmed) ControlService.current.value?.lock()
            else -> Unit
        }
    }

    private fun begin(link: Link, request: Message.StartMirror) {
        val previous = session
        val busy = context.graph.viewing.value ||
            (previous != null && previous.link.peer.fingerprint != link.peer.fingerprint)
        if (busy) {
            link.end(EndReason.BUSY)
            return
        }
        previous?.let { finish(it, EndReason.FINISHED) }
        val next = Session(link, request)
        session = next
        status.value = State.AwaitingConsent(link.peer.name)
        next.sendState()
        askConsent()
    }

    private fun finish(ending: Session, reason: EndReason?) {
        if (session !== ending) return
        session = null
        confirmed = null
        ending.encoder?.stop()
        ending.projection?.stop()
        ControlService.current.value?.reset()
        screenOn.release()
        if (reason == null) ending.link.close() else ending.link.end(reason)
        context.stopService(Intent(context, MirrorService::class.java))
        Notifications.cancelRequest(context)
        status.value = State.Idle
    }

    private fun Session.sendState() =
        link.send(Message.HostState(awaitingConsent = this !== confirmed, controlEnabled = ControlService.current.value != null))

    private fun isAppVisible(): Boolean {
        val info = RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
