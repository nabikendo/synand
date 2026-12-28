package synand.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Tempo em sessão: o total desde sempre e o de cada dia recente. */
data class UsageLog(val totalMs: Long = 0, val days: Map<LocalDate, Long> = emptyMap()) {
    /**
     * Soma uma sessão, repartida à meia-noite. O tempo que coincide com [others], já somadas, não conta de
     * novo: com dois aparelhos lado a lado, uma hora continua sendo uma hora.
     */
    fun plus(session: LongRange, others: List<LongRange>, zone: ZoneId): UsageLog {
        val next = days.toMutableMap()
        var added = 0L
        for (part in uncovered(session, others)) {
            var from = part.first
            while (from < part.last) {
                val day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
                val until = minOf(part.last, day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
                next.merge(day, until - from, Long::plus)
                added += until - from
                from = until
            }
        }
        if (added == 0L) return this
        val newest = next.keys.max()
        return UsageLog(totalMs + added, next.filterKeys { it > newest.minusDays(KEPT_DAYS) })
    }

    /** Os sete dias que terminam em [today], do mais antigo para hoje. */
    fun week(today: LocalDate): List<Pair<LocalDate, Long>> =
        (6L downTo 0L).map { today.minusDays(it) }.map { it to (days[it] ?: 0L) }

    companion object {
        private const val KEPT_DAYS = 14L

        /** Reconstrói a partir das sessões guardadas, para quem já usava o app antes de haver soma. */
        fun of(sessions: List<LongRange>, zone: ZoneId): UsageLog =
            sessions.foldIndexed(UsageLog()) { index, log, session -> log.plus(session, sessions.take(index), zone) }

        /** Os trechos de [session] que nenhuma das [others] cobre. As pontas são instantes, não itens contados. */
        private fun uncovered(session: LongRange, others: List<LongRange>): List<LongRange> {
            val parts = mutableListOf<LongRange>()
            var from = session.first
            for (other in others.sortedBy { it.first }) {
                if (other.last <= from) continue
                if (other.first >= session.last) break
                if (other.first > from) parts += from..other.first
                from = other.last
            }
            if (from < session.last) parts += from..session.last
            return parts
        }
    }
}
