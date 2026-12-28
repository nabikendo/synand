package synand.core

import java.security.MessageDigest
import kotlin.math.roundToInt

// Lógica pura dos recursos de "Casa e continuidade" (itens numerados do README). Nada aqui fala com
// a rede nem com o Android, e nenhum texto para a pessoa sai daqui: as telas é que o escrevem.

// ---------------------------------------------------------------------------
// Item 4: grupos de aparelhos e perfis de sessão
// ---------------------------------------------------------------------------

/**
 * Perfil de sessão: como assistir a um aparelho ou grupo. [maxBitrateKbps] 0 é "sem limite",
 * como em [Message.Quality]. [eco] reaproveita o modo de economia que já existe.
 */
data class SessionProfile(
    val id: String,
    val maxBitrateKbps: Int,
    val maxLong: Int,
    val maxShort: Int,
    val maxFps: Int = 0,
    val soundOn: Boolean = false,
    val privacyBlackout: Boolean = false,
    val eco: EcoMode = EcoMode.AUTO,
) {
    /**
     * O pedido de qualidade nesta tela: [saving] é a economia já resolvida pelo [eco] do perfil,
     * [refreshRate] a taxa daqui e [highRefresh] se o outro lado aceita mais de 60 quadros.
     */
    fun quality(saving: Boolean, refreshRate: Float, highRefresh: Boolean): Message.Quality {
        val wanted = quality()
        if (saving) {
            val eco = qualityRequest(AdaptiveQuality.LEVELS.last(), saving = true)
            return Message.Quality(
                maxBitrateKbps = if (wanted.maxBitrateKbps == 0) eco.maxBitrateKbps else minOf(wanted.maxBitrateKbps, eco.maxBitrateKbps),
                maxLong = minOf(wanted.maxLong, eco.maxLong),
                maxShort = minOf(wanted.maxShort, eco.maxShort),
                maxFps = if (wanted.maxFps == 0) eco.maxFps else minOf(wanted.maxFps, eco.maxFps),
            )
        }
        if (wanted.maxFps <= 60) return wanted
        val fps = if (highRefresh && refreshRate > 61f) minOf(wanted.maxFps, refreshRate.toInt()) else 60
        return wanted.copy(maxFps = fps)
    }

    /** O pedido de qualidade correspondente, pronto para mandar ao outro aparelho. */
    fun quality(): Message.Quality = Message.Quality(
        maxBitrateKbps = maxBitrateKbps.coerceAtLeast(0),
        maxLong = maxLong.coerceAtLeast(320),
        maxShort = maxShort.coerceAtLeast(240),
        maxFps = maxFps.coerceIn(0, 120),
    )

    companion object {
        /** Perfis prontos. */
        val BUILTINS: List<SessionProfile> = listOf(
            SessionProfile("nitida", 0, 3840, 2160),
            SessionProfile("cinema", 12_000, 2560, 1440, maxFps = 30, soundOn = true),
            SessionProfile("jogo", 8_000, 1920, 1080, maxFps = 120, soundOn = true, eco = EcoMode.OFF),
            SessionProfile("leitura", 3_000, 1920, 1200, maxFps = 15),
            SessionProfile("economia", 1_200, 960, 540, maxFps = 24, eco = EcoMode.ON),
            SessionProfile("privado", 6_000, 1920, 1080, privacyBlackout = true),
        )

        fun builtin(id: String): SessionProfile? = BUILTINS.firstOrNull { it.id == id }
    }
}

// ---------------------------------------------------------------------------
// Item 52: compatibilidade entre aparelhos
// ---------------------------------------------------------------------------

enum class CompatLevel { FULL, PARTIAL, BASIC }

/** [missing] são as capacidades ([Caps]) que este aparelho tem e o outro não. */
data class CompatReport(val level: CompatLevel, val missing: List<Int>, val newerHere: Boolean?)

/** Compara este aparelho com o par. Quem é da 0.2.0 ou anterior não anuncia nada: espelha e controla, e só. */
fun compatibility(myVersion: String, myCapabilities: Int, peer: DeviceInfo): CompatReport {
    val missing = (0 until 31).map { 1 shl it }.filter { myCapabilities and it != 0 && !peer.has(it) }
    if (peer.appVersion.isEmpty() || peer.capabilities == 0) return CompatReport(CompatLevel.BASIC, missing, newerHere = true)
    val order = compareVersions(myVersion, peer.appVersion)
    val level = if (missing.isEmpty() && order == 0) CompatLevel.FULL else CompatLevel.PARTIAL
    return CompatReport(level, missing, newerHere = if (order == 0) null else order > 0)
}

// ---------------------------------------------------------------------------
// Item 181: estatísticas do atraso
// ---------------------------------------------------------------------------

/**
 * Percentil por posto mais próximo: p95 é o valor abaixo do qual ficam 95% das amostras.
 * [p] vai de 0 a 100. Lista vazia devolve 0.0.
 */
fun percentile(values: List<Double>, p: Double): Double {
    if (values.isEmpty()) return 0.0
    val sorted = values.sorted()
    val rank = ((p.coerceIn(0.0, 100.0) / 100.0) * sorted.size).roundToInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
}

// ---------------------------------------------------------------------------
// Item 79: sincronização automática da área de transferência (opt-in)
// ---------------------------------------------------------------------------

enum class ClipboardDecision {
    SEND,
    SKIP_DISABLED,
    SKIP_EMPTY,
    SKIP_SAME,
    SKIP_TOO_BIG,
    SKIP_SENSITIVE,
}

/** Hash curto do texto copiado, para reconhecer repetição sem guardar o texto. */
fun clipboardHash(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { "%02x".format(it) }
}

/**
 * Heurística honesta de "isso parece segredo": cabeçalho de chave privada, rótulo de senha,
 * número de cartão válido (Luhn) ou código de verificação sozinho. Não pega tudo — por isso a
 * sincronização automática nasce desligada e quem liga aceita o risco.
 */
fun looksLikeSecret(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.contains("PRIVATE KEY-----")) return true
    val lower = trimmed.lowercase()
    if (Regex("(?m)^(senha|password|passwd|pin|token|secret)\\s*[:=]").containsMatchIn(lower)) return true
    val digits = trimmed.filter { it.isDigit() }
    val onlyDigitsAndSeparators = trimmed.all { it.isDigit() || it == ' ' || it == '-' }
    if (onlyDigitsAndSeparators && digits.length in 13..19 && luhnValid(digits)) return true
    // Código de verificação sozinho: 4 a 8 dígitos e nada mais.
    if (trimmed.length in 4..8 && trimmed.all { it.isDigit() }) return true
    return false
}

private fun luhnValid(digits: String): Boolean {
    var sum = 0
    var double = false
    for (i in digits.length - 1 downTo 0) {
        var d = digits[i] - '0'
        if (double) {
            d *= 2
            if (d > 9) d -= 9
        }
        sum += d
        double = !double
    }
    return sum % 10 == 0
}

/**
 * Decide se o texto recém-copiado vai para o outro aparelho. [lastSentHash] é o hash do último
 * texto enviado ou recebido — é ele que impede o vai-e-volta infinito entre os dois aparelhos.
 */
fun clipboardDecision(
    enabled: Boolean,
    text: String,
    lastSentHash: String?,
    maxChars: Int = 32_767,
): ClipboardDecision = when {
    !enabled -> ClipboardDecision.SKIP_DISABLED
    text.isBlank() -> ClipboardDecision.SKIP_EMPTY
    text.length > maxChars -> ClipboardDecision.SKIP_TOO_BIG
    clipboardHash(text) == lastSentHash -> ClipboardDecision.SKIP_SAME
    looksLikeSecret(text) -> ClipboardDecision.SKIP_SENSITIVE
    else -> ClipboardDecision.SEND
}
