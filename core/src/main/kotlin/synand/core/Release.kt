package synand.core

/**
 * Atualização oferecida a partir da Release mais recente do GitHub.
 *
 * A lógica fica no núcleo, sem Android, para ser testada como o resto do protocolo: comparar versões,
 * decidir quando consultar de novo, respeitar o "Mais tarde" e conferir a resposta do GitHub antes de
 * baixar qualquer coisa. Baixar, conferir a assinatura do APK e abrir o instalador é papel do app.
 */
data class ReleaseOffer(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    /** SHA-256 do APK informado pelo GitHub, quando ele informa. */
    val sha256: String?,
)

object ReleasePolicy {
    /** Consultar o GitHub no máximo a cada 12 horas, como nos outros apps. */
    const val CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000

    /** "Mais tarde" cala o aviso daquela versão por um dia; a busca manual ignora isso. */
    const val DISMISS_MS = 24L * 60 * 60 * 1000

    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val MAX_NOTES_CHARS = 4_000

    /** Verdadeiro quando já passou o intervalo desde a última consulta. Relógio andando para trás não trava. */
    fun shouldCheck(lastCheckMs: Long, nowMs: Long): Boolean =
        lastCheckMs <= 0 || nowMs < lastCheckMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS

    /** Verdadeiro enquanto o "Mais tarde" daquela versão ainda vale. */
    fun isDismissed(dismissedVersion: String?, dismissedAtMs: Long, version: String, nowMs: Long): Boolean =
        dismissedVersion == version && nowMs - dismissedAtMs in 0 until DISMISS_MS

    /** Compara `MAIOR.MENOR.CORREÇÃO` numericamente. Formato fora disso nunca é versão nova. */
    fun isNewerVersion(candidate: String, current: String): Boolean {
        val new = parseVersion(candidate) ?: return false
        val installed = parseVersion(current) ?: return false
        for (i in new.indices) {
            if (new[i] != installed[i]) return new[i] > installed[i]
        }
        return false
    }

    /**
     * Assinatura aceita para atualizar por cima: os mesmos certificados do app instalado, ou uma rotação
     * declarada em que o certificado antigo aparece no histórico do APK novo.
     */
    fun signatureAllowed(installed: Set<String>, archive: Set<String>, archiveHistory: Set<String>): Boolean =
        archive.isNotEmpty() && (archive == installed || (installed.size == 1 && installed.single() in archiveHistory))

    /**
     * Lê a resposta de `releases/latest` e devolve a oferta, ou `null` quando não há atualização para
     * oferecer: versão igual ou mais antiga, rascunho, pré-lançamento, ou APK fora do padrão que o
     * fluxo de publicação gera (`Synand-<versão>.apk` na tag `v<versão>`).
     */
    fun parseLatestRelease(json: String, currentVersion: String): ReleaseOffer? {
        val release = Json.parse(json) as? Map<*, *> ?: return null
        if (release["draft"] == true || release["prerelease"] == true) return null
        val tag = release["tag_name"] as? String ?: return null
        if (!tag.startsWith("v")) return null
        val version = tag.drop(1)
        if (!isNewerVersion(version, currentVersion)) return null

        val fileName = "Synand-$version.apk"
        val assets = release["assets"] as? List<*> ?: return null
        val asset = assets.filterIsInstance<Map<*, *>>().firstOrNull { it["name"] == fileName } ?: return null
        val url = asset["browser_download_url"] as? String ?: return null
        if (url != "https://github.com/nabikendo/synand/releases/download/v$version/$fileName") return null
        val size = (asset["size"] as? Number)?.toLong() ?: return null
        if (size !in 1..MAX_APK_BYTES) return null

        // Quando o GitHub informa o resumo do arquivo, ele tem que estar bem formado; o app confere depois.
        val digest = asset["digest"] as? String
        val sha256 = when {
            digest == null -> null
            digest.startsWith("sha256:") && digest.drop(7).matches(Regex("[0-9a-f]{64}")) -> digest.drop(7)
            else -> return null
        }

        val notes = (release["body"] as? String).orEmpty().trim().take(MAX_NOTES_CHARS)
        return ReleaseOffer(version, notes, url, size, sha256)
    }

    private fun parseVersion(text: String): List<Int>? {
        val parts = text.trim().split(".")
        if (parts.size != 3) return null
        return parts.map { part ->
            if (part.isEmpty() || part.any { !it.isDigit() }) return null
            part.toIntOrNull() ?: return null
        }
    }
}

/** Leitor de JSON mínimo, só o bastante para a resposta do GitHub. Texto inválido vira `null`. */
private object Json {
    fun parse(text: String): Any? = try {
        val reader = Reader(text)
        val value = reader.value()
        reader.spaces()
        if (reader.atEnd()) value else null
    } catch (_: IllegalArgumentException) {
        null
    }

    private class Reader(private val text: String) {
        private var index = 0

        fun atEnd() = index >= text.length

        fun spaces() {
            while (!atEnd() && text[index] in " \t\r\n") index++
        }

        fun value(): Any? {
            spaces()
            if (atEnd()) fail()
            return when (text[index]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun obj(): Map<String, Any?> {
            expect('{')
            val map = mutableMapOf<String, Any?>()
            spaces()
            if (take('}')) return map
            while (true) {
                spaces()
                val key = string()
                spaces()
                expect(':')
                map[key] = value()
                spaces()
                if (take('}')) return map
                expect(',')
            }
        }

        private fun array(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            spaces()
            if (take(']')) return list
            while (true) {
                list += value()
                spaces()
                if (take(']')) return list
                expect(',')
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (atEnd()) fail()
                when (val char = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> out.append(escape())
                    else -> out.append(char)
                }
            }
        }

        private fun escape(): Char {
            if (atEnd()) fail()
            return when (val char = text[index++]) {
                '"', '\\', '/' -> char
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (index + 4 > text.length) fail()
                    val code = text.substring(index, index + 4).toIntOrNull(16) ?: fail()
                    index += 4
                    code.toChar()
                }
                else -> fail()
            }
        }

        private fun number(): Double {
            val start = index
            while (!atEnd() && text[index] in "-+0123456789.eE") index++
            if (start == index) fail()
            return text.substring(start, index).toDoubleOrNull() ?: fail()
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!text.startsWith(word, index)) fail()
            index += word.length
            return value
        }

        private fun take(char: Char): Boolean {
            if (atEnd() || text[index] != char) return false
            index++
            return true
        }

        private fun expect(char: Char) {
            if (!take(char)) fail()
        }

        private fun fail(): Nothing = throw IllegalArgumentException("JSON inválido")
    }
}
