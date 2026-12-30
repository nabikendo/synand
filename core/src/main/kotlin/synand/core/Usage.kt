package synand.core

/** Economia de bateria: AUTO liga quando a carga de um dos dois aparelhos está baixa. */
enum class EcoMode { OFF, AUTO, ON }

private const val LOW_BATTERY = 20

/**
 * [battery] -1 é "não informada", como numa TV. A economia de bateria do Android
 * ([powerSaver]) também conta, menos para quem desligou a economia do Synand de propósito.
 */
fun savesBattery(
    mode: EcoMode,
    battery: Int,
    charging: Boolean,
    peerBattery: Int,
    peerCharging: Boolean,
    powerSaver: Boolean = false,
): Boolean = when (mode) {
    EcoMode.OFF -> false
    EcoMode.ON -> true
    EcoMode.AUTO -> powerSaver ||
        (battery in 0..LOW_BATTERY && !charging) || (peerBattery in 0..LOW_BATTERY && !peerCharging)
}

/** O que pedir ao outro aparelho: o [level] da rede, limitado pela economia quando ela está ligada. */
fun qualityRequest(level: AdaptiveQuality.Level, saving: Boolean): Message.Quality {
    if (!saving) return Message.Quality(level.maxBitrateKbps, level.maxLong, level.maxShort)
    val bitrate = if (level.maxBitrateKbps == 0) ECO_KBPS else minOf(level.maxBitrateKbps, ECO_KBPS)
    return Message.Quality(bitrate, minOf(level.maxLong, 1280), minOf(level.maxShort, 720), maxFps = 24)
}

private const val ECO_KBPS = 2_000

/** Como foi uma sessão: atraso, dados e bateria. */
data class SessionReport(
    val peerName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val route: Route,
    /** Atraso ao longo da sessão, em milissegundos, já resumido. */
    val latency: List<Int>,
    val averageLatencyMs: Int,
    val worstLatencyMs: Int,
    val bytes: Long,
    /** Quanto de bateria a sessão gastou, em pontos percentuais; null se carregou ou não informou. */
    val batteryUsed: Int?,
    val peerBatteryUsed: Int?,
) {
    val durationMin: Long get() = ((endedAtMs - startedAtMs) / 60_000).coerceAtLeast(0)
    val quality: LinkQuality? get() = if (latency.isEmpty()) null else linkQuality(averageLatencyMs)
}

enum class LinkQuality { GREAT, GOOD, FAIR, POOR }

fun linkQuality(latencyMs: Int): LinkQuality = when {
    latencyMs <= 50 -> LinkQuality.GREAT
    latencyMs <= 120 -> LinkQuality.GOOD
    latencyMs <= 220 -> LinkQuality.FAIR
    else -> LinkQuality.POOR
}

/** Gasto de bateria de um aparelho. Se ele carregar em algum momento, não dá mais para saber. */
class BatteryMeter {
    private var first = -1
    private var last = -1
    private var charged = false

    fun sample(percent: Int, charging: Boolean) {
        if (charging) charged = true
        if (percent !in 0..100) return
        if (first < 0) first = percent
        last = percent
    }

    val used: Int? get() = if (charged || first < 0) null else (first - last).coerceAtLeast(0)
}

/** Acompanha uma sessão para montar o [SessionReport]. */
class SessionMeter(private val peerName: String, private val startedAtMs: Long, private val route: Route) {
    private val samples = mutableListOf<Int>()
    val own = BatteryMeter()
    val peer = BatteryMeter()

    /** [latencyMs] negativo significa "sem medida". */
    fun latency(latencyMs: Long) {
        if (latencyMs >= 0) samples += latencyMs.coerceAtMost(60_000).toInt()
    }

    fun report(nowMs: Long, bytes: Long) = SessionReport(
        peerName, startedAtMs, nowMs, route,
        latency = summarize(samples, MAX_POINTS),
        averageLatencyMs = if (samples.isEmpty()) 0 else (samples.sumOf { it.toLong() } / samples.size).toInt(),
        worstLatencyMs = samples.maxOrNull() ?: 0,
        bytes = bytes, batteryUsed = own.used, peerBatteryUsed = peer.used,
    )

    private companion object {
        const val MAX_POINTS = 48
    }
}

/** Reduz uma série a no máximo [max] pontos, cada um a média do seu trecho. */
fun summarize(values: List<Int>, max: Int): List<Int> {
    if (values.size <= max) return values.toList()
    return List(max) { index ->
        val from = (index.toLong() * values.size / max).toInt()
        val to = ((index + 1L) * values.size / max).toInt()
        values.subList(from, to).average().toInt()
    }
}

/** Autorização para um aparelho continuar, sem nova pergunta, uma sessão já confirmada. Vale uma vez e por pouco tempo. */
class HandOverPass(private val nowMs: () -> Long, private val lifetimeMs: Long = 60_000) {
    private var allowed: String? = null
    private var expiresAtMs = 0L

    fun allow(fingerprint: String) {
        allowed = fingerprint
        expiresAtMs = nowMs() + lifetimeMs
    }

    fun revoke() {
        allowed = null
    }

    /** Fala com [fingerprint] agora? Só gasta a autorização quando ela serve. */
    fun redeem(fingerprint: String): Boolean {
        if (allowed != fingerprint || nowMs() >= expiresAtMs) return false
        allowed = null
        return true
    }
}

/** O que há na rede de casa, além de aparelhos com Synand. */
enum class HomeKind(val services: List<String>) {
    ROUTER(emptyList()),
    PRINTER(listOf("_ipp._tcp", "_ipps._tcp", "_printer._tcp", "_pdl-datastream._tcp")),
    SCANNER(listOf("_uscan._tcp")),
    CAST(listOf("_googlecast._tcp", "_airplay._tcp")),
    SPEAKER(listOf("_spotify-connect._tcp", "_raop._tcp")),
    SMART_HOME(listOf("_hap._tcp", "_matter._tcp")),
    STORAGE(listOf("_smb._tcp")),
}

data class HomeItem(val kind: HomeKind, val name: String, val host: String = "") {
    /** Página do próprio aparelho, quando se sabe o endereço. Só vale para a rede local. */
    val page: String? get() = host.takeIf { isLocalAddress(it) && kind in WITH_PAGE }?.let { "http://$it" }

    private companion object {
        val WITH_PAGE = setOf(HomeKind.ROUTER, HomeKind.PRINTER, HomeKind.SCANNER, HomeKind.STORAGE)
    }
}

fun isLocalAddress(host: String): Boolean {
    val parts = host.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return false }
    if (parts.size != 4) return false
    return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31)
}

/** O mesmo aparelho anuncia vários serviços; mostra cada um uma vez, na ordem dos tipos. */
fun mergeHome(items: List<HomeItem>): List<HomeItem> =
    items.groupBy { it.kind to it.name.lowercase() }
        .map { (_, same) -> same.firstOrNull { it.host.isNotEmpty() } ?: same.first() }
        .sortedWith(compareBy({ it.kind }, { it.name.lowercase() }))

/** Alguns serviços põem um código na frente do nome: "A1B2C3@Sala". */
fun homeName(raw: String): String = cleanName(raw.substringAfter('@').ifBlank { raw })
