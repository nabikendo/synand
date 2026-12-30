package io.github.nabikendo.synand.next

import io.github.nabikendo.synand.tr
import synand.core.SessionProfile
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.ui.BigNumber
import io.github.nabikendo.synand.ui.BigNumbers
import io.github.nabikendo.synand.ui.ContentCard
import io.github.nabikendo.synand.ui.GroupItem
import io.github.nabikendo.synand.ui.Page
import io.github.nabikendo.synand.ui.card
import synand.core.formatBytes
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/*
 * Telas da versão nova (ideias 4, 9, 22, 24, 28, 29, 42, 50, 54, 63, 90, 110, 139, 148 e 181).
 *
 * São só interface e estado local: quem coordena liga os callbacks no protocolo
 * (synand.core.Message.Feature) e na persistência. Nenhum botão aqui é decorativo —
 * ou chama um callback, ou muda estado local visível (filtro, formulário, seleção).
 * Ação opcional sem callback simplesmente não aparece.
 */

// ---------------------------------------------------------------------------
// Peças compartilhadas pelas telas novas (mesmo visual de Page/ContentCard/GroupItem)
// ---------------------------------------------------------------------------

/** Título de seção com texto livre (o SectionTitle do app só aceita recurso de string). */
@Composable
internal fun NextSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleSmallEmphasized,
    )
}

/** Botão principal com texto livre, nas mesmas medidas do MainButton do app. */
@Composable
internal fun NextMainButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick,
        ButtonDefaults.shapesFor(height),
        modifier.heightIn(min = height),
        enabled = enabled,
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) { Text(label, style = MaterialTheme.typography.titleMediumEmphasized) }
}

/** Cápsula de escolha (filtro, dia da semana, ação). Vidro fica nos controles flutuantes; aqui é tonal. */
@Composable
internal fun NextChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = when {
            selected -> colors.primaryContainer
            else -> colors.card()
        },
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = 0.38f)
            selected -> colors.onPrimaryContainer
            else -> colors.onSurfaceVariant
        },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Fileira de cápsulas que rola de lado quando não cabe. */
@Composable
internal fun NextChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) { content() }
}

/** Escolha única em segmentos, para abas curtas (Regras/Tarefas/Alarme). */
@Composable
internal fun NextSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = CircleShape, color = colors.card()) {
        Row(Modifier.padding(4.dp), Arrangement.spacedBy(4.dp)) {
            options.forEachIndexed { index, option ->
                val active = index == selected
                Surface(
                    Modifier.weight(1f).clickable(role = Role.Tab) { onSelect(index) },
                    shape = CircleShape,
                    color = if (active) colors.primaryContainer else Color.Transparent,
                    contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                ) {
                    Text(
                        option,
                        Modifier.padding(vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Campo de escolha com menu, no lugar de um Spinner: rótulo em cima, valor e seta embaixo. */
@Composable
internal fun NextDropdown(
    label: String,
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(painterResource(R.drawable.ic_down), tr(R.string.escolher, label))
            }
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    leadingIcon = if (option == value) {
                        { Icon(painterResource(R.drawable.ic_check), null) }
                    } else null,
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** Barra de proporção arredondada (bateria, armazenamento, diagnóstico). */
@Composable
internal fun NextBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(10.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(10.dp).clip(CircleShape).background(color),
        )
    }
}

/** Linha liga/desliga com título e explicação, dentro de um cartão. */
@Composable
internal fun NextToggleRow(
    title: String,
    help: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(help, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = onChange)
    }
}

/** Texto de estado vazio, sem fingir que há conteúdo. */
@Composable
internal fun NextEmpty(text: String) {
    ContentCard {
        Text(
            text,
            Modifier.padding(20.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "07:05" a partir de hora e minuto já validados. */
internal fun nextClock(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

/** Lê hora/minuto de dois campos; devolve null e o motivo quando não dá. */
internal fun parseClock(hourText: String, minuteText: String): Pair<Int, Int>? {
    val hour = hourText.trim().toIntOrNull() ?: return null
    val minute = minuteText.trim().toIntOrNull() ?: return null
    return if (hour in 0..23 && minute in 0..59) hour to minute else null
}

/** Dois campos numéricos de hora e minuto, com o ":" no meio. */
@Composable
internal fun NextClockFields(
    hourText: String,
    minuteText: String,
    onHour: (String) -> Unit,
    onMinute: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(
            hourText,
            { onHour(it.filter(Char::isDigit).take(2)) },
            Modifier.width(96.dp),
            label = { Text(tr(R.string.hora)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(":", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            minuteText,
            { onMinute(it.filter(Char::isDigit).take(2)) },
            Modifier.width(96.dp),
            label = { Text(tr(R.string.minuto)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}

/** Moldura comum: Page do app + coluna rolável com o respiro padrão das outras telas. */
@Composable
internal fun NextPage(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Page(title, subtitle = subtitle, onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

// ---------------------------------------------------------------------------
// 63 — Diagnóstico guiado
// ---------------------------------------------------------------------------

enum class NextCheckStatus { OK, ATTENTION, PROBLEM, RUNNING, UNKNOWN }

/** Uma checagem do diagnóstico. [fixLabel] é o texto do botão de corrigir; sem ele, usa "Corrigir". */
data class NextDiagnosticCheck(
    val id: String,
    val title: String,
    val detail: String,
    val status: NextCheckStatus,
    val fixLabel: String? = null,
)

/**
 * Diagnóstico guiado (63): resumo, filtro por problema e botão de corrigir em cada item
 * que precisa. [onFix] recebe a checagem inteira; [onRecheck] (opcional) reverifica um item.
 */
@Composable
fun DiagnosticsScreen(
    checks: List<NextDiagnosticCheck>,
    running: Boolean,
    onRunAll: () -> Unit,
    onFix: (NextDiagnosticCheck) -> Unit,
    onBack: () -> Unit,
    onRecheck: ((NextDiagnosticCheck) -> Unit)? = null,
    onExport: (() -> Unit)? = null,
) {
    var onlyProblems by rememberSaveable { mutableStateOf(false) }
    val ok = checks.count { it.status == NextCheckStatus.OK }
    val problems = checks.count { it.status == NextCheckStatus.PROBLEM }
    val attention = checks.count { it.status == NextCheckStatus.ATTENTION }
    val shown = if (onlyProblems) {
        checks.filter { it.status == NextCheckStatus.PROBLEM || it.status == NextCheckStatus.ATTENTION }
    } else checks

    NextPage(tr(R.string.diagnostico), tr(R.string.o_que_pode_estar_atrapalhando_a), onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(ok.toString(), "", tr(R.string.tudo_certo)),
                        BigNumber(attention.toString(), "", tr(R.string.atencao), alert = attention > 0),
                        BigNumber(problems.toString(), "", tr(R.string.problemas), alert = problems > 0),
                    ),
                )
                if (checks.isNotEmpty()) {
                    NextBar(
                        ok.toFloat() / checks.size,
                        if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        when {
                            running -> tr(R.string.verificando)
                            problems > 0 -> tr(R.string.corrija_os_itens_em_vermelho_e)
                            attention > 0 -> tr(R.string.funciona_mas_da_para_melhorar_os)
                            ok == checks.size -> tr(R.string.nada_atrapalhando_por_aqui)
                            else -> tr(R.string.toque_em_verificar_para_rodar_todas)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                NextMainButton(
                    if (running) tr(R.string.verificando) else tr(R.string.verificar_tudo),
                    onRunAll,
                    Modifier.fillMaxWidth(),
                    enabled = !running,
                )
                if (onExport != null) {
                    FilledTonalButton(onExport, Modifier.fillMaxWidth()) {
                        Text(tr(R.string.diag_export))
                    }
                    Text(
                        tr(R.string.diag_export_help),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        NextChipRow {
            NextChip(tr(R.string.todas, checks.size), !onlyProblems, { onlyProblems = false })
            NextChip(tr(R.string.so_problemas, problems + attention), onlyProblems, { onlyProblems = true })
        }

        if (shown.isEmpty()) {
            NextEmpty(
                if (checks.isEmpty()) tr(R.string.nenhuma_checagem_ainda_toque_em_verificar)
                else tr(R.string.nenhum_problema_na_lista),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                shown.forEachIndexed { index, check ->
                    GroupItem(index, shown.size) {
                        DiagnosticRow(check, onFix, onRecheck)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    check: NextDiagnosticCheck,
    onFix: (NextDiagnosticCheck) -> Unit,
    onRecheck: ((NextDiagnosticCheck) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val (icon, tint, statusLabel) = when (check.status) {
        NextCheckStatus.OK -> Triple(R.drawable.ic_check, colors.primary, tr(R.string.tudo_certo))
        NextCheckStatus.ATTENTION -> Triple(R.drawable.ic_bell, colors.tertiary, tr(R.string.atencao))
        NextCheckStatus.PROBLEM -> Triple(R.drawable.ic_close, colors.error, tr(R.string.problema))
        NextCheckStatus.RUNNING -> Triple(R.drawable.ic_clock, colors.primary, tr(R.string.verificando_2))
        NextCheckStatus.UNKNOWN -> Triple(R.drawable.ic_help, colors.onSurfaceVariant, tr(R.string.nao_verificado))
    }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (check.status == NextCheckStatus.RUNNING) {
                CircularProgressIndicator(Modifier.size(24.dp))
            } else {
                Surface(shape = CircleShape, color = tint.copy(alpha = 0.14f), contentColor = tint) {
                    Icon(painterResource(icon), statusLabel, Modifier.padding(7.dp).size(20.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(check.title, style = MaterialTheme.typography.titleMedium)
                Text(statusLabel, style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
        if (check.detail.isNotBlank()) {
            Text(check.detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        val fixable = check.status == NextCheckStatus.PROBLEM || check.status == NextCheckStatus.ATTENTION
        if (fixable || onRecheck != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fixable) {
                    FilledTonalButton(onClick = { onFix(check) }) {
                        Text(check.fixLabel ?: tr(R.string.corrigir))
                    }
                }
                if (onRecheck != null && check.status != NextCheckStatus.RUNNING) {
                    TextButton(onClick = { onRecheck(check) }) { Text(tr(R.string.verificar_de_novo)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 4 — Grupos de aparelhos (Casa, Trabalho…)
// ---------------------------------------------------------------------------

data class NextDeviceGroup(val id: String, val name: String)

/** Aparelho como a tela de grupos enxerga. [groupId] null = sem grupo. */
data class NextGroupDevice(
    val id: String,
    val name: String,
    val kindLabel: String,
    val online: Boolean,
    val groupId: String?,
    val icon: Int = R.drawable.ic_phone,
)

/**
 * Grupos (4): filtrar por grupo, atribuir aparelho a grupo pelo menu de cada linha,
 * criar grupo e (se os callbacks vierem) renomear/excluir. Quem grava é o coordenador.
 */
@Composable
fun GroupsScreen(
    groups: List<NextDeviceGroup>,
    devices: List<NextGroupDevice>,
    onAssign: (deviceId: String, groupId: String?) -> Unit,
    onCreateGroup: (name: String) -> Unit,
    onBack: () -> Unit,
    profiles: Map<String, String>,
    onProfile: (groupId: String, profile: SessionProfile?) -> Unit,
    onRenameGroup: ((groupId: String, name: String) -> Unit)? = null,
    onDeleteGroup: ((groupId: String) -> Unit)? = null,
) {
    // null = todos; "" = sem grupo; senão o id do grupo.
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<NextDeviceGroup?>(null) }
    var deleting by remember { mutableStateOf<NextDeviceGroup?>(null) }

    val shown = devices.filter {
        when (filter) {
            null -> true
            "" -> it.groupId == null
            else -> it.groupId == filter
        }
    }

    NextPage(tr(R.string.grupos), tr(R.string.cada_grupo_abre_a_sessao_do), onBack) {
        NextChipRow {
            NextChip(tr(R.string.todos, devices.size), filter == null, { filter = null })
            groups.forEach { group ->
                NextChip(
                    "${group.name} (${devices.count { it.groupId == group.id }})",
                    filter == group.id,
                    { filter = group.id },
                )
            }
            NextChip(tr(R.string.sem_grupo, devices.count { it.groupId == null }), filter == "", { filter = "" })
        }

        if (shown.isEmpty()) {
            NextEmpty(tr(R.string.nenhum_aparelho_aqui_ainda))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                shown.forEachIndexed { index, device ->
                    GroupItem(index, shown.size) {
                        GroupDeviceRow(device, groups, onAssign)
                    }
                }
            }
        }

        Column {
            NextSectionTitle(tr(R.string.seus_grupos))
            if (groups.isEmpty()) {
                NextEmpty(tr(R.string.nenhum_grupo_ainda_crie_o_primeiro))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    groups.forEachIndexed { index, group ->
                        GroupItem(index, groups.size) {
                            Column(Modifier.padding(bottom = 14.dp)) {
                            Row(
                                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                                Arrangement.spacedBy(8.dp),
                                Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_home), null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(group.name, style = MaterialTheme.typography.titleMedium)
                                    val count = devices.count { it.groupId == group.id }
                                    Text(
                                        if (count == 1) tr(R.string.n_1_aparelho) else tr(R.string.aparelhos, count),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (onRenameGroup != null) {
                                    IconButton(onClick = { editing = group }) {
                                        Icon(painterResource(R.drawable.ic_edit), tr(R.string.renomear, group.name))
                                    }
                                }
                                if (onDeleteGroup != null) {
                                    IconButton(onClick = { deleting = group }) {
                                        Icon(painterResource(R.drawable.ic_close), tr(R.string.excluir, group.name))
                                    }
                                }
                            }
                            val chosen = profiles[group.id]?.let(SessionProfile::builtin)
                            FlowRow(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                                NextChip(tr(R.string.ajustes_gerais), chosen == null, { onProfile(group.id, null) })
                                SessionProfile.BUILTINS.forEach { profile ->
                                    NextChip(profile.title, chosen?.id == profile.id, { onProfile(group.id, profile) })
                                }
                            }
                            Text(
                                chosen?.help ?: tr(R.string.as_sessoes_com_este_grupo_usam),
                                Modifier.padding(horizontal = 20.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            NextMainButton(tr(R.string.novo_grupo), { creating = true }, Modifier.fillMaxWidth())
        }
    }

    if (creating) {
        GroupNameDialog(
            title = tr(R.string.novo_grupo),
            initial = "",
            confirmLabel = tr(R.string.criar),
            taken = groups.map { it.name },
            onDismiss = { creating = false },
            onConfirm = { name ->
                creating = false
                onCreateGroup(name)
            },
        )
    }
    editing?.let { group ->
        GroupNameDialog(
            title = tr(R.string.renomear_grupo),
            initial = group.name,
            confirmLabel = tr(R.string.salvar),
            taken = groups.filter { it.id != group.id }.map { it.name },
            onDismiss = { editing = null },
            onConfirm = { name ->
                editing = null
                onRenameGroup?.invoke(group.id, name)
            },
        )
    }
    deleting?.let { group ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(R.string.excluir_2, group.name)) },
            text = { Text(tr(R.string.os_aparelhos_continuam_pareados_so_saem)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (filter == group.id) filter = null
                    onDeleteGroup?.invoke(group.id)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun GroupDeviceRow(
    device: NextGroupDevice,
    groups: List<NextDeviceGroup>,
    onAssign: (String, String?) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val current = groups.firstOrNull { it.id == device.groupId }
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Box {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(painterResource(device.icon), null, Modifier.padding(10.dp).size(22.dp))
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape)
                    .background(
                        if (device.online) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline,
                    )
                    .semantics { contentDescription = if (device.online) tr(R.string.online_2) else tr(R.string.offline_2) },
            )
        }
        Column(Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${device.kindLabel} · ${if (device.online) "online" else "offline"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            FilledTonalButton(onClick = { menu = true }) {
                Text(current?.name ?: tr(R.string.sem_grupo_2), maxLines = 1)
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_down), tr(R.string.mudar_grupo_de, device.name), Modifier.size(18.dp))
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(tr(R.string.sem_grupo_2)) },
                    leadingIcon = if (current == null) {
                        { Icon(painterResource(R.drawable.ic_check), null) }
                    } else null,
                    onClick = {
                        menu = false
                        onAssign(device.id, null)
                    },
                )
                groups.forEach { group ->
                    DropdownMenuItem(
                        text = { Text(group.name) },
                        leadingIcon = if (group.id == device.groupId) {
                            { Icon(painterResource(R.drawable.ic_check), null) }
                        } else null,
                        onClick = {
                            menu = false
                            onAssign(device.id, group.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupNameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    taken: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    val trimmed = name.trim()
    val duplicate = taken.any { it.equals(trimmed, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it.take(40) }, Modifier.fillMaxWidth(),
                    label = { Text(tr(R.string.nome_do_grupo)) },
                    placeholder = { Text(tr(R.string.casa_trabalho)) },
                    singleLine = true,
                    isError = duplicate,
                    supportingText = if (duplicate) {
                        { Text(tr(R.string.ja_existe_um_grupo_com_esse)) }
                    } else null,
                )
                NextChipRow {
                    listOf(tr(R.string.casa), tr(R.string.trabalho), tr(R.string.familia), tr(R.string.viagem)).forEach { suggestion ->
                        NextChip(suggestion, trimmed == suggestion, { name = suggestion })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty() && !duplicate,
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancelar)) } },
    )
}

// ---------------------------------------------------------------------------
// 9 / 42 / 54 — Automação: regras por Wi-Fi, tarefas agendadas e alarme remoto
// ---------------------------------------------------------------------------

enum class NextTrigger(private val labelId: Int, private val valueLabelId: Int, val valueHint: String) {
    WIFI_CONNECTED(R.string.ao_entrar_no_wi_fi, R.string.nome_da_rede_ssid, "Wifi_5G"),
    WIFI_LEFT(R.string.ao_sair_do_wi_fi, R.string.nome_da_rede_ssid, "Wifi_5G"),
    TIME(R.string.em_um_horario, R.string.horario_hh_mm, "22:30"),
    BATTERY_LOW(R.string.bateria_abaixo_de, R.string.porcentagem, "20"),
    CHARGING(R.string.ao_ligar_no_carregador, 0, "");

    val label: String get() = tr(labelId)
    val valueLabel: String get() = if (valueLabelId == 0) "" else tr(valueLabelId)
}

enum class NextAction(private val labelId: Int) {
    CONNECT(R.string.conectar),
    DISCONNECT(R.string.encerrar_a_sessao),
    MUTE(R.string.silenciar),
    UNMUTE(R.string.tirar_do_silencioso),
    LOCK(R.string.bloquear_a_tela),
    WAKE(R.string.vibrar),
    START_BACKUP(R.string.comecar_o_backup_de_fotos),
    ALARM(R.string.tocar_alarme);

    val label: String get() = tr(labelId)
}

/**
 * Regra de automação. [triggerValue] é o SSID, o horário "HH:MM" ou a porcentagem,
 * conforme [trigger]; vazio quando o gatilho não pede valor (carregador).
 */
data class NextAutomationRule(
    val id: String,
    val name: String,
    val trigger: NextTrigger,
    val triggerValue: String,
    val action: NextAction,
    val deviceName: String,
    val enabled: Boolean = true,
)

/** Tarefa agendada. [days]: 1 = segunda … 7 = domingo; vazio = uma vez só, no próximo horário. */
data class NextScheduledTask(
    val id: String,
    val title: String,
    val deviceName: String,
    val hour: Int,
    val minute: Int,
    val days: Set<Int>,
    val action: NextAction,
    val enabled: Boolean = true,
)

private val NEXT_DAY_LABELS get() = listOf(tr(R.string.seg), tr(R.string.ter), tr(R.string.qua), tr(R.string.qui), tr(R.string.sex), tr(R.string.sab), tr(R.string.dom))

private fun nextDaysLabel(days: Set<Int>): String = when {
    days.isEmpty() -> tr(R.string.uma_vez_so)
    days.size == 7 -> tr(R.string.todos_os_dias)
    days == setOf(1, 2, 3, 4, 5) -> tr(R.string.dias_uteis)
    days == setOf(6, 7) -> tr(R.string.fins_de_semana)
    else -> days.sorted().joinToString(", ") { NEXT_DAY_LABELS[it - 1] }
}

/**
 * Automação (9 regras por Wi-Fi, 42 tarefas agendadas, 54 alarme remoto).
 * Formulários de verdade: salvar chama [onSaveRule]/[onSaveTask] com id novo
 * ("regra-…"/"tarefa-…") ou o id em edição; o coordenador grava e agenda.
 */
@Composable
fun AutomationScreen(
    rules: List<NextAutomationRule>,
    tasks: List<NextScheduledTask>,
    deviceNames: List<String>,
    onSaveRule: (NextAutomationRule) -> Unit,
    onDeleteRule: (String) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onSaveTask: (NextScheduledTask) -> Unit,
    onDeleteTask: (String) -> Unit,
    onToggleTask: (String, Boolean) -> Unit,
    onSendAlarm: (deviceName: String, hour: Int, minute: Int, label: String) -> Unit,
    onBack: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    NextPage(tr(R.string.automacao), tr(R.string.regras_tarefas_e_alarme_no_outro), onBack) {
        NextSegmented(listOf(tr(R.string.regras), tr(R.string.tarefas), tr(R.string.alarme_remoto)), tab) { tab = it }
        when (tab) {
            0 -> RulesTab(rules, deviceNames, onSaveRule, onDeleteRule, onToggleRule)
            1 -> TasksTab(tasks, deviceNames, onSaveTask, onDeleteTask, onToggleTask)
            else -> AlarmTab(deviceNames, onSendAlarm)
        }
    }
}

@Composable
private fun RulesTab(
    rules: List<NextAutomationRule>,
    deviceNames: List<String>,
    onSaveRule: (NextAutomationRule) -> Unit,
    onDeleteRule: (String) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var trigger by remember { mutableStateOf(NextTrigger.WIFI_CONNECTED) }
    var triggerValue by rememberSaveable { mutableStateOf("") }
    var action by remember { mutableStateOf(NextAction.CONNECT) }
    var device by rememberSaveable { mutableStateOf(deviceNames.firstOrNull().orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<NextAutomationRule?>(null) }

    fun resetForm() {
        editingId = null
        name = ""
        triggerValue = ""
        error = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (rules.isEmpty()) {
            NextEmpty(tr(R.string.nenhuma_regra_ainda_ex_ao_entrar))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                rules.forEachIndexed { index, rule ->
                    GroupItem(index, rules.size) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        buildString {
                                            append(rule.trigger.label)
                                            if (rule.triggerValue.isNotBlank()) append(" “${rule.triggerValue}”")
                                            append(tr(R.string.em, rule.action.label.lowercase(), rule.deviceName))
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(rule.enabled, onCheckedChange = { onToggleRule(rule.id, it) })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    editingId = rule.id
                                    name = rule.name
                                    trigger = rule.trigger
                                    triggerValue = rule.triggerValue
                                    action = rule.action
                                    device = rule.deviceName
                                    saved = null
                                    error = null
                                }) { Text(tr(R.string.editar)) }
                                TextButton(onClick = { deleting = rule }) { Text(tr(R.string.excluir_3)) }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle(if (editingId == null) tr(R.string.nova_regra) else tr(R.string.editar_regra))
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        name, { name = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text(tr(R.string.nome_da_regra)) },
                        placeholder = { Text(tr(R.string.cheguei_em_casa)) },
                        singleLine = true,
                    )
                    Text(tr(R.string.quando), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextTrigger.entries.forEach { option ->
                            NextChip(option.label, trigger == option, { trigger = option })
                        }
                    }
                    if (trigger.valueLabel.isNotEmpty()) {
                        OutlinedTextField(
                            triggerValue, { triggerValue = it.take(60) }, Modifier.fillMaxWidth(),
                            label = { Text(trigger.valueLabel) },
                            placeholder = { Text(trigger.valueHint) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (trigger == NextTrigger.BATTERY_LOW) KeyboardType.Number else KeyboardType.Text,
                            ),
                        )
                    }
                    when (trigger) {
                        NextTrigger.WIFI_CONNECTED, NextTrigger.WIFI_LEFT ->
                            tr(R.string.o_android_so_conta_o_nome)
                        NextTrigger.BATTERY_LOW, NextTrigger.CHARGING -> tr(R.string.vale_enquanto_o_synand_estiver_aberto)
                        NextTrigger.TIME -> null
                    }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(tr(R.string.entao), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextAction.entries.forEach { option ->
                            NextChip(option.label, action == option, { action = option })
                        }
                    }
                    if (deviceNames.isNotEmpty()) {
                        NextDropdown(tr(R.string.aparelho_2), device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
                    } else {
                        Text(
                            tr(R.string.pareie_um_aparelho_para_criar_regras),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextMainButton(
                            if (editingId == null) tr(R.string.salvar_regra) else tr(R.string.salvar_mudancas),
                            {
                                val value = triggerValue.trim()
                                error = when {
                                    name.isBlank() -> tr(R.string.de_um_nome_para_a_regra)
                                    deviceNames.isEmpty() -> tr(R.string.nenhum_aparelho_pareado)
                                    trigger == NextTrigger.BATTERY_LOW &&
                                        ((value.toIntOrNull() ?: 0) !in 1..99) -> tr(R.string.porcentagem_entre_1_e_99)
                                    trigger == NextTrigger.TIME && run {
                                        val parts = value.split(":")
                                        parts.size != 2 || parseClock(parts[0], parts[1]) == null
                                    } -> tr(R.string.horario_no_formato_hh_mm_como)
                                    trigger.valueLabel.isNotEmpty() && value.isEmpty() ->
                                        tr(R.string.preencha, trigger.valueLabel.lowercase())
                                    else -> null
                                }
                                if (error == null) {
                                    onSaveRule(
                                        NextAutomationRule(
                                            id = editingId ?: "regra-${System.currentTimeMillis()}",
                                            name = name.trim(),
                                            trigger = trigger,
                                            triggerValue = value,
                                            action = action,
                                            deviceName = device.ifBlank { deviceNames.first() },
                                        ),
                                    )
                                    saved = tr(R.string.regra_salva, name.trim())
                                    resetForm()
                                }
                            },
                            Modifier.weight(1f),
                        )
                        if (editingId != null) {
                            OutlinedButton(onClick = { resetForm() }) { Text(tr(R.string.cancelar)) }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { rule ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(R.string.excluir_2, rule.name)) },
            text = { Text(tr(R.string.a_regra_para_de_valer_na)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (editingId == rule.id) resetForm()
                    onDeleteRule(rule.id)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun TasksTab(
    tasks: List<NextScheduledTask>,
    deviceNames: List<String>,
    onSaveTask: (NextScheduledTask) -> Unit,
    onDeleteTask: (String) -> Unit,
    onToggleTask: (String, Boolean) -> Unit,
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var device by rememberSaveable { mutableStateOf(deviceNames.firstOrNull().orEmpty()) }
    var hourText by rememberSaveable { mutableStateOf("7") }
    var minuteText by rememberSaveable { mutableStateOf("00") }
    var days by remember { mutableStateOf(setOf(1, 2, 3, 4, 5)) }
    var action by remember { mutableStateOf(NextAction.WAKE) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<NextScheduledTask?>(null) }

    fun resetForm() {
        editingId = null
        title = ""
        error = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (tasks.isEmpty()) {
            NextEmpty(tr(R.string.nenhuma_tarefa_agendada_ex_acordar_a))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                tasks.forEachIndexed { index, task ->
                    GroupItem(index, tasks.size) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${nextClock(task.hour, task.minute)} · ${nextDaysLabel(task.days)} · " +
                                            tr(R.string.em_2, task.action.label.lowercase(), task.deviceName),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(task.enabled, onCheckedChange = { onToggleTask(task.id, it) })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    editingId = task.id
                                    title = task.title
                                    device = task.deviceName
                                    hourText = task.hour.toString()
                                    minuteText = "%02d".format(task.minute)
                                    days = task.days
                                    action = task.action
                                    saved = null
                                    error = null
                                }) { Text(tr(R.string.editar)) }
                                TextButton(onClick = { deleting = task }) { Text(tr(R.string.excluir_3)) }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle(if (editingId == null) tr(R.string.nova_tarefa) else tr(R.string.editar_tarefa))
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        title, { title = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text(tr(R.string.o_que_fazer)) },
                        placeholder = { Text(tr(R.string.acordar_o_tablet)) },
                        singleLine = true,
                    )
                    if (deviceNames.isNotEmpty()) {
                        NextDropdown(tr(R.string.aparelho_2), device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
                    }
                    NextClockFields(hourText, minuteText, { hourText = it }, { minuteText = it })
                    Text(tr(R.string.repete), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NEXT_DAY_LABELS.forEachIndexed { index, label ->
                            val day = index + 1
                            NextChip(label, day in days, {
                                days = if (day in days) days - day else days + day
                            })
                        }
                    }
                    Text(
                        if (days.isEmpty()) tr(R.string.sem_dia_marcado_roda_uma_vez)
                        else tr(R.string.repete_2, nextDaysLabel(days)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(tr(R.string.acao), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextAction.entries.forEach { option ->
                            NextChip(option.label, action == option, { action = option })
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextMainButton(
                            if (editingId == null) tr(R.string.agendar) else tr(R.string.salvar_mudancas),
                            {
                                val clock = parseClock(hourText, minuteText)
                                error = when {
                                    title.isBlank() -> tr(R.string.diga_o_que_a_tarefa_faz)
                                    deviceNames.isEmpty() -> tr(R.string.nenhum_aparelho_pareado)
                                    clock == null -> tr(R.string.horario_invalido_hora_de_0_a)
                                    else -> null
                                }
                                if (error == null && clock != null) {
                                    onSaveTask(
                                        NextScheduledTask(
                                            id = editingId ?: "tarefa-${System.currentTimeMillis()}",
                                            title = title.trim(),
                                            deviceName = device.ifBlank { deviceNames.first() },
                                            hour = clock.first,
                                            minute = clock.second,
                                            days = days,
                                            action = action,
                                        ),
                                    )
                                    saved = tr(R.string.task_saved, title.trim(), nextClock(clock.first, clock.second), nextDaysLabel(days))
                                    resetForm()
                                }
                            },
                            Modifier.weight(1f),
                        )
                        if (editingId != null) {
                            OutlinedButton(onClick = { resetForm() }) { Text(tr(R.string.cancelar)) }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(R.string.excluir_2, task.title)) },
            text = { Text(tr(R.string.ela_nao_roda_mais_nos_horarios)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (editingId == task.id) resetForm()
                    onDeleteTask(task.id)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun AlarmTab(
    deviceNames: List<String>,
    onSendAlarm: (String, Int, Int, String) -> Unit,
) {
    var device by rememberSaveable { mutableStateOf(deviceNames.firstOrNull().orEmpty()) }
    var hourText by rememberSaveable { mutableStateOf("") }
    var minuteText by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var sent by rememberSaveable { mutableStateOf<String?>(null) }

    // Atalho "daqui a X minutos" preenche os campos com o horário de verdade.
    fun inMinutes(minutes: Int) {
        val at = Calendar.getInstance().apply { add(Calendar.MINUTE, minutes) }
        hourText = at.get(Calendar.HOUR_OF_DAY).toString()
        minuteText = "%02d".format(at.get(Calendar.MINUTE))
        error = null
        sent = null
    }

    ContentCard {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(painterResource(R.drawable.ic_bell), null, Modifier.padding(12.dp).size(24.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(tr(R.string.alarme_no_outro_aparelho), style = MaterialTheme.typography.titleMedium)
                    Text(
                        tr(R.string.toca_la_mesmo_com_a_tela),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (deviceNames.isNotEmpty()) {
                NextDropdown(tr(R.string.aparelho_2), device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
            } else {
                Text(
                    tr(R.string.pareie_um_aparelho_para_mandar_alarme),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            NextClockFields(hourText, minuteText, { hourText = it }, { minuteText = it })
            NextChipRow {
                NextChip(tr(R.string.daqui_a_5_min), false, { inMinutes(5) })
                NextChip(tr(R.string.daqui_a_15_min), false, { inMinutes(15) })
                NextChip(tr(R.string.daqui_a_1_h), false, { inMinutes(60) })
            }
            OutlinedTextField(
                label, { label = it.take(80) }, Modifier.fillMaxWidth(),
                label = { Text(tr(R.string.recado_do_alarme_opcional)) },
                placeholder = { Text(tr(R.string.hora_do_remedio)) },
                singleLine = true,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            sent?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            NextMainButton(
                tr(R.string.mandar_alarme),
                {
                    val clock = parseClock(hourText, minuteText)
                    error = when {
                        deviceNames.isEmpty() -> tr(R.string.nenhum_aparelho_pareado)
                        clock == null -> tr(R.string.horario_invalido_hora_de_0_a)
                        else -> null
                    }
                    if (error == null && clock != null) {
                        val target = device.ifBlank { deviceNames.first() }
                        onSendAlarm(target, clock.first, clock.second, label.trim())
                        sent = tr(R.string.alarme_as_mandado_para, nextClock(clock.first, clock.second), target)
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = deviceNames.isNotEmpty(),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 90 / 24 — Gaveta de arquivos da casa + backup de fotos
// ---------------------------------------------------------------------------

enum class NextFileKind(private val labelId: Int) {
    PHOTO(R.string.fotos), VIDEO(R.string.videos), DOCUMENT(R.string.documentos), OTHER(R.string.outros);

    val label: String get() = tr(labelId)
}

/** Arquivo da gaveta. [backedUp] só faz sentido para foto/vídeo do backup (24). */
data class NextDrawerFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val ownerDevice: String,
    val kind: NextFileKind,
)

private enum class NextDrawerSort(private val labelId: Int) {
    RECENT(R.string.mais_recentes), NAME(R.string.nome), SIZE(R.string.maiores_primeiro);

    val label: String get() = tr(labelId)
}

/**
 * Gaveta da casa (90) com o cartão de backup de fotos (24): busca, filtro por tipo,
 * ordenação e seleção múltipla locais; baixar/compartilhar/excluir/abrir são callbacks.
 * Ações em lote só aparecem se [onDownloadMany]/[onDeleteMany] vierem.
 */
@Composable
fun HomeDrawerScreen(
    owners: List<String>,
    owner: Int,
    onOwner: (Int) -> Unit,
    /** null enquanto a lista do outro aparelho não chega. */
    files: List<NextDrawerFile>?,
    quotaBytes: Long,
    backupOn: Boolean,
    backupDevices: List<String>,
    backupDevice: String?,
    backupRunning: Boolean,
    onBackup: (Boolean) -> Unit,
    onBackupDevice: (String) -> Unit,
    onBackupNow: () -> Unit,
    onUpload: () -> Unit,
    onDownload: (NextDrawerFile) -> Unit,
    onShare: (NextDrawerFile) -> Unit,
    onDelete: (NextDrawerFile) -> Unit,
    onBack: () -> Unit,
    onOpen: ((NextDrawerFile) -> Unit)? = null,
    onDeleteMany: ((List<NextDrawerFile>) -> Unit)? = null,
) {
    val waiting = files == null
    @Suppress("NAME_SHADOWING") val files = files.orEmpty()
    val local = owner == 0
    val usedBytes = files.sumOf { it.sizeBytes }
    var search by rememberSaveable { mutableStateOf("") }
    var kind by remember { mutableStateOf<NextFileKind?>(null) }
    var sort by remember { mutableStateOf(NextDrawerSort.RECENT) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleting by remember { mutableStateOf<NextDrawerFile?>(null) }
    var deletingMany by rememberSaveable { mutableStateOf(false) }

    val shown = files
        .filter { kind == null || it.kind == kind }
        .filter { search.isBlank() || it.name.contains(search.trim(), ignoreCase = true) }
        .let { list ->
            when (sort) {
                NextDrawerSort.RECENT -> list.sortedByDescending { it.modifiedAtMs }
                NextDrawerSort.NAME -> list.sortedBy { it.name.lowercase() }
                NextDrawerSort.SIZE -> list.sortedByDescending { it.sizeBytes }
            }
        }
    val selected = files.filter { it.id in selectedIds }

    NextPage(tr(R.string.gaveta_da_casa), tr(R.string.arquivos_que_ficam_a_mao_dos), onBack) {
        NextChipRow {
            owners.forEachIndexed { index, name -> NextChip(name, owner == index, { onOwner(index) }) }
        }
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(files.size.toString(), "", tr(R.string.arquivos_2)),
                        BigNumber(formatBytes(usedBytes).substringBeforeLast(' '), " " + formatBytes(usedBytes).substringAfterLast(' '), tr(R.string.usados)),
                    ),
                )
                if (local) {
                    NextBar(
                        usedBytes.toFloat() / quotaBytes,
                        if (usedBytes > quotaBytes * 0.9f) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        tr(R.string.de_seus_aparelhos_pareados_podem_ver, formatBytes(usedBytes), formatBytes(quotaBytes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (local) NextMainButton(tr(R.string.guardar_um_arquivo), onUpload, Modifier.fillMaxWidth())
            }
        }

        if (local && backupDevices.isNotEmpty()) ContentCard {
            Column {
                NextToggleRow(
                    title = tr(R.string.backup_de_fotos),
                    help = tr(R.string.as_fotos_novas_deste_aparelho_vao),
                    checked = backupOn,
                    onChange = onBackup,
                )
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                    NextDropdown(tr(R.string.guardar_em), backupDevice ?: backupDevices.first(), backupDevices, onBackupDevice)
                    if (backupOn) {
                        FilledTonalButton(onBackupNow, enabled = !backupRunning) {
                            Text(if (backupRunning) tr(R.string.mandando_as_fotos) else tr(R.string.fazer_backup_agora))
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth(),
            label = { Text(tr(R.string.buscar_na_gaveta)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    IconButton(onClick = { search = "" }) {
                        Icon(painterResource(R.drawable.ic_close), tr(R.string.limpar_busca))
                    }
                }
            } else null,
            singleLine = true,
        )

        NextChipRow {
            NextChip(tr(R.string.tudo, files.size), kind == null, { kind = null })
            NextFileKind.entries.forEach { option ->
                NextChip(
                    "${option.label} (${files.count { it.kind == option }})",
                    kind == option,
                    { kind = option },
                )
            }
        }
        NextChipRow {
            NextDrawerSort.entries.forEach { option ->
                NextChip(option.label, sort == option, { sort = option })
            }
            if (onDeleteMany != null) {
                NextChip(if (selecting) tr(R.string.sair_da_selecao) else tr(R.string.selecionar), selecting, {
                    selecting = !selecting
                    if (!selecting) selectedIds = emptySet()
                })
            }
        }

        if (selecting && selected.isNotEmpty()) {
            ContentCard {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    Arrangement.spacedBy(8.dp),
                    Alignment.CenterVertically,
                ) {
                    Text(
                        tr(R.string.selecionado_s, selected.size, formatBytes(selected.sumOf { it.sizeBytes })),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (onDeleteMany != null) {
                        TextButton(onClick = { deletingMany = true }) { Text(tr(R.string.excluir_3)) }
                    }
                }
            }
        }

        if (shown.isEmpty()) {
            NextEmpty(
                when {
                    waiting -> tr(R.string.pedindo_a_lista)
                    files.isEmpty() -> tr(R.string.a_gaveta_esta_vazia)
                    search.isNotBlank() -> tr(R.string.nada_com_na_gaveta, search.trim())
                    else -> tr(R.string.nada_deste_tipo_na_gaveta)
                },
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                shown.forEachIndexed { index, file ->
                    GroupItem(index, shown.size) {
                        DrawerFileRow(
                            file = file,
                            selecting = selecting,
                            selected = file.id in selectedIds,
                            onToggleSelect = {
                                selectedIds = if (file.id in selectedIds) selectedIds - file.id else selectedIds + file.id
                            },
                            onOpen = onOpen,
                            onDownload = onDownload,
                            onShare = onShare,
                            onDelete = { deleting = file },
                            local = local,
                        )
                    }
                }
            }
        }
    }

    deleting?.let { file ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(R.string.excluir_2, file.name)) },
            text = { Text(tr(R.string.o_arquivo_e_apagado_deste_aparelho)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    selectedIds = selectedIds - file.id
                    onDelete(file)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancelar)) } },
        )
    }
    if (deletingMany) {
        AlertDialog(
            onDismissRequest = { deletingMany = false },
            title = { Text(tr(R.string.excluir_arquivo_s, selected.size)) },
            text = { Text(tr(R.string.os_arquivos_sao_apagados_deste_aparelho)) },
            confirmButton = {
                TextButton(onClick = {
                    deletingMany = false
                    val gone = selected
                    selectedIds = emptySet()
                    selecting = false
                    onDeleteMany?.invoke(gone)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deletingMany = false }) { Text(tr(R.string.cancelar)) } },
        )
    }
}

@Composable
private fun DrawerFileRow(
    file: NextDrawerFile,
    selecting: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onOpen: ((NextDrawerFile) -> Unit)?,
    onDownload: (NextDrawerFile) -> Unit,
    onShare: (NextDrawerFile) -> Unit,
    onDelete: () -> Unit,
    local: Boolean,
) {
    val icon = when (file.kind) {
        NextFileKind.PHOTO -> R.drawable.ic_photo
        NextFileKind.VIDEO -> R.drawable.ic_play
        NextFileKind.DOCUMENT -> R.drawable.ic_file
        NextFileKind.OTHER -> R.drawable.ic_file
    }
    Row(
        Modifier
            .clickable(enabled = selecting || onOpen != null, role = Role.Button) {
                if (selecting) onToggleSelect() else onOpen?.invoke(file)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(selected, onCheckedChange = { onToggleSelect() })
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Icon(painterResource(icon), null, Modifier.padding(10.dp).size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append(formatBytes(file.sizeBytes))
                    append(" · ${file.ownerDevice}")
                    if (file.modifiedAtMs > 0) {
                        append(" · ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(file.modifiedAtMs))}")
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        if (!selecting) {
            if (!local) IconButton(onClick = { onDownload(file) }) {
                Icon(painterResource(R.drawable.ic_down), tr(R.string.baixar, file.name))
            }
            if (local) IconButton(onClick = { onShare(file) }) {
                Icon(painterResource(R.drawable.ic_send), tr(R.string.compartilhar_2, file.name))
            }
            if (local) IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_close), tr(R.string.excluir, file.name))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 139 — Comparar baterias da casa
// ---------------------------------------------------------------------------

/** Bateria de um aparelho. Campos nulos = o aparelho não informou; a tela omite, não inventa. */
data class NextBatteryDevice(
    val name: String,
    val level: Int,
    val charging: Boolean,
    val temperatureC: Float? = null,
    val healthPercent: Int? = null,
    val cycles: Int? = null,
    val estimatedHoursLeft: Float? = null,
    val drainPerHourPercent: Float? = null,
)

private enum class NextBatterySort(private val labelId: Int) {
    LEVEL(R.string.menor_carga), DRAIN(R.string.quem_gasta_mais), HEALTH(R.string.pior_saude), NAME(R.string.nome);

    val label: String get() = tr(labelId)
}

/** Comparar baterias (139): quem está acabando, quem gasta mais rápido, quem está cansada. */
@Composable
fun BatteryCompareScreen(
    devices: List<NextBatteryDevice>,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    var sort by remember { mutableStateOf(NextBatterySort.LEVEL) }
    val shown = when (sort) {
        NextBatterySort.LEVEL -> devices.sortedBy { it.level }
        NextBatterySort.DRAIN -> devices.sortedByDescending { it.drainPerHourPercent ?: -1f }
        NextBatterySort.HEALTH -> devices.sortedBy { it.healthPercent ?: Int.MAX_VALUE }
        NextBatterySort.NAME -> devices.sortedBy { it.name.lowercase() }
    }
    val low = devices.filter { it.level <= 20 && !it.charging }

    NextPage(tr(R.string.baterias_da_casa), tr(R.string.todos_os_aparelhos_lado_a_lado), onBack) {
        if (devices.isEmpty()) {
            NextEmpty(tr(R.string.nenhum_aparelho_informou_a_bateria_ainda))
        } else {
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    BigNumbers(
                        listOf(
                            BigNumber(
                                (devices.sumOf { it.level } / devices.size).toString(), "%", tr(R.string.media_da_casa),
                            ),
                            BigNumber(
                                devices.minOf { it.level }.toString(), "%",
                                tr(R.string.menor_carga_2, devices.minBy { it.level }.name),
                                alert = low.isNotEmpty(),
                            ),
                            BigNumber(
                                devices.count { it.charging }.toString(), "", tr(R.string.carregando),
                            ),
                        ),
                    )
                    if (low.isNotEmpty()) {
                        Text(
                            tr(R.string.perto_de_acabar, low.joinToString(", ") { "${it.name} (${it.level}%)" }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    NextMainButton(tr(R.string.atualizar_agora), onRefresh, Modifier.fillMaxWidth())
                }
            }

            NextChipRow {
                NextBatterySort.entries.forEach { option ->
                    NextChip(option.label, sort == option, { sort = option })
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                shown.forEachIndexed { index, device ->
                    GroupItem(index, shown.size) { BatteryRow(device) }
                }
            }
        }
    }
}

@Composable
private fun BatteryRow(device: NextBatteryDevice) {
    val colors = MaterialTheme.colorScheme
    val alert = device.level <= 20 && !device.charging
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_battery), null,
                tint = if (alert) colors.error else colors.primary,
            )
            Text(
                device.name, Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${device.level}%",
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = if (alert) colors.error else colors.primary,
            )
        }
        NextBar(device.level / 100f, if (alert) colors.error else colors.primary)
        val facts = buildList {
            add(if (device.charging) "carregando" else tr(R.string.na_bateria))
            device.estimatedHoursLeft?.let {
                add(if (device.charging) tr(R.string.cheia_em_h, "%.1f".format(it)) else tr(R.string.dura_umas_h, "%.1f".format(it)))
            }
            device.drainPerHourPercent?.let { add(tr(R.string.gasta_por_hora, "%.1f".format(it))) }
            device.healthPercent?.let { add(tr(R.string.saude, it)) }
            device.cycles?.let { add(tr(R.string.ciclos, it)) }
            device.temperatureC?.let { add(tr(R.string.c, "%.0f".format(it))) }
        }
        Text(
            facts.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        if ((device.healthPercent ?: 100) < 80) {
            Text(
                tr(R.string.bateria_cansada_abaixo_de_80_de),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
        if ((device.temperatureC ?: 0f) >= 42f) {
            Text(
                tr(R.string.esquentando_c_tire_da_capa_e, "%.0f".format(device.temperatureC)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 22 — Teste de velocidade entre aparelhos
// ---------------------------------------------------------------------------

/** Resultado de um teste. [testedAtLabel] já vem formatado de quem mediu. */
data class NextSpeedResult(val mbps: Double, val pingMs: Int, val atMs: Long, val peerName: String)

/**
 * Teste de velocidade (22): mede pelo Wi-Fi de casa entre os dois aparelhos.
 * Quem mede é o coordenador; aqui vão progresso, fase e histórico.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpeedTestScreen(
    peerName: String,
    running: Boolean,
    lastResult: NextSpeedResult?,
    history: List<NextSpeedResult>,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    NextPage(tr(R.string.velocidade), tr(R.string.entre_este_aparelho_e_pelo_wi, peerName), onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
                if (lastResult != null) {
                    BigNumbers(
                        listOf(
                            BigNumber("%.0f".format(lastResult.mbps), tr(R.string.mb_s), tr(R.string.ida_e_volta)),
                            BigNumber(lastResult.pingMs.toString(), tr(R.string.ms), tr(R.string.atraso), alert = lastResult.pingMs > 100),
                        ),
                    )
                    Text(
                        when {
                            lastResult.mbps >= 100 && lastResult.pingMs <= 30 ->
                                tr(R.string.folga_de_sobra_tela_nitida_e)
                            lastResult.mbps >= 25 && lastResult.pingMs <= 80 ->
                                tr(R.string.bom_para_controlar_com_imagem_equilibrada)
                            lastResult.mbps >= 8 ->
                                tr(R.string.da_para_controlar_mas_a_imagem)
                            else ->
                                tr(R.string.fraco_prefira_o_modo_so_comandos)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                } else {
                    Text(
                        tr(R.string.ainda_nao_medimos_o_teste_leva),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (running) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        tr(R.string.mandando_dados_e_esperando_a_volta),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(R.string.cancelar_teste))
                    }
                } else {
                    NextMainButton(
                        if (lastResult == null) tr(R.string.medir_agora) else tr(R.string.medir_de_novo),
                        onStart,
                        Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (history.isNotEmpty()) {
            Column {
                NextSectionTitle(tr(R.string.testes_anteriores))
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    history.forEachIndexed { index, result ->
                        GroupItem(index, history.size) {
                            Row(
                                Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                Arrangement.spacedBy(8.dp),
                                Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        tr(R.string.mb_s_2, "%.0f".format(result.mbps)),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "${result.peerName}, ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result.atMs))}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    tr(R.string.ms_2, result.pingMs),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (result.pingMs > 100) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 110 / 181 — Latência ao vivo e orçamento de atraso
// ---------------------------------------------------------------------------

/** Uma amostra de atraso. [fps] opcional: quadros por segundo no mesmo instante. */
data class NextLatencySample(
    val atMs: Long,
    val pingMs: Int,
    val jitterMs: Int? = null,
    val fps: Float? = null,
)

/**
 * Latência (110 gráfico ao vivo, 181 orçamento de atraso): média, p95 e quantas
 * amostras passaram do orçamento. O interruptor do selo na sessão só aparece com callback.
 */
@Composable
fun LatencyScreen(
    samples: List<NextLatencySample>,
    currentPingMs: Int?,
    measuring: Boolean,
    onMeasure: () -> Unit,
    onBack: () -> Unit,
    budgetMs: Int = 100,
) {
    // Janela do gráfico: 0 = tudo.
    var window by rememberSaveable { mutableStateOf(60) }
    val shown = if (window == 0) samples else samples.takeLast(window)
    val pings = shown.map { it.pingMs }.sorted()
    val average = if (pings.isEmpty()) null else pings.average()
    val p95 = if (pings.isEmpty()) null else pings[((pings.size - 1) * 0.95).toInt()]
    val overBudget = shown.count { it.pingMs > budgetMs }

    NextPage(tr(R.string.atraso_da_conexao), tr(R.string.tempo_de_ida_e_volta_ate), onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(
                            currentPingMs?.toString() ?: "—", tr(R.string.ms), tr(R.string.agora),
                            alert = (currentPingMs ?: 0) > budgetMs,
                        ),
                        BigNumber(average?.let { "%.0f".format(it) } ?: "—", tr(R.string.ms), tr(R.string.media_2)),
                        BigNumber(
                            p95?.toString() ?: "—", tr(R.string.ms), tr(R.string.quase_sempre_abaixo_de),
                            alert = (p95 ?: 0) > budgetMs,
                        ),
                    ),
                )
                if (shown.isEmpty()) {
                    Text(
                        tr(R.string.sem_medidas_ainda_meca_agora_ou),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LatencyChart(shown, budgetMs)
                    Text(
                        tr(R.string.linha_tracejada_orcamento_de_ms, budgetMs) +
                            if (overBudget == 0) tr(R.string.nenhuma_amostra_passou_dele)
                            else tr(R.string.de_amostras_passaram_dele, overBudget, shown.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (overBudget == 0) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        when {
                            (p95 ?: Int.MAX_VALUE) <= 50 -> tr(R.string.resposta_de_cabo_toque_e_imagem)
                            (p95 ?: Int.MAX_VALUE) <= budgetMs -> tr(R.string.dentro_do_orcamento_da_para_jogar)
                            (p95 ?: Int.MAX_VALUE) <= 200 -> tr(R.string.atraso_perceptivel_baixe_a_qualidade_da)
                            else -> tr(R.string.atraso_alto_aproxime_se_do_roteador)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                NextMainButton(
                    if (measuring) tr(R.string.medindo) else tr(R.string.medir_agora),
                    onMeasure,
                    Modifier.fillMaxWidth(),
                    enabled = !measuring,
                )
            }
        }

        NextChipRow {
            NextChip(tr(R.string.ultimas_20), window == 20, { window = 20 })
            NextChip(tr(R.string.ultimas_60), window == 60, { window = 60 })
            NextChip(tr(R.string.tudo, samples.size), window == 0, { window = 0 })
        }

        if (shown.isNotEmpty()) {
            Column {
                NextSectionTitle(tr(R.string.ultimas_amostras))
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    val recent = shown.takeLast(8).reversed()
                    recent.forEachIndexed { index, sample ->
                        GroupItem(index, recent.size) {
                            Row(
                                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                                Arrangement.spacedBy(8.dp),
                                Alignment.CenterVertically,
                            ) {
                                Text(
                                    DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(sample.atMs)),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                sample.fps?.let {
                                    Text(tr(R.string.fps, "%.0f".format(it)), style = MaterialTheme.typography.bodyMedium)
                                }
                                sample.jitterMs?.let {
                                    Text(tr(R.string.ms_3, it), style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    tr(R.string.ms_2, sample.pingMs),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (sample.pingMs > budgetMs) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LatencyChart(samples: List<NextLatencySample>, budgetMs: Int) {
    val line = MaterialTheme.colorScheme.primary
    val over = MaterialTheme.colorScheme.error
    val budgetColor = MaterialTheme.colorScheme.outline
    val maxPing = maxOf(samples.maxOf { it.pingMs }, budgetMs) * 1.15f
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics {
        contentDescription = tr(R.string.grafico_de_atraso_com_amostras_orcamento, samples.size, budgetMs)
    }) {
        fun y(ping: Float) = size.height - (ping / maxPing) * size.height
        // Orçamento tracejado.
        drawLine(
            budgetColor,
            Offset(0f, y(budgetMs.toFloat())),
            Offset(size.width, y(budgetMs.toFloat())),
            strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
        )
        if (samples.size == 1) {
            drawCircle(line, radius = 6f, center = Offset(size.width / 2, y(samples[0].pingMs.toFloat())))
            return@Canvas
        }
        val stepX = size.width / (samples.size - 1)
        samples.zipWithNext().forEachIndexed { index, (a, b) ->
            drawLine(
                if (b.pingMs > budgetMs) over else line,
                Offset(index * stepX, y(a.pingMs.toFloat())),
                Offset((index + 1) * stepX, y(b.pingMs.toFloat())),
                strokeWidth = 4f,
            )
        }
        samples.forEachIndexed { index, sample ->
            if (sample.pingMs > budgetMs) {
                drawCircle(over, radius = 5f, center = Offset(index * stepX, y(sample.pingMs.toFloat())))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 28 — Modo quiosque (um app só no outro aparelho)
// ---------------------------------------------------------------------------

data class NextKioskApp(val packageName: String, val label: String)

/**
 * Quiosque (28): escolhe um app para travar no outro aparelho, com PIN opcional
 * para sair. [onStart] recebe o pacote e o PIN digitado (null = sem PIN novo;
 * se já houver PIN gravado, [pinSet] avisa e o campo pode ficar vazio).
 */
@Composable
fun KioskScreen(
    deviceName: String,
    /** null enquanto a lista não chega. */
    apps: List<NextKioskApp>?,
    activePackage: String?,
    onStart: (packageName: String) -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    val shown = apps.orEmpty().filter { search.isBlank() || it.label.contains(search.trim(), ignoreCase = true) }
    NextPage(tr(R.string.prender_em_um_app), tr(R.string.um_app_so_em, deviceName), onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    tr(R.string.usa_a_fixacao_de_tela_do),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (activePackage != null) {
                    val active = apps?.firstOrNull { it.packageName == activePackage }?.label ?: activePackage
                    NextMainButton(tr(R.string.soltar, active), onStop, Modifier.fillMaxWidth())
                }
            }
        }
        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth(),
            label = { Text(tr(R.string.buscar_app_de, deviceName)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            singleLine = true,
        )
        if (shown.isEmpty()) {
            NextEmpty(if (apps == null) tr(R.string.pedindo_a_lista_de_apps) else tr(R.string.nenhum_app_para_mostrar))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                shown.forEachIndexed { index, app ->
                    GroupItem(index, shown.size) {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { onStart(app.packageName) }
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                        ) {
                            Text(app.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (app.packageName == activePackage) Icon(painterResource(R.drawable.ic_lock), tr(R.string.preso), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 50 — Modo leitura
// ---------------------------------------------------------------------------

/** [fontScale] multiplica a letra; [lineSpacing] é a altura da linha; [warmFilter] vai de 0 a 1. */
data class NextReadingSettings(
    val fontScale: Float = 1.25f,
    val lineSpacing: Float = 1.5f,
    val highContrast: Boolean = false,
    val warmFilter: Float = 0.4f,
)

/** Os ajustes valem na hora, aqui e dentro da sessão. */
@Composable
fun ReadingScreen(current: NextReadingSettings, onChange: (NextReadingSettings) -> Unit, onBack: () -> Unit) {
    NextPage(tr(R.string.next_reading), tr(R.string.o_texto_da_tela_do_outro), onBack) {
        val (paper, ink) = current.colors()
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.extraLargeIncreased, paper, ink) {
            val style = MaterialTheme.typography.bodyLarge
            Text(
                tr(R.string.a_casa_acordou_cedo_naquele_dia),
                Modifier.padding(24.dp),
                style = style.copy(fontSize = style.fontSize * current.fontScale, lineHeight = current.lineSpacing.em),
            )
        }
        ContentCard { ReadingControls(current, Modifier.padding(20.dp), onChange) }
        Text(
            tr(R.string.na_sessao_abra_mais_e_toque),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ReadingControls(settings: NextReadingSettings, modifier: Modifier = Modifier, onChange: (NextReadingSettings) -> Unit) {
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        ReadingSlider(tr(R.string.tamanho_da_letra), "${(settings.fontScale * 100).toInt()}%", settings.fontScale, 1f..2.6f) { onChange(settings.copy(fontScale = it)) }
        ReadingSlider(tr(R.string.espaco_entre_linhas), "%.1f×".format(settings.lineSpacing), settings.lineSpacing, 1.2f..2.2f) { onChange(settings.copy(lineSpacing = it)) }
        if (!settings.highContrast) {
            ReadingSlider(tr(R.string.tom_quente), "${(settings.warmFilter * 100).toInt()}%", settings.warmFilter, 0f..1f) { onChange(settings.copy(warmFilter = it)) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(tr(R.string.contraste_alto), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(settings.highContrast, { onChange(settings.copy(highContrast = it)) })
        }
    }
}

@Composable
private fun ReadingSlider(title: String, value: String, position: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    Slider(position, onChange, Modifier.semantics { contentDescription = title }, valueRange = range)
}

// ---------------------------------------------------------------------------
// 29 / 148 — Comandos de voz personalizados
// ---------------------------------------------------------------------------

/** Falar [phrase] faz [action]; [argument] é o nome do app em [VoiceAction.OPEN_APP]. A frase é a chave. */
data class NextVoiceCommand(
    val phrase: String,
    val action: VoiceAction,
    val enabled: Boolean = true,
    val argument: String = "",
)

private val NextVoiceCommand.label: String
    get() = if (argument.isBlank()) action.label.orEmpty() else "${action.label}: $argument"

/**
 * Voz (29 comandos personalizados, 148 acesso por voz): ouvir/parar, frase reconhecida,
 * lista com liga/desliga e teste, e formulário para criar comando novo.
 * Gravar é [onSaveCommand] (frase nova ou a mesma frase editada); testar é [onTestCommand].
 */
@Composable
fun VoiceAccessScreen(
    listening: Boolean,
    recognizedText: String?,
    /** O que aconteceu, ou por que não deu para ouvir. */
    answer: String?,
    commands: List<NextVoiceCommand>,
    onToggleListening: (Boolean) -> Unit,
    onSaveCommand: (NextVoiceCommand) -> Unit,
    onDeleteCommand: (phrase: String) -> Unit,
    onTestCommand: (NextVoiceCommand) -> Unit,
    onBack: () -> Unit,
) {
    var phrase by rememberSaveable { mutableStateOf("") }
    val actions = remember { VoiceAction.entries.filter { it.label != null } }
    var action by rememberSaveable { mutableStateOf(VoiceAction.CONNECT) }
    var argument by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<NextVoiceCommand?>(null) }

    NextPage(tr(R.string.comandos_de_voz), tr(R.string.fale_e_o_synand_faz), onBack) {
        ContentCard {
            Column(
                Modifier.padding(20.dp),
                Arrangement.spacedBy(14.dp),
                Alignment.CenterHorizontally,
            ) {
                Surface(
                    Modifier.size(88.dp).clickable(role = Role.Button) { onToggleListening(!listening) }
                        .semantics { contentDescription = if (listening) tr(R.string.parar_de_ouvir) else tr(R.string.comecar_a_ouvir) },
                    shape = CircleShape,
                    color = if (listening) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (listening) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_volume), null, Modifier.size(36.dp))
                    }
                }
                Text(
                    if (listening) tr(R.string.ouvindo_toque_para_parar) else tr(R.string.toque_e_fale_um_comando),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!recognizedText.isNullOrBlank()) {
                    Text(
                        "“$recognizedText”",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                answer?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                }
                Text(
                    tr(R.string.tambem_vale_sem_criar_nada_abrir),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Column {
            NextSectionTitle(tr(R.string.seus_comandos))
            if (commands.isEmpty()) {
                NextEmpty(tr(R.string.nenhum_comando_ainda_crie_o_primeiro))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    commands.forEachIndexed { index, command ->
                        GroupItem(index, commands.size) {
                            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(4.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("“${command.phrase}”", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            command.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        command.enabled,
                                        onCheckedChange = { onSaveCommand(command.copy(enabled = it)) },
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = { onTestCommand(command) },
                                        enabled = command.enabled,
                                    ) { Text(tr(R.string.testar_agora)) }
                                    TextButton(onClick = {
                                        phrase = command.phrase
                                        action = command.action
                                        argument = command.argument
                                        saved = null
                                        error = null
                                    }) { Text(tr(R.string.editar)) }
                                    TextButton(onClick = { deleting = command }) { Text(tr(R.string.excluir_3)) }
                                }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle(tr(R.string.novo_comando))
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        phrase, { phrase = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text(tr(R.string.frase_que_voce_vai_falar)) },
                        placeholder = { Text(tr(R.string.boa_noite)) },
                        singleLine = true,
                    )
                    NextDropdown(tr(R.string.o_que_acontece), action.label.orEmpty(), actions.map { it.label.orEmpty() }, { chosen -> action = actions.first { it.label == chosen } })
                    if (action == VoiceAction.OPEN_APP) {
                        OutlinedTextField(argument, { argument = it.take(60) }, Modifier.fillMaxWidth(), label = { Text(tr(R.string.nome_do_app)) }, singleLine = true)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    NextMainButton(
                        tr(R.string.salvar_comando),
                        {
                            val clean = phrase.trim()
                            error = when {
                                clean.length < 2 -> tr(R.string.a_frase_precisa_de_pelo_menos)
                                action == VoiceAction.OPEN_APP && argument.isBlank() -> tr(R.string.diga_qual_app_abrir)
                                else -> null
                            }
                            if (error == null) {
                                onSaveCommand(NextVoiceCommand(clean, action, argument = if (action == VoiceAction.OPEN_APP) argument.trim() else ""))
                                saved = tr(R.string.pronto_agora_e_so_falar, clean)
                                phrase = ""
                            }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    Text(
                        tr(R.string.salvar_com_uma_frase_que_ja),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    deleting?.let { command ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(R.string.excluir_2, command.phrase)) },
            text = { Text(tr(R.string.falar_essa_frase_nao_faz_mais)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDeleteCommand(command.phrase)
                }) { Text(tr(R.string.excluir_3)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancelar)) } },
        )
    }
}
