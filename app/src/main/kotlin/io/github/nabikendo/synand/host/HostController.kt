package io.github.nabikendo.synand.host

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.Manifest
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.annotation.StringRes
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.paper.PaperActivity
import io.github.nabikendo.synand.statusMessage
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerMode
import synand.core.AccessEntry
import synand.core.Caps
import synand.core.PointerAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.EndReason
import synand.core.HandOverPass
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Link
import synand.core.Message
import synand.core.NotificationSharing
import synand.core.Route
import synand.core.Size
import synand.core.routeOf

/**
 * Lado de quem é espelhado. Recebe o pedido do outro aparelho, busca a confirmação na tela, transmite a
 * imagem e repassa os toques. Um aparelho controla por vez; outros podem assistir junto, ver [audience]. O estado só muda na thread principal.
 */
class HostController(private val context: Context) {
    sealed interface State {
        data object Idle : State
        data class AwaitingConsent(val peerName: String, val kind: Kind = Kind.SCREEN) : State
        data class Mirroring(val peerName: String, val kind: Kind = Kind.SCREEN) : State
    }

    /**
     * O que o outro aparelho pediu: [request] é a pergunta e [ongoing], o aviso enquanto durar. Só com a tela inteira
     * os toques caem no lugar certo; [control] diz se vale algum comando.
     */
    enum class Kind(@StringRes val request: Int, @StringRes val ongoing: Int, val control: Boolean) {
        SCREEN(R.string.wants_to_see, R.string.mirroring_to, true),
        ONE_APP(R.string.wants_one_app, R.string.one_app_to, false),
        SOUND(R.string.wants_sound, R.string.sound_to, true),
        CAMERA(R.string.wants_camera, R.string.camera_to, false),
        COMMANDS(R.string.wants_commands, R.string.commands_from, true),
    }

    /** [link] muda quando a sessão passa para outro aparelho. */
    private class Session(@Volatile var link: Link, val kind: Kind, val request: Message.StartMirror?, val frontCamera: Boolean) {
        var camera: CameraStream? = null
        var encoder: ScreenEncoder? = null
        var projection: MediaProjection? = null
        var audio: HostAudio? = null
        var startedAtMs = 0L
        var media: HostMedia? = null

        /** Brilho escolhido à distância; null enquanto vale o do aparelho. */
        var brightness: Int? = null
    }

    /** Quem está gravando a sessão, entre os que veem esta tela. */
    private val recorders = LinkedHashSet<Link>()
    private val recordingState = MutableStateFlow<String?>(null)
    val recording: StateFlow<String?> = recordingState

    val audience = Audience(context, { confirmed?.encoder?.refresh() }, ::onAudienceChange)

    private val background = CoroutineScope(Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val status = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = status
    private var session: Session? = null

    /** Sessão já confirmada na tela. Antes disso, nenhum toque é aceito. */
    @Volatile
    private var confirmed: Session? = null

    private val ui = MainScope()

    private companion object {
        /** Quanto a captura espera o aparelho que caiu. Maior que a procura do lado de lá. */
        const val RESUME_MS = 30_000L
    }

    private val handOver = HandOverPass({ SystemClock.elapsedRealtime() })

    @Suppress("DEPRECATION") // FLAG_KEEP_SCREEN_ON exigiria uma janela visível neste aparelho.
    private val screenOn = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "synand:espelhamento")
        .apply { setReferenceCounted(false) }

    /** Só câmera: a tela pode apagar, o processador não. */
    private val cpuOn = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "synand:camera")
        .apply { setReferenceCounted(false) }

    /** Há uma sessão, confirmada ou à espera da resposta. */
    val isBusy: Boolean get() = session != null

    init {
        ui.launch {
            ControlService.current.collect { session?.sendState() }
        }
    }

    /** Chamado fora da thread principal para cada conexão autenticada. */
    fun accept(link: Link) {
        link.statusProvider = { statusMessage(context) }
        link.start(object : Link.Listener {
            override fun onMessage(message: Message) {
                if (message is Message.Touch) {
                    // Convidado só vê: toque dele nunca chega à tela.
                    if (confirmed?.let { it.link === link && it.kind == Kind.SCREEN } == true && !link.peer.guest) ControlService.current.value?.touch(message)
                } else {
                    main.post { handle(link, message) }
                }
            }

            override fun onCongestion() {
                val current = confirmed ?: return
                if (current.link === link) {
                    current.encoder?.onCongestion()
                    current.camera?.onCongestion()
                } else {
                    // O Wi-Fi fraco de quem só assiste não piora a imagem de quem controla.
                    main.post { if (audience.has(link)) audience.refresh() }
                }
            }

            override fun onClosed() {
                context.graph.inbox.onLinkClosed(link)
                main.post {
                    setRecording(link, false)
                    audience.onClosed(link)
                    session?.takeIf { it.link === link }?.let(::lost)
                }
            }
        })
    }

    /** Encerra pelo lado de cá: botão no app ou na notificação. */
    fun stop() {
        session?.let { finish(it, EndReason.FINISHED) }
    }

    fun stopAny(): Boolean {
        val open = session ?: return false
        finish(open, EndReason.FINISHED)
        return true
    }

    /** Abre a pergunta do Android "Compartilhar a tela?", ou a do Synand para câmera e comandos. */
    fun askConsent() {
        val asking = session ?: return
        val question = if (asking.kind == Kind.CAMERA || asking.kind == Kind.COMMANDS) AskActivity::class.java else ConsentActivity::class.java
        askOnScreen(question, context.getString(asking.kind.request, asking.link.peer.name))
    }

    /** Pergunta se outro aparelho pode assistir junto. */
    fun askAudience() {
        val link = audience.asking.value ?: return
        askOnScreen(AskActivity::class.java, context.getString(R.string.wants_to_watch, link.peer.name))
    }

    fun onAudienceAnswer(allowed: Boolean) {
        Notifications.cancelRequest(context)
        val open = confirmed
        audience.answer(allowed && open != null, open?.link?.peer?.displayName.orEmpty())
    }

    private fun onAudienceChange() {
        val open = confirmed ?: return
        val members = audience.members.value
        open.link.takeIf { it.peer.capabilities and Caps.NEXT != 0 }
            ?.send(Message.Feature("audience", members.size.toLong(), 0, members.joinToString { it.name }))
        Notifications.updateMirroring(context)
    }

    private fun setRecording(link: Link, on: Boolean) {
        if (!(if (on) recorders.add(link) else recorders.remove(link))) return
        val name = recorders.lastOrNull()?.peer?.displayName
        recordingState.value = name
        if (name != null) Notifications.showRecording(context, name) else Notifications.cancelRecording(context)
    }

    private fun askOnScreen(question: Class<out Activity>, title: String) {
        val intent = Intent(context, question).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val control = ControlService.current.value
        when {
            // Um serviço de Acessibilidade pode abrir telas mesmo com o app fechado.
            control != null -> control.startActivity(intent)
            isAppVisible() -> context.startActivity(intent)
            else -> Notifications.showRequest(context, intent, title)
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

    /** Resposta à pergunta do Synand sobre câmera ou comandos. */
    fun onAnswer(allowed: Boolean) {
        val session = session?.takeIf { it !== confirmed } ?: return
        when {
            !allowed -> finish(session, EndReason.CONSENT_DENIED)
            session.kind == Kind.CAMERA -> CameraService.start(context)
            session.kind == Kind.COMMANDS -> {
                confirm(session)
                // Sem captura não há serviço em primeiro plano; o aviso com o botão de encerrar fica igual.
                Notifications.updateMirroring(context)
            }
        }
    }

    /** O serviço da câmera está no ar. */
    fun onCameraReady() {
        val session = session?.takeIf { it !== confirmed && it.kind == Kind.CAMERA }
        if (session == null) {
            CameraService.stop(context)
            return
        }
        val camera = CameraStream(context, session.frontCamera, { session.link.send(it) }) {
            main.post { finish(session, EndReason.FAILED) }
        }
        session.camera = camera
        confirm(session)
        camera.start()
        // O texto do aviso foi feito antes da confirmação.
        Notifications.updateMirroring(context)
    }

    private fun confirm(session: Session) {
        session.startedAtMs = System.currentTimeMillis()
        context.graph.sessionStarted(session.link)
        confirmed = session
        when (session.kind) {
            Kind.CAMERA -> cpuOn.acquire()
            Kind.COMMANDS -> Unit
            else -> screenOn.acquire()
        }
        Notifications.cancelRequest(context)
        status.value = State.Mirroring(session.link.peer.name, session.kind)
        session.sendState()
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

            override fun onCapturedContentResize(width: Int, height: Int) {
                if (session.kind == Kind.ONE_APP && width > 0 && height > 0) session.encoder?.onCapturedSize(Size(width, height))
            }
        }, main)
        session.projection = projection
        session.encoder = session.request?.let { request ->
            ScreenEncoder(context, projection, request, { session.link.send(it); audience.show(it) }) {
                main.post { finish(session, EndReason.FAILED) }
            }
        }
        confirm(session)
        session.encoder?.start()
        if (session.kind == Kind.SOUND) setAudio(session, true)
    }

    fun onProjectionFailed() {
        session?.let { finish(it, EndReason.FAILED) }
    }

    /** Encerra a sessão do convidado, se houver uma: o código dele foi revogado. */
    fun stopGuest() {
        audience.removeAll(EndReason.FINISHED) { it.peer.guest }
        session?.takeIf { it.link.peer.guest }?.let { finish(it, EndReason.FINISHED) }
    }

    /** O aparelho deixou de ser pareado: se estiver vendo esta tela, para agora. */
    fun stopPeer(fingerprint: String) {
        audience.removeAll(EndReason.FINISHED) { it.peer.fingerprint == fingerprint }
        session?.takeIf { it.link.peer.fingerprint == fingerprint }?.let { finish(it, EndReason.FINISHED) }
    }

    private fun handle(link: Link, message: Message) {
        // Despareado com a conexão ainda aberta: não vale mais nada do que ele mandar.
        if (!link.peer.guest && context.graph.peers.find(link.peer.fingerprint) == null) {
            link.close()
            return
        }
        if (message is Message.StartMirror) {
            begin(link, if (message.singleApp) Kind.ONE_APP else Kind.SCREEN, message)
            return
        }
        if (message is Message.StartAudio) {
            begin(link, Kind.SOUND)
            return
        }
        if (message is Message.StartCamera) {
            if (!link.peer.guest) begin(link, Kind.CAMERA, frontCamera = message.front)
            return
        }
        if (message is Message.StartRemote) {
            if (!link.peer.guest) begin(link, Kind.COMMANDS)
            return
        }
        if (message is Message.Focus) {
            if (!link.peer.guest) context.graph.focus.onPeer(message.on)
            return
        }
        if (message is Message.Look) {
            if (!link.peer.guest) context.graph.look.onPeer(message, link.peer.displayName)
            return
        }
        if (message is Message.Invite) {
            if (!link.peer.guest) link.send(Message.InviteReply(onInvite(link, message)))
            return
        }
        if (message is Message.Feature && message.kind == "resume") {
            if (!link.peer.guest) resume(link, message)
            return
        }
        if (message is Message.Feature) {
            if (!link.peer.guest && !audience.has(link)) {
                context.graph.onFeature(link.peer, message, onDevice = true) { link.send(it) }
            }
            return
        }
        // Arquivos e área de transferência andam mesmo sem espelhamento, com confirmação.
        if (context.graph.inbox.handle(link, message)) return
        if (message is Message.Ring) {
            if (!link.peer.guest) ring()
            return
        }
        if (audience.has(link) || audience.asking.value === link) {
            handleSpectator(link, message)
            return
        }
        val session = session?.takeIf { it.link === link } ?: return
        val control = session === confirmed && !link.peer.guest && session.kind.control
        when (message) {
            is Message.End -> finish(session, null)
            is Message.RequestKeyFrame -> {
                session.encoder?.refresh()
                session.camera?.refresh()
            }
            is Message.CameraControl -> if (session === confirmed) session.camera?.control(message.action)
            is Message.Press -> if (control) ControlService.current.value?.press(message.button)
            is Message.Dim -> if (control) {
                session.brightness = null
                ControlService.current.value?.dim(message.on)
            }
            is Message.DimLevel -> if (control) {
                session.brightness = null
                ControlService.current.value?.dimLevel(message.level)
            }
            is Message.Lock -> if (control) ControlService.current.value?.lock()
            is Message.RemoteKey -> if (control) {
                ControlService.current.value?.tvKey(message.key)
                session.sendLevels()
            }
            is Message.Pointer -> if (control) ControlService.current.value?.pointer(message)
            is Message.Orientation -> if (control) ControlService.current.value?.orientation(message.mode)
            is Message.Cursor -> if (control) ControlService.current.value?.cursor(message)
            is Message.Highlight -> if (control) ControlService.current.value?.highlight(message)
            is Message.HandOver -> if (control) {
                val known = context.graph.peers.find(message.fingerprint) != null && session.kind == Kind.SCREEN
                if (known) handOver.allow(message.fingerprint)
                link.send(Message.HandOverReply(known))
            }
            is Message.SetVolume -> if (control) setMusicVolume(context, message.percent)
            is Message.SetBrightness -> if (control) {
                session.brightness = message.percent
                ControlService.current.value?.brightness(message.percent)
            }
            is Message.AppListRequest -> if (control) background.launch { link.send(Message.AppList(installedApps(context))) }
            is Message.OpenApp -> if (control) openApp(message.packageName)
            is Message.MediaWatch -> if (control) {
                if (message.on) media(session).start() else session.media?.stop()
            }
            is Message.MediaCommand -> if (control) media(session).command(message)
            is Message.NotificationWatch -> if (control) watchNotifications(link, message.on)
            is Message.NotificationOpen -> if (control) NotificationRelay.open(message.key)
            is Message.TextInput -> if (control) SynandKeyboard.current?.type(message)
            is Message.Quality -> if (session === confirmed) session.encoder?.setQuality(message)
            is Message.SetAudio -> if (session === confirmed && session.projection != null) setAudio(session, message.enabled)
            is Message.Recording -> setRecording(link, message.on)
            is Message.Invert -> if (control) invert(session)
            else -> Unit
        }
    }

    /** Este aparelho está com a tela nas mãos de [fingerprint], numa sessão aceita e com o toque ligado? */
    fun isControlledBy(fingerprint: String): Boolean = ControlService.current.value != null &&
        confirmed?.let { it.link.peer.fingerprint == fingerprint && !it.link.peer.guest && it.kind.control } == true

    /** Quem assiste não manda nada na sessão: nem toque, nem som, nem qualidade. */
    private fun handleSpectator(link: Link, message: Message) {
        when (message) {
            is Message.End -> {
                setRecording(link, false)
                audience.remove(link, null)
                if (audience.asking.value == null) Notifications.cancelRequest(context)
            }
            is Message.RequestKeyFrame -> audience.refresh()
            is Message.SetAudio -> if (message.enabled) link.send(Message.AudioState(false, ""))
            is Message.Recording -> if (audience.has(link)) setRecording(link, message.on)
            else -> Unit
        }
    }

    /** Outro aparelho pede para este abrir a tela ou o som dele, ou continuar a sessão que ele tinha. */
    private fun onInvite(link: Link, invite: Message.Invite): InviteAnswer {
        val graph = context.graph
        val target = if (invite.mode == InviteMode.CONTINUE) invite.fingerprint else link.peer.fingerprint
        val peer = graph.peers.find(target) ?: return InviteAnswer.UNKNOWN_DEVICE
        if (graph.viewing.value || session != null) return InviteAnswer.BUSY
        val open = if (invite.mode == InviteMode.SCAN) {
            PaperActivity.intent(context, target)
        } else {
            ViewerActivity.intent(
                context, target,
                watchOnly = invite.mode == InviteMode.WATCH,
                mode = if (invite.mode == InviteMode.LISTEN) ViewerMode.SPEAKER else ViewerMode.CONTROL,
            )
        }
        val intent = open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val control = ControlService.current.value
        when {
            control != null -> control.startActivity(intent)
            isAppVisible() -> context.startActivity(intent)
            else -> {
                Notifications.showInvite(context, intent, peer.displayName, invite.mode)
                return InviteAnswer.NEEDS_TAP
            }
        }
        return InviteAnswer.OPENED
    }

    /** O novo aparelho entra no lugar do antigo sem outra pergunta: quem controlava autorizou. */
    private fun continueWith(session: Session, link: Link, request: Message.StartMirror) {
        val old = session.link
        session.audio?.stop()
        session.audio = null
        session.media?.stop()
        session.media = null
        session.brightness = null
        setRecording(old, false)
        NotificationRelay.sink = null
        ControlService.current.value?.reset()
        logAccess(session)
        session.startedAtMs = System.currentTimeMillis()
        session.link = link
        context.graph.sessionEnded(old)
        context.graph.sessionStarted(link)
        old.end(EndReason.FINISHED)
        session.sendState()
        session.encoder?.retarget(request)
        status.value = State.Mirroring(link.peer.name)
        Notifications.updateMirroring(context)
    }

    /**
     * A conexão caiu sem despedida. A captura continua por um instante, à espera do mesmo aparelho: o Wi-Fi oscilar
     * não pode custar outra pergunta. Ninguém recebe imagem enquanto isso, e o botão de encerrar segue valendo.
     */
    private fun lost(session: Session) {
        if (session !== confirmed || session.kind != Kind.SCREEN || session.link.peer.guest) {
            finish(session, null)
            return
        }
        val gone = session.link
        session.audio?.stop()
        session.audio = null
        session.brightness = null
        NotificationRelay.sink = null
        ControlService.current.value?.reset()
        context.graph.nextVoice.stopAll()
        ui.launch {
            withTimeoutOrNull(RESUME_MS) {
                context.graph.peers.all.first { peers -> peers.none { it.fingerprint == gone.peer.fingerprint } }
            }
            if (session.link === gone) finish(session, null)
        }
    }

    /** O mesmo aparelho voltou depois de uma queda. Sem sessão para retomar, diz isso em vez de abrir uma pergunta. */
    private fun resume(link: Link, wanted: Message.Feature) {
        val open = session?.takeIf { it === confirmed && it.kind == Kind.SCREEN && it.link.peer.fingerprint == link.peer.fingerprint }
        val watching = confirmed?.takeIf { it !== open && it.kind == Kind.SCREEN }
        if (watching != null && audience.resume(link, watching.link.peer.displayName)) return
        link.send(Message.Feature("resume-result", 0, if (open != null) 1 else 0))
        if (open == null) return
        val old = open.link
        open.link = link
        context.graph.sessionEnded(old)
        context.graph.sessionStarted(link)
        old.close()
        open.sendState()
        open.encoder?.retarget(Message.StartMirror(wanted.a.toInt().coerceIn(320, 4096), wanted.b.toInt().coerceIn(320, 4096)))
    }

    private fun logAccess(session: Session) {
        if (session.startedAtMs == 0L) return
        val peer = session.link.peer
        context.graph.accessLog.add(
            AccessEntry(peer.displayName, session.startedAtMs, System.currentTimeMillis(), hosting = true, guest = peer.guest),
        )
    }

    private fun openApp(packageName: String) {
        // Só o serviço de Acessibilidade pode abrir telas com o Synand em segundo plano.
        val control = ControlService.current.value ?: return
        val intent = launchIntent(context, packageName) ?: return
        runCatching { control.startActivity(intent) }
    }

    private fun media(session: Session) = session.media ?: HostMedia(context) { session.link.send(it) }.also { session.media = it }

    private fun watchNotifications(link: Link, on: Boolean) {
        NotificationRelay.sink = null
        if (!on) return
        val sharing = when {
            !context.graph.preferences.shareNotifications.value -> NotificationSharing.OFF_THERE
            !NotificationRelay.hasAccess(context) -> NotificationSharing.NEEDS_PERMISSION
            else -> NotificationSharing.ON
        }
        if (sharing == NotificationSharing.ON) NotificationRelay.sink = link::send
        link.send(Message.NotificationAccess(sharing))
    }

    private fun setAudio(session: Session, enabled: Boolean) {
        if (!enabled) {
            session.audio?.stop()
            session.audio = null
            session.link.send(Message.AudioState(false, ""))
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            session.link.send(Message.AudioState(false, "permission"))
            Notifications.showAudioPermission(context)
            return
        }
        val projection = session.projection ?: return
        session.audio?.stop()
        val audio = HostAudio(projection, session.link::send) { state -> session.link.send(state) }
        session.audio = audio
        audio.start()
    }

    /** Troca quem controla: este aparelho passa a ver o outro, sem parear de novo. */
    private fun invert(session: Session) {
        val peer = session.link.peer
        session.link.send(Message.InvertAccepted)
        val intent = ViewerActivity.intent(context, peer.fingerprint)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        finish(session, EndReason.FINISHED)
        // Um respiro para o outro lado fechar a tela dele e voltar a aceitar conexão.
        main.postDelayed({ context.startActivity(intent) }, 600)
    }

    /** "Fazer tocar": vibra e toca para a pessoa encontrar o aparelho. */
    private fun ring() {
        val vibrator = context.getSystemService(Vibrator::class.java)
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1))
        runCatching {
            RingtoneManager.getRingtone(
                context,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            )?.play()
        }
        Notifications.showRing(context)
    }

    private fun begin(link: Link, kind: Kind, request: Message.StartMirror? = null, frontCamera: Boolean = false) {
        val guests = context.graph.guestTokens
        if (link.peer.guest && !guests.isActive) {
            link.end(EndReason.FINISHED)
            return
        }
        // Quem pede de novo desiste do pedido ou do lugar anterior.
        audience.removeAll(EndReason.FINISHED) { it !== link && it.peer.fingerprint == link.peer.fingerprint }
        val previous = session
        if (request != null && routeOf(link.peer.host) == Route.BLUETOOTH) {
            // Vídeo não cabe no Bluetooth.
            link.end(EndReason.FAILED)
            return
        }
        if (previous != null && previous === confirmed && kind == Kind.SCREEN && request != null && !link.peer.guest && handOver.redeem(link.peer.fingerprint)) {
            continueWith(previous, link, request)
            return
        }
        val canWatch = previous != null && previous === confirmed && previous.kind == Kind.SCREEN && !previous.link.isClosed &&
            previous.link.peer.fingerprint != link.peer.fingerprint && kind == Kind.SCREEN
        if (canWatch && audience.hasRoom) {
            audience.ask(link)
            endWithInvite(link) { audience.remove(link, EndReason.FINISHED) }
            askAudience()
            return
        }
        val busy = context.graph.viewing.value || context.graph.web.isActive ||
            (previous != null && previous.link.peer.fingerprint != link.peer.fingerprint && !previous.link.isClosed)
        if (busy) {
            link.end(EndReason.BUSY)
            return
        }
        previous?.let { finish(it, EndReason.FINISHED) }
        val next = Session(link, kind, request, frontCamera)
        session = next
        endWithInvite(link) { finish(next, EndReason.FINISHED) }
        status.value = State.AwaitingConsent(link.peer.name, kind)
        next.sendState()
        askConsent()
    }

    /** O convite vale até a hora mostrada na tela, inclusive para quem já entrou. */
    private fun endWithInvite(link: Link, end: () -> Unit) {
        if (link.peer.guest) main.postDelayed(end, context.graph.guestTokens.expiresAtMs - System.currentTimeMillis())
    }

    private fun finish(ending: Session, reason: EndReason?) {
        if (session !== ending) return
        session = null
        confirmed = null
        handOver.revoke()
        logAccess(ending)
        audience.clear()
        recorders.toList().forEach { setRecording(it, false) }
        context.graph.sessionEnded(ending.link)
        NotificationRelay.sink = null
        // Legendas e interfone não podem seguir com o microfone daqui depois da sessão.
        context.graph.nextVoice.stopAll()
        ending.media?.stop()
        ending.audio?.stop()
        ending.encoder?.stop()
        ending.camera?.stop()
        ending.projection?.stop()
        ControlService.current.value?.reset()
        screenOn.release()
        cpuOn.release()
        if (reason == null) ending.link.close() else ending.link.end(reason)
        context.stopService(Intent(context, MirrorService::class.java))
        CameraService.stop(context)
        Notifications.cancelMirroring(context)
        Notifications.cancelRequest(context)
        status.value = State.Idle
    }

    private fun Session.sendState() {
        link.send(
            Message.HostState(
                awaitingConsent = this !== confirmed,
                controlEnabled = ControlService.current.value != null && !link.peer.guest && kind.control,
            ),
        )
        link.send(statusMessage(context))
        sendLevels()
    }

    private fun Session.sendLevels() {
        if (this !== confirmed || link.peer.guest || !kind.control) return
        val now = currentLevels(context)
        link.send(brightness?.let { now.copy(brightness = it) } ?: now)
    }
}
