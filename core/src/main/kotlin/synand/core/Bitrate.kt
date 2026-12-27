package synand.core

/** Ajusta a qualidade do vídeo ao que o Wi-Fi aguenta: cai rápido no congestionamento e sobe devagar. */
class BitrateController(private val max: Int, private val min: Int = 1_500_000) {
    var current = max
        private set
    private var lastChangeMs = 0L

    /** Devolve a nova taxa, ou null se nada mudou. */
    fun onCongestion(nowMs: Long): Int? {
        if (nowMs - lastChangeMs < 500 && current != max) return null
        return change(maxOf(min, (current * 0.65).toInt()), nowMs)
    }

    fun onSteady(nowMs: Long): Int? {
        if (nowMs - lastChangeMs < 5_000) return null
        return change(minOf(max, (current * 1.2).toInt()), nowMs)
    }

    private fun change(value: Int, nowMs: Long): Int? {
        lastChangeMs = nowMs
        if (value == current) return null
        current = value
        return value
    }
}
