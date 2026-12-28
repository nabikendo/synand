package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextLogicTest {
    // Item 4: perfis

    @Test
    fun `cada perfil vira um pedido de qualidade diferente`() {
        val requests = SessionProfile.BUILTINS.map { it.quality(saving = false, refreshRate = 60f, highRefresh = true) }
        assertEquals(requests.size, requests.toSet().size)
        assertEquals(null, SessionProfile.builtin("nao-existe"))
    }

    @Test
    fun `perfil jogo so passa de 60 quadros quando os dois lados aguentam`() {
        val game = SessionProfile.builtin("jogo")!!
        assertEquals(120, game.quality(saving = false, refreshRate = 120f, highRefresh = true).maxFps)
        assertEquals(90, game.quality(saving = false, refreshRate = 90f, highRefresh = true).maxFps)
        assertEquals(60, game.quality(saving = false, refreshRate = 60f, highRefresh = true).maxFps)
        assertEquals(60, game.quality(saving = false, refreshRate = 120f, highRefresh = false).maxFps)
    }

    @Test
    fun `economia de bateria limita qualquer perfil`() {
        SessionProfile.BUILTINS.forEach { profile ->
            val saving = profile.quality(saving = true, refreshRate = 120f, highRefresh = true)
            assertTrue(saving.maxBitrateKbps in 1..2_000)
            assertTrue(saving.maxLong <= 1280)
            assertTrue(saving.maxFps in 1..24)
        }
    }

    // Item 52: compatibilidade

    @Test
    fun `compatibilidade reconhece aparelho antigo parcial e completo`() {
        fun peer(version: String, caps: Int) = DeviceInfo("Tablet", true, DeviceKind.TABLET, version, caps)
        assertEquals(CompatLevel.BASIC, compatibility("0.9.0", Caps.ALL, peer("", 0)).level)
        val old = compatibility("0.9.0", Caps.ALL, peer("0.8.0", Caps.ALL and Caps.NEXT.inv()))
        assertEquals(CompatLevel.PARTIAL, old.level)
        assertEquals(listOf(Caps.NEXT), old.missing)
        assertEquals(true, old.newerHere)
        assertEquals(CompatLevel.FULL, compatibility("0.9.0", Caps.ALL, peer("0.9.0", Caps.ALL)).level)
    }

    // Item 181: estatísticas

    @Test
    fun `percentil usa o posto mais proximo`() {
        val values = (1..100).map { it.toDouble() }
        assertEquals(95.0, percentile(values, 95.0), 0.0)
        assertEquals(0.0, percentile(emptyList(), 95.0), 0.0)
    }

    // Item 79: área de transferência

    @Test
    fun `clipboard automatico respeita desligado repetido e segredo`() {
        assertEquals(ClipboardDecision.SKIP_DISABLED, clipboardDecision(false, "oi", null))
        assertEquals(ClipboardDecision.SKIP_EMPTY, clipboardDecision(true, "  ", null))
        assertEquals(ClipboardDecision.SEND, clipboardDecision(true, "endereço da reunião", null))
        val hash = clipboardHash("endereço da reunião")
        assertEquals(ClipboardDecision.SKIP_SAME, clipboardDecision(true, "endereço da reunião", hash))
        assertEquals(ClipboardDecision.SKIP_TOO_BIG, clipboardDecision(true, "a".repeat(100), null, maxChars = 50))
        assertEquals(ClipboardDecision.SKIP_SENSITIVE, clipboardDecision(true, "senha: hunter2", null))
        assertEquals(ClipboardDecision.SKIP_SENSITIVE, clipboardDecision(true, "123456", null)) // código solto
        assertTrue(looksLikeSecret("4111 1111 1111 1111")) // cartão válido no Luhn
        assertFalse(looksLikeSecret("4111 1111 1111 1112"))
        assertFalse(looksLikeSecret("reunião às 15h na sala 2"))
    }
}
