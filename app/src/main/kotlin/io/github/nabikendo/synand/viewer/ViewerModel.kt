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
import io.github.nabikendo.synand.host.Notifications
import io.github.nabikendo.synand.host.ViewerAudio
import io.github.nabikendo.synand.statusMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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
) {
    fun offers(capability: Int) = capabilities and capability != 0
    val canTouch get() = controlEnabled && !watchOnly && !guest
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
    private var handOverReply: CompletableDeferred<Boolean>? = null

    @Volatile
    private var link: Link? = null
    private var attempt = 0

    private companion object {
        const val POINTER_COLOR = 0xFFFF3B30.toInt()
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
        val peer = graph.peers.find(fingerprint)
        if (peer == null && guestEndpoint == null) {
            status.update { it.copy(phase = ViewerPhase.Ended(Ending.NOT_PAIRED)) }
            return
        }
        graph.host.stop()
        graph.web.stop()
        graph.setViewing(this, true)
        status.value = ViewerState(
            peerName = peer?.displayName ?: guestName.ifBlank { "Aparelho" },
            peerIsTablet = peer?.isTablet ?: false,
            peerKind = peer?.kind ?: DeviceKind.PHONE,
            watchOnly = (watchOnly && mode != ViewerMode.COMMANDS) || mode.pictureOnly || guestEndpoint != null,
            capabilities = peer?.capabilities ?: 0,
            mode = mode,
            guest = guestEndpoint != null,
            soundOn = graph.preferences.soundOn.value,
            blackout = graph.preferences.privacyBlackout.value,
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

    /** Maior imagem que interessa receber, sempre com o lado comprido na largura. */
    private fun pictureSize(screen: Size): Size {
        val long = maxOf(screen.width, screen.height)
        val short = minOf(screen.width, screen.height)
        return when (graph.preferences.quality.value) {
            PictureQuality.SHARP, PictureQuality.AUTO -> Size(long, short)
            PictureQuality.LIGHT -> Size(minOf(long, 1280), minOf(short, 720))
        }
    }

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
                if (thisAttempt != attempt || link !== opened) break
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
                val saving = savesBattery(graph.preferences.eco.value, own.battery, own.charging, now.battery, now.charging)
                status.update {
                    it.copy(fps = fps, bytes = total, saving = saving, batteryUsed = meter?.own?.used, peerBatteryUsed = meter?.peer?.used)
                }
                if (now.phase is ViewerPhase.Showing) {
                    val auto = graph.preferences.quality.value == PictureQuality.AUTO
                    if (auto) adaptive.onSample(now.latencyMs, fps.toDouble(), System.currentTimeMillis())
                    val base = qualityRequest(if (auto) adaptive.level else AdaptiveQuality.LEVELS.last(), saving)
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

    fun touch(event: MotionEvent, width: Int, height: Int) {
        val link = link ?: return
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            cursor(event.x / width, event.y / height)
        }
        fun send(action: TouchAction, index: Int) = link.send(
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
        link?.send(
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
        link?.send(Message.SetVolume(percent))
        status.update { it.copy(remoteVolume = percent) }
    }

    fun setRemoteBrightness(percent: Int) {
        if (!status.value.canTouch || percent == status.value.remoteBrightness) return
        link?.send(Message.SetBrightness(percent))
        // O outro lado só guarda um ajuste de brilho por vez.
        status.update { it.copy(remoteBrightness = percent, dimmed = false, blackout = false) }
    }

    fun askApps() {
        if (status.value.canTouch) link?.send(Message.AppListRequest)
    }

    fun openApp(packageName: String) {
        if (status.value.canTouch) link?.send(Message.OpenApp(packageName))
    }

    fun watchMedia(on: Boolean) {
        link?.send(Message.MediaWatch(on))
        if (!on) status.update { it.copy(media = null) }
    }

    fun media(action: MediaAction, positionMs: Long = 0, extra: String = "") {
        if (status.value.canTouch) link?.send(Message.MediaCommand(action, positionMs, extra))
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
        if (status.value.canTouch) link?.send(Message.Press(button))
    }

    fun tvKey(key: TvKey) {
        if (status.value.canTouch) link?.send(Message.RemoteKey(key))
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
        if (status.value.offers(Caps.NEXT) && !status.value.guest) link?.send(feature)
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
        val phase = status.value.phase
        val wasShowing = phase is ViewerPhase.Showing || phase is ViewerPhase.Listening || phase is ViewerPhase.Commanding
        status.update { if (it.phase is ViewerPhase.Ended) it else it.copy(phase = ViewerPhase.Ended(ending), recording = false) }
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
                    val first = status.value.phase !is ViewerPhase.Showing
                    status.update { it.copy(phase = ViewerPhase.Showing(Size(message.width, message.height))) }
                    if (first && status.value.mode != ViewerMode.CAMERA) {
                        if (status.value.soundOn) source.send(Message.SetAudio(true))
                        if (status.value.blackout) source.send(Message.DimLevel(0f))
                        if (graph.preferences.peerNotifications.value && status.value.offers(Caps.NOTIFICATIONS) && !status.value.guest && !status.value.mode.pictureOnly) {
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
                    if (!status.value.guest) {
                        // Legenda só de quem é legenda: payload de Wi-Fi, localização
                        // e demais respostas nunca viram texto na tela.
                        if (message.kind in setOf("caption", "tts", "caption-result", "intercom-result") &&
                            message.text.isNotBlank()
                        ) {
                            status.update { it.copy(caption = message.text) }
                        }
                        graph.nextNet.handle(message) { link?.send(it) }
                        graph.nextVoice.handle(message) { link?.send(it) }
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
            if (source === link) end(Ending.CONNECTION_LOST)
        }
    }
}
