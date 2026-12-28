package io.github.nabikendo.synand.next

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
 *
 * Os textos estão literais em pt-BR porque esta frente não pode tocar em strings.xml;
 * ao integrar, vale extrair para recursos como no resto do app.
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
                Icon(painterResource(R.drawable.ic_down), "Escolher $label")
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
            label = { Text("Hora") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(":", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            minuteText,
            { onMinute(it.filter(Char::isDigit).take(2)) },
            Modifier.width(96.dp),
            label = { Text("Minuto") },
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
) {
    var onlyProblems by rememberSaveable { mutableStateOf(false) }
    val ok = checks.count { it.status == NextCheckStatus.OK }
    val problems = checks.count { it.status == NextCheckStatus.PROBLEM }
    val attention = checks.count { it.status == NextCheckStatus.ATTENTION }
    val shown = if (onlyProblems) {
        checks.filter { it.status == NextCheckStatus.PROBLEM || it.status == NextCheckStatus.ATTENTION }
    } else checks

    NextPage("Diagnóstico", "O que pode estar atrapalhando a conexão", onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(ok.toString(), "", "Tudo certo"),
                        BigNumber(attention.toString(), "", "Atenção", alert = attention > 0),
                        BigNumber(problems.toString(), "", "Problemas", alert = problems > 0),
                    ),
                )
                if (checks.isNotEmpty()) {
                    NextBar(
                        ok.toFloat() / checks.size,
                        if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        when {
                            running -> "Verificando…"
                            problems > 0 -> "Corrija os itens em vermelho e verifique de novo."
                            attention > 0 -> "Funciona, mas dá para melhorar os itens de atenção."
                            ok == checks.size -> "Nada atrapalhando por aqui."
                            else -> "Toque em verificar para rodar todas as checagens."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                NextMainButton(
                    if (running) "Verificando…" else "Verificar tudo",
                    onRunAll,
                    Modifier.fillMaxWidth(),
                    enabled = !running,
                )
            }
        }

        NextChipRow {
            NextChip("Todas (${checks.size})", !onlyProblems, { onlyProblems = false })
            NextChip("Só problemas (${problems + attention})", onlyProblems, { onlyProblems = true })
        }

        if (shown.isEmpty()) {
            NextEmpty(
                if (checks.isEmpty()) "Nenhuma checagem ainda. Toque em “Verificar tudo”."
                else "Nenhum problema na lista.",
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
        NextCheckStatus.OK -> Triple(R.drawable.ic_check, colors.primary, "Tudo certo")
        NextCheckStatus.ATTENTION -> Triple(R.drawable.ic_bell, colors.tertiary, "Atenção")
        NextCheckStatus.PROBLEM -> Triple(R.drawable.ic_close, colors.error, "Problema")
        NextCheckStatus.RUNNING -> Triple(R.drawable.ic_clock, colors.primary, "Verificando")
        NextCheckStatus.UNKNOWN -> Triple(R.drawable.ic_help, colors.onSurfaceVariant, "Não verificado")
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
                        Text(check.fixLabel ?: "Corrigir")
                    }
                }
                if (onRecheck != null && check.status != NextCheckStatus.RUNNING) {
                    TextButton(onClick = { onRecheck(check) }) { Text("Verificar de novo") }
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

    NextPage("Grupos", "Cada grupo abre a sessão do seu jeito", onBack) {
        NextChipRow {
            NextChip("Todos (${devices.size})", filter == null, { filter = null })
            groups.forEach { group ->
                NextChip(
                    "${group.name} (${devices.count { it.groupId == group.id }})",
                    filter == group.id,
                    { filter = group.id },
                )
            }
            NextChip("Sem grupo (${devices.count { it.groupId == null }})", filter == "", { filter = "" })
        }

        if (shown.isEmpty()) {
            NextEmpty("Nenhum aparelho aqui ainda.")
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
            NextSectionTitle("Seus grupos")
            if (groups.isEmpty()) {
                NextEmpty("Nenhum grupo ainda. Crie o primeiro, como Casa ou Trabalho.")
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
                                        if (count == 1) "1 aparelho" else "$count aparelhos",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (onRenameGroup != null) {
                                    IconButton(onClick = { editing = group }) {
                                        Icon(painterResource(R.drawable.ic_edit), "Renomear ${group.name}")
                                    }
                                }
                                if (onDeleteGroup != null) {
                                    IconButton(onClick = { deleting = group }) {
                                        Icon(painterResource(R.drawable.ic_close), "Excluir ${group.name}")
                                    }
                                }
                            }
                            val chosen = profiles[group.id]?.let(SessionProfile::builtin)
                            FlowRow(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                                NextChip("Ajustes gerais", chosen == null, { onProfile(group.id, null) })
                                SessionProfile.BUILTINS.forEach { profile ->
                                    NextChip(profile.title, chosen?.id == profile.id, { onProfile(group.id, profile) })
                                }
                            }
                            Text(
                                chosen?.help ?: "As sessões com este grupo usam as suas configurações.",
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
            NextMainButton("Novo grupo", { creating = true }, Modifier.fillMaxWidth())
        }
    }

    if (creating) {
        GroupNameDialog(
            title = "Novo grupo",
            initial = "",
            confirmLabel = "Criar",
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
            title = "Renomear grupo",
            initial = group.name,
            confirmLabel = "Salvar",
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
            title = { Text("Excluir “${group.name}”?") },
            text = { Text("Os aparelhos continuam pareados, só saem do grupo.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (filter == group.id) filter = null
                    onDeleteGroup?.invoke(group.id)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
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
                Icon(painterResource(R.drawable.ic_phone), null, Modifier.padding(10.dp).size(22.dp))
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape)
                    .background(
                        if (device.online) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline,
                    )
                    .semantics { contentDescription = if (device.online) "Online" else "Offline" },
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
                Text(current?.name ?: "Sem grupo", maxLines = 1)
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_down), "Mudar grupo de ${device.name}", Modifier.size(18.dp))
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Sem grupo") },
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
                    label = { Text("Nome do grupo") },
                    placeholder = { Text("Casa, Trabalho…") },
                    singleLine = true,
                    isError = duplicate,
                    supportingText = if (duplicate) {
                        { Text("Já existe um grupo com esse nome.") }
                    } else null,
                )
                NextChipRow {
                    listOf("Casa", "Trabalho", "Família", "Viagem").forEach { suggestion ->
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------------------------------------------------------------------------
// 9 / 42 / 54 — Automação: regras por Wi-Fi, tarefas agendadas e alarme remoto
// ---------------------------------------------------------------------------

enum class NextTrigger(private val labelId: Int, private val valueLabelId: Int, val valueHint: String) {
    WIFI_CONNECTED(RES("Ao entrar no Wi-Fi"), RES("Nome da rede (SSID)"), "Wifi_5G"),
    WIFI_LEFT(RES("Ao sair do Wi-Fi"), RES("Nome da rede (SSID)"), "Wifi_5G"),
    TIME(RES("Em um horário"), RES("Horário (HH:MM)"), "22:30"),
    BATTERY_LOW(RES("Bateria abaixo de"), RES("Porcentagem"), "20"),
    CHARGING(RES("Ao ligar no carregador"), RES(""), "");

    val label: String get() = tr(labelId)
    val valueLabel: String get() = if (valueLabelId == 0) "" else tr(valueLabelId)
}

enum class NextAction(private val labelId: Int) {
    CONNECT(RES("Conectar")),
    DISCONNECT(RES("Encerrar a sessão")),
    MUTE(RES("Silenciar")),
    UNMUTE(RES("Tirar do silencioso")),
    LOCK(RES("Bloquear a tela")),
    WAKE(RES("Vibrar")),
    START_BACKUP(RES("Começar o backup de fotos")),
    ALARM(RES("Tocar alarme"));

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

private val NEXT_DAY_LABELS get() = listOf("Seg", "Ter", "Qua", "Qui", "Sex", "Sáb", "Dom")

private fun nextDaysLabel(days: Set<Int>): String = when {
    days.isEmpty() -> "uma vez só"
    days.size == 7 -> "todos os dias"
    days == setOf(1, 2, 3, 4, 5) -> "dias úteis"
    days == setOf(6, 7) -> "fins de semana"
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
    NextPage("Automação", "Regras, tarefas e alarme no outro aparelho", onBack) {
        NextSegmented(listOf("Regras", "Tarefas", "Alarme remoto"), tab) { tab = it }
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
            NextEmpty("Nenhuma regra ainda. Ex.: ao entrar no Wi-Fi de casa, conectar no tablet.")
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
                                            append(" → ${rule.action.label.lowercase()} em ${rule.deviceName}")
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
                                }) { Text("Editar") }
                                TextButton(onClick = { deleting = rule }) { Text("Excluir") }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle(if (editingId == null) "Nova regra" else "Editar regra")
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        name, { name = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text("Nome da regra") },
                        placeholder = { Text("Cheguei em casa") },
                        singleLine = true,
                    )
                    Text("Quando", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            "O Android só conta o nome da rede com a permissão de localização. Vale enquanto o Synand estiver aberto ou em sessão."
                        NextTrigger.BATTERY_LOW, NextTrigger.CHARGING -> "Vale enquanto o Synand estiver aberto ou em sessão."
                        NextTrigger.TIME -> null
                    }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text("Então", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextAction.entries.forEach { option ->
                            NextChip(option.label, action == option, { action = option })
                        }
                    }
                    if (deviceNames.isNotEmpty()) {
                        NextDropdown("Aparelho", device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
                    } else {
                        Text(
                            "Pareie um aparelho para criar regras para ele.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextMainButton(
                            if (editingId == null) "Salvar regra" else "Salvar mudanças",
                            {
                                val value = triggerValue.trim()
                                error = when {
                                    name.isBlank() -> "Dê um nome para a regra."
                                    deviceNames.isEmpty() -> "Nenhum aparelho pareado."
                                    trigger == NextTrigger.BATTERY_LOW &&
                                        ((value.toIntOrNull() ?: 0) !in 1..99) -> "Porcentagem entre 1 e 99."
                                    trigger == NextTrigger.TIME && run {
                                        val parts = value.split(":")
                                        parts.size != 2 || parseClock(parts[0], parts[1]) == null
                                    } -> "Horário no formato HH:MM, como 22:30."
                                    trigger.valueLabel.isNotEmpty() && value.isEmpty() ->
                                        "Preencha: ${trigger.valueLabel.lowercase()}."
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
                                    saved = "Regra “${name.trim()}” salva."
                                    resetForm()
                                }
                            },
                            Modifier.weight(1f),
                        )
                        if (editingId != null) {
                            OutlinedButton(onClick = { resetForm() }) { Text("Cancelar") }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { rule ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Excluir “${rule.name}”?") },
            text = { Text("A regra para de valer na hora.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (editingId == rule.id) resetForm()
                    onDeleteRule(rule.id)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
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
            NextEmpty("Nenhuma tarefa agendada. Ex.: acordar a tela do tablet às 7h nos dias úteis.")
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
                                            "${task.action.label.lowercase()} em ${task.deviceName}",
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
                                }) { Text("Editar") }
                                TextButton(onClick = { deleting = task }) { Text("Excluir") }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle(if (editingId == null) "Nova tarefa" else "Editar tarefa")
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        title, { title = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text("O que fazer") },
                        placeholder = { Text("Acordar o tablet") },
                        singleLine = true,
                    )
                    if (deviceNames.isNotEmpty()) {
                        NextDropdown("Aparelho", device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
                    }
                    NextClockFields(hourText, minuteText, { hourText = it }, { minuteText = it })
                    Text("Repete", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NEXT_DAY_LABELS.forEachIndexed { index, label ->
                            val day = index + 1
                            NextChip(label, day in days, {
                                days = if (day in days) days - day else days + day
                            })
                        }
                    }
                    Text(
                        if (days.isEmpty()) "Sem dia marcado: roda uma vez só, no próximo horário."
                        else "Repete: ${nextDaysLabel(days)}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Ação", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextAction.entries.forEach { option ->
                            NextChip(option.label, action == option, { action = option })
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NextMainButton(
                            if (editingId == null) "Agendar" else "Salvar mudanças",
                            {
                                val clock = parseClock(hourText, minuteText)
                                error = when {
                                    title.isBlank() -> "Diga o que a tarefa faz."
                                    deviceNames.isEmpty() -> "Nenhum aparelho pareado."
                                    clock == null -> "Horário inválido: hora de 0 a 23, minuto de 0 a 59."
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
                                    saved = "“${title.trim()}” às ${nextClock(clock.first, clock.second)}, ${nextDaysLabel(days)}."
                                    resetForm()
                                }
                            },
                            Modifier.weight(1f),
                        )
                        if (editingId != null) {
                            OutlinedButton(onClick = { resetForm() }) { Text("Cancelar") }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Excluir “${task.title}”?") },
            text = { Text("Ela não roda mais nos horários marcados.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    if (editingId == task.id) resetForm()
                    onDeleteTask(task.id)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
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
                    Text("Alarme no outro aparelho", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Toca lá, mesmo com a tela apagada. Quem está com ele pode desligar.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (deviceNames.isNotEmpty()) {
                NextDropdown("Aparelho", device.ifBlank { deviceNames.first() }, deviceNames, { device = it })
            } else {
                Text(
                    "Pareie um aparelho para mandar alarme para ele.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            NextClockFields(hourText, minuteText, { hourText = it }, { minuteText = it })
            NextChipRow {
                NextChip("Daqui a 5 min", false, { inMinutes(5) })
                NextChip("Daqui a 15 min", false, { inMinutes(15) })
                NextChip("Daqui a 1 h", false, { inMinutes(60) })
            }
            OutlinedTextField(
                label, { label = it.take(80) }, Modifier.fillMaxWidth(),
                label = { Text("Recado do alarme (opcional)") },
                placeholder = { Text("Hora do remédio") },
                singleLine = true,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            sent?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            NextMainButton(
                "Mandar alarme",
                {
                    val clock = parseClock(hourText, minuteText)
                    error = when {
                        deviceNames.isEmpty() -> "Nenhum aparelho pareado."
                        clock == null -> "Horário inválido: hora de 0 a 23, minuto de 0 a 59."
                        else -> null
                    }
                    if (error == null && clock != null) {
                        val target = device.ifBlank { deviceNames.first() }
                        onSendAlarm(target, clock.first, clock.second, label.trim())
                        sent = "Alarme às ${nextClock(clock.first, clock.second)} mandado para $target."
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
    PHOTO(RES("Fotos")), VIDEO(RES("Vídeos")), DOCUMENT(RES("Documentos")), OTHER(RES("Outros"));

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
    RECENT(RES("Mais recentes")), NAME(RES("Nome")), SIZE(RES("Maiores primeiro"));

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

    NextPage("Gaveta da casa", "Arquivos que ficam à mão dos seus aparelhos", onBack) {
        NextChipRow {
            owners.forEachIndexed { index, name -> NextChip(name, owner == index, { onOwner(index) }) }
        }
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(files.size.toString(), "", "Arquivos"),
                        BigNumber(formatBytes(usedBytes).substringBeforeLast(' '), " " + formatBytes(usedBytes).substringAfterLast(' '), "Usados"),
                    ),
                )
                if (local) {
                    NextBar(
                        usedBytes.toFloat() / quotaBytes,
                        if (usedBytes > quotaBytes * 0.9f) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "${formatBytes(usedBytes)} de ${formatBytes(quotaBytes)}. Seus aparelhos pareados podem ver e baixar o que está aqui.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (local) NextMainButton("Guardar um arquivo", onUpload, Modifier.fillMaxWidth())
            }
        }

        if (local && backupDevices.isNotEmpty()) ContentCard {
            Column {
                NextToggleRow(
                    title = "Backup de fotos",
                    help = "As fotos novas deste aparelho vão para a gaveta de outro, pela rede da casa, quando você abre o Synand.",
                    checked = backupOn,
                    onChange = onBackup,
                )
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                    NextDropdown("Guardar em", backupDevice ?: backupDevices.first(), backupDevices, onBackupDevice)
                    if (backupOn) {
                        FilledTonalButton(onBackupNow, enabled = !backupRunning) {
                            Text(if (backupRunning) "Mandando as fotos…" else "Fazer backup agora")
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth(),
            label = { Text("Buscar na gaveta") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    IconButton(onClick = { search = "" }) {
                        Icon(painterResource(R.drawable.ic_close), "Limpar busca")
                    }
                }
            } else null,
            singleLine = true,
        )

        NextChipRow {
            NextChip("Tudo (${files.size})", kind == null, { kind = null })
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
                NextChip(if (selecting) "Sair da seleção" else "Selecionar", selecting, {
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
                        "${selected.size} selecionado(s) · ${formatBytes(selected.sumOf { it.sizeBytes })}",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (onDeleteMany != null) {
                        TextButton(onClick = { deletingMany = true }) { Text("Excluir") }
                    }
                }
            }
        }

        if (shown.isEmpty()) {
            NextEmpty(
                when {
                    waiting -> "Pedindo a lista…"
                    files.isEmpty() -> "A gaveta está vazia."
                    search.isNotBlank() -> "Nada com “${search.trim()}” na gaveta."
                    else -> "Nada deste tipo na gaveta."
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
            title = { Text("Excluir “${file.name}”?") },
            text = { Text("O arquivo é apagado deste aparelho.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    selectedIds = selectedIds - file.id
                    onDelete(file)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
    if (deletingMany) {
        AlertDialog(
            onDismissRequest = { deletingMany = false },
            title = { Text("Excluir ${selected.size} arquivo(s)?") },
            text = { Text("Os arquivos são apagados deste aparelho.") },
            confirmButton = {
                TextButton(onClick = {
                    deletingMany = false
                    val gone = selected
                    selectedIds = emptySet()
                    selecting = false
                    onDeleteMany?.invoke(gone)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deletingMany = false }) { Text("Cancelar") } },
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
                Icon(painterResource(R.drawable.ic_down), "Baixar ${file.name}")
            }
            if (local) IconButton(onClick = { onShare(file) }) {
                Icon(painterResource(R.drawable.ic_send), "Compartilhar ${file.name}")
            }
            if (local) IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_close), "Excluir ${file.name}")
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
    LEVEL(RES("Menor carga")), DRAIN(RES("Quem gasta mais")), HEALTH(RES("Pior saúde")), NAME(RES("Nome"));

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

    NextPage("Baterias da casa", "Todos os aparelhos lado a lado", onBack) {
        if (devices.isEmpty()) {
            NextEmpty("Nenhum aparelho informou a bateria ainda.")
        } else {
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    BigNumbers(
                        listOf(
                            BigNumber(
                                (devices.sumOf { it.level } / devices.size).toString(), "%", "Média da casa",
                            ),
                            BigNumber(
                                devices.minOf { it.level }.toString(), "%",
                                "Menor carga (${devices.minBy { it.level }.name})",
                                alert = low.isNotEmpty(),
                            ),
                            BigNumber(
                                devices.count { it.charging }.toString(), "", "Carregando",
                            ),
                        ),
                    )
                    if (low.isNotEmpty()) {
                        Text(
                            "Perto de acabar: ${low.joinToString(", ") { "${it.name} (${it.level}%)" }}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    NextMainButton("Atualizar agora", onRefresh, Modifier.fillMaxWidth())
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
            add(if (device.charging) "carregando" else "na bateria")
            device.estimatedHoursLeft?.let {
                add(if (device.charging) "cheia em ${"%.1f".format(it)} h" else "dura umas ${"%.1f".format(it)} h")
            }
            device.drainPerHourPercent?.let { add("gasta ${"%.1f".format(it)}% por hora") }
            device.healthPercent?.let { add("saúde $it%") }
            device.cycles?.let { add("$it ciclos") }
            device.temperatureC?.let { add("${"%.0f".format(it)} °C") }
        }
        Text(
            facts.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        if ((device.healthPercent ?: 100) < 80) {
            Text(
                "Bateria cansada: abaixo de 80% de saúde, vale pensar em trocar.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
        if ((device.temperatureC ?: 0f) >= 42f) {
            Text(
                "Esquentando (${"%.0f".format(device.temperatureC)} °C): tire da capa e do sol.",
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
    NextPage("Velocidade", "Entre este aparelho e $peerName, pelo Wi-Fi", onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
                if (lastResult != null) {
                    BigNumbers(
                        listOf(
                            BigNumber("%.0f".format(lastResult.mbps), " Mb/s", "Ida e volta"),
                            BigNumber(lastResult.pingMs.toString(), " ms", "Atraso", alert = lastResult.pingMs > 100),
                        ),
                    )
                    Text(
                        when {
                            lastResult.mbps >= 100 && lastResult.pingMs <= 30 ->
                                "Folga de sobra: tela nítida e toque sem atraso."
                            lastResult.mbps >= 25 && lastResult.pingMs <= 80 ->
                                "Bom para controlar com imagem equilibrada."
                            lastResult.mbps >= 8 ->
                                "Dá para controlar, mas a imagem vai ficar leve. Aproxime-se do roteador."
                            else ->
                                "Fraco: prefira o modo só comandos ou ligue pelo cabo."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                } else {
                    Text(
                        "Ainda não medimos. O teste leva alguns segundos e não sai da sua rede.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (running) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        "Mandando dados e esperando a volta…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancelar teste")
                    }
                } else {
                    NextMainButton(
                        if (lastResult == null) "Medir agora" else "Medir de novo",
                        onStart,
                        Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (history.isNotEmpty()) {
            Column {
                NextSectionTitle("Testes anteriores")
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
                                        "${"%.0f".format(result.mbps)} Mb/s",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        "${result.peerName}, ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result.atMs))}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    "${result.pingMs} ms",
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

    NextPage("Atraso da conexão", "Tempo de ida e volta até o outro aparelho", onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                BigNumbers(
                    listOf(
                        BigNumber(
                            currentPingMs?.toString() ?: "—", " ms", "Agora",
                            alert = (currentPingMs ?: 0) > budgetMs,
                        ),
                        BigNumber(average?.let { "%.0f".format(it) } ?: "—", " ms", "Média"),
                        BigNumber(
                            p95?.toString() ?: "—", " ms", "Quase sempre abaixo de",
                            alert = (p95 ?: 0) > budgetMs,
                        ),
                    ),
                )
                if (shown.isEmpty()) {
                    Text(
                        "Sem medidas ainda. Meça agora ou abra uma sessão.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LatencyChart(shown, budgetMs)
                    Text(
                        "Linha tracejada: orçamento de $budgetMs ms. " +
                            if (overBudget == 0) "Nenhuma amostra passou dele."
                            else "$overBudget de ${shown.size} amostras passaram dele.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (overBudget == 0) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        when {
                            (p95 ?: Int.MAX_VALUE) <= 50 -> "Resposta de cabo: toque e imagem juntos."
                            (p95 ?: Int.MAX_VALUE) <= budgetMs -> "Dentro do orçamento: dá para jogar e desenhar."
                            (p95 ?: Int.MAX_VALUE) <= 200 -> "Atraso perceptível: baixe a qualidade da imagem."
                            else -> "Atraso alto: aproxime-se do roteador ou use o modo só comandos."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                NextMainButton(
                    if (measuring) "Medindo…" else "Medir agora",
                    onMeasure,
                    Modifier.fillMaxWidth(),
                    enabled = !measuring,
                )
            }
        }

        NextChipRow {
            NextChip("Últimas 20", window == 20, { window = 20 })
            NextChip("Últimas 60", window == 60, { window = 60 })
            NextChip("Tudo (${samples.size})", window == 0, { window = 0 })
        }

        if (shown.isNotEmpty()) {
            Column {
                NextSectionTitle("Últimas amostras")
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
                                    Text("${"%.0f".format(it)} fps", style = MaterialTheme.typography.bodyMedium)
                                }
                                sample.jitterMs?.let {
                                    Text("±$it ms", style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    "${sample.pingMs} ms",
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
        contentDescription = "Gráfico de atraso com ${samples.size} amostras, orçamento de $budgetMs milissegundos"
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
    NextPage("Prender em um app", "Um app só em $deviceName", onBack) {
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    "Usa a fixação de tela do Android: alguém confirma na tela de lá, com o Synand aberto. " +
                        "Para sair sozinha, a pessoa segura Voltar e Recentes, ou desliza e segura para cima. " +
                        "Nas configurações de segurança do Android dá para exigir o bloqueio de tela nessa saída.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (activePackage != null) {
                    val active = apps?.firstOrNull { it.packageName == activePackage }?.label ?: activePackage
                    NextMainButton("Soltar $active", onStop, Modifier.fillMaxWidth())
                }
            }
        }
        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth(),
            label = { Text("Buscar app de $deviceName") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            singleLine = true,
        )
        if (shown.isEmpty()) {
            NextEmpty(if (apps == null) "Pedindo a lista de apps…" else "Nenhum app para mostrar.")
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
                            if (app.packageName == activePackage) Icon(painterResource(R.drawable.ic_lock), "Preso", tint = MaterialTheme.colorScheme.primary)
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
    NextPage("Modo leitura", "O texto da tela do outro aparelho, do seu jeito", onBack) {
        val (paper, ink) = current.colors()
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.extraLargeIncreased, paper, ink) {
            val style = MaterialTheme.typography.bodyLarge
            Text(
                "A casa acordou cedo naquele dia. O cheiro de café atravessou o corredor, " +
                    "e quem lia na varanda nem percebeu o tempo passar.",
                Modifier.padding(24.dp),
                style = style.copy(fontSize = style.fontSize * current.fontScale, lineHeight = current.lineSpacing.em),
            )
        }
        ContentCard { ReadingControls(current, Modifier.padding(20.dp), onChange) }
        Text(
            "Na sessão, abra Mais e toque em Modo leitura. O Synand lê o texto da imagem neste aparelho, " +
                "então vale para qualquer app. Letras muito pequenas ou enfeitadas podem sair erradas.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ReadingControls(settings: NextReadingSettings, modifier: Modifier = Modifier, onChange: (NextReadingSettings) -> Unit) {
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        ReadingSlider("Tamanho da letra", "${(settings.fontScale * 100).toInt()}%", settings.fontScale, 1f..2.6f) { onChange(settings.copy(fontScale = it)) }
        ReadingSlider("Espaço entre linhas", "%.1f×".format(settings.lineSpacing), settings.lineSpacing, 1.2f..2.2f) { onChange(settings.copy(lineSpacing = it)) }
        if (!settings.highContrast) {
            ReadingSlider("Tom quente", "${(settings.warmFilter * 100).toInt()}%", settings.warmFilter, 0f..1f) { onChange(settings.copy(warmFilter = it)) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Contraste alto", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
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

    NextPage("Comandos de voz", "Fale e o Synand faz", onBack) {
        ContentCard {
            Column(
                Modifier.padding(20.dp),
                Arrangement.spacedBy(14.dp),
                Alignment.CenterHorizontally,
            ) {
                Surface(
                    Modifier.size(88.dp).clickable(role = Role.Button) { onToggleListening(!listening) }
                        .semantics { contentDescription = if (listening) "Parar de ouvir" else "Começar a ouvir" },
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
                    if (listening) "Ouvindo… toque para parar" else "Toque e fale um comando",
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
                    "Também vale sem criar nada: abrir YouTube, aumentar o volume, bloquear a tela, voltar. " +
                        "Quem entende a fala é o reconhecedor do Android, que pode usar a internet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Column {
            NextSectionTitle("Seus comandos")
            if (commands.isEmpty()) {
                NextEmpty("Nenhum comando ainda. Crie o primeiro abaixo, como “boa noite” para silenciar.")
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
                                    ) { Text("Testar agora") }
                                    TextButton(onClick = {
                                        phrase = command.phrase
                                        action = command.action
                                        argument = command.argument
                                        saved = null
                                        error = null
                                    }) { Text("Editar") }
                                    TextButton(onClick = { deleting = command }) { Text("Excluir") }
                                }
                            }
                        }
                    }
                }
            }
        }

        Column {
            NextSectionTitle("Novo comando")
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        phrase, { phrase = it.take(60) }, Modifier.fillMaxWidth(),
                        label = { Text("Frase que você vai falar") },
                        placeholder = { Text("boa noite") },
                        singleLine = true,
                    )
                    NextDropdown("O que acontece", action.label.orEmpty(), actions.map { it.label.orEmpty() }, { chosen -> action = actions.first { it.label == chosen } })
                    if (action == VoiceAction.OPEN_APP) {
                        OutlinedTextField(argument, { argument = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Nome do app") }, singleLine = true)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    saved?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                    NextMainButton(
                        "Salvar comando",
                        {
                            val clean = phrase.trim()
                            error = when {
                                clean.length < 2 -> "A frase precisa de pelo menos 2 letras."
                                action == VoiceAction.OPEN_APP && argument.isBlank() -> "Diga qual app abrir."
                                else -> null
                            }
                            if (error == null) {
                                onSaveCommand(NextVoiceCommand(clean, action, argument = if (action == VoiceAction.OPEN_APP) argument.trim() else ""))
                                saved = "Pronto: agora é só falar “$clean”."
                                phrase = ""
                            }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Salvar com uma frase que já existe troca a ação dela.",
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
            title = { Text("Excluir “${command.phrase}”?") },
            text = { Text("Falar essa frase não faz mais nada.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDeleteCommand(command.phrase)
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}
