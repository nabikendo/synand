package synand.core

/** Um pedaço das notas da versão. [text] pode ter trechos em negrito. */
sealed interface NoteBlock {
    data class Heading(val text: String) : NoteBlock
    data class Item(val text: List<NoteSpan>) : NoteBlock
    data class Paragraph(val text: List<NoteSpan>) : NoteBlock
}

data class NoteSpan(val text: String, val bold: Boolean = false)

/**
 * Lê só o Markdown que as notas usam: títulos, listas, negrito e links (que viram texto). Sai o nome da
 * versão, que a tela já mostra, e a parte [INSTALL], que é para quem ainda não tem o app.
 */
object ReleaseNotes {
    private const val INSTALL = "Instalar"
    private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")

    fun parse(notes: String, version: String): List<NoteBlock> {
        val blocks = mutableListOf<NoteBlock>()
        var skipping = false
        for (raw in notes.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.trimStart('#').trim() == "Synand $version") continue
            if (line.startsWith("#")) {
                val title = plain(line.trimStart('#'))
                skipping = title == INSTALL
                if (!skipping && title.isNotEmpty()) blocks += NoteBlock.Heading(title)
                continue
            }
            if (skipping) continue
            val item = line.startsWith("- ") || line.startsWith("* ")
            val text = spans(if (item) line.drop(2) else line)
            if (text.isNotEmpty()) blocks += if (item) NoteBlock.Item(text) else NoteBlock.Paragraph(text)
        }
        return blocks
    }

    private fun plain(text: String) = spans(text).joinToString("") { it.text }

    private fun spans(text: String): List<NoteSpan> {
        val parts = LINK.replace(text.trim()) { it.groupValues[1] }.split("**")
        // Número par de pedaços: sobrou um ** sem par, como quando o texto foi cortado.
        if (parts.size % 2 == 0) return listOf(NoteSpan(parts.joinToString("")))
        return parts.mapIndexed { index, part -> NoteSpan(part, bold = index % 2 == 1) }.filter { it.text.isNotEmpty() }
    }
}
