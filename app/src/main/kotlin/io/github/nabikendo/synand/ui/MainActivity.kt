package io.github.nabikendo.synand.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

private enum class Page { HOME, SHOW_CODE, SCAN }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SynandTheme {
                var page by rememberSaveable { mutableStateOf(Page.HOME) }
                val snackbar = remember { SnackbarHostState() }
                val goHome = { page = Page.HOME }

                LaunchedEffect(Unit) {
                    graph.justPaired.collect { peer ->
                        page = Page.HOME
                        snackbar.showSnackbar(getString(R.string.paired_with, peer.name))
                    }
                }
                BackHandler(enabled = page != Page.HOME, onBack = goHome)
                when (page) {
                    Page.HOME -> HomeScreen(snackbar, onShowCode = { page = Page.SHOW_CODE }, onScan = { page = Page.SCAN })
                    Page.SHOW_CODE -> ShowCodeScreen(goHome)
                    Page.SCAN -> ScanScreen(goHome)
                }
            }
        }
    }

    // A busca gasta bateria, então só acontece com o app aberto.
    override fun onStart() {
        super.onStart()
        graph.discovery.startSearch()
    }

    override fun onStop() {
        graph.discovery.stopSearch()
        super.onStop()
    }
}
