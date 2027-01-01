package io.github.nabikendo.synand.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.applyHighRefresh
import io.github.nabikendo.synand.applyScreenPrivacy
import io.github.nabikendo.synand.eventFeedback
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.next.NextPrefs
import io.github.nabikendo.synand.openLink
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.next.HubPage
import io.github.nabikendo.synand.next.NextHubScreen
import io.github.nabikendo.synand.next.ToolsScreen
import kotlinx.coroutines.launch
import synand.core.PairingCode
import synand.core.shouldShowWhatsNew

private enum class Screen(val tab: Tab? = null) {
    HOME(Tab.DEVICES), TOOLS(Tab.TOOLS), HISTORY(Tab.HISTORY), PROFILE(Tab.PROFILE), SHOW_CODE, SCAN, GUEST, SETTINGS, NEWS, WEB, LOOK, NEXT, PRIVACY, ABOUT, PERMISSIONS, SEARCH, GLASS_PILOT
}

/** O que um atalho do ícone ou um link de pareamento pede ao abrir o app. */
object MainRequests {
    val screen = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pairLink = kotlinx.coroutines.flow.MutableStateFlow<PairingCode?>(null)

    fun from(intent: Intent?) {
        if (intent == null) return
        intent.getStringExtra("synand_screen")?.let { screen.value = it }
        val data = intent.data?.toString() ?: return
        PairingCode.parse(data)?.let { pairLink.value = it }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MainRequests.from(intent)
        enableEdgeToEdge()
        setContent {
            SynandTheme {
                val light = MaterialTheme.colorScheme.isLight
                // O tema pode vir do horário, e não do Android: os ícones do sistema acompanham o que está na tela.
                LaunchedEffect(light) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                AppScreens()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        MainRequests.from(intent)
    }

    override fun onResume() {
        super.onResume()
        // Tela rápida e privacidade na tela valem também ao voltar dos ajustes do Android.
        applyHighRefresh(this)
        applyScreenPrivacy(window, graph.preferences.screenPrivacy.value)
    }

    override fun onStart() {
        super.onStart()
        // Segunda tela/quiosque precisam da Activity viva; tarefas e regras andam sozinhas.
        graph.nextHost.attachActivity(this)
        io.github.nabikendo.synand.next.NextScheduler.arm(this)
        io.github.nabikendo.synand.next.NextScheduler.watchRules(this)
        lifecycleScope.launch { io.github.nabikendo.synand.next.NextBackup.runIfDue(applicationContext) }
        graph.discovery.startSearch()
        graph.home.start()
        graph.cable.refresh()
        graph.updater.check()
    }

    override fun onStop() {
        graph.nextHost.attachActivity(null)
        graph.discovery.stopSearch()
        graph.home.stop()
        super.onStop()
    }
}

/** Todas as telas, com a navegação no lugar que couber na janela. */
@Composable
fun AppScreens() {
    val graph = LocalContext.current.graph
    val resources = LocalResources.current
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    val onboardingContext = LocalContext.current
    var onboarding by rememberSaveable {
        mutableStateOf(
            // Quem atualizou e já tem aparelhos não precisa da apresentação.
            graph.peers.all.value.isEmpty() &&
                !io.github.nabikendo.synand.next.NextPrefs.getBoolean(onboardingContext, "onboarding_done", false),
        )
    }
    val snackbar = remember { SnackbarHostState() }
    // O recurso aberto e o aparelho escolhido na aba Recursos.
    var tool by rememberSaveable { mutableStateOf(HubPage.DIAGNOSTICS) }
    var chosen by rememberSaveable { mutableStateOf("") }
    // Cada tela aberta por cima volta para onde estava; as abas voltam para a primeira.
    var origin by rememberSaveable { mutableStateOf(Screen.HOME) }
    val open = { target: Screen ->
        // Pela barra lateral dá para ir de uma dessas telas a outra: a volta continua sendo a aba.
        if (screen.tab != null) origin = screen
        screen = target
    }
    val goBack = {
        screen = when {
            screen == Screen.PRIVACY || screen == Screen.ABOUT || screen == Screen.PERMISSIONS || screen == Screen.GLASS_PILOT -> Screen.SETTINGS
            screen.tab == null -> origin
            else -> Screen.HOME
        }
    }
    if (onboarding) {
        io.github.nabikendo.synand.next.NextOnboarding({ open(Screen.SHOW_CODE) }, { open(Screen.SCAN) }) { onboarding = false }
        return
    }
    val requested by MainRequests.screen.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        when (requested) {
            "show_code" -> open(Screen.SHOW_CODE)
            "scan" -> open(Screen.SCAN)
            "settings" -> open(Screen.SETTINGS)
            "search" -> open(Screen.SEARCH)
            "diagnostics" -> {
                tool = HubPage.DIAGNOSTICS
                open(Screen.NEXT)
            }
        }
        if (requested != null) MainRequests.screen.value = null
    }
    // Novidades ao atualizar: só para quem já usava o app e mudou de versão.
    var whatsNew by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val current = graph.updater.installedVersion
        val lastSeen = NextPrefs.getString(onboardingContext, "last_seen_version", "")
        if (shouldShowWhatsNew(lastSeen.ifEmpty { null }, current)) whatsNew = true
        NextPrefs.putString(onboardingContext, "last_seen_version", current)
    }
    // Com a trava de biometria fechada, nenhum aviso aparece por cima dela.
    val locked by graph.lock.locked.collectAsStateWithLifecycle()
    if (whatsNew && !locked) {
        val version = graph.updater.installedVersion
        AlertDialog(
            onDismissRequest = { whatsNew = false },
            title = { Text(tr(R.string.whats_new_updated, version)) },
            text = { Text(tr(R.string.whats_new_body)) },
            confirmButton = {
                TextButton({
                    whatsNew = false
                    openLink(onboardingContext, "https://github.com/nabikendo/synand/releases/tag/v$version")
                }) { Text(tr(R.string.whats_new_see)) }
            },
            dismissButton = {
                TextButton({ whatsNew = false }) { Text(tr(R.string.update_later)) }
            },
        )
    }
    // Link de pareamento compartilhado: confiar é decisão de quem recebe, nunca automática.
    val pairCode by MainRequests.pairLink.collectAsStateWithLifecycle()
    val pairScope = androidx.compose.runtime.rememberCoroutineScope()
    pairCode?.takeIf { !locked }?.let { code ->
        AlertDialog(
            onDismissRequest = { MainRequests.pairLink.value = null },
            title = { Text(tr(R.string.pair_link_title, code.name)) },
            text = { Text(tr(if (code.guest) R.string.pair_link_guest_body else R.string.pair_link_body)) },
            confirmButton = {
                TextButton({
                    MainRequests.pairLink.value = null
                    pairScope.launch {
                        val problem = pair(graph, code)
                        if (problem != null) graph.inbox.events.tryEmit(tr(problem))
                    }
                }) { Text(tr(if (code.guest) R.string.pair_link_open else R.string.pair_link_confirm)) }
            },
            dismissButton = {
                TextButton({ MainRequests.pairLink.value = null }) { Text(tr(R.string.cancel)) }
            },
        )
    }
    LaunchedEffect(Unit) {
        graph.justPaired.collect { peer ->
            screen = Screen.HOME
            eventFeedback(onboardingContext)
            snackbar.showSnackbar(resources.getString(R.string.paired_with, peer.displayName))
        }
    }
    LaunchedEffect(Unit) {
        graph.inbox.events.collect { message -> snackbar.showSnackbar(message) }
    }
    LockGate {
        BackHandler(enabled = screen != Screen.HOME, onBack = goBack)
        val motion = MaterialTheme.motionScheme
        val glass = LocalStyle.current == AppStyle.GLASS
        val backdrop = if (glass) rememberBackdrop() else null
        val saved = rememberSaveableStateHolder()
        val sidebar by graph.preferences.sidebar.collectAsStateWithLifecycle()
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
            val placement = navPlacement(maxWidth, maxHeight, sidebar)
            val showSidebar = if (canShowSidebar(maxWidth)) ({ graph.preferences.setSidebar(true) }) else null
            val select = { chosen: Tab -> screen = Screen.entries.first { it.tab == chosen } }
            val pairing = listOf(
                PairOption(R.drawable.ic_qr, R.string.show_code) { open(Screen.SHOW_CODE) },
                PairOption(R.drawable.ic_scan, R.string.scan_code) { open(Screen.SCAN) },
                PairOption(R.drawable.ic_key, R.string.guest_code) { open(Screen.GUEST) },
            )
            val reduceAnimations = LocalReduceAnimations.current
            val fade by animateFloatAsState(
                if (placement == NavPlacement.BOTTOM && screen.tab != null) 1f else 0f, motion.defaultEffectsSpec(), label = "esmaecer",
            )
            AnimatedContent(
                screen,
                Modifier.padding(start = if (placement == NavPlacement.SIDE) SidebarWidth else 0.dp)
                    .then(if (backdrop == null) Modifier else Modifier.behindGlass(backdrop).graphicsLayer())
                    .fadeUnderNavBar(MaterialTheme.colorScheme.surfaceContainer) { fade },
                transitionSpec = {
                    if (reduceAnimations) {
                        fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                    } else {
                        val side = if (targetState.ordinal < initialState.ordinal) -1 else 1
                        slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 * side } + fadeIn(motion.defaultEffectsSpec()) togetherWith
                            slideOutHorizontally(motion.fastSpatialSpec()) { -it / 4 * side } + fadeOut(motion.fastEffectsSpec())
                    }
                },
                label = "tela",
            ) { current ->
                // As abas guardam a posição da rolagem ao trocar de uma para outra.
                val space = if (current.tab != null || placement == NavPlacement.SIDE) placement else NavPlacement.NONE
                CompositionLocalProvider(LocalNavPlacement provides space) {
                    if (current.tab != null) {
                        saved.SaveableStateProvider(current) {
                            when (current) {
                                Screen.HISTORY -> HistoryScreen()
                                Screen.PROFILE -> ProfileScreen()
                                Screen.TOOLS -> ToolsScreen(
                                    chosen, { chosen = it },
                                    onOpen = {
                                        tool = it
                                        open(Screen.NEXT)
                                    },
                                    onWeb = { open(Screen.WEB) },
                                    onLook = { open(Screen.LOOK) },
                                )
                                else -> HomeScreen(
                                    snackbar,
                                    onSettings = { open(Screen.SETTINGS) },
                                    onNews = { open(Screen.NEWS) },
                                    onSearch = { open(Screen.SEARCH) },
                                )
                            }
                        }
                    } else {
                        when (current) {
                            Screen.SHOW_CODE -> ShowCodeScreen(goBack)
                            Screen.SCAN -> ScanScreen(goBack)
                            Screen.GUEST -> GuestCodeScreen(goBack)
                            Screen.NEWS -> NewsScreen { if (screen == Screen.NEWS) goBack() }
                            Screen.WEB -> WebScreen(goBack)
                            Screen.LOOK -> LookScreen(goBack)
                            Screen.NEXT -> NextHubScreen(tool, chosen, goBack)
                            Screen.PRIVACY -> io.github.nabikendo.synand.next.PrivacyScreen { screen = Screen.SETTINGS }
                            Screen.ABOUT -> AboutScreen(
                                onPrivacy = { screen = Screen.PRIVACY },
                                onPermissions = { screen = Screen.PERMISSIONS },
                                onBack = goBack,
                            )
                            Screen.PERMISSIONS -> PermissionsScreen(onBack = goBack)
                            Screen.GLASS_PILOT -> LiquidGlassPilotScreen(onBack = goBack)
                            Screen.SEARCH -> SearchScreen(
                                onDevice = { peer ->
                                    onboardingContext.startActivity(
                                        io.github.nabikendo.synand.viewer.ViewerActivity
                                            .intent(onboardingContext, peer.fingerprint),
                                    )
                                },
                                onTarget = { target ->
                                    when (target) {
                                        "show_code" -> open(Screen.SHOW_CODE)
                                        "scan" -> open(Screen.SCAN)
                                        "guest" -> open(Screen.GUEST)
                                        "about" -> open(Screen.ABOUT)
                                        "permissions" -> open(Screen.PERMISSIONS)
                                        "privacy" -> open(Screen.PRIVACY)
                                        "web" -> open(Screen.WEB)
                                        "look" -> open(Screen.LOOK)
                                        "tools" -> screen = Screen.TOOLS
                                        "history" -> screen = Screen.HISTORY
                                        "profile" -> screen = Screen.PROFILE
                                        "diagnostics" -> {
                                            tool = HubPage.DIAGNOSTICS
                                            open(Screen.NEXT)
                                        }
                                        "network" -> {
                                            tool = HubPage.NETWORK
                                            open(Screen.NEXT)
                                        }
                                        else -> open(Screen.SETTINGS)
                                    }
                                },
                                onBack = goBack,
                            )
                            else -> SettingsScreen(
                                onGlassPilot = { open(Screen.GLASS_PILOT) },
                                onNews = { screen = Screen.NEWS },
                                onPrivacy = { screen = Screen.PRIVACY },
                                onAbout = { open(Screen.ABOUT) },
                                onPermissions = { open(Screen.PERMISSIONS) },
                                onBack = goBack,
                            )
                        }
                    }
                }
            }
            // Guarda a última aba para a barra não pular enquanto sai.
            var tab by remember { mutableStateOf(screen.tab ?: Tab.DEVICES) }
            screen.tab?.let { tab = it }
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                AnimatedVisibility(
                    screen.tab != null && placement != NavPlacement.SIDE, Modifier.fillMaxSize(),
                    enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec()),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        NavBar(placement == NavPlacement.TOP, tab, select, pairing, showSidebar.takeIf { placement == NavPlacement.TOP })
                    }
                }
            }
            if (placement == NavPlacement.SIDE) {
                Sidebar(
                    screen.tab, screen == Screen.SETTINGS, select, onSettings = { open(Screen.SETTINGS) },
                    pairing, onHide = { graph.preferences.setSidebar(false) },
                )
            }
        }
        InboxOverlay()
    }
}
