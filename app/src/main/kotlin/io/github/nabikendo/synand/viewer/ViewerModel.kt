package io.github.nabikendo.synand.viewer

import android.app.Application
import android.view.MotionEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.nabikendo.synand.PictureQuality
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.DeniedException
import synand.core.DenyReason
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.Link
import synand.core.Message
import synand.core.RemoteButton
import synand.core.Size
import synand.core.TouchAction
import synand.core.toWireCoordinate
import java.io.IOException

enum class Ending { FINISHED, UNREACHABLE, NOT_PAIRED, INCOMPATIBLE_VERSION, CONSENT_DENIED, BUSY, CAPTURE_STOPPED, FAILED, CONNECTION_LOST }

sealed interface ViewerPhase {
    data object Connecting : ViewerPhase
    data object AwaitingConsent : ViewerPhase
    data class Showing(val size: Size) : ViewerPhase
    data class Ended(val ending: Ending) : ViewerPhase
}

data class ViewerState(
    val peerName: String = "",
    val peerIsTablet: Boolean = false,
    val phase: ViewerPhase = ViewerPhase.Connecting,
    val controlEnabled: Boolean = false,
    val dimmed: Boolean = false,
    /** A pessoa escolheu só assistir, para não tocar em nada sem querer. */
    val watchOnly: Boolean = false,
) {
    val canTouch get() = controlEnabled && !watchOnly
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

    @Volatile
    private var link: Link? = null
    private var attempt = 0

    fun connect(fingerprint: String, screen: Size, watchOnly: Boolean) {
        val peer = graph.peers.find(fingerprint)
        if (peer == null) {
            status.update { it.copy(phase = ViewerPhase.Ended(Ending.NOT_PAIRED)) }
            return
        }
        graph.host.stop()
        graph.viewing.value = true
        status.value = ViewerState(peer.name, peer.isTablet, watchOnly = watchOnly)
        link = null
        val thisAttempt = ++attempt
        val endpoints = listOfNotNull(graph.discovery.endpointOf(fingerprint), Endpoint(peer.host, peer.port)).distinct()
        viewModelScope.launch {
            try {
                val opened = try {
                    open(endpoints, fingerprint)
                } catch (denied: DeniedException) {
                    throw denied
                } catch (e: IOException) {
                    // O roteador pode ter trocado o endereço desde a última vez.
                    val fresh = graph.discovery.search(fingerprint)
                    if (fresh == null || fresh in endpoints || thisAttempt != attempt) throw e
                    open(listOf(fresh), fingerprint)
                }
                if (opened == null || thisAttempt != attempt) {
                    opened?.close()
                    return@launch
                }
                graph.peers.save(opened.peer)
                link = opened
                opened.start(Listener(opened))
                val size = pictureSize(screen)
                opened.send(Message.StartMirror(size.width, size.height))
            } catch (denied: DeniedException) {
                val ending = if (denied.reason == DenyReason.NOT_PAIRED) Ending.NOT_PAIRED else Ending.INCOMPATIBLE_VERSION
                if (thisAttempt == attempt) end(ending)
            } catch (_: IOException) {
                if (thisAttempt == attempt) end(Ending.UNREACHABLE)
            }
        }
    }

    private suspend fun open(endpoints: List<Endpoint>, fingerprint: String): Link? = withContext(Dispatchers.IO) {
        val candidate = graph.client.connect(endpoints, fingerprint, graph.server.port)
        // A pessoa pode ter desistido enquanto a conexão era aberta.
        if (isActive) candidate else candidate.close().let { null }
    }

    /** Maior imagem que interessa receber, sempre com o lado comprido na largura. */
    private fun pictureSize(screen: Size): Size {
        val long = maxOf(screen.width, screen.height)
        val short = minOf(screen.width, screen.height)
        return when (graph.preferences.quality.value) {
            PictureQuality.SHARP -> Size(long, short)
            PictureQuality.LIGHT -> Size(minOf(long, 1280), minOf(short, 720))
        }
    }

    fun touch(event: MotionEvent, width: Int, height: Int) {
        val link = link ?: return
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
            // Sem o "encostar", o outro lado ignora o resto. O "soltar" passa sempre, para nenhum dedo ficar preso.
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (!status.value.watchOnly) send(TouchAction.DOWN, event.actionIndex)
            MotionEvent.ACTION_MOVE -> repeat(event.pointerCount) { send(TouchAction.MOVE, it) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> send(TouchAction.UP, event.actionIndex)
            MotionEvent.ACTION_CANCEL -> repeat(event.pointerCount) { send(TouchAction.UP, it) }
        }
    }

    fun press(button: RemoteButton) {
        link?.send(Message.Press(button))
    }

    fun toggleDim() {
        val on = !status.value.dimmed
        link?.send(Message.Dim(on))
        status.update { it.copy(dimmed = on) }
    }

    fun setWatchOnly(on: Boolean) = status.update { it.copy(watchOnly = on) }

    /** Encerra deixando o outro aparelho bloqueado, como quem aperta o botão lateral dele. */
    fun lockAndDisconnect() {
        link?.send(Message.Lock)
        disconnect()
    }

    fun disconnect() {
        attempt++
        link?.end(EndReason.FINISHED)
        end(Ending.FINISHED)
    }

    override fun onCleared() {
        attempt++
        link?.end(EndReason.FINISHED)
        decoder.release()
        graph.viewing.value = false
    }

    /** O primeiro motivo é o que vale; os seguintes são consequência dele. */
    private fun end(ending: Ending) {
        status.update { if (it.phase is ViewerPhase.Ended) it else it.copy(phase = ViewerPhase.Ended(ending)) }
        graph.viewing.value = false
    }

    private inner class Listener(private val source: Link) : Link.Listener {
        override fun onMessage(message: Message) {
            if (source !== link) return
            when (message) {
                is Message.HostState -> status.update {
                    val waiting = message.awaitingConsent && it.phase is ViewerPhase.Connecting
                    it.copy(
                        controlEnabled = message.controlEnabled,
                        phase = if (waiting) ViewerPhase.AwaitingConsent else it.phase,
                    )
                }
                is Message.VideoConfig -> {
                    decoder.configure(message)
                    status.update { it.copy(phase = ViewerPhase.Showing(Size(message.width, message.height))) }
                }
                is Message.VideoFrame -> decoder.submit(message)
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

        override fun onClosed() {
            if (source === link) end(Ending.CONNECTION_LOST)
        }
    }
}
