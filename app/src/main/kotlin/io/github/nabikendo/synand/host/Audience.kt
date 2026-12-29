package io.github.nabikendo.synand.host

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.statusMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import synand.core.AccessEntry
import synand.core.EndReason
import synand.core.Link
import synand.core.Message

/**
 * Quem assiste junto com quem controla. Cada um entra com a confirmação de quem está com esta tela, só recebe a
 * imagem e sai quando a sessão acaba. O vídeo é um só, no tamanho de quem controla. Fora [show], tudo roda na
 * thread principal.
 */
class Audience(private val context: Context, private val refreshVideo: () -> Unit, private val onChange: () -> Unit) {
    class Member(val link: Link, val sinceMs: Long) {
        val name: String get() = link.peer.displayName
    }

    private val main = Handler(Looper.getMainLooper())
    private val state = MutableStateFlow<List<Member>>(emptyList())
    val members: StateFlow<List<Member>> = state

    /** Quem espera a resposta. Um por vez. */
    private val waiting = MutableStateFlow<Link?>(null)
    val asking: StateFlow<Link?> = waiting

    /** Já aceitos que caíram agora: podem voltar sem outra pergunta. */
    private val dropped = mutableMapOf<String, Long>()
    private val lock = Any()
    private var config: Message.VideoConfig? = null
    private var refreshPending = false
    private var refreshedAtMs = 0L

    val hasRoom: Boolean get() = waiting.value == null && state.value.size < MAX

    /** A imagem também vai para quem assiste. Chamado da thread do vídeo. */
    fun show(message: Message) = synchronized(lock) {
        if (message is Message.VideoConfig) config = message
        state.value.forEach { it.link.send(message) }
    }

    fun ask(link: Link) {
        waiting.value = link
        link.send(Message.HostState(awaitingConsent = true, controlEnabled = false))
    }

    /** Devolve se havia alguém esperando. */
    fun answer(allowed: Boolean, controller: String): Boolean {
        val link = waiting.value ?: return false
        waiting.value = null
        if (allowed) admit(link, controller) else link.end(EndReason.CONSENT_DENIED)
        return true
    }

    fun has(link: Link) = state.value.any { it.link === link }

    /** Voltou de uma queda curta, e já tinha sido aceito. */
    fun resume(link: Link, controller: String): Boolean {
        val fingerprint = link.peer.fingerprint
        val current = state.value.firstOrNull { it.link.peer.fingerprint == fingerprint }
        val recent = dropped.remove(fingerprint)?.let { SystemClock.elapsedRealtime() - it < RESUME_MS } ?: false
        if (current == null && (!recent || state.value.size >= MAX)) return false
        current?.let { remove(it.link, null) }
        link.send(Message.Feature("resume-result", 0, 1))
        admit(link, controller)
        return true
    }

    private fun admit(link: Link, controller: String) {
        link.send(Message.HostState(awaitingConsent = false, controlEnabled = false))
        link.send(Message.Feature("spectator", 1, 0, controller))
        link.send(statusMessage(context))
        synchronized(lock) {
            config?.let(link::send)
            state.update { it + Member(link, System.currentTimeMillis()) }
        }
        context.graph.sessionStarted(link)
        refreshVideo()
        onChange()
    }

    /**
     * Quem assiste perdeu a imagem e precisa de um quadro completo. Ele pesa para todos, então um Wi-Fi fraco de um
     * espectador não pode pedir isso a toda hora.
     */
    fun refresh() {
        if (refreshPending) return
        refreshPending = true
        main.postDelayed({
            refreshPending = false
            refreshedAtMs = SystemClock.elapsedRealtime()
            if (state.value.isNotEmpty()) refreshVideo()
        }, (refreshedAtMs + REFRESH_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    /** A conexão caiu sem despedida. */
    fun onClosed(link: Link) {
        if (has(link) && !link.peer.guest) dropped[link.peer.fingerprint] = SystemClock.elapsedRealtime()
        remove(link, null)
    }

    /** Tira quem assiste ou espera; [reason] null quando ele mesmo saiu. */
    fun remove(link: Link, reason: EndReason?) {
        if (waiting.value === link) waiting.value = null
        val member = state.value.firstOrNull { it.link === link }
        if (member != null) {
            state.update { list -> list.filter { it !== member } }
            context.graph.sessionEnded(link)
            context.graph.accessLog.add(
                AccessEntry(member.name, member.sinceMs, System.currentTimeMillis(), hosting = true, guest = link.peer.guest),
            )
        }
        if (reason == null) link.close() else link.end(reason)
        if (member != null) onChange()
    }

    fun removeAll(reason: EndReason, matching: (Link) -> Boolean = { true }) {
        dropped.clear()
        (state.value.map { it.link } + listOfNotNull(waiting.value)).filter(matching).forEach { remove(it, reason) }
    }

    fun clear() {
        removeAll(EndReason.FINISHED)
        synchronized(lock) { config = null }
    }

    private companion object {
        /** Cada um a mais é outra cópia do vídeo saindo pelo mesmo Wi-Fi. */
        const val MAX = 3
        const val REFRESH_MS = 2_000L
        const val RESUME_MS = 30_000L
    }
}
