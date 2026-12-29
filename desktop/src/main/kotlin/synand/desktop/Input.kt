package synand.desktop

import synand.core.TextAction
import kotlin.math.roundToInt

/** Retângulo onde a imagem remota está desenhada dentro da janela, já com as faixas vazias dos lados. */
data class PictureRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    /** Ponto da janela para posição proporcional (0..1) na imagem; null fora da imagem. */
    fun toFraction(x: Float, y: Float): Pair<Float, Float>? {
        if (width <= 0 || height <= 0) return null
        val fx = (x - left) / width
        val fy = (y - top) / height
        if (fx !in 0f..1f || fy !in 0f..1f) return null
        return fx to fy
    }
}

/** A imagem cabe inteira na área, mantendo a proporção; o resto é faixa vazia. */
fun pictureRect(areaWidth: Float, areaHeight: Float, videoWidth: Int, videoHeight: Int): PictureRect {
    if (areaWidth <= 0 || areaHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) {
        return PictureRect(0f, 0f, areaWidth.coerceAtLeast(0f), areaHeight.coerceAtLeast(0f))
    }
    val scale = minOf(areaWidth / videoWidth, areaHeight / videoHeight)
    val width = videoWidth * scale
    val height = videoHeight * scale
    return PictureRect((areaWidth - width) / 2, (areaHeight - height) / 2, width, height)
}

/** Posição proporcional para a escala 0..65535 do protocolo. */
fun wireCoordinate(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 65535).roundToInt()

/**
 * Roda do mouse vira gesto de arrastar na tela remota, como o dedo: cada clique da
 * roda anda um trecho curto, em passos, para a lista rolar sem pular.
 * Devolve as posições proporcionais (de, para) do arrasto vertical.
 */
fun scrollGesture(deltaY: Float, atY: Float = 0.5f): Pair<Float, Float>? {
    if (deltaY == 0f) return null
    // Roda para baixo (delta positivo) empurra o conteúdo para cima: o dedo sobe.
    val travel = (deltaY * 0.08f).coerceIn(-0.45f, 0.45f)
    val from = atY.coerceIn(0.15f, 0.85f)
    val to = (from - travel).coerceIn(0.05f, 0.95f)
    if (from == to) return null
    return from to to
}

/** O que uma tecla do teclado físico vira na sessão. */
sealed interface KeyAction {
    data class Insert(val text: String) : KeyAction
    data class Special(val action: TextAction) : KeyAction
    data object Back : KeyAction
    data object Home : KeyAction
    data object Recents : KeyAction
    data object None : KeyAction
}

/**
 * Traduz a tecla pelo nome que o Compose Desktop dá a ela (Key.toString) e pelo
 * caractere digitado, quando há. Atalhos do sistema (Ctrl+C e afins) são tratados
 * antes, na tela, e não chegam aqui como texto.
 */
fun keyAction(keyName: String, typed: Char?): KeyAction = when {
    keyName == "Backspace" -> KeyAction.Special(TextAction.BACKSPACE)
    keyName == "Enter" || keyName == "NumPadEnter" -> KeyAction.Special(TextAction.ENTER)
    keyName == "Escape" -> KeyAction.Back
    keyName == "F1" -> KeyAction.Home
    keyName == "F2" -> KeyAction.Recents
    typed != null && !typed.isISOControl() -> KeyAction.Insert(typed.toString())
    else -> KeyAction.None
}
