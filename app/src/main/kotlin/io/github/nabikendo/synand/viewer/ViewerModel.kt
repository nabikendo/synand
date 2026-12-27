package io.github.nabikendo.synand.viewer

import android.app.Application
import android.view.MotionEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
    val phase: ViewerPhase = ViewerPhase.Connecting,
    val controlEnabled: Boolean = false,
    val dimmed: Boolean = false,
)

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

    fun connect(fingerprint: String, screen: Size) {
        val peer = graph.peers.find(fingerprint)
        if (peer == null) {
            status.update { it.copy(phase = ViewerPhase.Ended(Ending.NOT_PAIRED)) }
            return
        }
        graph.host.stop()
        graph.viewing.value = true
        status.value = ViewerState(peerName = peer.name)
        link = null
        val thisAttempt = ++attempt
        val endpoints = listOfNotNull(graph.discovery.endpointOf(fingerprint), Endpoint(peer.host, peer.port)).distinct()
        viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    val candidate = graph.client.connect(endpoints, fingerprint, graph.server.port)
                    // A pessoa pode ter desistido enquanto a conexão era aberta.
                    if (isActive) candidate else candidate.close().let { null }
                }
                if (opened == null || thisAttempt != attempt) {
                    opened?.close()
                    return@launch
                }
                graph.peers.save(opened.peer)
                link = opened
                opened.start(Listener(opened))
                opened.send(Message.StartMirror(maxOf(screen.width, screen.height), minOf(screen.width, screen.height)))
            } catch (denied: DeniedException) {
                val ending = if (denied.reason == DenyReason.NOT_PAIRED) Ending.NOT_PAIRED else Ending.INCOMPATIBLE_VERSION
                if (thisAttempt == attempt) end(ending)
            } catch (_: IOException) {
                if (thisAttempt == attempt) end(Ending.UNREACHABLE)
            }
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
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> send(TouchAction.DOWN, event.actionIndex)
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
