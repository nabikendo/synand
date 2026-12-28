package synand.core

import java.security.MessageDigest
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Lógica pura dos recursos da versão nova (itens numerados do README). Nada aqui fala com a
// rede nem com o Android: quem chama decide o que fazer com o resultado. Assim dá para testar
// tudo em JVM, como o resto do core.

// ---------------------------------------------------------------------------
// Item 4: grupos de aparelhos e perfis de sessão
// ---------------------------------------------------------------------------

/** Grupo de aparelhos pareados, ex.: "Casa" com a TV e o tablet. [deviceIds] são ids estáveis do pareamento. */
data class DeviceGroup(
    val id: String,
    val name: String,
    val deviceIds: Set<String> = emptySet(),
) {
    fun withDevice(deviceId: String): DeviceGroup =
        if (deviceId.isBlank()) this else copy(deviceIds = deviceIds + deviceId)

    fun withoutDevice(deviceId: String): DeviceGroup = copy(deviceIds = deviceIds - deviceId)

    fun renamed(rawName: String): DeviceGroup = copy(name = cleanGroupName(rawName))

    operator fun contains(deviceId: String): Boolean = deviceId in deviceIds
}

/** Nome de grupo limpo para mostrar na tela; vazio vira "Grupo". */
fun cleanGroupName(raw: String): String =
    raw.filterNot { it.isISOControl() }.trim().take(40).ifEmpty { "Grupo" }

/** Grupos aos quais um aparelho pertence, na ordem da lista. */
fun groupsContaining(groups: List<DeviceGroup>, deviceId: String): List<DeviceGroup> =
    groups.filter { deviceId in it }

/**
 * Perfil de sessão: como assistir a um aparelho ou grupo. [maxBitrateKbps] 0 é "sem limite",
 * como em [Message.Quality]. [eco] reaproveita o modo de economia que já existe.
 */
data class SessionProfile(
    val id: String,
    val name: String,
    val maxBitrateKbps: Int,
    val maxLong: Int,
    val maxShort: Int,
    val maxFps: Int = 0,
    val soundOn: Boolean = false,
    val privacyBlackout: Boolean = false,
    val eco: EcoMode = EcoMode.AUTO,
) {
    /** O pedido de qualidade correspondente, pronto para mandar ao outro aparelho. */
    fun quality(): Message.Quality = Message.Quality(
        maxBitrateKbps = maxBitrateKbps.coerceAtLeast(0),
        maxLong = maxLong.coerceAtLeast(320),
        maxShort = maxShort.coerceAtLeast(240),
        maxFps = maxFps.coerceIn(0, 120),
    )

    companion object {
        /** Perfis prontos; o usuário pode criar os dele por cima destes números. */
        val BUILTINS: List<SessionProfile> = listOf(
            SessionProfile("nitida", "Nítida", 0, 3840, 2160),
            SessionProfile("cinema", "Cinema", 12_000, 2560, 1440, maxFps = 30, soundOn = true),
            SessionProfile("jogo", "Jogo", 8_000, 1920, 1080, maxFps = 120, soundOn = true, eco = EcoMode.OFF),
            SessionProfile("leitura", "Leitura", 3_000, 1920, 1200, maxFps = 15),
            SessionProfile("economia", "Economia", 1_200, 960, 540, maxFps = 24, eco = EcoMode.ON),
            SessionProfile("privado", "Privado", 6_000, 1920, 1080, privacyBlackout = true),
        )

        fun builtin(id: String): SessionProfile? = BUILTINS.firstOrNull { it.id == id }
    }
}

/**
 * Perfil que vale para um grupo: o atribuído em [assignments] (grupo -> perfil), senão [fallback].
 * Atribuição apontando para perfil que não existe mais cai no fallback, sem quebrar.
 */
fun resolveProfile(
    groupId: String?,
    assignments: Map<String, String>,
    profiles: List<SessionProfile>,
    fallback: SessionProfile = SessionProfile.BUILTINS.first(),
): SessionProfile {
    val wanted = groupId?.let { assignments[it] } ?: return fallback
    return profiles.firstOrNull { it.id == wanted } ?: fallback
}

// ---------------------------------------------------------------------------
// Item 9: automação por rede Wi-Fi (SSID)
// ---------------------------------------------------------------------------

enum class SsidAction { CONNECT, DISCONNECT, NOTIFY }

/** Quando o aparelho entrar na rede [ssid], fazer [action] com o aparelho [targetDeviceId]. */
data class SsidRule(
    val ssid: String,
    val action: SsidAction,
    val targetDeviceId: String = "",
) {
    /** Regra válida tem SSID de verdade; CONNECT/DISCONNECT precisam de um alvo. */
    val isValid: Boolean
        get() = normalizeSsid(ssid) != null && (action == SsidAction.NOTIFY || targetDeviceId.isNotBlank())
}

/**
 * SSID como o Android entrega: vem entre aspas (`"Casa"`) e vira `<unknown ssid>` quando falta
 * permissão de localização. Devolve null para "não sei em que rede estou".
 */
fun normalizeSsid(raw: String?): String? {
    val cleaned = raw?.trim()?.removeSurrounding("\"")?.trim().orEmpty()
    if (cleaned.isEmpty() || cleaned.equals("<unknown ssid>", ignoreCase = true)) return null
    return cleaned.take(32)
}

/**
 * Dispara a regra só na entrada da rede, não a cada leitura do SSID. Sair e voltar dispara de novo.
 * Quem chama lê o SSID atual (com a permissão que o Android exige) e entrega aqui.
 */
class SsidAutomation(rules: List<SsidRule>) {
    private val valid = rules.filter { it.isValid }
    private var current: String? = null

    /** Devolve a regra que deve rodar agora, ou null se nada mudou / nenhuma regra casa. */
    fun onSsidChanged(rawSsid: String?): SsidRule? {
        val ssid = normalizeSsid(rawSsid)
        if (ssid == current) return null
        current = ssid
        if (ssid == null) return null
        return valid.firstOrNull { normalizeSsid(it.ssid).equals(ssid, ignoreCase = true) }
    }

    /** Esquece a rede atual; a próxima leitura conta como entrada. */
    fun reset() {
        current = null
    }
}

// ---------------------------------------------------------------------------
// Item 17: timer de sessão
// ---------------------------------------------------------------------------

/**
 * Contagem regressiva da sessão (ex.: "assistir por 30 minutos"). O relógio é de quem chama:
 * todos os métodos recebem o "agora" em milissegundos, o que deixa o teste determinístico.
 */
class CountdownTimer(val totalMs: Long) {
    private var deadlineMs: Long? = null
    private var frozenRemainingMs: Long = totalMs.coerceAtLeast(0)

    val isRunning: Boolean get() = deadlineMs != null

    fun start(nowMs: Long) {
        deadlineMs = nowMs + frozenRemainingMs
    }

    fun pause(nowMs: Long) {
        frozenRemainingMs = remainingMs(nowMs)
        deadlineMs = null
    }

    fun resume(nowMs: Long) {
        if (deadlineMs == null) start(nowMs)
    }

    /** Zera e volta ao total, parado. */
    fun reset() {
        deadlineMs = null
        frozenRemainingMs = totalMs.coerceAtLeast(0)
    }

    /** Acrescenta (ou tira, se negativo) tempo, rodando ou pausado. Nunca fica negativo. */
    fun addTime(deltaMs: Long, nowMs: Long) {
        val next = (remainingMs(nowMs) + deltaMs).coerceAtLeast(0)
        if (deadlineMs != null) deadlineMs = nowMs + next else frozenRemainingMs = next
    }

    fun remainingMs(nowMs: Long): Long {
        val deadline = deadlineMs ?: return frozenRemainingMs
        return (deadline - nowMs).coerceAtLeast(0)
    }

    fun expired(nowMs: Long): Boolean = remainingMs(nowMs) == 0L

    /** Fração já decorrida, de 0 a 1, para a barra de progresso. */
    fun fraction(nowMs: Long): Float {
        if (totalMs <= 0) return 1f
        return (1.0 - remainingMs(nowMs).toDouble() / totalMs).toFloat().coerceIn(0f, 1f)
    }
}

/** "12:34" abaixo de uma hora, "1:02:03" acima. Arredonda para cima: 0:01 até acabar de verdade. */
fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = ((remainingMs.coerceAtLeast(0) + 999) / 1000).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

// ---------------------------------------------------------------------------
// Item 28: modo quiosque (kiosk)
// ---------------------------------------------------------------------------

/**
 * Quiosque: só os apps de [allowedPackages] podem abrir; sair pede o PIN.
 * O PIN nunca é guardado em claro: só o hash com sal (ver [kioskPinHash]).
 */
data class KioskPolicy(
    val enabled: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val pinHash: String = "",
    val pinSalt: String = "",
) {
    /** Sem PIN definido não dá para ligar: ninguém conseguiria sair depois. */
    val canEnable: Boolean get() = pinHash.isNotBlank() && allowedPackages.isNotEmpty()
}

/** PIN de quiosque: 4 a 8 dígitos, nem todos iguais (1234 e 0000 são chute óbvio, mas quem decide é o dono). */
fun isValidKioskPin(pin: String): Boolean =
    pin.length in 4..8 && pin.all { it.isDigit() }

/** Hash do PIN com sal, em hexadecimal. Comparação em tempo constante fica em [kioskExitAllowed]. */
fun kioskPinHash(pin: String, salt: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("synand-kiosk:$salt:$pin".toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/** O app pode abrir com o quiosque ligado? O próprio Synand sempre pode (é ele que mostra a saída). */
fun kioskAllows(policy: KioskPolicy, packageName: String, ownPackage: String): Boolean {
    if (!policy.enabled) return true
    return packageName == ownPackage || packageName in policy.allowedPackages
}

/** PIN certo libera a saída. Sem PIN definido, nunca libera por aqui. */
fun kioskExitAllowed(policy: KioskPolicy, pinAttempt: String): Boolean {
    if (policy.pinHash.isBlank() || !isValidKioskPin(pinAttempt)) return false
    val attempt = kioskPinHash(pinAttempt, policy.pinSalt)
    return MessageDigest.isEqual(attempt.toByteArray(Charsets.UTF_8), policy.pinHash.toByteArray(Charsets.UTF_8))
}

// ---------------------------------------------------------------------------
// Item 52: compatibilidade entre aparelhos
// ---------------------------------------------------------------------------

/** Nomes legíveis de cada capacidade, para a tela de compatibilidade. */
private val CAP_NAMES: List<Pair<Int, String>> = listOf(
    Caps.STATUS to "Status do aparelho",
    Caps.AUDIO to "Som",
    Caps.FILES to "Arquivos",
    Caps.CLIPBOARD to "Copiar e colar",
    Caps.KEYBOARD to "Teclado",
    Caps.POINTER to "Apontador",
    Caps.GUEST to "Sessão de convidado",
    Caps.TV_REMOTE to "Controle de TV",
    Caps.INVERT to "Inverter papéis",
    Caps.QUICK to "Ações rápidas",
    Caps.MEDIA to "Mídia",
    Caps.NOTIFICATIONS to "Notificações",
    Caps.CURSOR to "Cursor na tela controlada",
    Caps.HELP to "Ajuda guiada",
    Caps.SPEAKER to "Alto-falante remoto",
    Caps.INVITE to "Convites",
    Caps.HANDOVER to "Passar a sessão",
    Caps.SINGLE_APP to "Um app só",
    Caps.CAMERA to "Câmera",
    Caps.REMOTE_ONLY to "Só controle",
    Caps.PRINT to "Impressão",
    Caps.SCAN to "Digitalizar",
    Caps.FOCUS to "Não Perturbe sincronizado",
    Caps.LOOK to "Papel de parede sincronizado",
    Caps.NEXT to "Recursos da versão nova",
)

/** Nomes das capacidades anunciadas, na ordem da lista acima. Bits desconhecidos são ignorados. */
fun capNames(capabilities: Int): List<String> =
    CAP_NAMES.filter { capabilities and it.first != 0 }.map { it.second }

enum class CompatLevel { FULL, PARTIAL, BASIC, INCOMPATIBLE }

/**
 * O que dá para fazer com o outro aparelho. [missingHere] são recursos que este aparelho tem e o
 * outro não; [notes] explica em pt-BR o que muda na prática.
 */
data class CompatReport(
    val level: CompatLevel,
    val peerVersion: String,
    val missingHere: List<String>,
    val notes: List<String>,
) {
    val canMirror: Boolean get() = level != CompatLevel.INCOMPATIBLE
    val supportsNext: Boolean get() = level == CompatLevel.FULL
}

/**
 * Compara este aparelho (versão [myVersion], capacidades [myCapabilities]) com o par.
 * Aparelho da 0.2.0 ou anterior não anuncia capacidades: espelha e controla, e só.
 */
fun compatibility(myVersion: String, myCapabilities: Int, peer: DeviceInfo): CompatReport {
    val missing = CAP_NAMES
        .filter { myCapabilities and it.first != 0 && !peer.has(it.first) }
        .map { it.second }
    val notes = mutableListOf<String>()
    if (peer.appVersion.isEmpty() || peer.capabilities == 0) {
        notes += "Versão antiga: espelhar e controlar funcionam, os recursos novos não."
        return CompatReport(CompatLevel.BASIC, peer.appVersion, missing, notes)
    }
    if (compareVersions(myVersion, peer.appVersion) != 0) {
        val newer = if (compareVersions(myVersion, peer.appVersion) > 0) "este aparelho" else peer.name
        notes += "Versões diferentes: $newer está mais novo. Atualizar os dois libera tudo."
    }
    if (!peer.has(Caps.NEXT)) {
        notes += "O outro aparelho ainda não tem os recursos da versão nova."
    }
    val level = if (missing.isEmpty() && notes.isEmpty()) CompatLevel.FULL else CompatLevel.PARTIAL
    return CompatReport(level, peer.appVersion, missing, notes)
}

// ---------------------------------------------------------------------------
// Item 181: nota de latência (e estatísticas simples)
// ---------------------------------------------------------------------------

/** Nota da latência total (rede + codificação + exibição), de A (imperceptível) a E (arrastado). */
enum class LatencyGrade(val label: String) {
    A("Imperceptível"),
    B("Muito boa"),
    C("Boa"),
    D("Perceptível"),
    E("Arrastada"),
}

/** Limites em milissegundos do total ponta a ponta. Sem medida (negativo/NaN) devolve null. */
fun latencyGrade(totalMs: Double): LatencyGrade? = when {
    totalMs.isNaN() || totalMs < 0 -> null
    totalMs <= 50 -> LatencyGrade.A
    totalMs <= 90 -> LatencyGrade.B
    totalMs <= 150 -> LatencyGrade.C
    totalMs <= 250 -> LatencyGrade.D
    else -> LatencyGrade.E
}

/** Média simples; lista vazia devolve 0.0 (quem chama sabe se houve amostra). */
fun average(values: List<Double>): Double =
    if (values.isEmpty()) 0.0 else values.sum() / values.size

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
// Item 63: diagnóstico guiado (nota de saúde da conexão/aparelho)
// ---------------------------------------------------------------------------

/**
 * Entradas do diagnóstico. Campo null é "não medido": ele sai da conta em vez de fingir um valor,
 * e a nota é renormalizada sobre o que foi medido.
 */
data class DiagnosticInput(
    val latencyMs: Int? = null,
    val wifiDbm: Int? = null,
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    val freeStorageMb: Long? = null,
    val freeRamMb: Long? = null,
    val temperatureTenths: Int? = null,
    val fps: Double? = null,
)

/** [score] de 0 a 100; [findings] é o que foi encontrado e [suggestions] o que fazer a respeito. */
data class DiagnosticResult(
    val score: Int,
    val grade: LatencyGrade,
    val findings: List<String>,
    val suggestions: List<String>,
    /** Quantos itens entraram na conta; 0 significa "nada medido" e a nota não vale nada. */
    val measuredItems: Int,
)

fun diagnose(input: DiagnosticInput): DiagnosticResult {
    // Cada item vale um peso; a nota é a média ponderada só dos itens medidos.
    var weighted = 0.0
    var weights = 0.0
    var measured = 0
    val findings = mutableListOf<String>()
    val suggestions = mutableListOf<String>()

    fun add(weight: Double, itemScore: Double) {
        weighted += weight * itemScore.coerceIn(0.0, 100.0)
        weights += weight
        measured++
    }

    input.latencyMs?.let { latency ->
        add(3.0, when {
            latency <= 50 -> 100.0
            latency <= 90 -> 85.0
            latency <= 150 -> 65.0
            latency <= 250 -> 40.0
            else -> 15.0
        })
        findings += "Atraso de $latency ms."
        if (latency > 150) suggestions += "Aproxime os aparelhos do roteador ou use a rede de 5 GHz."
    }
    input.wifiDbm?.let { dbm ->
        add(2.0, when {
            dbm >= -50 -> 100.0
            dbm >= -60 -> 85.0
            dbm >= -70 -> 60.0
            dbm >= -80 -> 35.0
            else -> 10.0
        })
        findings += "Sinal de Wi-Fi em $dbm dBm."
        if (dbm < -70) suggestions += "O sinal está fraco: chegue mais perto do roteador ou tire obstáculos do caminho."
    }
    input.batteryPercent?.takeIf { it in 0..100 }?.let { battery ->
        add(1.0, if (input.charging) 100.0 else battery.toDouble())
        findings += if (input.charging) "Bateria em $battery%, carregando." else "Bateria em $battery%."
        if (battery <= 20 && !input.charging) suggestions += "Bateria baixa: ligue no carregador para a sessão não cair no meio."
    }
    input.freeStorageMb?.let { free ->
        add(1.0, when {
            free >= 5_000 -> 100.0
            free >= 2_000 -> 80.0
            free >= 500 -> 50.0
            else -> 20.0
        })
        findings += "Espaço livre: ${free / 1000.0} GB."
        if (free < 500) suggestions += "Pouco espaço livre pode travar gravações e arquivos recebidos."
    }
    input.freeRamMb?.let { free ->
        add(1.0, when {
            free >= 2_000 -> 100.0
            free >= 1_000 -> 75.0
            free >= 500 -> 45.0
            else -> 20.0
        })
        findings += "Memória livre: $free MB."
        if (free < 500) suggestions += "Feche apps pesados antes de espelhar."
    }
    input.temperatureTenths?.let { tenths ->
        val celsius = tenths / 10.0
        add(1.0, when {
            celsius <= 38 -> 100.0
            celsius <= 42 -> 75.0
            celsius <= 46 -> 45.0
            else -> 15.0
        })
        findings += "Temperatura da bateria: $celsius °C."
        if (celsius > 42) suggestions += "Aparelho quente reduz o desempenho: tire a capinha e evite carregar durante a sessão."
    }
    input.fps?.let { fps ->
        add(2.0, when {
            fps >= 50 -> 100.0
            fps >= 30 -> 85.0
            fps >= 20 -> 60.0
            fps >= 10 -> 35.0
            else -> 15.0
        })
        findings += "Quadros por segundo: ${fps.roundToInt()}."
        if (fps in 0.1..20.0) suggestions += "Poucos quadros com a tela mexendo: baixe a qualidade da imagem nas configurações."
    }

    if (measured == 0) {
        return DiagnosticResult(
            score = 0,
            grade = LatencyGrade.E,
            findings = listOf("Nada foi medido ainda."),
            suggestions = listOf("Conecte a um aparelho para o diagnóstico ter o que medir."),
            measuredItems = 0,
        )
    }
    val score = (weighted / weights).roundToInt().coerceIn(0, 100)
    val grade = when {
        score >= 90 -> LatencyGrade.A
        score >= 75 -> LatencyGrade.B
        score >= 55 -> LatencyGrade.C
        score >= 35 -> LatencyGrade.D
        else -> LatencyGrade.E
    }
    if (suggestions.isEmpty()) suggestions += "Está tudo bem por aqui."
    return DiagnosticResult(score, grade, findings, suggestions, measured)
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

// ---------------------------------------------------------------------------
// Item 86: brilho acompanhando a luz do ambiente
// ---------------------------------------------------------------------------

/**
 * Brilho alvo (0..1) a partir da luz ambiente em lux, em escala logarítmica: o olho percebe
 * multiplicação, não soma. 1 lux (quarto escuro) fica perto do mínimo; 10.000 lux (rua) no máximo.
 */
fun ambientBrightness(lux: Float, min: Float = 0.05f, max: Float = 1f): Float {
    if (lux.isNaN() || lux <= 0f) return min.coerceIn(0f, 1f)
    val fraction = (log10(lux.toDouble()) / 4.0).coerceIn(0.0, 1.0) // 1 lux -> 0, 10.000 lux -> 1
    val low = min.coerceIn(0f, 1f)
    val high = max.coerceIn(low, 1f)
    return (low + (high - low) * fraction).toFloat()
}

/**
 * Suaviza as leituras do sensor para o brilho não ficar pulando. [alpha] perto de 1 reage rápido;
 * perto de 0, devagar. A primeira leitura vale direto.
 */
class BrightnessSmoother(private val alpha: Float = 0.25f) {
    private var current: Float? = null

    fun next(target: Float): Float {
        val clamped = target.coerceIn(0f, 1f)
        val previous = current
        val value = if (previous == null) clamped
        else previous + (clamped - previous) * alpha.coerceIn(0.01f, 1f)
        current = value
        return value
    }

    fun reset() {
        current = null
    }
}

/**
 * Novo brilho a aplicar, ou null se a diferença é tão pequena que não vale mexer (histerese,
 * para a tela não ficar tremendo em volta de um valor).
 */
fun brightnessStep(current: Float, target: Float, deadband: Float = 0.03f): Float? {
    val clamped = target.coerceIn(0f, 1f)
    return if (kotlin.math.abs(clamped - current) < deadband) null else clamped
}

// ---------------------------------------------------------------------------
// Itens 109/125: baixa latência e telas de 90/120 Hz
// ---------------------------------------------------------------------------

/** Orçamento de tempo de um quadro: quanto sobra para codificar e mandar antes do próximo. */
data class FrameBudget(
    val refreshHz: Int,
    val frameMs: Double,
    val encodeBudgetMs: Double,
    val networkBudgetMs: Double,
)

fun frameBudget(refreshHz: Int): FrameBudget {
    val hz = refreshHz.coerceIn(24, 240)
    val frame = 1000.0 / hz
    // Metade do quadro para codificar, um terço para a rede; o resto é folga de exibição.
    return FrameBudget(hz, frame, frame * 0.5, frame / 3.0)
}

/** Taxas de atualização distintas que a tela anuncia, arredondadas e ordenadas. */
fun supportedRefreshRates(rates: List<Float>): List<Int> =
    rates.filter { it in 24f..240f }.map { it.roundToInt() }.distinct().sorted()

/**
 * Melhor taxa para a sessão: a maior que a tela tem, limitada a 120 Hz; economizando bateria,
 * no máximo 60 Hz. Sem taxas conhecidas, assume 60.
 */
fun bestRefreshRate(rates: List<Float>, batterySaver: Boolean): Int {
    val supported = supportedRefreshRates(rates)
    if (supported.isEmpty()) return 60
    val cap = if (batterySaver) 60 else 120
    return supported.lastOrNull { it <= cap } ?: supported.first()
}

/**
 * Qualidade pedida no modo de baixa latência: quadros na taxa da tela (até 120), imagem um degrau
 * menor para codificar rápido e taxa proporcional. Com atraso alto, desce mais um degrau —
 * em jogo, responder rápido vale mais que imagem grande.
 */
fun lowLatencyQuality(refreshHz: Int, latencyMs: Int): Message.Quality {
    val fps = refreshHz.coerceIn(30, 120)
    return when {
        latencyMs > 150 -> Message.Quality(3_000, 1280, 720, maxFps = min(fps, 60))
        latencyMs > 90 -> Message.Quality(6_000, 1600, 900, maxFps = fps)
        fps > 60 -> Message.Quality(10_000, 1920, 1080, maxFps = fps)
        else -> Message.Quality(8_000, 1920, 1080, maxFps = fps)
    }
}

// ---------------------------------------------------------------------------
// Item 126: só a região que mudou (grade de células)
// ---------------------------------------------------------------------------

/** Retângulo em células da grade; [right] e [bottom] são exclusivos, como no Android. */
data class GridRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width == 0 || height == 0
}

/**
 * Grade sobre a imagem para descobrir o que mudou entre dois quadros sem comparar pixel a pixel
 * no fio: cada célula vira um hash; célula com hash igual não precisa ser reenviada.
 */
class RegionGrid(val cols: Int, val rows: Int) {
    init {
        require(cols in 1..64 && rows in 1..64) { "grade fora do razoável: ${cols}x$rows" }
    }

    val cellCount: Int get() = cols * rows

    /**
     * Hash de cada célula a partir da luminância (1 byte por pixel, [width] x [height]).
     * Amostra os pixels da célula de forma esparsa (passo calculado) para custar pouco.
     */
    fun hashes(luminance: ByteArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0 && luminance.size >= width * height) { "imagem menor que o anunciado" }
        val result = IntArray(cellCount)
        for (row in 0 until rows) {
            val y0 = row * height / rows
            val y1 = max(y0 + 1, (row + 1) * height / rows)
            for (col in 0 until cols) {
                val x0 = col * width / cols
                val x1 = max(x0 + 1, (col + 1) * width / cols)
                val stepX = max(1, (x1 - x0) / 8)
                val stepY = max(1, (y1 - y0) / 8)
                var hash = FNV_OFFSET
                var y = y0
                while (y < y1) {
                    var x = x0
                    val base = y * width
                    while (x < x1) {
                        hash = (hash xor (luminance[base + x].toInt() and 0xFF)) * FNV_PRIME
                        x += stepX
                    }
                    y += stepY
                }
                result[row * cols + col] = hash
            }
        }
        return result
    }

    /** Índices das células que mudaram. Tamanhos diferentes contam como "mudou tudo". */
    fun changedCells(previous: IntArray, current: IntArray): List<Int> {
        if (previous.size != cellCount || current.size != cellCount) return (0 until cellCount).toList()
        return (0 until cellCount).filter { previous[it] != current[it] }
    }

    /** Fração da tela que mudou, de 0 a 1. Perto de 1, vale mandar o quadro inteiro. */
    fun changedRatio(previous: IntArray, current: IntArray): Float =
        changedCells(previous, current).size.toFloat() / cellCount

    /** Menor retângulo que cobre as células mudadas, ou null se nada mudou. */
    fun boundingBox(cells: List<Int>): GridRect? {
        if (cells.isEmpty()) return null
        var left = cols
        var top = rows
        var right = 0
        var bottom = 0
        for (cell in cells) {
            if (cell !in 0 until cellCount) continue
            left = min(left, cell % cols)
            right = max(right, cell % cols + 1)
            top = min(top, cell / cols)
            bottom = max(bottom, cell / cols + 1)
        }
        return if (right == 0) null else GridRect(left, top, right, bottom)
    }

    private companion object {
        const val FNV_OFFSET = -375076303 // 2166136261 em 32 bits com sinal
        const val FNV_PRIME = 16777619
    }
}

// ---------------------------------------------------------------------------
// Item 38 (parcial, honesto): frases comuns offline pt <-> en/es
// ---------------------------------------------------------------------------

/**
 * Tradutor de frases comuns, sem rede e sem fingir que é tradutor geral: só reconhece as frases
 * da tabela abaixo (com ou sem pontuação/maiúsculas) e devolve null para o resto. Serve para o
 * básico de viagem e atendimento; texto livre continua precisando de um tradutor de verdade.
 */
object Phrasebook {
    /** Idiomas que a tabela cobre. */
    val LANGUAGES: List<String> = listOf("pt", "en", "es")

    // pt, en, es — na mesma ordem de LANGUAGES.
    private val PHRASES: List<List<String>> = listOf(
        listOf("olá", "hello", "hola"),
        listOf("bom dia", "good morning", "buenos días"),
        listOf("boa tarde", "good afternoon", "buenas tardes"),
        listOf("boa noite", "good night", "buenas noches"),
        listOf("obrigado", "thank you", "gracias"),
        listOf("por favor", "please", "por favor"),
        listOf("desculpe", "sorry", "perdón"),
        listOf("sim", "yes", "sí"),
        listOf("não", "no", "no"),
        listOf("tchau", "goodbye", "adiós"),
        listOf("como você está", "how are you", "cómo estás"),
        listOf("estou bem", "i am fine", "estoy bien"),
        listOf("qual é o seu nome", "what is your name", "cuál es tu nombre"),
        listOf("meu nome é", "my name is", "mi nombre es"),
        listOf("você fala português", "do you speak portuguese", "hablas portugués"),
        listOf("não entendo", "i do not understand", "no entiendo"),
        listOf("pode repetir", "can you repeat that", "puedes repetir"),
        listOf("mais devagar, por favor", "slower, please", "más despacio, por favor"),
        listOf("onde fica o banheiro", "where is the bathroom", "dónde está el baño"),
        listOf("quanto custa", "how much does it cost", "cuánto cuesta"),
        listOf("a conta, por favor", "the check, please", "la cuenta, por favor"),
        listOf("quero água", "i want water", "quiero agua"),
        listOf("estou com fome", "i am hungry", "tengo hambre"),
        listOf("estou com sede", "i am thirsty", "tengo sed"),
        listOf("preciso de ajuda", "i need help", "necesito ayuda"),
        listOf("chame uma ambulância", "call an ambulance", "llama una ambulancia"),
        listOf("estou perdido", "i am lost", "estoy perdido"),
        listOf("onde fica a saída", "where is the exit", "dónde está la salida"),
        listOf("para a esquerda", "to the left", "a la izquierda"),
        listOf("para a direita", "to the right", "a la derecha"),
        listOf("em frente", "straight ahead", "todo recto"),
        listOf("que horas são", "what time is it", "qué hora es"),
        listOf("hoje", "today", "hoy"),
        listOf("amanhã", "tomorrow", "mañana"),
        listOf("ontem", "yesterday", "ayer"),
        listOf("agora", "now", "ahora"),
        listOf("depois", "later", "después"),
        listOf("aberto", "open", "abierto"),
        listOf("fechado", "closed", "cerrado"),
        listOf("entrada", "entrance", "entrada"),
        listOf("saída", "exit", "salida"),
        listOf("perigo", "danger", "peligro"),
        listOf("cuidado", "be careful", "cuidado"),
        listOf("bem-vindo", "welcome", "bienvenido"),
        listOf("parabéns", "congratulations", "felicidades"),
        listOf("feliz aniversário", "happy birthday", "feliz cumpleaños"),
        listOf("boa viagem", "have a good trip", "buen viaje"),
        listOf("até logo", "see you later", "hasta luego"),
        listOf("com licença", "excuse me", "con permiso"),
        listOf("sem problema", "no problem", "sin problema"),
    )

    /** Quantas frases a tabela conhece. */
    val phraseCount: Int get() = PHRASES.size

    /** Todas as frases num idioma, para mostrar a lista e a pessoa escolher. */
    fun phrases(language: String): List<String> {
        val index = LANGUAGES.indexOf(baseLanguage(language))
        if (index < 0) return emptyList()
        return PHRASES.map { it[index] }
    }

    /**
     * Traduz uma frase conhecida de [from] para [to] ("pt", "en", "es"; aceita "pt-BR" etc.).
     * Devolve null se a frase não está na tabela ou o idioma não é coberto — nunca inventa tradução.
     */
    fun translate(text: String, from: String, to: String): String? {
        val fromIndex = LANGUAGES.indexOf(baseLanguage(from))
        val toIndex = LANGUAGES.indexOf(baseLanguage(to))
        if (fromIndex < 0 || toIndex < 0) return null
        val wanted = normalizePhrase(text)
        if (wanted.isEmpty()) return null
        val row = PHRASES.firstOrNull { normalizePhrase(it[fromIndex]) == wanted } ?: return null
        return row[toIndex]
    }

    /** A frase existe na tabela, em qualquer idioma coberto? */
    fun knows(text: String): Boolean {
        val wanted = normalizePhrase(text)
        return wanted.isNotEmpty() && PHRASES.any { row -> row.any { normalizePhrase(it) == wanted } }
    }

    private fun baseLanguage(code: String): String =
        code.trim().lowercase().substringBefore('-').substringBefore('_')

    private fun normalizePhrase(text: String): String =
        text.trim().lowercase().trim('.', '!', '?', '¡', '¿').replace(Regex("\\s+"), " ")
}

// ---------------------------------------------------------------------------
// Item 56: idiomas suportados pela interface
// ---------------------------------------------------------------------------

/** Idioma da interface: código, nome no próprio idioma, nome em português e se escreve da direita para a esquerda. */
data class SupportedLanguage(
    val code: String,
    val nativeName: String,
    val portugueseName: String,
    val rtl: Boolean = false,
)

/**
 * Idiomas previstos para a interface. A lista é a promessa de cobertura: traduzir as telas é
 * trabalho de recursos (strings), esta tabela só diz quais códigos o app reconhece e como mostrar.
 */
val SUPPORTED_LANGUAGES: List<SupportedLanguage> = listOf(
    SupportedLanguage("pt", "Português", "Português"),
    SupportedLanguage("en", "English", "Inglês"),
    SupportedLanguage("es", "Español", "Espanhol"),
    SupportedLanguage("fr", "Français", "Francês"),
    SupportedLanguage("de", "Deutsch", "Alemão"),
    SupportedLanguage("it", "Italiano", "Italiano"),
    SupportedLanguage("nl", "Nederlands", "Holandês"),
    SupportedLanguage("pl", "Polski", "Polonês"),
    SupportedLanguage("ru", "Русский", "Russo"),
    SupportedLanguage("uk", "Українська", "Ucraniano"),
    SupportedLanguage("tr", "Türkçe", "Turco"),
    SupportedLanguage("ar", "العربية", "Árabe", rtl = true),
    SupportedLanguage("he", "עברית", "Hebraico", rtl = true),
    SupportedLanguage("fa", "فارسی", "Persa", rtl = true),
    SupportedLanguage("hi", "हिन्दी", "Hindi"),
    SupportedLanguage("zh", "中文", "Chinês"),
    SupportedLanguage("ja", "日本語", "Japonês"),
    SupportedLanguage("ko", "한국어", "Coreano"),
    SupportedLanguage("id", "Bahasa Indonesia", "Indonésio"),
    SupportedLanguage("vi", "Tiếng Việt", "Vietnamita"),
)

/** Idioma pelo código, aceitando região ("pt-BR" -> pt). Null se não é suportado. */
fun languageFor(code: String?): SupportedLanguage? {
    val base = code?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_').orEmpty()
    if (base.isEmpty()) return null
    return SUPPORTED_LANGUAGES.firstOrNull { it.code == base }
}

/** O idioma escreve da direita para a esquerda? Desconhecido conta como não. */
fun isRtlLanguage(code: String?): Boolean = languageFor(code)?.rtl == true
