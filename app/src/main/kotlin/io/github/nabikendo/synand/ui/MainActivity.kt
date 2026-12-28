package io.github.nabikendo.synand.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

private enum class Screen { HOME, SHOW_CODE, SCAN, GUEST, SETTINGS, HISTORY }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SynandTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                val snackbar = remember { SnackbarHostState() }
                val goHome = { screen = Screen.HOME }
                LaunchedEffect(Unit) {
                    graph.justPaired.collect { peer ->
                        screen = Screen.HOME
                        snackbar.showSnackbar(getString(R.string.paired_with, peer.displayName))
                    }
                }
                LaunchedEffect(Unit) {
                    graph.inbox.events.collect { message -> snackbar.showSnackbar(message) }
                }
                LockGate {
                    BackHandler(enabled = screen != Screen.HOME, onBack = goHome)
                    val motion = MaterialTheme.motionScheme
                    AnimatedContent(
                        screen,
                        transitionSpec = {
                            val side = if (targetState == Screen.HOME) -1 else 1
                            slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 * side } + fadeIn(motion.defaultEffectsSpec()) togetherWith
                                slideOutHorizontally(motion.fastSpatialSpec()) { -it / 4 * side } + fadeOut(motion.fastEffectsSpec())
                        },
                        label = "tela",
                    ) { current ->
                        when (current) {
                            Screen.HOME -> HomeScreen(
                                snackbar,
                                onShowCode = { screen = Screen.SHOW_CODE },
                                onScan = { screen = Screen.SCAN },
                                onGuest = { screen = Screen.GUEST },
                                onSettings = { screen = Screen.SETTINGS },
                                onHistory = { screen = Screen.HISTORY },
                            )
                            Screen.SHOW_CODE -> ShowCodeScreen(goHome)
                            Screen.SCAN -> ScanScreen(goHome)
                            Screen.GUEST -> GuestCodeScreen(goHome)
                            Screen.SETTINGS -> SettingsScreen(goHome)
                            Screen.HISTORY -> HistoryScreen(goHome)
                        }
                    }
                    InboxOverlay()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        graph.discovery.startSearch()
        graph.home.start()
        graph.cable.refresh()
        graph.updater.check()
    }

    override fun onStop() {
        graph.discovery.stopSearch()
        graph.home.stop()
        super.onStop()
    }
}
