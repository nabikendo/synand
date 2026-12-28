package io.github.nabikendo.synand.ui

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import io.github.nabikendo.synand.graph
import kotlinx.coroutines.launch

private enum class Screen(val tab: Tab? = null) {
    HOME(Tab.DEVICES), HISTORY(Tab.HISTORY), PROFILE(Tab.PROFILE), SHOW_CODE, SCAN, GUEST, SETTINGS, NEWS, WEB, LOOK, NEXT, PRIVACY
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    override fun onResume() {
        super.onResume()
        // NFC (113): encostar numa tag/aparelho com o código pareia igual ao QR.
        graph.nextNet.nfc.startReading(this, onCode = { code ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                pair(graph, code)
            }
        })
    }

    override fun onPause() {
        graph.nextNet.nfc.stopReading(this)
        super.onPause()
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
    // Cada tela aberta por cima volta para onde estava; as abas voltam para a primeira.
    var origin by rememberSaveable { mutableStateOf(Screen.HOME) }
    val open = { target: Screen ->
        // Pela barra lateral dá para ir de uma dessas telas a outra: a volta continua sendo a aba.
        if (screen.tab != null) origin = screen
        screen = target
    }
    val goBack = {
        screen = when {
            screen == Screen.WEB || screen == Screen.LOOK || screen == Screen.NEXT || screen == Screen.PRIVACY -> Screen.SETTINGS
            screen.tab == null -> origin
            else -> Screen.HOME
        }
    }
    if (onboarding) {
        io.github.nabikendo.synand.next.NextOnboarding({ open(Screen.SHOW_CODE) }, { open(Screen.SCAN) }) { onboarding = false }
        return
    }
    LaunchedEffect(Unit) {
        graph.justPaired.collect { peer ->
            screen = Screen.HOME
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
            val fade by animateFloatAsState(
                if (placement == NavPlacement.BOTTOM && screen.tab != null) 1f else 0f, motion.defaultEffectsSpec(), label = "esmaecer",
            )
            AnimatedContent(
                screen,
                Modifier.padding(start = if (placement == NavPlacement.SIDE) SidebarWidth else 0.dp)
                    .then(if (backdrop == null) Modifier else Modifier.behindGlass(backdrop).graphicsLayer())
                    .fadeUnderNavBar(MaterialTheme.colorScheme.surfaceContainer) { fade },
                transitionSpec = {
                    val side = if (targetState.ordinal < initialState.ordinal) -1 else 1
                    slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 * side } + fadeIn(motion.defaultEffectsSpec()) togetherWith
                        slideOutHorizontally(motion.fastSpatialSpec()) { -it / 4 * side } + fadeOut(motion.fastEffectsSpec())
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
                                else -> HomeScreen(
                                    snackbar,
                                    onSettings = { open(Screen.SETTINGS) },
                                    onHistory = { screen = Screen.HISTORY },
                                    onNews = { open(Screen.NEWS) },
                                )
                            }
                        }
                    } else {
                        when (current) {
                            Screen.SHOW_CODE -> ShowCodeScreen(goBack)
                            Screen.SCAN -> ScanScreen(goBack)
                            Screen.GUEST -> GuestCodeScreen(goBack)
                            Screen.NEWS -> NewsScreen { if (screen == Screen.NEWS) goBack() }
                            Screen.WEB -> WebScreen { screen = Screen.SETTINGS }
                            Screen.LOOK -> LookScreen { screen = Screen.SETTINGS }
                            Screen.NEXT -> io.github.nabikendo.synand.next.NextHubScreen { screen = Screen.SETTINGS }
                            Screen.PRIVACY -> io.github.nabikendo.synand.next.PrivacyScreen { screen = Screen.SETTINGS }
                            else -> SettingsScreen(
                                onNews = { screen = Screen.NEWS },
                                onWeb = { screen = Screen.WEB },
                                onLook = { screen = Screen.LOOK },
                                onNext = { screen = Screen.NEXT },
                                onPrivacy = { screen = Screen.PRIVACY },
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
