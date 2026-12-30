package synand.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import synand.core.AdaptiveQuality
import synand.core.Caps
import synand.core.DeniedException
import synand.core.DenyReason
import synand.core.EndReason
import synand.core.Link
import synand.core.Message
import synand.core.NotificationSharing
import synand.core.Peer
import synand.core.RemoteButton
import synand.core.TextAction
import synand.core.TouchAction
import synand.core.qualityRequest
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException

enum class SessionPhase { CONNECTING, AWAITING_CONSENT, SHOWING, ENDED }

data class SessionState(
    val peer: Peer? = null,
    val phase: SessionPhase = SessionPhase.CONNECTING,
    val ending: String = "",
    val controlEnabled: Boolean = false,
    val watchOnly: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val latencyMs: Long = -1,
    val fps: Int = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val peerVersion: String = "",
    val capabilities: Int = 0,
    val soundOn: Boolean = false,
    val soundProblem: String? = null,
    val reconnecting: Boolean = false,
    val spectatorOf: String? = null,
    val notifications: NotificationSharing? = null,
    val caption: String = "",
) {
    fun offers(capability: Int) = capabilities and capability != 0
    val canTouch get() = phase == SessionPhase.SHOWING && controlEnabled && !watchOnly && spectatorOf == null
}

data class PeerNotification(val key: String, val app: String, val title: String, val text: String)

/**
 * Lado de quem vê e controla, no computador. Mesma conversa do viewer Android:
 * conecta, pede a tela, espera a confirmação no outro aparelho e mostra o vídeo.
 * Se o Wi-Fi oscilar, tenta retomar sem pedir confirmação de novo.
 */
class Session(private val graph: DesktopGraph) {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val stateFlow = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = stateFlow

    private val frameFlow = MutableStateFlow<BufferedImage?>(null)
    /** Último quadro decodificado; a tela desenha a partir daqui. */
    val frame: StateFlow<BufferedImage?> = frameFlow

    private val notificationsFlow = MutableStateFlow<List<PeerNotification>>(emptyList())
    val notifications: StateFlow<List<PeerNotification>> = notificationsFlow

    val decoder = VideoDecoder(
        onFrame = { image ->
            framesThisSecond++
            // Cópia rasa nova a cada quadro para a tela perceber a mudança.
            frameFlow.value = image
            frameTick++
        },
        onFailure = { reason -> graph.events.tryEmit(reason) },
    )
    private val audio = AudioPlayer { problem ->
        stateFlow.update { it.copy(soundProblem = problem, soundOn = false) }
    }

    @Volatile
    private var link: Link? = null
    private var attempt = 0
    private var framesThisSecond = 0

    @Volatile
    var frameTick = 0L
        private set

    private var adaptive = AdaptiveQuality()
    private var resumeReply: CompletableDeferred<Boolean?>? = null
    private var monitor: Job? = null
    private var soundWanted = false
    private var pictureLong = 1920
    private var pictureShort = 1080

    fun connect(peer: Peer, watchOnly: Boolean = false) {
        val thisAttempt = ++attempt
        soundWanted = graph.soundOn
        adaptive = AdaptiveQuality()
        notificationsFlow.value = emptyList()
        stateFlow.value = SessionState(
            peer = peer,
            watchOnly = watchOnly,
            capabilities = peer.capabilities,
            soundOn = soundWanted,
            battery = peer.battery,
            charging = peer.charging,
            peerVersion = peer.appVersion,
        )
        scope.launch {
            val opened = try {
                open(graph.endpointsOf(peer), peer)
            } catch (denied: DeniedException) {
                if (thisAttempt == attempt) end(deniedText(denied.reason))
                return@launch
            } catch (_: IOException) {
                // O endereço pode ter mudado: espera a descoberta anunciar e tenta de novo.
                val fresh = withTimeoutOrNull(4_000) {
                    var endpoint = graph.discovery.endpointOf(peer.fingerprint)
                    while (endpoint == null || endpoint in graph.endpointsOf(peer)) {
                        delay(300)
                        endpoint = graph.discovery.endpointOf(peer.fingerprint)
                    }
                    endpoint
                }
                val retry = fresh?.let { runCatching { open(listOf(it), peer) }.getOrNull() }
                if (retry == null) {
                    if (thisAttempt == attempt) {
                        end("Não encontrei ${peer.displayName} na rede. Confira se os dois estão no mesmo Wi-Fi e se o Synand está aberto lá.")
                    }
                    return@launch
                }
                retry
            }
            if (thisAttempt != attempt) {
                opened.close()
                return@launch
            }
            start(opened, thisAttempt, resume = false)
        }
    }

    private suspend fun open(endpoints: List<synand.core.Endpoint>, peer: Peer): Link =
        withContext(Dispatchers.IO) {
            graph.client.connect(endpoints, peer.fingerprint, graph.server.port)
        }

    private fun start(opened: Link, thisAttempt: Int, resume: Boolean) {
        link = opened
        opened.statusProvider = graph::statusMessage
        stateFlow.update {
            it.copy(capabilities = opened.peer.capabilities, reconnecting = false)
        }
        graph.updatePeer(opened.peer.fingerprint) {
            opened.peer.copy(lastSeenMs = System.currentTimeMillis())
        }
        opened.start(Listener(opened, thisAttempt))
        if (resume) {
            opened.send(Message.Feature("resume", pictureLong.toLong(), pictureShort.toLong()))
        } else {
            opened.send(Message.StartMirror(pictureLong, pictureShort))
        }
        opened.send(Message.StatusRequest)
        startMonitor(opened, thisAttempt)
    }

    /** Tamanho útil da janela, para pedir imagem do tamanho certo. */
    fun setPictureSize(long: Int, short: Int) {
        pictureLong = long.coerceIn(640, 3840)
        pictureShort = short.coerceIn(360, 2160)
    }

    private fun startMonitor(opened: Link, thisAttempt: Int) {
        monitor?.cancel()
        monitor = scope.launch {
            var seq = 0L
            var asked: Message.Quality? = null
            while (isActive && thisAttempt == attempt && link === opened && !opened.isClosed) {
                delay(1_000)
                if (thisAttempt != attempt || link !== opened || opened.isClosed) break
                opened.send(Message.Ping(++seq, System.currentTimeMillis()))
                val fps = framesThisSecond
                framesThisSecond = 0
                stateFlow.update { it.copy(fps = fps) }
                val now = stateFlow.value
                if (now.phase == SessionPhase.SHOWING) {
                    val wanted = when (graph.quality) {
                        "nitida" -> qualityRequest(AdaptiveQuality.LEVELS.last(), saving = false)
                        "leve" -> qualityRequest(AdaptiveQuality.LEVELS[1], saving = false)
                        else -> {
                            adaptive.onSample(now.latencyMs, fps.toDouble(), System.currentTimeMillis())
                            qualityRequest(adaptive.level, saving = false)
                        }
                    }
                    if (wanted != asked) {
                        opened.send(wanted)
                        asked = wanted
                    }
                }
                if (seq % 15L == 0L) opened.send(Message.StatusRequest)
            }
        }
    }

    private fun reconnect(source: Link, thisAttempt: Int) {
        val peer = stateFlow.value.peer ?: return end("A conexão caiu.")
        stateFlow.update { it.copy(reconnecting = true, fps = 0, controlEnabled = false) }
        scope.launch {
            val back = withTimeoutOrNull(RECONNECT_MS) { findAgain(peer, thisAttempt) }
            if (thisAttempt != attempt) return@launch
            if (back == null) {
                stateFlow.update { it.copy(reconnecting = false) }
                end("A conexão com ${peer.displayName} caiu e não voltou.")
            } else {
                start(back, thisAttempt, resume = true)
            }
        }
    }

    private suspend fun findAgain(peer: Peer, thisAttempt: Int): Link? {
        while (thisAttempt == attempt) {
            val opened = try {
                open(graph.endpointsOf(peer), peer)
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
            // Quem não conhece o pedido de retomar não responde; aí a sessão acabou.
            if (!stateFlow.value.offers(Caps.NEXT)) {
                opened.close()
                return null
            }
            val reply = CompletableDeferred<Boolean?>().also { resumeReply = it }
            link = opened
            opened.statusProvider = graph::statusMessage
            opened.start(Listener(opened, thisAttempt))
            opened.send(Message.Feature("resume", pictureLong.toLong(), pictureShort.toLong()))
            var answered = false
            val accepted = withTimeoutOrNull(6_000) { reply.await().also { answered = true } }
            when {
                accepted == true -> return opened
                answered && accepted == null -> continue
                else -> {
                    opened.close()
                    return null
                }
            }
        }
        return null
    }

    fun touch(action: TouchAction, fractionX: Float, fractionY: Float, pointer: Int = 0) {
        if (!stateFlow.value.canTouch && action == TouchAction.DOWN) return
        link?.send(
            Message.Touch(
                action, pointer,
                wireCoordinate(fractionX), wireCoordinate(fractionY),
                System.currentTimeMillis(),
            ),
        )
    }

    /** Arrasta na vertical, como o dedo, para a roda do mouse rolar a tela remota. */
    fun scroll(fractionX: Float, fromY: Float, toY: Float) {
        if (!stateFlow.value.canTouch) return
        scope.launch {
            touch(TouchAction.DOWN, fractionX, fromY, pointer = 9)
            repeat(6) { step ->
                delay(14)
                touch(TouchAction.MOVE, fractionX, fromY + (toY - fromY) * (step + 1) / 6, pointer = 9)
            }
            touch(TouchAction.UP, fractionX, toY, pointer = 9)
        }
    }

    fun press(button: RemoteButton) {
        if (stateFlow.value.canTouch) link?.send(Message.Press(button))
    }

    fun sendText(text: String) {
        if (text.isNotEmpty() && stateFlow.value.canTouch) {
            link?.send(Message.TextInput(TextAction.INSERT, text))
        }
    }

    fun textKey(action: TextAction) {
        if (stateFlow.value.canTouch) link?.send(Message.TextInput(action, ""))
    }

    fun setSound(on: Boolean) {
        soundWanted = on
        graph.soundOn = on
        stateFlow.update { it.copy(soundOn = on, soundProblem = null) }
        link?.send(Message.SetAudio(on))
        if (!on) audio.release()
    }

    fun setWatchOnly(on: Boolean) = stateFlow.update { it.copy(watchOnly = on) }

    fun requestClipboard() {
        if (!graph.clipboardSync) {
            graph.events.tryEmit("Ligue \"Copiar e colar entre aparelhos\" nos ajustes para usar a área de transferência.")
            return
        }
        link?.send(Message.ClipboardRequest)
    }

    fun sendClipboard() {
        if (!graph.clipboardSync) {
            graph.events.tryEmit("Ligue \"Copiar e colar entre aparelhos\" nos ajustes para usar a área de transferência.")
            return
        }
        val text = runCatching {
            java.awt.Toolkit.getDefaultToolkit().systemClipboard
                .getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
        }.getOrNull()
        if (text.isNullOrEmpty()) {
            graph.events.tryEmit("Não há texto copiado neste computador.")
        } else {
            link?.send(Message.Clipboard(text))
            graph.events.tryEmit("Texto enviado para ${stateFlow.value.peer?.displayName}.")
        }
    }

    fun sendFile(file: File) {
        val current = link ?: return
        graph.inbox.sendFile(current, file)
    }

    fun setPeerNotifications(on: Boolean) {
        graph.peerNotifications = on
        link?.send(Message.NotificationWatch(on))
        if (!on) notificationsFlow.value = emptyList()
    }

    fun openNotification(key: String) {
        if (stateFlow.value.canTouch) link?.send(Message.NotificationOpen(key))
    }

    fun disconnect() {
        attempt++
        monitor?.cancel()
        link?.end(EndReason.FINISHED)
        end("")
    }

    fun release() {
        attempt++
        monitor?.cancel()
        decoder.release()
        audio.release()
    }

    private fun end(reason: String) {
        monitor?.cancel()
        audio.release()
        stateFlow.update {
            if (it.phase == SessionPhase.ENDED) it
            else it.copy(phase = SessionPhase.ENDED, ending = reason, reconnecting = false, controlEnabled = false)
        }
    }

    private fun deniedText(reason: DenyReason): String = when (reason) {
        DenyReason.NOT_PAIRED -> "Este computador não está pareado com esse aparelho. Pareie de novo pelo QR Code."
        DenyReason.INCOMPATIBLE_VERSION -> "As versões do Synand são incompatíveis. Atualize os dois lados."
    }

    private inner class Listener(
        private val source: Link,
        private val thisAttempt: Int,
    ) : Link.Listener {
        override fun onMessage(message: Message) {
            if (source !== link) return
            if (graph.inbox.handle(source, message)) return
            when (message) {
                is Message.HostState -> stateFlow.update {
                    it.copy(
                        controlEnabled = message.controlEnabled,
                        phase = if (message.awaitingConsent && it.phase == SessionPhase.CONNECTING) {
                            SessionPhase.AWAITING_CONSENT
                        } else {
                            it.phase
                        },
                    )
                }
                is Message.Status -> stateFlow.update {
                    it.copy(
                        battery = message.battery, charging = message.charging,
                        peerVersion = message.appVersion,
                    )
                }
                is Message.Pong -> stateFlow.update {
                    it.copy(latencyMs = System.currentTimeMillis() - message.sentMs)
                }
                is Message.VideoConfig -> {
                    decoder.configure(message)
                    val first = stateFlow.value.phase != SessionPhase.SHOWING
                    stateFlow.update {
                        it.copy(
                            phase = SessionPhase.SHOWING,
                            videoWidth = message.width, videoHeight = message.height,
                        )
                    }
                    if (first) {
                        if (soundWanted) source.send(Message.SetAudio(true))
                        if (graph.peerNotifications && stateFlow.value.offers(Caps.NOTIFICATIONS)) {
                            source.send(Message.NotificationWatch(true))
                        }
                    }
                }
                is Message.VideoFrame -> decoder.submit(message)
                is Message.AudioConfig -> audio.configure(message)
                is Message.AudioFrame -> audio.submit(message)
                is Message.AudioState -> stateFlow.update {
                    it.copy(
                        soundOn = message.enabled,
                        soundProblem = message.reason.takeIf { reason -> reason.isNotEmpty() },
                    )
                }
                is Message.NotificationAccess -> stateFlow.update { it.copy(notifications = message.state) }
                is Message.NotificationPosted -> {
                    if (graph.peerNotifications) {
                        notificationsFlow.update { current ->
                            (listOf(PeerNotification(message.key, message.app, message.title, message.text)) +
                                current.filterNot { it.key == message.key }).take(30)
                        }
                    }
                }
                is Message.NotificationRemoved -> notificationsFlow.update { current ->
                    current.filterNot { it.key == message.key }
                }
                is Message.Feature -> when (message.kind) {
                    "resume-result" -> resumeReply?.complete(message.b == 1L)
                    "spectator" -> stateFlow.update {
                        it.copy(spectatorOf = message.text.take(80), soundOn = false)
                    }
                    "caption", "tts" -> if (message.text.isNotBlank()) {
                        stateFlow.update { it.copy(caption = message.text) }
                    }
                    else -> Unit
                }
                is Message.End -> end(
                    when (message.reason) {
                        EndReason.FINISHED -> ""
                        EndReason.CONSENT_DENIED -> "A conexão foi recusada no outro aparelho."
                        EndReason.BUSY -> "${stateFlow.value.peer?.displayName} está ocupado com outra sessão."
                        EndReason.SCREEN_CAPTURE_STOPPED -> "A captura de tela parou no outro aparelho."
                        EndReason.FAILED -> "A sessão falhou no outro aparelho."
                    },
                )
                else -> Unit
            }
        }

        override fun onCongestion() {
            // O vídeo atrasou e parte foi descartada: pede um quadro-chave para limpar a imagem.
            source.send(Message.RequestKeyFrame)
        }

        override fun onClosed() {
            graph.inbox.onLinkClosed(source)
            if (source !== link || thisAttempt != attempt) return
            val now = stateFlow.value
            when {
                now.phase == SessionPhase.ENDED -> Unit
                now.reconnecting -> resumeReply?.complete(null)
                now.phase == SessionPhase.SHOWING && now.offers(Caps.NEXT) -> reconnect(source, thisAttempt)
                else -> end("A conexão com ${now.peer?.displayName} caiu.")
            }
        }
    }

    private companion object {
        const val RECONNECT_MS = 20_000L
    }
}
