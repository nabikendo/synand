package synand.core

import kotlin.math.roundToInt

data class Size(val width: Int, val height: Int)

/**
 * Tamanho do vídeo: o da tela espelhada, reduzido para caber na tela de quem assiste e
 * alinhado em 8 pixels, como os codificadores de vídeo exigem. Nunca amplia.
 */
fun streamSize(screen: Size, maxLong: Int, maxShort: Int): Size {
    val long = maxOf(screen.width, screen.height)
    val short = minOf(screen.width, screen.height)
    val scale = minOf(1.0, maxLong.toDouble() / long, maxShort.toDouble() / short)
    fun align(value: Int) = maxOf(MIN_SIDE, (value * scale / 8).roundToInt() * 8)
    return Size(align(screen.width), align(screen.height))
}

private const val MIN_SIDE = 64
private const val UNIT = 65535

/** Posição dentro da imagem (0..[size]) para a escala 0..65535 do protocolo. */
fun toWireCoordinate(position: Float, size: Int): Int =
    if (size <= 1) 0 else (position / (size - 1) * UNIT).roundToInt().coerceIn(0, UNIT)

/** Da escala do protocolo para um pixel da tela espelhada. */
fun fromWireCoordinate(value: Int, size: Int): Int =
    (value.toLong() * (size - 1) / UNIT.toDouble()).roundToInt().coerceIn(0, maxOf(0, size - 1))
