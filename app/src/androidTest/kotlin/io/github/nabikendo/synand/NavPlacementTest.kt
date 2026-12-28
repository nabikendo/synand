package io.github.nabikendo.synand

import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.ui.NavPlacement
import io.github.nabikendo.synand.ui.navPlacement
import org.junit.Assert.assertEquals
import org.junit.Test

class NavPlacementTest {
    @Test
    fun navegacaoSegueOEspacoDaJanela() {
        assertEquals("celular em pé", NavPlacement.BOTTOM, navPlacement(411.dp, 890.dp, sidebar = true))
        assertEquals("celular deitado", NavPlacement.BOTTOM, navPlacement(890.dp, 411.dp, sidebar = true))
        assertEquals("tablet em pé", NavPlacement.TOP, navPlacement(800.dp, 1280.dp, sidebar = true))
        assertEquals("tablet deitado", NavPlacement.SIDE, navPlacement(1280.dp, 800.dp, sidebar = true))
        assertEquals("barra lateral escondida", NavPlacement.TOP, navPlacement(1280.dp, 800.dp, sidebar = false))
    }
}
