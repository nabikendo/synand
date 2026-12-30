package io.github.nabikendo.synand.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

/** As abas do app. */
enum class Tab(@param:DrawableRes val icon: Int, @param:StringRes val label: Int) {
    DEVICES(R.drawable.ic_home, R.string.connections),
    TOOLS(R.drawable.ic_apps, R.string.tab_tools),
    HISTORY(R.drawable.ic_chart, R.string.tab_history),
    PROFILE(R.drawable.ic_person, R.string.profile),
}

/** Um jeito de parear, no menu do botão +. */
class PairOption(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val onClick: () -> Unit)

/** Onde fica a navegação, pelo espaço da janela e não pelo tipo de aparelho: embaixo, no topo ou na lateral. */
enum class NavPlacement { NONE, BOTTOM, TOP, SIDE }

/** Para as telas deixarem espaço para a barra que flutua sobre elas. */
val LocalNavPlacement = staticCompositionLocalOf { NavPlacement.NONE }

/** Quanto a barra ocupa além das barras do sistema, com a folga. */
val BottomNavSpace = 96.dp
val TopNavSpace = 60.dp

val SidebarWidth = 280.dp

private val BottomBarHeight = 64.dp
private val TopBarHeight = 52.dp

/** O conteúdo some aos poucos ao chegar na barra de baixo, em vez de disputar com ela. */
fun Modifier.fadeUnderNavBar(color: Color, strength: () -> Float): Modifier = drawWithContent {
    drawContent()
    val height = 132.dp.toPx()
    val fade = Brush.verticalGradient(listOf(Color.Transparent, color), startY = size.height - height, endY = size.height - height / 3)
    drawRect(fade, topLeft = Offset(0f, size.height - height), alpha = strength())
}

/** Celular deitado é largo, mas baixo demais para perder altura com abas no topo. */
fun navPlacement(width: Dp, height: Dp, sidebar: Boolean): NavPlacement = when {
    width < 600.dp || height < 480.dp -> NavPlacement.BOTTOM
    canShowSidebar(width) && sidebar -> NavPlacement.SIDE
    else -> NavPlacement.TOP
}

fun canShowSidebar(width: Dp) = width >= 900.dp

/**
 * Navegação que flutua sobre a tela: as abas numa cápsula e, ao lado, o botão + com os jeitos de parear.
 * [onSidebar] troca as abas pela barra lateral, quando a janela tem largura para ela.
 */
@Composable
fun BoxScope.NavBar(top: Boolean, current: Tab, onSelect: (Tab) -> Unit, pairing: List<PairOption>, onSidebar: (() -> Unit)?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    BackHandler(open) { open = false }
    AnimatedVisibility(open, enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = stringResource(R.string.close)) { open = false },
        )
    }
    val corner = TransformOrigin(1f, if (top) 0f else 1f)
    val height = if (top) TopBarHeight else BottomBarHeight
    val liquid = rememberLiquid() && !LocalReduceAnimations.current
    val choose = { option: PairOption ->
        open = false
        option.onClick()
    }
    val menu = @Composable {
        if (liquid) LiquidPairMenu(open, top, height, pairing, choose) else AnimatedVisibility(
            open,
            enter = scaleIn(motion.defaultSpatialSpec(), 0.8f, corner) + fadeIn(motion.fastEffectsSpec()),
            exit = scaleOut(motion.fastSpatialSpec(), 0.9f, corner) + fadeOut(motion.fastEffectsSpec()),
        ) {
            PairMenu(pairing, onChoose = choose)
        }
    }
    Column(
        Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 12.dp)
            .widthIn(max = if (top) 540.dp else 440.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.End,
    ) {
        if (!top) menu()
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (onSidebar != null) SidebarToggle(R.string.sidebar_show, Modifier.size(height).barMaterial(), onSidebar)
            Tabs(current, height, inline = top, Modifier.weight(1f)) {
                open = false
                onSelect(it)
            }
            PairToggle(open, height) { open = !open }
        }
        if (top) menu()
    }
}

/** [inline]: ícone ao lado do nome, para a barra baixa do topo. */
@Composable
private fun Tabs(current: Tab, height: Dp, inline: Boolean, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val backdrop = LocalBackdrop.current
    val droplet = rememberDroplet()
    // Com o dedo segurando a barra, a cor passa para a aba debaixo da gota.
    val lit = if (droplet.over >= 0) Tab.entries[droplet.over] else current
    val liquid = rememberLiquid() && !LocalReduceAnimations.current
    val haptics by LocalContext.current.graph.preferences.haptics.collectAsStateWithLifecycle()
    Box(modifier.height(height)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().dropletBar(droplet, current.ordinal, liquid, haptics) { onSelect(Tab.entries[it]) }.barMaterial().padding(5.dp),
        ) {
            val width = maxWidth / Tab.entries.size
            val position by animateDpAsState(width * current.ordinal, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "aba")
            Box(Modifier.graphicsLayer { alpha = 1f - droplet.lift }.offset(x = position).width(width).fillMaxHeight().background(colors.primary.copy(alpha = 0.16f), CircleShape))
            Row(Modifier.fillMaxSize().selectableGroup()) {
                Tab.entries.forEach { tab ->
                    val selected = tab == current
                    val color by animateColorAsState(
                        if (tab == lit) colors.primary else colors.onSurface, MaterialTheme.motionScheme.fastEffectsSpec(), label = "cor",
                    )
                    val type = MaterialTheme.typography
                    val content = @Composable {
                        Icon(painterResource(tab.icon), null, Modifier.size(22.dp), tint = color)
                        Text(
                            stringResource(tab.label), color = color,
                            style = when {
                                inline && selected -> type.labelLargeEmphasized
                                inline -> type.labelLarge
                                selected -> type.labelMediumEmphasized
                                else -> type.labelMedium
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val area = Modifier.width(width).fillMaxHeight().dropletSlot(droplet, tab.ordinal).clip(CircleShape)
                        .selectable(selected, role = Role.Tab) { onSelect(tab) }.padding(horizontal = 6.dp)
                    if (inline) {
                        Row(area, Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { content() }
                    } else {
                        Column(area, Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { content() }
                    }
                }
            }
        }
        if (liquid && backdrop != null) DropletLens(droplet, backdrop.page(), colors.isLight)
    }
}

@Composable
private fun PairToggle(open: Boolean, size: Dp, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (open) 45f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "giro")
    val state = stringResource(if (open) R.string.menu_open else R.string.menu_closed)
    FilledIconButton(
        onClick,
        Modifier.floating().size(size).semantics { stateDescription = state },
        shape = CircleShape,
    ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.pair), Modifier.size(28.dp).graphicsLayer { rotationZ = turn }) }
}

@Composable
private fun SidebarToggle(@StringRes label: Int, modifier: Modifier, onClick: () -> Unit) {
    IconButton(onClick, modifier) { Icon(painterResource(R.drawable.ic_sidebar), stringResource(label)) }
}

/**
 * A mesma navegação em telas largas, com tudo à vista: abas, Configurações e os jeitos de parear.
 * [current] nulo com [inSettings] falso é uma tela aberta por cima, como a do código.
 */
@Composable
fun Sidebar(current: Tab?, inSettings: Boolean, onSelect: (Tab) -> Unit, onSettings: () -> Unit, pairing: List<PairOption>, onHide: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxHeight().width(SidebarWidth)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceBright,
        contentColor = colors.onSurface,
        shadowElevation = 3.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleLargeEmphasized)
                SidebarToggle(R.string.sidebar_hide, Modifier, onHide)
            }
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(2.dp)) {
                Tab.entries.forEach { tab -> SidebarRow(tab.icon, tab.label, tab == current) { onSelect(tab) } }
                SidebarRow(R.drawable.ic_settings, R.string.settings, inSettings, onSettings)
            }
            SectionTitle(R.string.pair_section, Modifier.padding(top = 12.dp))
            pairing.forEach { option -> SidebarRow(option.icon, option.label, selected = null, option.onClick) }
        }
    }
}

/** [selected] nulo é ação, não lugar: não fica marcada. */
@Composable
private fun SidebarRow(@DrawableRes icon: Int, @StringRes label: Int, selected: Boolean?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        colors.primary.copy(alpha = if (selected == true) 0.16f else 0f), MaterialTheme.motionScheme.fastEffectsSpec(), label = "seleção",
    )
    val shape = MaterialTheme.shapes.large
    val touch = if (selected == null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, role = Role.Tab, onClick = onClick)
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(fill).then(touch).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = colors.primary)
        Text(
            stringResource(label), color = if (selected == true) colors.primary else colors.onSurface,
            style = if (selected == true) MaterialTheme.typography.bodyLargeEmphasized else MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun PairMenu(options: List<PairOption>, plain: Boolean = false, onChoose: (PairOption) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // [plain]: sem fundo próprio, porque o vidro por trás já é o fundo.
    Surface(
        Modifier.width(260.dp), shape = MaterialTheme.shapes.extraLarge,
        color = if (plain) Color.Transparent else colors.surfaceBright, contentColor = colors.onSurface,
        shadowElevation = if (plain) 0.dp else 8.dp,
    ) {
        Column(Modifier.padding(8.dp)) {
            options.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .clickable(role = Role.Button) { onChoose(option) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    Arrangement.spacedBy(16.dp),
                    Alignment.CenterVertically,
                ) {
                    Icon(painterResource(option.icon), null, tint = colors.primary)
                    Text(stringResource(option.label), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/**
 * O menu do + no estilo Vidro: sai do botão como uma gota, os dois presos por um pescoço, e se solta ao abrir.
 * [size] é o tamanho do botão, que fica 12 dp abaixo do menu ou, com a barra no [top], acima.
 */
@Composable
private fun LiquidPairMenu(open: Boolean, top: Boolean, size: Dp, options: List<PairOption>, onChoose: (PairOption) -> Unit) {
    val backdrop = LocalBackdrop.current ?: return
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    // Atrás do botão, que é desenhado antes quando a barra fica no topo.
    AnimatedVisibility(open, Modifier.zIndex(-1f), enter = EnterTransition.None, exit = ExitTransition.None) {
        val grown by transition.animateFloat({ motion.defaultSpatialSpec() }, label = "gota") { if (it == EnterExitState.Visible) 1f else 0f }
        val fill = colors.surfaceBright.copy(alpha = 0.9f)
        Box(
            Modifier.liquidBodies(
                backdrop.page(), colors.isLight, blur = 22.dp, shade = 0.22f,
                reach = { (110.dp * (1f - grown)).coerceIn(0.dp, 44.dp) },
            ) {
                val p = grown.coerceIn(0f, 1f)
                val button = size.toPx()
                val gap = 12.dp.toPx()
                val y = if (top) -gap - button else this.size.height + gap
                val from = Rect(Offset(this.size.width - button, y), Size(button, button))
                val menu = lerp(from, this.size.toRect(), p)
                val body = GlassBody(menu, lerp(button / 2, 28.dp.toPx(), p), lerp(colors.primary, fill, (p * 2.5f).coerceAtMost(1f)))
                // Um tiquinho menor que o botão, para não sobrar um fio em volta dele.
                if (p >= 0.985f) listOf(body) else listOf(body, GlassBody(from.deflate(1.dp.toPx()), button / 2, colors.primary))
            },
        ) {
            Box(Modifier.graphicsLayer { alpha = ((grown - 0.8f) * 5f).coerceIn(0f, 1f) }) { PairMenu(options, plain = true, onChoose) }
        }
    }
}

/** Vidro no estilo Vidro; no Expressivo, uma superfície opaca que flutua. */
@Composable
private fun Modifier.barMaterial(): Modifier =
    if (LocalStyle.current == AppStyle.GLASS) glass() else floating().background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)

private fun Modifier.floating(): Modifier =
    dropShadow(CircleShape, Shadow(14.dp, Color.Black, offset = DpOffset(0.dp, 4.dp), alpha = 0.18f))
