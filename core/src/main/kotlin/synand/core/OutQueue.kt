package synand.core

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Fila de saída de uma conexão. Comandos passam na frente do vídeo. Se o Wi-Fi não der conta, o vídeo
 * atrasado é jogado fora e recomeça num quadro completo: melhor pular imagem do que acumular atraso.
 */
class OutQueue(private val maxPendingFrames: Int = 10) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val control = ArrayDeque<Message>()
    private val video = ArrayDeque<Message.VideoFrame>()
    private var needKeyFrame = false
    private var closed = false

    /** Devolve false quando o vídeo atrasou e é preciso pedir um quadro completo ao codificador. */
    fun offer(message: Message): Boolean = lock.withLock {
        if (closed) return true
        var onTime = true
        if (message is Message.VideoFrame) {
            when {
                message.key -> {
                    video.clear()
                    video.addLast(message)
                    needKeyFrame = false
                }
                needKeyFrame -> Unit
                video.size >= maxPendingFrames -> {
                    video.clear()
                    needKeyFrame = true
                    onTime = false
                }
                else -> video.addLast(message)
            }
        } else {
            // Quadros da configuração anterior não servem para o decodificador novo.
            if (message is Message.VideoConfig) video.clear()
            control.addLast(message)
        }
        changed.signalAll()
        onTime
    }

    /** Espera a próxima mensagem. Devolve null se nada chegou no prazo ou se a fila fechou. */
    fun poll(timeoutMs: Long): Message? = lock.withLock {
        var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (control.isEmpty() && video.isEmpty() && !closed && remaining > 0) {
            remaining = changed.awaitNanos(remaining)
        }
        control.removeFirstOrNull() ?: video.removeFirstOrNull()
    }

    fun close() = lock.withLock {
        closed = true
        control.clear()
        video.clear()
        changed.signalAll()
    }
}
