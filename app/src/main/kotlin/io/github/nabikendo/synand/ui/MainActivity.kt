package io.github.nabikendo.synand.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

private enum class Screen { HOME, SHOW_CODE, SCAN, GUEST, SETTINGS }

class MainActivity : ComponentActivity() {
    private var unlockedAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SynandTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                val snackbar = remember { SnackbarHostState() }
                val goHome = { screen = Screen.HOME }
                var locked by rememberSaveable {
                    mutableStateOf(graph.preferences.biometricLock.value)
                }

                LaunchedEffect(Unit) {
                    graph.justPaired.collect { peer ->
                        screen = Screen.HOME
                        snackbar.showSnackbar(getString(R.string.paired_with, peer.displayName))
                    }
                }
                LaunchedEffect(Unit) {
                    graph.inbox.events.collect { message -> snackbar.showSnackbar(message) }
                }
                if (locked) {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                        Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.biometric_title), style = MaterialTheme.typography.headlineMediumEmphasized)
                        MainButton(R.string.confirm, {
                            unlock { locked = false }
                        })
                    }
                    LaunchedEffect(Unit) { unlock { locked = false } }
                } else {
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
                            )
                            Screen.SHOW_CODE -> ShowCodeScreen(goHome)
                            Screen.SCAN -> ScanScreen(goHome)
                            Screen.GUEST -> GuestCodeScreen(goHome)
                            Screen.SETTINGS -> SettingsScreen(goHome)
                        }
                    }
                    InboxOverlay()
                }
            }
        }
    }

    private fun unlock(onUnlocked: () -> Unit) {
        val manager = getSystemService(BiometricManager::class.java)
        val can = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, R.string.biometric_unavailable, Toast.LENGTH_LONG).show()
            unlockedAtMs = System.currentTimeMillis()
            onUnlocked()
            return
        }
        val prompt = BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.biometric_title))
            .setSubtitle(getString(R.string.biometric_subtitle))
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
        prompt.authenticate(
            CancellationSignal(),
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlockedAtMs = System.currentTimeMillis()
                    onUnlocked()
                }
            },
        )
    }

    override fun onStart() {
        super.onStart()
        graph.discovery.startSearch()
        graph.updater.check()
    }

    override fun onStop() {
        graph.discovery.stopSearch()
        super.onStop()
    }
}
