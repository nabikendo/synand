package io.github.nabikendo.synand.next

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import synand.core.Peer
import synand.core.SessionProfile

/**
 * O que as telas de "Casa e continuidade" guardam, num lugar só. Cada linha é um item e `|` separa
 * os campos; quem lê fora das telas (agendador, sessão, voz) usa estas mesmas funções.
 */
private fun enc(s: String) = s.replace("\\", "\\\\").replace("|", "\\p").replace("\n", " ")

internal fun dec(s: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        val next = s.getOrNull(i + 1)
        if (s[i] == '\\' && (next == 'p' || next == '\\')) {
            out.append(if (next == 'p') '|' else '\\')
            i += 2
        } else {
            out.append(s[i++])
        }
    }
    return out.toString()
}

private fun row(vararg fields: Any) = fields.joinToString("|") { enc(it.toString()) }

private fun rows(context: Context, key: String, default: String = ""): List<List<String>> =
    NextPrefs.getString(context, key, default).lines().filter { '|' in it }.map { line -> line.split('|').map(::dec) }

private fun saveRows(context: Context, key: String, rows: List<String>) = NextPrefs.putString(context, key, rows.joinToString("\n"))

fun hasPermission(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

// Grupos e perfis (4)

fun loadGroups(c: Context): List<NextDeviceGroup> {
    val default = row("casa", tr(R.string.casa)) + "\n" + row("trabalho", tr(R.string.trabalho))
    return rows(c, "groups", default).map { NextDeviceGroup(it[0], it[1]) }
}

fun saveGroups(c: Context, groups: List<NextDeviceGroup>) = saveRows(c, "groups", groups.map { row(it.id, it.name) })

/** Aparelho para grupo. */
fun loadAssign(c: Context): Map<String, String> = rows(c, "group_assign").filter { it[1].isNotBlank() }.associate { it[0] to it[1] }

fun saveAssign(c: Context, assign: Map<String, String>) = saveRows(c, "group_assign", assign.map { row(it.key, it.value) })

/** Grupo para perfil de sessão. */
fun loadGroupProfiles(c: Context): Map<String, String> = rows(c, "group_profiles").associate { it[0] to it[1] }

fun saveGroupProfiles(c: Context, profiles: Map<String, String>) = saveRows(c, "group_profiles", profiles.map { row(it.key, it.value) })

/** Apagar o grupo também solta os aparelhos e o perfil dele. */
fun deleteGroup(c: Context, id: String) {
    saveGroups(c, loadGroups(c).filterNot { it.id == id })
    saveAssign(c, loadAssign(c).filterValues { it != id })
    saveGroupProfiles(c, loadGroupProfiles(c) - id)
}

/** O perfil do grupo deste aparelho; null deixa valer os ajustes gerais. */
fun profileFor(c: Context, fingerprint: String): SessionProfile? {
    val group = loadAssign(c)[fingerprint]?.takeIf { id -> loadGroups(c).any { it.id == id } } ?: return null
    return loadGroupProfiles(c)[group]?.let(SessionProfile::builtin)
}

val SessionProfile.title: String
    get() = when (id) {
        "nitida" -> tr(R.string.nitida)
        "cinema" -> tr(R.string.cinema)
        "jogo" -> tr(R.string.jogo)
        "leitura" -> tr(R.string.leitura)
        "economia" -> tr(R.string.economia)
        else -> tr(R.string.privado)
    }

val SessionProfile.help: String
    get() = when (id) {
        "nitida" -> tr(R.string.a_melhor_imagem_que_a_rede)
        "cinema" -> tr(R.string.som_ligado_e_30_quadros_por)
        "jogo" -> tr(R.string.som_ligado_e_ate_120_quadros)
        "leitura" -> tr(R.string.texto_nitido_com_poucos_quadros_para)
        "economia" -> tr(R.string.imagem_menor_e_economica_para_bateria)
        else -> tr(R.string.a_tela_do_outro_aparelho_fica)
    }

// Regras e tarefas (9 e 42)

fun loadRules(c: Context): List<NextAutomationRule> = rows(c, "rules").mapNotNull { p ->
    runCatching { NextAutomationRule(p[0], p[1], NextTrigger.valueOf(p[2]), p[3], NextAction.valueOf(p[4]), p[5], p[6] == "1") }.getOrNull()
}

fun saveRules(c: Context, rules: List<NextAutomationRule>) = saveRows(
    c, "rules", rules.map { row(it.id, it.name, it.trigger.name, it.triggerValue, it.action.name, it.deviceName, if (it.enabled) 1 else 0) },
)

fun loadTasks(c: Context): List<NextScheduledTask> = rows(c, "tasks").mapNotNull { p ->
    runCatching {
        NextScheduledTask(
            p[0], p[1], p[2], p[3].toInt(), p[4].toInt(), p[5].split(',').mapNotNull { it.toIntOrNull() }.toSet(),
            NextAction.valueOf(p[6]), p[7] == "1",
        )
    }.getOrNull()
}

fun saveTasks(c: Context, tasks: List<NextScheduledTask>) = saveRows(
    c, "tasks",
    tasks.map { row(it.id, it.title, it.deviceName, it.hour, it.minute, it.days.joinToString(","), it.action.name, if (it.enabled) 1 else 0) },
)

/** O aparelho com este nome, ou null: nunca outro no lugar. */
fun peerNamed(c: Context, name: String): Peer? =
    c.graph.peers.all.value.let { all -> all.firstOrNull { it.displayName == name } ?: all.firstOrNull { it.name == name } }

// Comandos de voz (29)

fun loadVoiceCommands(c: Context): List<NextVoiceCommand> = rows(c, "voice_commands").mapNotNull { p ->
    val action = VoiceAction.entries.firstOrNull { it.name == p.getOrNull(1) || it.oldLabel == p.getOrNull(1) }
    if (p.size < 3 || action == null) return@mapNotNull null
    // Na 0.8.0, "Abrir a câmera" era a única opção de abrir app.
    val argument = p.getOrNull(3) ?: if (action == VoiceAction.OPEN_APP) "câmera" else ""
    NextVoiceCommand(p[0], action, p[2] == "1", argument)
}

fun saveVoiceCommands(c: Context, commands: List<NextVoiceCommand>) =
    saveRows(c, "voice_commands", commands.map { row(it.phrase, it.action.name, if (it.enabled) 1 else 0, it.argument) })

// Leitura (50)

fun loadReading(c: Context): NextReadingSettings {
    val default = NextReadingSettings()
    return NextReadingSettings(
        fontScale = NextPrefs.getString(c, "reading_font").toFloatOrNull()?.coerceIn(1f, 2.6f) ?: default.fontScale,
        lineSpacing = NextPrefs.getString(c, "reading_spacing").toFloatOrNull()?.coerceIn(1.2f, 2.2f) ?: default.lineSpacing,
        highContrast = NextPrefs.getBoolean(c, "reading_contrast", false),
        warmFilter = NextPrefs.getString(c, "reading_warm").toFloatOrNull()?.coerceIn(0f, 1f) ?: default.warmFilter,
    )
}

fun saveReading(c: Context, settings: NextReadingSettings) {
    NextPrefs.putString(c, "reading_font", settings.fontScale.toString())
    NextPrefs.putString(c, "reading_spacing", settings.lineSpacing.toString())
    NextPrefs.putBoolean(c, "reading_contrast", settings.highContrast)
    NextPrefs.putString(c, "reading_warm", settings.warmFilter.toString())
}
