package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ProfileTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val minute = 60_000L
    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `sessao que passa da meia-noite conta nos dois dias`() {
        val log = UsageLog().plus(at(10, 23, 30)..at(11, 1), emptyList(), zone)
        assertEquals(90 * minute, log.totalMs)
        assertEquals(30 * minute, log.days[LocalDate.of(2026, 12, 10)])
        assertEquals(60 * minute, log.days[LocalDate.of(2026, 12, 11)])
    }

    @Test
    fun `sessoes ao mesmo tempo nao contam em dobro`() {
        val inner = at(10, 10, 20)..at(10, 10, 40)
        val outer = at(10, 10)..at(10, 11)
        assertEquals(60 * minute, UsageLog.of(listOf(inner, outer), zone).totalMs)
        assertEquals(60 * minute, UsageLog.of(listOf(outer, inner), zone).totalMs)
        val crossing = at(10, 10, 30)..at(10, 11, 30)
        assertEquals(90 * minute, UsageLog.of(listOf(outer, crossing), zone).totalMs)
    }

    @Test
    fun `relogio que voltou nao tira tempo`() {
        assertEquals(UsageLog(), UsageLog().plus(at(10, 11)..at(10, 10), emptyList(), zone))
    }

    @Test
    fun `semana tem sete dias e o total sobrevive aos dias antigos`() {
        var log = UsageLog()
        for (day in 1..28) log = log.plus(at(day, 10)..at(day, 11), emptyList(), zone)
        assertEquals(28 * 60 * minute, log.totalMs)
        assertEquals(14, log.days.size)
        val week = log.week(LocalDate.of(2026, 12, 29))
        assertEquals(LocalDate.of(2026, 12, 23), week.first().first)
        assertEquals(listOf(60L, 60, 60, 60, 60, 60, 0), week.map { it.second / minute })
    }

    @Test
    fun `notas viram titulos, itens e paragrafos sem a parte de instalar`() {
        val notes = "Synand 9.0.0\n\nAtualize **todos** os aparelhos.\n\n## Novo\r\n\r\n- **Perfil**: veja [aqui](https://x.y).\n\n" +
            "## Instalar\n\nRequer Android 13.\n\n- Passo\n\n## Limites\n\n- Um"
        assertEquals(
            listOf(
                NoteBlock.Paragraph(listOf(NoteSpan("Atualize "), NoteSpan("todos", true), NoteSpan(" os aparelhos."))),
                NoteBlock.Heading("Novo"),
                NoteBlock.Item(listOf(NoteSpan("Perfil", true), NoteSpan(": veja aqui."))),
                NoteBlock.Heading("Limites"),
                NoteBlock.Item(listOf(NoteSpan("Um"))),
            ),
            ReleaseNotes.parse(notes, "9.0.0"),
        )
    }

    @Test
    fun `negrito cortado e notas vazias nao quebram`() {
        assertEquals(listOf(NoteBlock.Item(listOf(NoteSpan("um dois")))), ReleaseNotes.parse("- um **dois", "1.0.0"))
        assertTrue(ReleaseNotes.parse("", "1.0.0").isEmpty())
    }
}
