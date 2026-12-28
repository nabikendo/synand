package io.github.nabikendo.synand.next

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import synand.core.Caps
import synand.core.Message

// Base dos recursos da versão nova no app: preferências próprias e macros. Sem Compose aqui — as telas consomem estas APIs.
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

        /** Um arrasto rende dezenas de pontos; com menos que isso a macro ficaria pela metade. */
        const val MAX_STEPS = 1_500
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
