package synand.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

/**
 * Synand para Windows e Linux: vê e controla celular, tablet ou TV Android
 * na rede de casa. Ser controlado pelo Android fica para uma próxima rodada.
 */
fun main() {
    val graph = DesktopGraph()
    val session = Session(graph)
    graph.start()
    application {
        Window(
            onCloseRequest = {
                session.release()
                graph.stop()
                exitApplication()
            },
            title = "Synand",
            state = rememberWindowState(width = 1180.dp, height = 780.dp),
        ) {
            SynandDesktopApp(graph, session)
        }
    }
}
