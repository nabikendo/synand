package synand.core

import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.math.hypot

/** Senha de convidado: vale até expirar ou ser revogada, sem virar pareamento. */
class GuestTokens(private val nowMs: () -> Long) {
    private var active: ByteArray? = null
    var expiresAtMs = 0L
        private set

    @Synchronized
    fun issue(lifetimeMs: Long = 15 * 60_000L): ByteArray {
        val token = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
        active = token
        expiresAtMs = nowMs() + lifetimeMs
        return token.copyOf()
    }

    @Synchronized
    fun revoke() {
        active = null
        expiresAtMs = 0
    }

    val isActive: Boolean
        @Synchronized get() = active != null && nowMs() < expiresAtMs

    @Synchronized
    fun redeem(candidate: ByteArray): Boolean {
        val token = active ?: return false
        if (nowMs() >= expiresAtMs) {
            active = null
            return false
        }
        return MessageDigest.isEqual(token, candidate)
    }
}

/** Compara versões "1.2.3". Devolve negativo, zero ou positivo, como compareTo. */
fun compareVersions(a: String, b: String): Int {
    fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val left = parts(a)
    val right = parts(b)
    for (i in 0 until maxOf(left.size, right.size)) {
        val diff = (left.getOrElse(i) { 0 }).compareTo(right.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}

/** Os dois aparelhos estão desencontrados? Versão desconhecida (0.2.0 ou anterior) conta como antiga. */
fun versionMismatch(mine: String, theirs: String, theirCapabilities: Int): Boolean =
    theirs.isEmpty() || compareVersions(mine, theirs) != 0 || theirCapabilities == 0

/**
 * Qualidade adaptativa: com atraso alto, pede imagem menor e taxa menor; com a rede folgada,
 * volta ao tamanho cheio. Sobe devagar e desce rápido, como o controle de taxa do codificador.
 *
 * Quem manda é o atraso. Poucos quadros sozinhos não querem dizer nada: tela parada quase não gera quadros.
 */
class AdaptiveQuality {
    data class Level(val maxBitrateKbps: Int, val maxLong: Int, val maxShort: Int, val label: String)

    var level = LEVELS.last()
        private set
    private var goodSinceMs = 0L

    /** Devolve o nível novo quando muda, ou null. [latencyMs] negativo significa "sem medida". */
    fun onSample(latencyMs: Long, fps: Double, nowMs: Long): Level? {
        val index = LEVELS.indexOf(level)
        val bad = latencyMs > 220 || (latencyMs > 120 && fps in 0.1..12.0)
        val good = latencyMs in 0..90
        return when {
            bad && index > 0 -> change(LEVELS[index - 1], nowMs)
            good && index < LEVELS.lastIndex -> {
                if (goodSinceMs == 0L) goodSinceMs = nowMs
                if (nowMs - goodSinceMs >= 6_000) change(LEVELS[index + 1], nowMs) else null
            }
            else -> {
                if (!good) goodSinceMs = 0
                null
            }
        }
    }

    private fun change(next: Level, nowMs: Long): Level {
        level = next
        goodSinceMs = 0
        return next
    }

    companion object {
        val LEVELS = listOf(
            Level(1_200, 960, 540, "Econômica"),
            Level(3_000, 1280, 720, "Leve"),
            Level(6_000, 1920, 1080, "Equilibrada"),
            Level(0, 3840, 2160, "Nítida"),
        )
    }
}

/** Zoom local na imagem remota: escala e deslocamento, com os limites para a imagem não fugir da tela. */
data class Zoom(val scale: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    val isZoomed get() = scale > 1.01f

    fun pinch(centroidX: Float, centroidY: Float, zoomChange: Float, panX: Float, panY: Float, width: Float, height: Float): Zoom {
        val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
        if (nextScale <= 1.01f) return Zoom()
        // Mantém o ponto sob os dedos no mesmo lugar ao ampliar.
        val ratio = nextScale / scale
        val nextX = centroidX - (centroidX - offsetX) * ratio + panX
        val nextY = centroidY - (centroidY - offsetY) * ratio + panY
        return copy(scale = nextScale, offsetX = nextX, offsetY = nextY).clamped(width, height)
    }

    fun clamped(width: Float, height: Float): Zoom {
        if (scale <= 1f) return Zoom()
        val minX = width - width * scale
        val minY = height - height * scale
        return copy(offsetX = offsetX.coerceIn(minX, 0f), offsetY = offsetY.coerceIn(minY, 0f))
    }

    /** Ponto na tela para ponto na imagem (antes do zoom). */
    fun toImage(x: Float, y: Float): Pair<Float, Float> = (x - offsetX) / scale to (y - offsetY) / scale
}

/** Cursor do modo touchpad, em coordenadas proporcionais 0..1 da imagem remota. */
class TouchpadCursor(private val sensitivity: Float = 1.6f) {
    var x = 0.5f
        private set
    var y = 0.5f
        private set

    fun move(dxPx: Float, dyPx: Float, widthPx: Float, heightPx: Float) {
        if (widthPx <= 0 || heightPx <= 0) return
        x = (x + dxPx * sensitivity / widthPx).coerceIn(0f, 1f)
        y = (y + dyPx * sensitivity / heightPx).coerceIn(0f, 1f)
    }

    fun jumpTo(newX: Float, newY: Float) {
        x = newX.coerceIn(0f, 1f)
        y = newY.coerceIn(0f, 1f)
    }
}

/** Gestos de três dedos sobre a imagem. */
enum class ThreeFinger { BACK, RECENTS, NOTIFICATIONS, HOME }

class ThreeFingerGesture {
    private var startX = 0f
    private var startY = 0f
    private var fired = false

    fun begin(x: Float, y: Float) {
        startX = x
        startY = y
        fired = false
    }

    /** Devolve o gesto quando o deslocamento passa do limiar, uma vez só por toque. */
    fun move(x: Float, y: Float, thresholdPx: Float): ThreeFinger? {
        if (fired) return null
        val dx = x - startX
        val dy = y - startY
        if (hypot(dx, dy) < thresholdPx) return null
        fired = true
        return when {
            dy > kotlin.math.abs(dx) -> ThreeFinger.NOTIFICATIONS
            dy < -kotlin.math.abs(dx) -> ThreeFinger.HOME
            dx < 0 -> ThreeFinger.BACK
            else -> ThreeFinger.RECENTS
        }
    }
}

/** Nome seguro para gravar um arquivo recebido: sem pastas, sem caracteres de controle, com limite. */
fun safeFileName(raw: String): String {
    val base = raw.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() }
        .trim()
        .trim('.')
    if (base.length <= MAX_FILE_NAME) return base.ifEmpty { "arquivo" }
    // Encurta o nome, nunca a extensão: sem ela o Android não sabe abrir o arquivo.
    val extension = base.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" }.orEmpty()
    return base.take(MAX_FILE_NAME - extension.length).trimEnd() + extension
}

private const val MAX_FILE_NAME = 120

const val FILE_CHUNK_BYTES = 64 * 1024
const val FILE_WINDOW = 8
const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024

/** Uma TV (ou outro aparelho) achada na rede local por SSDP, sem Synand instalado. */
data class DetectedTv(
    val name: String,
    val host: String,
    val location: String,
    val manufacturer: String = "",
    val model: String = "",
    val mac: String = "",
) {
    val canWake get() = mac.isNotBlank()
}

object Ssdp {
    val SEARCH = (
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        ).toByteArray(Charsets.US_ASCII)

    /** Lê os cabeçalhos de uma resposta SSDP. Devolve null se não parecer uma TV/renderizador. */
    fun parseResponse(text: String, host: String): DetectedTv? {
        val headers = text.lineSequence()
            .mapNotNull { line ->
                val split = line.indexOf(':')
                if (split <= 0) null else line.substring(0, split).trim().lowercase() to line.substring(split + 1).trim()
            }
            .toMap()
        val location = headers["location"] ?: return null
        val st = headers["st"].orEmpty() + headers["usn"].orEmpty()
        val server = headers["server"].orEmpty()
        val looksLikeTv = "MediaRenderer" in st || "dial" in st.lowercase() ||
            listOf("samsung", "lg ", "webos", "tizen", "bravia", "philips", "tcl", "hisense", "roku", "vizio")
                .any { it in server.lowercase() }
        if (!looksLikeTv) return null
        val mac = headers["wakeup"]?.let { wake ->
            Regex("(?i)MAC=([0-9a-f]{2}(?::[0-9a-f]{2}){5})").find(wake)?.groupValues?.get(1)?.uppercase()
        }.orEmpty()
        return DetectedTv(name = server.ifBlank { "TV" }.take(60), host = host, location = location, mac = mac)
    }

    /**
     * Porta e caminho da descrição da TV. Só vale se o endereço for o da própria TV que respondeu:
     * uma resposta forjada não pode mandar o app buscar algo em outro lugar.
     */
    fun descriptionTarget(tv: DetectedTv): Pair<Int, String>? {
        val uri = runCatching { java.net.URI(tv.location) }.getOrNull() ?: return null
        if (!"http".equals(uri.scheme, ignoreCase = true) || uri.host != tv.host) return null
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + uri.rawQuery?.let { "?$it" }.orEmpty()
        return (if (uri.port in 1..65535) uri.port else 80) to path
    }

    /** Nome, fabricante e modelo do XML de descrição UPnP da TV. */
    fun parseDescription(xml: String, fallback: DetectedTv): DetectedTv {
        fun tag(name: String) = Regex("(?is)<$name>(.*?)</$name>").find(xml)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")
            ?.replace("&quot;", "\"")?.trim()?.take(80).orEmpty()
        val friendly = tag("friendlyName")
        return fallback.copy(
            name = friendly.ifBlank { fallback.name },
            manufacturer = tag("manufacturer"),
            model = tag("modelName"),
        )
    }

    /** Pacote mágico do Wake-on-LAN: 6 bytes 0xFF e o MAC repetido 16 vezes. */
    fun wakePacket(mac: String): ByteArray? {
        val parts = mac.split(':', '-').map { it.toIntOrNull(16) }
        if (parts.size != 6 || parts.any { it == null || it !in 0..255 }) return null
        val bytes = parts.filterNotNull().map { it.toByte() }.toByteArray()
        return ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { bytes[it % 6] }
    }
}

/** Registro local de acessos: quem conectou, quando e por quanto tempo. */
data class AccessEntry(
    val peerName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val hosting: Boolean,
    val guest: Boolean = false,
) {
    val durationMin: Long get() = ((endedAtMs - startedAtMs) / 60_000).coerceAtLeast(0)
}

/** Amostra de tráfego para o gráfico do painel. */
data class TrafficSample(val atMs: Long, val bytesPerSecond: Long)

/** Com a vírgula ou o ponto do idioma, e sem casas que não dizem nada ("500 MB"). */
fun formatBytes(bytes: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String {
    val number = java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${number.format(bytes / 1024.0)} KB"
        bytes < 1024L * 1024 * 1024 -> "${number.format(bytes / (1024.0 * 1024))} MB"
        else -> "${number.apply { maximumFractionDigits = 2 }.format(bytes / (1024.0 * 1024 * 1024))} GB"
    }
}
