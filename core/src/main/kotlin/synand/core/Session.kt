package synand.core

/** O que pode ir para a barra da sessão. O nome é gravado nas preferências: não renomear. */
enum class SessionAction {
    BACK, HOME, RECENTS, NOTIFICATIONS, TOUCHPAD, REMOTE, ZOOM, POINTER, WATCH_ONLY,
    SCREENSHOT, ANNOTATE, READ_SCREEN, RECORD, SOUND, APPS, MEDIA, INVERT, LOCK, HELP,
    ;

    /** Só faz sentido quando dá para tocar no outro aparelho. */
    val needsControl get() = this in CONTROL_ONLY

    companion object {
        val DEFAULT_BAR = listOf(BACK, HOME, RECENTS)
        const val MAX_IN_BAR = 8
        private val CONTROL_ONLY = setOf(BACK, HOME, RECENTS, NOTIFICATIONS, TOUCHPAD, REMOTE, POINTER, APPS, MEDIA, INVERT, LOCK, HELP)

        fun encodeBar(actions: List<SessionAction>) = actions.joinToString(",") { it.name }

        /** Nunca escolhida: vale a barra padrão. Vazia é uma escolha válida. Nome desconhecido é ignorado. */
        fun decodeBar(text: String?): List<SessionAction> {
            if (text == null) return DEFAULT_BAR
            return text.split(',').mapNotNull { name -> entries.find { it.name == name } }.distinct().take(MAX_IN_BAR)
        }
    }
}

/** Largura do traço conforme a pressão da caneta, de 0 a 1. O mais leve ainda aparece. */
fun strokeWidth(full: Float, pressure: Float): Float = full * (0.2f + 0.8f * pressure.coerceIn(0f, 1f))

private val WITH_SCHEME = Regex("""https?://[^\s<>"'“”]+""", RegexOption.IGNORE_CASE)
private val BARE = Regex(
    """(?<![\w@./-])(?:www\.)?(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+(?:com|org|net|io|dev|app|gov|edu|info|me|tv|br|pt)\b(?:/[^\s<>"'“”]*)?""",
    RegexOption.IGNORE_CASE,
)

/**
 * Links num texto lido da tela, prontos para abrir. Só http e https. Sem o "https://" na frente, só valem
 * terminações comuns: nome de arquivo e e-mail também têm ponto.
 */
fun findLinks(text: String): List<String> {
    val complete = WITH_SCHEME.findAll(text).toList()
    val bare = BARE.findAll(text).filter { match ->
        complete.none { match.range.first in it.range } && text.getOrNull(match.range.last + 1) != '@'
    }
    return (complete + bare).sortedBy { it.range.first }
        .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '…') }
        .map { if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it" }
        .filter { it.substringAfter("://").isNotEmpty() }
        .distinct()
}
