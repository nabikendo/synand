package io.github.nabikendo.synand.viewer

import android.app.Application
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.nabikendo.synand.PictureQuality
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.next.Macro
import io.github.nabikendo.synand.next.MacroStep
import io.github.nabikendo.synand.next.NextBackup
import io.github.nabikendo.synand.next.NextHost
import io.github.nabikendo.synand.next.VoiceAction
import io.github.nabikendo.synand.next.VoiceCommand
import io.github.nabikendo.synand.next.profileFor
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.host.ViewerAudio
import io.github.nabikendo.synand.statusMessage
import io.github.nabikendo.synand.tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.AccessEntry
import synand.core.AdaptiveQuality
import synand.core.AppEntry
import synand.core.Caps
import synand.core.DeniedException
import synand.core.DenyReason
import synand.core.DeviceKind
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.FULL_PRESSURE
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Link
import synand.core.MediaAction
import synand.core.Message
import synand.core.NotificationSharing
import synand.core.OrientationMode
import synand.core.Peer
import synand.core.PointerAction
import synand.core.CameraAction
import synand.core.RemoteButton
import synand.core.Route
import synand.core.SessionMeter
import synand.core.SessionProfile
import synand.core.Size
import synand.core.TextAction
import synand.core.TouchAction
import synand.core.TrafficSample
import synand.core.TvKey
import synand.core.qualityRequest
import synand.core.routeOf
import synand.core.savesBattery
import synand.core.toWireCoordinate
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

enum class Ending { FINISHED, UNREACHABLE, NOT_PAIRED, INCOMPATIBLE_VERSION, CONSENT_DENIED, BUSY, CAPTURE_STOPPED, FAILED, CONNECTION_LOST }

/** SPEAKER é só o som, sem imagem nem controle; COMMANDS, só o controle, sem imagem. A ordem vai no pedido de abrir a tela. */
enum class ViewerMode {
    CONTROL, TOUCHPAD, REMOTE, SPEAKER, COMMANDS, CAMERA, ONE_APP;

    /** Só para ver: não há onde tocar do outro lado. */
    val pictureOnly get() = this == CAMERA || this == ONE_APP
}

sealed interface ViewerPhase {
    data object Connecting : ViewerPhase
    data object AwaitingConsent : ViewerPhase
    data class Showing(val size: Size) : ViewerPhase
    /** Tocando aqui o som do outro aparelho. */
    data object Listening : ViewerPhase
    /** Comandando sem imagem. */
    data object Commanding : ViewerPhase
    data class Ended(val ending: Ending) : ViewerPhase
}

data class ViewerState(
    val peerName: String = "",
    val peerIsTablet: Boolean = false,
    val peerKind: DeviceKind = DeviceKind.PHONE,
    val phase: ViewerPhase = ViewerPhase.Connecting,
    val controlEnabled: Boolean = false,
    val dimmed: Boolean = false,
    val blackout: Boolean = false,
    val watchOnly: Boolean = false,
    val mode: ViewerMode = ViewerMode.CONTROL,
    val soundOn: Boolean = false,
    val soundProblem: String? = null,
    val volume: Float = 1f,
    val latencyMs: Long = -1,
    val fps: Int = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val peerVersion: String = "",
    val recording: Boolean = false,
    val orientationLocked: Boolean = false,
    val guest: Boolean = false,
    /** Recursos que o outro aparelho anunciou; ver Caps. */
    val capabilities: Int = 0,
    /** Volume e brilho do outro aparelho em porcentagem; -1 quando não dá para mudar. */
    val remoteVolume: Int = -1,
    val remoteBrightness: Int = -1,
    val apps: List<AppEntry>? = null,
    val media: Message.MediaState? = null,
    val notifications: NotificationSharing? = null,
    val route: Route = Route.WIFI,
    /** Imagem reduzida para poupar bateria. */
    val saving: Boolean = false,
    /** Dados trocados na sessão, e bateria gasta nela em pontos percentuais. */
    val bytes: Long = 0,
    val batteryUsed: Int? = null,
    val peerBatteryUsed: Int? = null,
    val caption: String = "",
    /** O perfil em uso: o do grupo do aparelho, ou o escolhido nesta sessão. */
    val profile: SessionProfile? = null,
    /** Ações já gravadas na macro; null fora da gravação. */
    val macroActions: Int? = null,
    /** Nome da macro que está repetindo. */
    val macroPlaying: String? = null,
    /** A conexão caiu e está voltando; a última imagem fica na tela. */
    val reconnecting: Boolean = false,
    /** Outro aparelho controla e este só assiste; o nome de quem controla. */
    val spectatorOf: String? = null,
    /** Quem assiste junto, quando é este que controla. */
    val audience: List<String> = emptyList(),
) {
    fun offers(capability: Int) = capabilities and capability != 0
    val canTouch get() = controlEnabled && !watchOnly && mayAct

    /** Convidado e quem assiste junto só recebem a imagem. */
    val mayAct get() = !guest && spectatorOf == null
}

/** Lado de quem vê e controla. Sobrevive a rotações da tela; termina quando a tela é fechada. */
class ViewerModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val status = MutableStateFlow(ViewerState())
    val state: StateFlow<ViewerState> = status

    val decoder = VideoDecoder(
        requestKeyFrame = { link?.send(Message.RequestKeyFrame) },
        onFailure = { end(Ending.FAILED) },
    )
    private val audio = ViewerAudio()
    private var adaptive = AdaptiveQuality()
    private var batteryWarned = false
    private var framesThisSecond = 0
    private var sessionStartedMs = 0L
    private var fingerprint: String = ""
    private val trafficSamples = mutableListOf<TrafficSample>()
    private var meter: SessionMeter? = null
    private var screen = Size(1280, 720)
    private var bytesBefore = 0L
    private var resumeReply: CompletableDeferred<Boolean?>? = null

    /** A sessão voltou de uma queda: som, tela apagada e notificações precisam ser pedidos de novo. */
    @Volatile
    private var resumed = false
    private var handOverReply: CompletableDeferred<Boolean>? = null

    @Volatile
    private var link: Link? = null
    private var attempt = 0
    private var recorder: MacroRecorder? = null
    private var macro: Job? = null

    private companion object {
        const val RECONNECT_MS = 20_000L
        const val RESUME_ANSWER_MS = 6_000L
        const val POINTER_COLOR = 0xFFFF3B30.toInt()
        val ANSWERS = setOf("help-result", "alarm-result", "task-result", "timer-end-result", "voice-result", "intercom-result")
    }

    fun connect(
        fingerprint: String,
        screen: Size,
        watchOnly: Boolean,
        mode: ViewerMode = ViewerMode.CONTROL,
        guestEndpoint: Endpoint? = null,
        guestToken: ByteArray? = null,
        guestName: String = "",
    ) {
        this.fingerprint = fingerprint
        this.screen = screen
        bytesBefore = 0
        resumed = false
        val peer = graph.peers.find(fingerprint)
        if (peer == null && guestEndpoint == null) {
            status.update { it.copy(phase = ViewerPhase.Ended(Ending.NOT_PAIRED)) }
            return
        }
        graph.host.stop()
        graph.web.stop()
        graph.setViewing(this, true)
        val profile = if (peer == null) null else profileFor(getApplication(), fingerprint)
        status.value = ViewerState(
            peerName = peer?.displayName ?: guestName.ifBlank { tr(R.string.aparelho_2) },
            peerIsTablet = peer?.isTablet ?: false,
            peerKind = peer?.kind ?: DeviceKind.PHONE,
            watchOnly = (watchOnly && mode != ViewerMode.COMMANDS) || mode.pictureOnly || guestEndpoint != null,
            capabilities = peer?.capabilities ?: 0,
            mode = mode,
            guest = guestEndpoint != null,
            soundOn = profile?.soundOn ?: graph.preferences.soundOn.value,
            blackout = profile?.privacyBlackout ?: graph.preferences.privacyBlackout.value,
            profile = profile,
        )
        link = null
        adaptive = AdaptiveQuality()
        batteryWarned = false
        trafficSamples.clear()
        val thisAttempt = ++attempt
        val endpoints = if (guestEndpoint != null) {
            listOf(guestEndpoint)
        } else {
            graph.endpointsOf(peer!!)
        }
        viewModelScope.launch {
            try {
                val opened = try {
                    open(endpoints, fingerprint, guestToken)
                } catch (denied: DeniedException) {
                    throw denied
                } catch (e: IOException) {
                    val fresh = if (guestEndpoint == null) graph.discovery.search(fingerprint)?.takeIf { it !in endpoints } else null
                    if (thisAttempt != attempt) throw e
                    val moved = fresh?.let { runCatching { open(listOf(it), fingerprint, guestToken) }.getOrNull() }
                    if (moved != null) {
                        moved
                    } else {
                        // Bluetooth é o último recurso e só carrega comandos.
                        if (mode != ViewerMode.COMMANDS || thisAttempt != attempt) throw e
                        val nearby = graph.bluetooth.open(fingerprint) ?: throw e
                        open(listOf(nearby), fingerprint, guestToken)
                    }
                }
                if (opened == null || thisAttempt != attempt) {
                    opened?.close()
                    return@launch
                }
                if (guestEndpoint == null) {
                    graph.peers.markUsed(fingerprint)
                    graph.peers.refresh(opened.peer.copy(lastSeenMs = System.currentTimeMillis()))
                }
                link = opened
                val route = routeOf(opened.peer.host)
                status.update { it.copy(capabilities = opened.peer.capabilities, route = route) }
                meter = SessionMeter(status.value.peerName, System.currentTimeMillis(), route)
                graph.sessionStarted(opened)
                opened.statusProvider = { statusMessage(getApplication()) }
                opened.start(Listener(opened))
                when (mode) {
                    ViewerMode.SPEAKER -> opened.send(Message.StartAudio)
                    ViewerMode.CAMERA -> opened.send(Message.StartCamera(front = false))
                    ViewerMode.COMMANDS -> opened.send(Message.StartRemote)
                    else -> {
                        val size = pictureSize(screen)
                        opened.send(Message.StartMirror(size.width, size.height, singleApp = mode == ViewerMode.ONE_APP))
                    }
                }
                opened.send(Message.StatusRequest)
                sessionStartedMs = System.currentTimeMillis()
                startMonitors(opened, thisAttempt)
            } catch (denied: DeniedException) {
                val ending = if (denied.reason == DenyReason.NOT_PAIRED) Ending.NOT_PAIRED else Ending.INCOMPATIBLE_VERSION
                if (thisAttempt == attempt) end(ending)
            } catch (_: IOException) {
                if (thisAttempt == attempt) end(Ending.UNREACHABLE)
            }
        }
    }

    private suspend fun open(endpoints: List<Endpoint>, fingerprint: String, token: ByteArray?): Link? =
        withContext(Dispatchers.IO) {
            val candidate = graph.client.connect(endpoints, fingerprint, graph.server.port, token)
            if (isActive) candidate else candidate.close().let { null }
        }

    /**
     * O Wi-Fi oscilou: procura o mesmo aparelho e retoma a sessão sem perguntar de novo. Só para quem mostra a tela
     * inteira. Um aparelho na 0.8.0 não conhece o pedido e não responde; aí vale o aviso de sempre.
     */
    private fun reconnect(source: Link) {
        val thisAttempt = attempt
        bytesBefore += source.bytesIn.get() + source.bytesOut.get()
        status.update { it.copy(reconnecting = true, bytes = bytesBefore, fps = 0, controlEnabled = false, orientationLocked = false, dimmed = false, caption = "") }
        viewModelScope.launch {
            stopReplay()
            graph.nextVoice.stopAll()
            graph.sessionEnded(source)
            val back = withTimeoutOrNull(RECONNECT_MS) { findAgain(thisAttempt) }
            if (thisAttempt != attempt) return@launch
            if (back == null) {
                link?.takeIf { it !== source }?.close()
                status.update { it.copy(reconnecting = false) }
                end(Ending.CONNECTION_LOST)
                return@launch
            }
            graph.sessionStarted(back)
            status.update { it.copy(reconnecting = false, route = routeOf(back.peer.host)) }
            back.send(Message.StatusRequest)
            startMonitors(back, thisAttempt)
        }
    }

    /** null quando o outro lado respondeu que não há mais sessão, ou não sabe retomar. */
    private suspend fun findAgain(thisAttempt: Int): Link? {
        var round = 0
        while (thisAttempt == attempt) {
            val peer = graph.peers.find(fingerprint) ?: return null
            val places = graph.endpointsOf(peer) + listOfNotNull(if (++round % 3 == 0) graph.discovery.search(fingerprint) else null)
            val opened = try {
                open(places.distinct(), fingerprint, null)
            } catch (_: DeniedException) {
                return null
            } catch (_: IOException) {
                null
            }
            if (opened == null) {
                delay(700)
                continue
            }
            if (thisAttempt != attempt) {
                opened.close()
                return null
            }
            val reply = CompletableDeferred<Boolean?>().also { resumeReply = it }
            resumed = true
            link = opened
            opened.statusProvider = { statusMessage(getApplication()) }
            opened.start(Listener(opened))
            val size = pictureSize(screen)
            opened.send(Message.Feature("resume", size.width.toLong(), size.height.toLong()))
            var answered = false
            val accepted = withTimeoutOrNull(RESUME_ANSWER_MS) { reply.await().also { answered = true } }
            when {
                accepted == true -> return opened
                // Caiu de novo antes de responder: continua tentando.
                answered && accepted == null -> continue
                else -> return null
            }
        }
        return null
    }

    /** A tela daqui, com o lado comprido na largura. O limite de cada qualidade vai depois, em [startMonitors]. */
    private fun pictureSize(screen: Size) = Size(maxOf(screen.width, screen.height), minOf(screen.width, screen.height))

    /** Latência, quadros por segundo, tráfego e qualidade adaptativa, uma vez por segundo. */
    private fun startMonitors(opened: Link, thisAttempt: Int) {
        viewModelScope.launch {
            var lastBytes = 0L
            var own = ownStatus()
            // É o que o outro lado já faz sem pedido nenhum.
            var asked = qualityRequest(AdaptiveQuality.LEVELS.last(), saving = false)
            var seq = 0L
            while (thisAttempt == attempt && link === opened) {
                delay(1_000)
                if (thisAttempt != attempt || link !== opened || opened.isClosed) break
                opened.send(Message.Ping(++seq, System.currentTimeMillis()))
                val fps = framesThisSecond
                framesThisSecond = 0
                val total = opened.bytesIn.get() + opened.bytesOut.get()
                trafficSamples += TrafficSample(System.currentTimeMillis(), (total - lastBytes).coerceAtLeast(0))
                lastBytes = total
                val meter = meter
                val now = status.value
                meter?.latency(now.latencyMs)
                meter?.own?.sample(own.battery, own.charging)
                if (now.battery >= 0) meter?.peer?.sample(now.battery, now.charging)
                val saving = savesBattery(
                    now.profile?.eco ?: graph.preferences.eco.value, own.battery, own.charging,
                    now.battery, now.charging,
                    powerSaver = io.github.nabikendo.synand.powerSaverOn(getApplication()),
                )
                status.update {
                    it.copy(fps = fps, bytes = bytesBefore + total, saving = saving, batteryUsed = meter?.own?.used, peerBatteryUsed = meter?.peer?.used)
                }
                if (now.phase is ViewerPhase.Showing) {
                    val auto = graph.preferences.quality.value == PictureQuality.AUTO
                    if (auto) adaptive.onSample(now.latencyMs, fps.toDouble(), System.currentTimeMillis())
                    val general = qualityRequest(if (auto) adaptive.level else AdaptiveQuality.LEVELS.last(), saving)
                    val light = graph.preferences.quality.value == PictureQuality.LIGHT
                    val base = if (light) general.copy(maxLong = minOf(general.maxLong, 1280), maxShort = minOf(general.maxShort, 720)) else general
                    // Baixa latência (109) troca resolução por velocidade; tela rápida pede
                    // até 120 quadros (125) quando o outro aparelho também é novo.
                    val lowLatency = io.github.nabikendo.synand.next.NextPrefs
                        .getBoolean(getApplication(), "low_latency", false)
                    val refresh = runCatching {
                        getApplication<Application>()
                            .getSystemService(android.hardware.display.DisplayManager::class.java)
                            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
                    }.getOrDefault(60f)
                    val wanted = when {
                        now.profile != null -> now.profile.quality(saving, refresh, now.offers(Caps.NEXT))
                        saving -> base
                        lowLatency -> Message.Quality(4_000, 1280, 720, maxFps = 60)
                        refresh > 61f && now.offers(Caps.NEXT) ->
                            base.copy(maxFps = refresh.toInt().coerceIn(90, 120))
                        else -> base
                    }
                    if (wanted != asked) {
                        opened.send(wanted)
                        asked = wanted
                    }
                }
                if (seq % 15L == 0L) {
                    opened.send(Message.StatusRequest)
                    own = ownStatus()
                }
            }
        }
    }

    private suspend fun ownStatus() = withContext(Dispatchers.IO) { statusMessage(getApplication()) }

    /** "Toque aqui": mostra um lugar na tela do outro aparelho, sem tocar nele. */
    fun highlight(x: Float, y: Float) {
        if (!status.value.canTouch) return
        link?.send(Message.Highlight((x.coerceIn(0f, 1f) * 65535).toInt(), (y.coerceIn(0f, 1f) * 65535).toInt()))
    }

    /** Passa a sessão para [target], outro aparelho pareado dos dois lados. Esta tela fecha quando ele assumir. */
    fun handOver(target: Peer) {
        val source = link ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val reply = CompletableDeferred<Boolean>().also { handOverReply = it }
            source.send(Message.HandOver(target.fingerprint))
            val ready = withTimeoutOrNull(5_000) { reply.await() } ?: false
            val message = if (!ready) {
                app.getString(R.string.hand_over_unknown, target.displayName, status.value.peerName)
            } else {
                when (graph.invite(target, InviteMode.CONTINUE, fingerprint)) {
                    InviteAnswer.OPENED -> app.getString(R.string.hand_over_done, target.displayName)
                    InviteAnswer.NEEDS_TAP -> app.getString(R.string.invite_needs_tap, target.displayName)
                    InviteAnswer.BUSY -> app.getString(R.string.ended_busy, target.displayName)
                    InviteAnswer.UNKNOWN_DEVICE -> app.getString(R.string.hand_over_unknown, status.value.peerName, target.displayName)
                    null -> app.getString(R.string.ended_unreachable, target.displayName)
                }
            }
            graph.inbox.events.tryEmit(message)
        }
    }

    /** O que a pessoa faz no outro aparelho: vai para lá e, gravando, também para a macro. */
    private fun act(message: Message) {
        link?.send(message)
        val recorder = recorder ?: return
        recorder.add(message)
        if (status.value.macroActions != recorder.actions) status.update { it.copy(macroActions = recorder.actions) }
    }

    fun startMacro() {
        stopReplay()
        recorder = MacroRecorder()
        status.update { it.copy(macroActions = 0) }
    }

    fun finishMacro(): List<MacroStep> {
        val steps = recorder?.steps?.toList().orEmpty()
        recorder = null
        status.update { it.copy(macroActions = null) }
        return steps
    }

    fun replay(macro: Macro, times: Int) {
        stopReplay()
        this.macro = viewModelScope.launch {
            val fingers = mutableMapOf<Int, Message.Touch>()
            status.update { it.copy(macroPlaying = macro.name) }
            try {
                repeat(times) { round ->
                    if (round > 0) delay(800)
                    for (step in macro.steps) {
                        delay(step.delayMs)
                        if (!status.value.canTouch) return@launch
                        val message = step.toMessage() ?: continue
                        if (message is Message.Touch) {
                            if (message.action == TouchAction.UP) fingers -= message.pointer else fingers[message.pointer] = message
                        }
                        link?.send(message)
                    }
                }
            } finally {
                // Parada no meio de um gesto, não deixa o dedo apertado lá.
                fingers.values.forEach { link?.send(it.copy(action = TouchAction.UP)) }
                status.update { it.copy(macroPlaying = null) }
            }
        }
    }

    fun stopReplay() {
        macro?.cancel()
        macro = null
    }

    fun touch(event: MotionEvent, width: Int, height: Int) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) stopReplay()
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            cursor(event.x / width, event.y / height)
        }
        fun send(action: TouchAction, index: Int) = act(
            Message.Touch(
                action,
                event.getPointerId(index),
                toWireCoordinate(event.getX(index), width),
                toWireCoordinate(event.getY(index), height),
                event.eventTime,
            ),
        )
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (status.value.canTouch) send(TouchAction.DOWN, event.actionIndex)
            MotionEvent.ACTION_MOVE -> if (status.value.canTouch) repeat(event.pointerCount) { send(TouchAction.MOVE, it) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> send(TouchAction.UP, event.actionIndex)
            MotionEvent.ACTION_CANCEL -> repeat(event.pointerCount) { send(TouchAction.UP, it) }
        }
    }

    /** Toque sintético do touchpad/controle, em coordenadas proporcionais. */
    fun syntheticTouch(action: TouchAction, x: Float, y: Float, pointer: Int = 0) {
        if (!status.value.canTouch && action == TouchAction.DOWN) return
        act(
            Message.Touch(
                action, pointer,
                (x.coerceIn(0f, 1f) * 65535).toInt(), (y.coerceIn(0f, 1f) * 65535).toInt(),
                System.currentTimeMillis(),
            ),
        )
    }

    /** Mostra na tela do outro aparelho onde está o cursor, se a pessoa quiser. */
    fun cursor(x: Float, y: Float) {
        if (!graph.preferences.cursorThere.value || !status.value.canTouch || !status.value.offers(Caps.CURSOR)) return
        link?.send(Message.Cursor((x.coerceIn(0f, 1f) * 65535).toInt(), (y.coerceIn(0f, 1f) * 65535).toInt(), visible = true))
    }

    fun setCursorThere(on: Boolean) {
        graph.preferences.setCursorThere(on)
        if (!on) link?.send(Message.Cursor(0, 0, visible = false))
    }

    fun setRemoteVolume(percent: Int) {
        if (!status.value.canTouch || percent == status.value.remoteVolume) return
        act(Message.SetVolume(percent))
        status.update { it.copy(remoteVolume = percent) }
    }

    fun setRemoteBrightness(percent: Int) {
        if (!status.value.canTouch || percent == status.value.remoteBrightness) return
        act(Message.SetBrightness(percent))
        // O outro lado só guarda um ajuste de brilho por vez.
        status.update { it.copy(remoteBrightness = percent, dimmed = false, blackout = false) }
    }

    fun askApps() {
        if (status.value.canTouch) link?.send(Message.AppListRequest)
    }

    fun openApp(packageName: String) {
        if (status.value.canTouch) act(Message.OpenApp(packageName))
    }

    fun watchMedia(on: Boolean) {
        link?.send(Message.MediaWatch(on))
        if (!on) status.update { it.copy(media = null) }
    }

    fun media(action: MediaAction, positionMs: Long = 0, extra: String = "") {
        if (status.value.canTouch) act(Message.MediaCommand(action, positionMs, extra))
    }

    /** Pede ou dispensa as notificações do outro aparelho. */
    fun setPeerNotifications(on: Boolean) {
        graph.preferences.setPeerNotifications(on)
        link?.send(Message.NotificationWatch(on))
        if (!on) {
            status.update { it.copy(notifications = null) }
            Notifications.cancelAllPeer(getApplication())
        }
    }

    /** A pessoa tocou aqui numa notificação de lá. */
    fun openNotification(key: String) {
        if (status.value.canTouch) link?.send(Message.NotificationOpen(key))
    }

    fun press(button: RemoteButton) {
        if (status.value.canTouch) act(Message.Press(button))
    }

    fun tvKey(key: TvKey) {
        if (status.value.canTouch) act(Message.RemoteKey(key))
    }

    fun toggleDim() {
        val on = !status.value.dimmed
        link?.send(Message.Dim(on))
        status.update { it.copy(dimmed = on) }
    }

    fun setBlackout(on: Boolean) {
        link?.send(Message.DimLevel(if (on) 0f else 1f))
        status.update { it.copy(blackout = on, dimmed = false) }
    }

    fun setWatchOnly(on: Boolean) = status.update { it.copy(watchOnly = on) }
    fun setMode(mode: ViewerMode) = status.update { it.copy(mode = mode) }

    /** Troca o perfil só desta sessão; null volta aos ajustes gerais. O pedido de qualidade sai em até um segundo. */
    fun setProfile(profile: SessionProfile?) {
        status.update { it.copy(profile = profile) }
        val sound = profile?.soundOn ?: graph.preferences.soundOn.value
        val blackout = profile?.privacyBlackout ?: graph.preferences.privacyBlackout.value
        if (sound != status.value.soundOn) setSound(sound)
        if (blackout != status.value.blackout) setBlackout(blackout)
    }

    fun setSound(on: Boolean) {
        status.update { it.copy(soundOn = on, soundProblem = null) }
        link?.send(Message.SetAudio(on))
    }

    fun setVolume(value: Float) {
        audio.volume = value
        status.update { it.copy(volume = value) }
    }

    fun sendText(text: String) {
        if (text.isNotEmpty()) link?.send(Message.TextInput(TextAction.INSERT, text))
    }

    fun textKey(action: TextAction) {
        link?.send(Message.TextInput(action, ""))
    }

    fun pointer(action: PointerAction, x: Float, y: Float, pressure: Float = 1f) {
        link?.send(
            Message.Pointer(
                action,
                (x.coerceIn(0f, 1f) * 65535).toInt(), (y.coerceIn(0f, 1f) * 65535).toInt(),
                POINTER_COLOR,
                (pressure.coerceIn(0f, 1f) * FULL_PRESSURE).toInt(),
            ),
        )
    }

    fun setOrientationLocked(locked: Boolean, landscape: Boolean) {
        link?.send(
            Message.Orientation(
                when {
                    !locked -> OrientationMode.FREE
                    landscape -> OrientationMode.LANDSCAPE
                    else -> OrientationMode.PORTRAIT
                },
            ),
        )
        status.update { it.copy(orientationLocked = locked) }
    }

    fun setRecording(on: Boolean) {
        link?.send(Message.Recording(on))
        status.update { it.copy(recording = on) }
    }

    fun invert() {
        if (status.value.canTouch) link?.send(Message.Invert)
    }

    fun camera(action: CameraAction) {
        link?.send(Message.CameraControl(action))
    }

    fun currentLink(): Link? = link

    /** Recurso da versão nova nesta sessão; aparelho antigo não anuncia Caps.NEXT e nada vai. */
    fun sendFeature(feature: Message.Feature) {
        if (!status.value.offers(Caps.NEXT) || !status.value.mayAct) return
        if (feature.data.isEmpty() && feature.kind != "voice-listen" && feature.kind != "intercom") act(feature) else link?.send(feature)
    }

    /** Faz aqui o que foi falado e diz o que aconteceu (29). */
    fun voice(command: VoiceCommand): String {
        if (!status.value.canTouch) return tr(R.string.o_controle_esta_desligado_nesta_sessao)
        val next = status.value.offers(Caps.NEXT)
        val done = tr(R.string.feito_2, command.action.label?.lowercase())
        fun task(id: Long, value: Long = 0): String? =
            if (next) null.also { act(Message.Feature("task", id, value)) } else tr(R.string.o_outro_aparelho_esta_numa_versao)
        when (command.action) {
            VoiceAction.BACK -> press(RemoteButton.BACK)
            VoiceAction.HOME -> press(RemoteButton.HOME)
            VoiceAction.RECENTS -> press(RemoteButton.RECENTS)
            VoiceAction.NOTIFICATIONS -> press(RemoteButton.NOTIFICATIONS)
            VoiceAction.LOCK -> act(Message.Lock)
            VoiceAction.OPEN_APP -> {
                if (command.argument.isBlank()) return tr(R.string.diga_tambem_o_nome_do_app)
                if (!next) return tr(R.string.o_outro_aparelho_esta_numa_versao)
                act(Message.Feature("task", NextHost.TASK_OPEN_APP, 0, command.argument))
                return tr(R.string.procurando_2, command.argument)
            }
            VoiceAction.TORCH_ON -> task(NextHost.TASK_TORCH, 1)?.let { return it }
            VoiceAction.TORCH_OFF -> task(NextHost.TASK_TORCH, 0)?.let { return it }
            VoiceAction.VOLUME_UP -> tvKey(TvKey.VOLUME_UP)
            VoiceAction.VOLUME_DOWN -> tvKey(TvKey.VOLUME_DOWN)
            VoiceAction.MUTE -> tvKey(TvKey.MUTE)
            VoiceAction.UNMUTE -> setRemoteVolume(50)
            VoiceAction.MEDIA_PLAY_PAUSE -> tvKey(TvKey.PLAY_PAUSE)
            VoiceAction.MEDIA_NEXT -> media(MediaAction.NEXT)
            VoiceAction.MEDIA_PREVIOUS -> media(MediaAction.PREVIOUS)
            VoiceAction.SCROLL_DOWN -> return swipe(0.75f, 0.3f).let { tr(R.string.rolando_para_baixo) }
            VoiceAction.SCROLL_UP -> return swipe(0.3f, 0.75f).let { tr(R.string.rolando_para_cima) }
            VoiceAction.TAP_CENTER -> {
                syntheticTouch(TouchAction.DOWN, 0.5f, 0.5f)
                syntheticTouch(TouchAction.UP, 0.5f, 0.5f)
                return tr(R.string.toque_no_centro)
            }
            VoiceAction.HELP -> if (next) act(Message.Feature("help", 1, 60, graph.deviceName())) else return tr(R.string.o_outro_aparelho_esta_numa_versao)
            VoiceAction.VIBRATE -> task(NextHost.TASK_VIBRATE, 1_500)?.let { return it }
            VoiceAction.ALARM -> if (next) act(Message.Feature("alarm", 1, System.currentTimeMillis() + 5_000, tr(R.string.alarme_do_synand))) else return tr(R.string.o_outro_aparelho_esta_numa_versao)
            VoiceAction.END_SESSION -> disconnect()
            VoiceAction.CONNECT -> return tr(R.string.voce_ja_esta_em, status.value.peerName)
            VoiceAction.BACKUP -> {
                viewModelScope.launch { graph.inbox.events.tryEmit(NextBackup.run(getApplication())) }
                return tr(R.string.comecando_o_backup_de_fotos)
            }
            VoiceAction.BATTERY -> return if (status.value.battery >= 0) "${status.value.peerName}: ${status.value.battery}%." else tr(R.string.o_outro_aparelho_nao_informa_a)
            VoiceAction.UNKNOWN -> return tr(R.string.nao_entendi_tente_de_outro_jeito)
        }
        return done
    }

    /** Arrasta pelo meio da tela, no tempo de um dedo. */
    fun swipe(from: Float, to: Float, x: Float = 0.5f) {
        viewModelScope.launch {
            syntheticTouch(TouchAction.DOWN, x, from)
            repeat(8) { step ->
                delay(16)
                syntheticTouch(TouchAction.MOVE, x, from + (to - from) * (step + 1) / 8)
            }
            syntheticTouch(TouchAction.UP, x, to)
        }
    }

    /** Guarda a última imagem da sessão para o cartão do aparelho. */
    fun saveLastImage(bitmap: Bitmap) {
        if (fingerprint.isEmpty() || status.value.guest) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val scaled = Bitmap.createScaledBitmap(bitmap, 360, (360f * bitmap.height / bitmap.width).toInt().coerceAtLeast(1), true)
                FileOutputStream(graph.peers.lastImageFile(fingerprint)).use {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 72, it)
                }
            }
        }
    }

    fun lockAndDisconnect() {
        link?.send(Message.Lock)
        disconnect()
    }

    fun disconnect() {
        attempt++
        link?.end(EndReason.FINISHED)
        end(Ending.FINISHED)
        // Quem fecha uma sessão que já tinha caído também quer sair da tela.
        status.update { it.copy(phase = ViewerPhase.Ended(Ending.FINISHED)) }
    }

    override fun onCleared() {
        attempt++
        link?.end(EndReason.FINISHED)
        decoder.release()
        audio.release()
        graph.setViewing(this, false)
        graph.sessionEnded(link)
        graph.releaseBluetooth()
        SpeakerService.stop(getApplication())
        Notifications.cancelAllPeer(getApplication())
    }

    private fun end(ending: Ending) {
        stopReplay()
        graph.nextVoice.stopAll()
        val phase = status.value.phase
        val wasShowing = phase is ViewerPhase.Showing || phase is ViewerPhase.Listening || phase is ViewerPhase.Commanding
        status.update { if (it.phase is ViewerPhase.Ended) it else it.copy(phase = ViewerPhase.Ended(ending), recording = false, reconnecting = false) }
        graph.setViewing(this, false)
        graph.sessionEnded(link)
        if (phase is ViewerPhase.Listening) SpeakerService.stop(getApplication())
        Notifications.cancelAllPeer(getApplication())
        if (wasShowing && sessionStartedMs > 0) {
            graph.accessLog.add(
                AccessEntry(status.value.peerName, sessionStartedMs, System.currentTimeMillis(), hosting = false, guest = status.value.guest),
            )
            graph.accessLog.saveTraffic(trafficSamples)
            meter?.report(System.currentTimeMillis(), status.value.bytes)?.let(graph.accessLog::saveReport)
            sessionStartedMs = 0
        }
    }

    private inner class Listener(private val source: Link) : Link.Listener {
        override fun onMessage(message: Message) {
            if (source !== link) return
            if (graph.inbox.handle(source, message)) return
            when (message) {
                is Message.HostState -> status.update {
                    val waiting = message.awaitingConsent && it.phase is ViewerPhase.Connecting
                    val starts = !message.awaitingConsent && it.mode == ViewerMode.COMMANDS &&
                        (it.phase is ViewerPhase.Connecting || it.phase is ViewerPhase.AwaitingConsent)
                    it.copy(
                        controlEnabled = message.controlEnabled,
                        phase = when {
                            waiting -> ViewerPhase.AwaitingConsent
                            starts -> ViewerPhase.Commanding
                            else -> it.phase
                        },
                    )
                }
                is Message.Status -> {
                    status.update {
                        it.copy(
                            battery = message.battery, charging = message.charging,
                            peerVersion = message.appVersion, peerKind = message.kind,
                        )
                    }
                    if (!status.value.guest) {
                        graph.peers.setHealth(fingerprint, message)
                        graph.peers.update(fingerprint) { peer ->
                            peer.copy(
                                battery = message.battery, charging = message.charging,
                                appVersion = message.appVersion, kind = message.kind,
                                lastSeenMs = System.currentTimeMillis(),
                            )
                        }
                        val low = message.battery in 0..15 && !message.charging
                        val warn = low && !batteryWarned
                        batteryWarned = low
                        if (warn) {
                            graph.inbox.events.tryEmit(
                                getApplication<Application>().getString(
                                    io.github.nabikendo.synand.R.string.battery_low,
                                    status.value.peerName, message.battery,
                                ),
                            )
                        }
                    }
                }
                is Message.Pong -> {
                    val latency = System.currentTimeMillis() - message.sentMs
                    status.update { it.copy(latencyMs = latency) }
                    if (!status.value.guest) graph.peers.setLatency(fingerprint, latency)
                }
                is Message.VideoConfig -> {
                    decoder.configure(message)
                    val first = status.value.phase !is ViewerPhase.Showing || resumed
                    resumed = false
                    status.update { it.copy(phase = ViewerPhase.Showing(Size(message.width, message.height))) }
                    if (first && status.value.mode != ViewerMode.CAMERA) {
                        if (status.value.soundOn) source.send(Message.SetAudio(true))
                        if (status.value.blackout) source.send(Message.DimLevel(0f))
                        if (graph.preferences.peerNotifications.value && status.value.offers(Caps.NOTIFICATIONS) && status.value.mayAct && !status.value.mode.pictureOnly) {
                            source.send(Message.NotificationWatch(true))
                        }
                    }
                }
                is Message.VideoFrame -> {
                    framesThisSecond++
                    decoder.submit(message)
                }
                is Message.AudioConfig -> audio.configure(message)
                is Message.AudioFrame -> audio.submit(message)
                is Message.HandOverReply -> handOverReply?.complete(message.ready)
                is Message.AudioState -> {
                    val before = status.value
                    val starts = before.mode == ViewerMode.SPEAKER && before.phase !is ViewerPhase.Listening && before.phase !is ViewerPhase.Ended
                    if (starts) SpeakerService.start(getApplication(), before.peerName)
                    status.update {
                        it.copy(
                            phase = if (starts) ViewerPhase.Listening else it.phase,
                            soundOn = message.enabled,
                            soundProblem = message.reason.takeIf { reason -> reason.isNotEmpty() },
                        )
                    }
                }
                is Message.Levels -> status.update { it.copy(remoteVolume = message.volume, remoteBrightness = message.brightness) }
                is Message.AppList -> status.update { it.copy(apps = message.apps) }
                is Message.MediaState -> status.update { it.copy(media = message) }
                is Message.NotificationAccess -> status.update { it.copy(notifications = message.state) }
                is Message.NotificationPosted -> showNotification(message)
                is Message.NotificationRemoved -> Notifications.cancelPeer(getApplication(), message.key)
                is Message.InvertAccepted -> {
                    // O outro lado vai conectar de volta; esta tela fecha e espera como hospedeiro.
                    Handler(Looper.getMainLooper()).post { disconnect() }
                }
                is Message.Feature -> {
                    // Mesma barreira do hospedeiro: convidado não manda Feature.
                    if (message.kind == "resume-result") {
                        resumeReply?.complete(message.b == 1L)
                    } else if (message.kind == "spectator") {
                        // O som e a tela apagada são de quem controla.
                        status.update { it.copy(spectatorOf = message.text.take(80), soundOn = false, blackout = false, mode = ViewerMode.CONTROL) }
                    } else if (message.kind == "audience") {
                        val names = message.text.take(400).split(", ").filter { it.isNotBlank() }
                        val new = names - status.value.audience.toSet()
                        status.update { it.copy(audience = names) }
                        if (new.isNotEmpty()) graph.inbox.events.tryEmit(tr(R.string.also_watching, new.joinToString()))
                    } else if (!status.value.guest) {
                        // Legenda só de quem é legenda: payload de Wi-Fi, localização
                        // e demais respostas nunca viram texto na tela.
                        if (message.kind in setOf("caption", "tts") &&
                            message.text.isNotBlank()
                        ) {
                            status.update { it.copy(caption = message.text) }
                        }
                        // O resultado do que foi pedido daqui, para nada falhar calado.
                        if (message.kind in ANSWERS && message.text.isNotBlank()) graph.inbox.events.tryEmit(message.text)
                        link?.let { open -> graph.onFeature(open.peer, message) { open.send(it) } }
                    }
                }
                is Message.End -> end(
                    when (message.reason) {
                        EndReason.FINISHED -> Ending.FINISHED
                        EndReason.CONSENT_DENIED -> Ending.CONSENT_DENIED
                        EndReason.BUSY -> Ending.BUSY
                        EndReason.SCREEN_CAPTURE_STOPPED -> Ending.CAPTURE_STOPPED
                        EndReason.FAILED -> Ending.FAILED
                    },
                )
                else -> Unit
            }
        }

        private fun showNotification(message: Message.NotificationPosted) {
            // Pode chegar uma atrasada, depois de desligar aqui ou de a sessão acabar.
            if (!graph.preferences.peerNotifications.value || status.value.phase !is ViewerPhase.Showing) return
            val app = getApplication<Application>()
            val shown = Notifications.showPeer(app, status.value.peerName, message, ViewerActivity.openNotificationIntent(app, message.key))
            if (!shown) graph.inbox.events.tryEmit("${message.app}: ${message.title} ${message.text}".trim().take(200))
        }

        override fun onClosed() {
            graph.inbox.onLinkClosed(source)
            if (source !== link) return
            val now = status.value
            val canResume = now.phase is ViewerPhase.Showing && !now.guest && !now.mode.pictureOnly && now.offers(Caps.NEXT)
            when {
                now.reconnecting -> resumeReply?.complete(null)
                canResume -> reconnect(source)
                else -> end(Ending.CONNECTION_LOST)
            }
        }
    }
}
