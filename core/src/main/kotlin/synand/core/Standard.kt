package synand.core

import java.text.Normalizer

// Lógica pura da padronização (tema, tela rápida, busca, backup de ajustes, diagnóstico e
// novidades). Nada aqui fala com a rede nem com o Android, e nenhum texto para a pessoa sai
// daqui: as telas escrevem os textos nos dois idiomas.

// ---------------------------------------------------------------------------
// Tela rápida (90/120 Hz)
// ---------------------------------------------------------------------------

/**
 * A taxa que vale pedir à tela: a maior que o aparelho oferece, até 120 Hz. Aparelho de
 * 60 Hz, economia de bateria ligada ou ajuste desligado devolvem null (não pedir nada e
 * deixar o Android decidir, como sempre foi).
 */
fun pickRefreshRate(supported: List<Float>, enabled: Boolean, powerSaver: Boolean): Float? {
    if (!enabled || powerSaver) return null
    return supported.filter { it > 61f }.maxOrNull()?.coerceAtMost(120f)
}

// ---------------------------------------------------------------------------
// Busca global
// ---------------------------------------------------------------------------

/** Sem acento e sem caixa, para "diagnostico" achar "Diagnóstico". */
fun normalizeSearch(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .trim()

/** Todas as palavras da busca precisam aparecer no título ou na ajuda. Busca vazia mostra tudo. */
fun matchesSearch(query: String, title: String, help: String = ""): Boolean {
    val words = normalizeSearch(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val haystack = normalizeSearch("$title $help")
    return words.all { it in haystack }
}

// ---------------------------------------------------------------------------
// Backup e restauração dos ajustes
// ---------------------------------------------------------------------------

/**
 * O arquivo de ajustes exportado. Só entram chaves da lista que o app passa (aparência,
 * qualidade, acessibilidade e afins): identidade, aparelhos pareados, senhas e registros
 * nunca viajam. Os valores vão todos como texto, como ficam guardados.
 */
object SettingsBackup {
    private const val MAX_CHARS = 256_000
    private const val MAX_ENTRIES = 200
    private val KEY = Regex("[a-z0-9_]{1,64}")

    fun encode(settings: Map<String, String>): String = buildString {
        append("{\"app\":\"synand\",\"kind\":\"settings\",\"version\":1,\"settings\":{")
        settings.entries.filter { KEY.matches(it.key) }.sortedBy { it.key }
            .forEachIndexed { index, (key, value) ->
                if (index > 0) append(',')
                append('"').append(key).append("\":\"").append(escape(value)).append('"')
            }
        append("}}")
    }

    /** null para qualquer arquivo que não seja um backup de ajustes do Synand. */
    fun decode(text: String): Map<String, String>? {
        if (text.length > MAX_CHARS) return null
        val root = MiniJson.parse(text) as? Map<*, *> ?: return null
        if (root["app"] != "synand" || root["kind"] != "settings") return null
        if ((root["version"] as? Number)?.toInt() != 1) return null
        val settings = root["settings"] as? Map<*, *> ?: return null
        if (settings.size > MAX_ENTRIES) return null
        val result = mutableMapOf<String, String>()
        for ((key, value) in settings) {
            if (key !is String || !KEY.matches(key) || value !is String || value.length > 4_000) return null
            result[key] = value
        }
        return result
    }

    private fun escape(value: String): String = buildString {
        for (char in value) when (char) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
        }
    }
}

/** Leitor JSON mínimo, só para o formato acima (objetos, textos, números e booleanos). */
private object MiniJson {
    fun parse(text: String): Any? = try {
        val reader = Reader(text)
        val value = reader.value()
        reader.spaces()
        if (reader.atEnd()) value else null
    } catch (_: Exception) {
        null
    }

    private class Reader(private val text: String) {
        private var at = 0

        fun atEnd() = at >= text.length

        fun spaces() {
            while (at < text.length && text[at].isWhitespace()) at++
        }

        fun value(): Any? {
            spaces()
            if (at >= text.length) error("fim")
            return when (text[at]) {
                '{' -> obj()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!text.startsWith(word, at)) error("literal")
            at += word.length
            return value
        }

        private fun number(): Double {
            val start = at
            while (at < text.length && text[at] in "-+0123456789.eE") at++
            return text.substring(start, at).toDouble()
        }

        private fun string(): String {
            at++ // aspas de abertura
            val out = StringBuilder()
            while (at < text.length) {
                when (val char = text[at++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (at >= text.length) error("escape")
                        when (text[at++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (at + 4 > text.length) error("unicode")
                                out.append(text.substring(at, at + 4).toInt(16).toChar())
                                at += 4
                            }
                            else -> error("escape")
                        }
                    }
                    else -> out.append(char)
                }
            }
            error("texto sem fim")
        }

        private fun obj(): Map<String, Any?> {
            at++ // chave de abertura
            val result = mutableMapOf<String, Any?>()
            spaces()
            if (at < text.length && text[at] == '}') {
                at++
                return result
            }
            while (true) {
                spaces()
                val key = string()
                spaces()
                if (at >= text.length || text[at] != ':') error("dois pontos")
                at++
                result[key] = value()
                spaces()
                if (at >= text.length) error("objeto sem fim")
                when (text[at++]) {
                    ',' -> continue
                    '}' -> return result
                    else -> error("objeto")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Diagnóstico exportável
// ---------------------------------------------------------------------------

/**
 * Os fatos do relatório de diagnóstico. Por construção não há nome de aparelho, endereço,
 * rede nem identificador: só versões, contagens e estados. As telas traduzem as chaves.
 */
data class DiagnosticFacts(
    val appVersion: String,
    val androidVersion: String,
    val deviceKind: String,
    val pairedCount: Int,
    val onlineCount: Int,
    val refreshRateHz: Int,
    val powerSaver: Boolean,
    val ecoMode: String,
    val themeMode: String,
    val checks: List<Pair<String, String>>,
) {
    /** Linhas chave/valor, na ordem de leitura. */
    fun lines(): List<Pair<String, String>> = buildList {
        add("app" to appVersion)
        add("android" to androidVersion)
        add("kind" to deviceKind)
        add("paired" to pairedCount.toString())
        add("online" to onlineCount.toString())
        add("refresh" to refreshRateHz.toString())
        add("power_saver" to powerSaver.toString())
        add("eco" to ecoMode)
        add("theme" to themeMode)
        addAll(checks)
    }
}

// ---------------------------------------------------------------------------
// Novidades ao atualizar
// ---------------------------------------------------------------------------

/**
 * Mostrar as novidades só para quem já usava o app e mudou de versão. Primeira abertura
 * (sem versão guardada) e reabertura na mesma versão não mostram nada.
 */
fun shouldShowWhatsNew(lastSeenVersion: String?, currentVersion: String): Boolean =
    !lastSeenVersion.isNullOrBlank() && lastSeenVersion != currentVersion &&
        ReleasePolicy.isNewerVersion(currentVersion, lastSeenVersion)
