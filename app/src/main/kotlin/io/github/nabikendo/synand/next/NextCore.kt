package io.github.nabikendo.synand.next

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import synand.core.Caps
import synand.core.LatencyGrade
import synand.core.Message
import synand.core.average
import synand.core.latencyGrade
import synand.core.percentile
import java.util.Locale
import kotlin.math.roundToInt

// Base dos recursos da versão nova no app: preferências próprias, tarefas agendadas, macros,
// estatísticas de latência e relatórios. Sem Compose aqui — as telas consomem estas APIs.
// Tudo que vai para o outro aparelho usa Message.Feature e só para quem anuncia Caps.NEXT.

/** Monta um [Message.Feature] só se o outro aparelho anuncia a versão nova; senão devolve null. */
fun featureOrNull(
    peerCapabilities: Int,
    kind: String,
    a: Long = 0,
    b: Long = 0,
    text: String = "",
    data: ByteArray = ByteArray(0),
): Message.Feature? =
    if (peerCapabilities and Caps.NEXT != 0) Message.Feature(kind, a, b, text, data) else null

// ---------------------------------------------------------------------------
// Preferências da versão nova ("synand-next", separadas das atuais)
// ---------------------------------------------------------------------------

/**
 * Acesso simples às preferências dos recursos novos. Ficam num arquivo próprio para não mexer
 * nas preferências que já existem; cada tela lê e grava pelas chaves que documentar.
 */
object NextPrefs {
    private const val FILE = "synand-next"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getBoolean(context: Context, key: String, default: Boolean = false): Boolean =
        prefs(context).getBoolean(key, default)

    fun putBoolean(context: Context, key: String, value: Boolean) {
        prefs(context).edit { putBoolean(key, value) }
    }

    fun getString(context: Context, key: String, default: String = ""): String =
        prefs(context).getString(key, default) ?: default

    fun putString(context: Context, key: String, value: String) {
        prefs(context).edit { putString(key, value) }
    }

    fun getLong(context: Context, key: String, default: Long = 0L): Long =
        prefs(context).getLong(key, default)

    fun putLong(context: Context, key: String, value: Long) {
        prefs(context).edit { putLong(key, value) }
    }

    fun getInt(context: Context, key: String, default: Int = 0): Int =
        prefs(context).getInt(key, default)

    fun putInt(context: Context, key: String, value: Int) {
        prefs(context).edit { putInt(key, value) }
    }

    /** Cópia do conjunto guardado (o Android não gosta que mexam no conjunto devolvido). */
    fun getStringSet(context: Context, key: String, default: Set<String> = emptySet()): Set<String> =
        prefs(context).getStringSet(key, default)?.toSet() ?: default

    fun putStringSet(context: Context, key: String, value: Set<String>) {
        prefs(context).edit { putStringSet(key, value.toSet()) }
    }

    fun remove(context: Context, key: String) {
        prefs(context).edit { remove(key) }
    }

    fun contains(context: Context, key: String): Boolean = prefs(context).contains(key)
}

// ---------------------------------------------------------------------------
// Tarefas agendadas (ex.: ligar a TV às 19h, encerrar a sessão às 22h)
// ---------------------------------------------------------------------------

/**
 * Uma ação marcada para depois. [action] é o `kind` do [Message.Feature] que será enviado,
 * [target] é o id do aparelho de destino (vazio = este aparelho) e [atMs] o instante em
 * milissegundos desde a época. Quem agenda o alarme de verdade é a camada de cima.
 */
data class ScheduledTask(
    val id: String,
    val atMs: Long,
    val action: String,
    val target: String = "",
    val label: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("atMs", atMs)
        .put("action", action)
        .put("target", target)
        .put("label", label)

    companion object {
        /** Lê uma tarefa do JSON; devolve null se faltar o essencial, sem derrubar a lista inteira. */
        fun fromJson(json: JSONObject): ScheduledTask? {
            val id = json.optString("id")
            val action = json.optString("action")
            if (id.isBlank() || action.isBlank() || !json.has("atMs")) return null
            return ScheduledTask(
                id = id,
                atMs = json.optLong("atMs"),
                action = action,
                target = json.optString("target"),
                label = json.optString("label"),
            )
        }

        fun listToJson(tasks: List<ScheduledTask>): String =
            JSONArray().also { array -> tasks.forEach { array.put(it.toJson()) } }.toString()

        /** Lista guardada; JSON quebrado devolve lista vazia em vez de quebrar o app. */
        fun listFromJson(raw: String?): List<ScheduledTask> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

/** Guarda as tarefas agendadas nas preferências da versão nova, ordenadas por horário. */
class ScheduledTaskStore(private val context: Context) {
    fun load(): List<ScheduledTask> =
        ScheduledTask.listFromJson(NextPrefs.getString(context, KEY)).sortedBy { it.atMs }

    fun save(tasks: List<ScheduledTask>) {
        NextPrefs.putString(context, KEY, ScheduledTask.listToJson(tasks.sortedBy { it.atMs }))
    }

    /** Acrescenta ou substitui a tarefa de mesmo id. Devolve a lista nova. */
    fun upsert(task: ScheduledTask): List<ScheduledTask> =
        (load().filterNot { it.id == task.id } + task).also(::save)

    fun remove(id: String): List<ScheduledTask> =
        load().filterNot { it.id == id }.also(::save)

    /** Tarefas cuja hora já chegou (ou passou), para executar e depois remover. */
    fun due(nowMs: Long): List<ScheduledTask> = load().filter { it.atMs <= nowMs }

    /** Próxima tarefa futura, para armar o alarme; null se não há nenhuma. */
    fun next(nowMs: Long): ScheduledTask? = load().firstOrNull { it.atMs > nowMs }

    /** Joga fora o que ficou para trás há mais de [graceMs] (app fechado na hora, por exemplo). */
    fun prune(nowMs: Long, graceMs: Long = 24 * 60 * 60_000L): List<ScheduledTask> =
        load().filter { it.atMs > nowMs - graceMs }.also(::save)

    private companion object {
        const val KEY = "scheduled_tasks"
    }
}

// ---------------------------------------------------------------------------
// Macros: sequência de ações com espera entre elas
// ---------------------------------------------------------------------------

/** Um passo da macro: um [Message.Feature] ([kind]/[a]/[b]/[text]) depois de esperar [delayMs]. */
data class MacroStep(
    val kind: String,
    val a: Long = 0,
    val b: Long = 0,
    val text: String = "",
    val delayMs: Long = 0,
) {
    fun toFeature(): Message.Feature = Message.Feature(kind, a, b, text)

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind)
        .put("a", a)
        .put("b", b)
        .put("text", text)
        .put("delayMs", delayMs)

    companion object {
        fun fromJson(json: JSONObject): MacroStep? {
            val kind = json.optString("kind")
            if (kind.isBlank()) return null
            return MacroStep(
                kind = kind,
                a = json.optLong("a"),
                b = json.optLong("b"),
                text = json.optString("text"),
                delayMs = json.optLong("delayMs").coerceIn(0, MAX_DELAY_MS),
            )
        }

        /** Espera máxima por passo: macro não é lugar de dormir por horas. */
        const val MAX_DELAY_MS = 60_000L
    }
}

/** Macro nomeada, ex.: "Cinema" = abrir app, esperar, apagar a luz da tela controlada. */
data class Macro(
    val name: String,
    val steps: List<MacroStep> = emptyList(),
) {
    /** Tempo total só de esperas, sem contar o envio de cada passo. */
    val totalDelayMs: Long get() = steps.sumOf { it.delayMs.coerceAtLeast(0) }

    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("steps", JSONArray().also { array -> steps.forEach { array.put(it.toJson()) } })

    companion object {
        fun fromJson(json: JSONObject): Macro? {
            val name = json.optString("name").trim()
            if (name.isEmpty()) return null
            val array = json.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(MacroStep::fromJson) }
            return Macro(name.take(60), steps.take(MAX_STEPS))
        }

        fun listToJson(macros: List<Macro>): String =
            JSONArray().also { array -> macros.forEach { array.put(it.toJson()) } }.toString()

        fun listFromJson(raw: String?): List<Macro> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
            } catch (_: Exception) {
                emptyList()
            }
        }

        const val MAX_STEPS = 64
    }
}

/** Guarda as macros nas preferências da versão nova, uma por nome. */
class MacroStore(private val context: Context) {
    fun load(): List<Macro> = Macro.listFromJson(NextPrefs.getString(context, KEY))

    fun save(macros: List<Macro>) {
        NextPrefs.putString(context, KEY, Macro.listToJson(macros))
    }

    /** Acrescenta ou substitui a macro de mesmo nome (sem diferenciar maiúsculas). */
    fun upsert(macro: Macro): List<Macro> =
        (load().filterNot { it.name.equals(macro.name, ignoreCase = true) } + macro).also(::save)

    fun remove(name: String): List<Macro> =
        load().filterNot { it.name.equals(name, ignoreCase = true) }.also(::save)

    fun find(name: String): Macro? =
        load().firstOrNull { it.name.equals(name, ignoreCase = true) }

    private companion object {
        const val KEY = "macros"
    }
}

// ---------------------------------------------------------------------------
// Itens 110/181: latência por etapa, com média, p95 e nota A–E
// ---------------------------------------------------------------------------

/**
 * Amostras de latência separadas por etapa: rede (ida e volta/2 ou carimbo do quadro),
 * codificação (captura até sair do codificador) e exibição (chegada até aparecer na tela).
 * Quem mede entrega os milissegundos; aqui só se guarda e resume. Guarda no máximo
 * [MAX_SAMPLES] por etapa, descartando as mais antigas.
 */
class LatencyStats {
    private val network = ArrayDeque<Double>()
    private val encode = ArrayDeque<Double>()
    private val display = ArrayDeque<Double>()

    fun addNetwork(ms: Double) = add(network, ms)
    fun addEncode(ms: Double) = add(encode, ms)
    fun addDisplay(ms: Double) = add(display, ms)

    /** Uma medição completa de uma vez; etapa null simplesmente não entra. */
    fun addSample(networkMs: Double? = null, encodeMs: Double? = null, displayMs: Double? = null) {
        networkMs?.let(::addNetwork)
        encodeMs?.let(::addEncode)
        displayMs?.let(::addDisplay)
    }

    private fun add(samples: ArrayDeque<Double>, ms: Double) {
        if (ms.isNaN() || ms < 0) return
        samples.addLast(ms)
        while (samples.size > MAX_SAMPLES) samples.removeFirst()
    }

    val networkCount: Int get() = network.size
    val encodeCount: Int get() = encode.size
    val displayCount: Int get() = display.size
    val isEmpty: Boolean get() = network.isEmpty() && encode.isEmpty() && display.isEmpty()

    fun networkAverageMs(): Double = average(network.toList())
    fun encodeAverageMs(): Double = average(encode.toList())
    fun displayAverageMs(): Double = average(display.toList())

    fun networkP95Ms(): Double = percentile(network.toList(), 95.0)
    fun encodeP95Ms(): Double = percentile(encode.toList(), 95.0)
    fun displayP95Ms(): Double = percentile(display.toList(), 95.0)

    /** Total médio ponta a ponta: soma das médias das etapas que têm amostra. */
    fun totalAverageMs(): Double =
        (if (network.isEmpty()) 0.0 else networkAverageMs()) +
            (if (encode.isEmpty()) 0.0 else encodeAverageMs()) +
            (if (display.isEmpty()) 0.0 else displayAverageMs())

    /** Nota A–E do total médio; null enquanto não houver nenhuma amostra. */
    fun grade(): LatencyGrade? = if (isEmpty) null else latencyGrade(totalAverageMs())

    /** Resumo em pt-BR para a tela de diagnóstico, ex.: "Total 72 ms (nota B) · rede 31 ms · …". */
    fun summary(): String {
        if (isEmpty) return "Sem amostras de latência ainda."
        val parts = mutableListOf<String>()
        if (network.isNotEmpty()) parts += "rede ${networkAverageMs().roundToInt()} ms"
        if (encode.isNotEmpty()) parts += "codificação ${encodeAverageMs().roundToInt()} ms"
        if (display.isNotEmpty()) parts += "exibição ${displayAverageMs().roundToInt()} ms"
        val gradeText = grade()?.let { " (nota ${it.name} — ${it.label.lowercase(Locale("pt", "BR"))})" }.orEmpty()
        return "Total ${totalAverageMs().roundToInt()} ms$gradeText · " + parts.joinToString(" · ")
    }

    fun reset() {
        network.clear()
        encode.clear()
        display.clear()
    }

    companion object {
        const val MAX_SAMPLES = 600
    }
}

// ---------------------------------------------------------------------------
// Velocidade e bateria: números para teste de conexão e relatório
// ---------------------------------------------------------------------------

/** Velocidade em megabits por segundo de [bytes] transferidos em [ms] milissegundos. */
fun speedMbps(bytes: Long, ms: Long): Double {
    if (bytes <= 0 || ms <= 0) return 0.0
    return bytes * 8.0 / (ms / 1000.0) / 1_000_000.0
}

/** "12,4 Mbps" abaixo de 1 Gbps; acima, "1,25 Gbps". */
fun formatSpeed(mbps: Double): String {
    val locale = Locale("pt", "BR")
    return when {
        mbps.isNaN() || mbps <= 0 -> "0 Mbps"
        mbps < 1000 -> String.format(locale, "%.1f Mbps", mbps)
        else -> String.format(locale, "%.2f Gbps", mbps / 1000.0)
    }
}

/**
 * Relatório de bateria em texto, para a tela de status e para compartilhar. Campo null é
 * "o aparelho não informou" e a linha simplesmente não aparece.
 *
 * [levelPercent] -1 (ou fora de 0..100) significa desconhecido. [temperatureTenths] segue o
 * formato do [Message.Status]: décimos de grau. [drainPerHourPercent] é o gasto medido na sessão.
 */
fun batteryReport(
    deviceName: String,
    levelPercent: Int,
    charging: Boolean,
    temperatureTenths: Int? = null,
    voltageMv: Int? = null,
    healthLabel: String? = null,
    drainPerHourPercent: Double? = null,
): String {
    val lines = mutableListOf<String>()
    lines += "Bateria de ${deviceName.ifBlank { "aparelho" }}"
    if (levelPercent in 0..100) {
        lines += "Nível: $levelPercent%${if (charging) " (carregando)" else ""}"
        if (!charging && drainPerHourPercent != null && drainPerHourPercent > 0) {
            val hoursLeft = levelPercent / drainPerHourPercent
            lines += "Gasto na sessão: ${String.format(Locale("pt", "BR"), "%.1f", drainPerHourPercent)}% por hora" +
                " (aguenta umas ${String.format(Locale("pt", "BR"), "%.1f", hoursLeft)} h nesse ritmo)"
        }
    } else {
        lines += "Nível: não informado"
    }
    temperatureTenths?.let { lines += "Temperatura: ${it / 10.0} °C" }
    voltageMv?.takeIf { it > 0 }?.let { lines += "Tensão: ${it / 1000.0} V" }
    healthLabel?.takeIf { it.isNotBlank() }?.let { lines += "Saúde: $it" }
    return lines.joinToString("\n")
}

// ---------------------------------------------------------------------------
// Modos de exibição locais: leitura e cinema
// ---------------------------------------------------------------------------

/**
 * Modo de leitura aplicado sobre a imagem remota (filtro local, não muda nada no outro aparelho).
 * [tintArgb] é a cor da camada por cima e [tintAlpha] a força dela, de 0 a 1.
 */
enum class ReadingMode(val label: String, val tintArgb: Int, val tintAlpha: Float) {
    OFF("Desligado", 0x00000000, 0f),
    PAPER("Papel", 0xFFF5E6C8.toInt(), 0.18f),
    SEPIA("Sépia", 0xFFB07A3F.toInt(), 0.22f),
    NIGHT("Noite", 0xFF1A2333.toInt(), 0.35f),
    ;

    companion object {
        fun fromName(name: String?): ReadingMode =
            entries.firstOrNull { it.name == name } ?: OFF
    }
}

/** Formato da imagem no modo cinema; [aspectRatio] 0 significa "o formato que vier". */
enum class CinemaAspect(val label: String, val aspectRatio: Float) {
    ORIGINAL("Original", 0f),
    WIDE_16_9("16:9", 16f / 9f),
    CINEMA_21_9("21:9", 21f / 9f),
    CLASSIC_4_3("4:3", 4f / 3f),
    ;

    companion object {
        fun fromName(name: String?): CinemaAspect =
            entries.firstOrNull { it.name == name } ?: ORIGINAL
    }
}

/**
 * Tamanho (largura, altura) da imagem dentro do contêiner, com barras pretas quando o formato
 * pede. [sourceAspectRatio] é o formato da imagem que veio do outro aparelho; o [aspect] escolhido
 * manda quando não é ORIGINAL. Nunca devolve tamanho maior que o contêiner nem zero.
 */
fun letterbox(
    containerWidth: Int,
    containerHeight: Int,
    aspect: CinemaAspect,
    sourceAspectRatio: Float,
): Pair<Int, Int> {
    if (containerWidth <= 0 || containerHeight <= 0) return 0 to 0
    val ratio = when {
        aspect.aspectRatio > 0f -> aspect.aspectRatio
        sourceAspectRatio > 0f && !sourceAspectRatio.isNaN() -> sourceAspectRatio
        else -> return containerWidth to containerHeight
    }
    val byWidth = (containerWidth / ratio).roundToInt()
    return if (byWidth <= containerHeight) {
        containerWidth to byWidth.coerceAtLeast(1)
    } else {
        (containerHeight * ratio).roundToInt().coerceIn(1, containerWidth) to containerHeight
    }
}
