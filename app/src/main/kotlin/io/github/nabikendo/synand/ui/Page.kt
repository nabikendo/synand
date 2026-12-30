package io.github.nabikendo.synand.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R

/** Moldura de todas as telas do app: título que encolhe ao rolar, conteúdo e barra flutuante embaixo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    maxWidth: Dp = 600.dp,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val glass = LocalStyle.current == AppStyle.GLASS
    val nav = LocalNavPlacement.current
    val colors = MaterialTheme.colorScheme
    val backdrop = if (glass) rememberBackdrop() else null
    // Em telas largas, título e conteúdo recuam juntos e continuam alinhados.
    val sidebar = if (nav == NavPlacement.SIDE) SidebarWidth else 0.dp
    val side = ((LocalWindowInfo.current.containerDpSize.width - sidebar - maxWidth) / 2).coerceAtLeast(0.dp)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        val liquid = rememberLiquid()
        Scaffold(
            Modifier.nestedScroll(scroll.nestedScrollConnection),
            containerColor = colors.surfaceContainer,
            floatingActionButtonPosition = FabPosition.Center,
            floatingActionButton = { bottomBar?.invoke() },
            snackbarHost = {
                if (snackbar != null) SnackbarHost(snackbar, Modifier.padding(bottom = if (nav == NavPlacement.BOTTOM) BottomNavSpace - 12.dp else 0.dp))
            },
            topBar = {
                LargeFlexibleTopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold) },
                    // No vidro não há faixa de cor: o conteúdo some aos poucos debaixo dos botões.
                    modifier = if (backdrop == null) Modifier else if (liquid) {
                        // O conteúdo perde o foco aos poucos debaixo dos botões.
                        Modifier.progressiveBlur(backdrop.page(), enabled = true) { scroll.state.overlappedFraction }
                    } else Modifier.drawBehind {
                        val fade = Brush.verticalGradient(0.6f to colors.surfaceContainer, 1f to Color.Transparent)
                        drawRect(fade, alpha = scroll.state.overlappedFraction.coerceIn(0f, 1f))
                    },
                    subtitle = subtitle?.let { { Text(it) } },
                    navigationIcon = { if (onBack != null) BarButton(R.drawable.ic_back, R.string.back, onBack) },
                    actions = { action() },
                    windowInsets = TopAppBarDefaults.windowInsets.add(WindowInsets(left = side, top = if (nav == NavPlacement.TOP) TopNavSpace else 0.dp, right = side)),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (glass) Color.Transparent else colors.surfaceContainer,
                        scrolledContainerColor = if (glass) Color.Transparent else colors.surfaceContainer,
                    ),
                    scrollBehavior = scroll,
                )
            },
        ) { insets ->
            val direction = LocalLayoutDirection.current
            val padding = PaddingValues(
                start = insets.calculateStartPadding(direction) + side + 16.dp,
                top = insets.calculateTopPadding() + 8.dp,
                end = insets.calculateEndPadding(direction) + side + 16.dp,
                // Espaço para o fim da lista não ficar preso atrás da barra flutuante.
                bottom = insets.calculateBottomPadding() + when {
                    nav == NavPlacement.BOTTOM -> BottomNavSpace
                    bottomBar != null -> 104.dp
                    else -> 24.dp
                },
            )
            Box(
                Modifier.fillMaxSize().then(
                    // Fundo liso: o vidro das barras já tem o conteúdo para mostrar.
                    if (backdrop == null) Modifier else Modifier.behindGlass(backdrop).background(colors.surfaceContainer),
                ),
            ) { content(padding) }
        }
    }
}

/** Botão redondo do topo. */
@Composable
fun BarButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    val image = @Composable { Icon(painterResource(icon), stringResource(label)) }
    val margin = Modifier.padding(horizontal = 8.dp)
    if (LocalStyle.current == AppStyle.EXPRESSIVE) {
        FilledTonalIconButton(onClick, IconButtonDefaults.shapes(), margin) { image() }
        return
    }
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "toque")
    IconButton(
        onClick,
        margin.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.glass(shadow = 6.dp), // Mais que isso seria cortado pelo limite da barra do topo.
        interactionSource = touches,
    ) { image() }
}

/** Barra flutuante do rodapé, ao alcance do polegar. */
@Composable
fun ActionBar(content: @Composable RowScope.() -> Unit) {
    val glass = LocalStyle.current == AppStyle.GLASS
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = Modifier.padding(horizontal = 16.dp).then(if (glass) Modifier.glass() else Modifier),
        colors = if (glass) {
            FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = Color.Transparent)
        } else {
            FloatingToolbarDefaults.vibrantFloatingToolbarColors()
        },
        content = content,
    )
}

/** Cartão do conteúdo, opaco nos dois estilos: o vidro fica reservado aos controles. */
@Composable
fun ContentCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        color = colors.card(),
        contentColor = colors.onSurface,
    ) { Column(content = content) }
}

@Composable
fun SectionTitle(@StringRes text: Int, modifier: Modifier = Modifier) {
    Text(
        stringResource(text),
        modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleSmallEmphasized,
    )
}

/** Botão da ação principal de um cartão ou tela. */
@Composable
fun MainButton(
    @StringRes label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    enabled: Boolean = true,
) {
    val height = ButtonDefaults.MediumContainerHeight
    val touches = remember { MutableInteractionSource() }
    Button(
        onClick,
        ButtonDefaults.shapesFor(height),
        modifier.heightIn(min = height),
        enabled = enabled,
        colors = colors,
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        interactionSource = touches,
    ) { LivelyLabel(label, touches, MaterialTheme.typography.titleMediumEmphasized, wrap = true) }
}
