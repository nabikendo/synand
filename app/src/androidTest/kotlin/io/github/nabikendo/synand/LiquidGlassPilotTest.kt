package io.github.nabikendo.synand

import android.os.Build
import com.wexpa.liquidglass.Glass
import com.wexpa.liquidglass.LiquidGlassSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Piloto LiquidGlass: a biblioteca carrega no aparelho e o caminho de shader
 * existe do Android 13 em diante (o minSdk do app já é 33). Desenhar o vidro
 * no emulador não prova nada — sem GPU de verdade o desfoque sai preto —,
 * então a tela de comparação é julgada no aparelho real.
 */
class LiquidGlassPilotTest {
    @Test
    fun bibliotecaCarregaEShaderSegueOAndroid() {
        assertEquals(Build.VERSION.SDK_INT >= 33, LiquidGlassSupport.hasShaders)
        assertNotNull(Glass.Regular.style(dark = false))
        assertNotNull(Glass.Regular.style(dark = true))
    }
}
