package synand.core

/** Qual dos dois visuais vale. */
enum class LookSlot { DAY, NIGHT }

/** Quando começam o visual do dia e o da noite, em minutos desde a meia-noite. */
data class LookSchedule(val dayStart: Int, val nightStart: Int) {
    init {
        require(isValid(dayStart, nightStart)) { "Horários inválidos: $dayStart e $nightStart" }
    }

    fun slotAt(minute: Int): LookSlot {
        val sinceDay = Math.floorMod(minute - dayStart, DAY_MINUTES)
        val dayLength = Math.floorMod(nightStart - dayStart, DAY_MINUTES)
        return if (sinceDay < dayLength) LookSlot.DAY else LookSlot.NIGHT
    }

    /** Minutos até a próxima troca; nunca zero, para o aviso marcado na hora da troca não se repetir. */
    fun minutesToChange(minute: Int): Int = listOf(dayStart, nightStart).minOf { start ->
        Math.floorMod(start - minute, DAY_MINUTES).let { if (it == 0) DAY_MINUTES else it }
    }

    companion object {
        const val DAY_MINUTES = 24 * 60
        val DEFAULT = LookSchedule(7 * 60, 19 * 60)

        fun of(dayStart: Int, nightStart: Int): LookSchedule? =
            if (isValid(dayStart, nightStart)) LookSchedule(dayStart, nightStart) else null

        private fun isValid(dayStart: Int, nightStart: Int) =
            dayStart in 0 until DAY_MINUTES && nightStart in 0 until DAY_MINUTES && dayStart != nightStart
    }
}

/**
 * Decide quando avisar os outros aparelhos que o Não Perturbe mudou. A mudança que veio deles volta como um aviso do
 * próprio Android; sem lembrar dela, dois aparelhos ficariam respondendo um ao outro para sempre.
 */
class FocusSync(private var last: Boolean) {
    /** O Android avisou que mudou. Devolve true se foi aqui, e os outros precisam saber. */
    @Synchronized
    fun changedHere(on: Boolean): Boolean = (on != last).also { last = on }

    /** Outro aparelho mudou. Devolve true se há o que mudar aqui. */
    @Synchronized
    fun changedThere(on: Boolean): Boolean = (on != last).also { last = on }
}
