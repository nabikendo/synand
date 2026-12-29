package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerPermissionTest {
    private fun allowed(kind: String, a: Long = 0, b: Long = 0, permissions: Set<PeerPermission> = PeerPermission.DEFAULT, controlling: Boolean = false) =
        featureRule(Message.Feature(kind, a, b)).allows(permissions, controlling)

    @Test
    fun recemPareadoSoGuardaNaGaveta() {
        listOf("drawer-add", "drawer-part").forEach { assertTrue(it, allowed(it)) }
        listOf("drawer-list", "drawer-get", "drawer-remove", "app-list", "kiosk", "ir", "wifi-qr", "voice-cmd").forEach { assertFalse(it, allowed(it)) }
        assertFalse("abrir app", allowed("task", 1))
        assertFalse("bloquear a tela", allowed("task", 17))
    }

    @Test
    fun chamarAtencaoSempreFunciona() {
        listOf("help", "alarm", "speed", "tts").forEach { assertTrue(it, allowed(it, permissions = emptySet())) }
        assertTrue("tocar", allowed("task", 3, permissions = emptySet()))
        assertTrue("vibrar", allowed("task", 4, permissions = emptySet()))
        assertTrue("encerrar a sessão", allowed("timer-end", 2, 1, emptySet()))
    }

    @Test
    fun cadaPermissaoLiberaSoOSeu() {
        assertTrue(allowed("task", 1, permissions = setOf(PeerPermission.COMMAND)))
        assertFalse(allowed("drawer-get", permissions = setOf(PeerPermission.COMMAND)))
        assertTrue(allowed("drawer-get", permissions = setOf(PeerPermission.READ_DRAWER)))
        assertFalse(allowed("drawer-add", permissions = setOf(PeerPermission.READ_DRAWER)))
    }

    @Test
    fun quemControlaAbreAppsMasNaoAGaveta() {
        assertTrue(allowed("task", 1, controlling = true))
        assertFalse(allowed("drawer-get", controlling = true))
    }

    @Test
    fun ninguemApagaDeLonge() = assertFalse(allowed("drawer-remove", permissions = PeerPermission.entries.toSet(), controlling = true))

    @Test
    fun copiarOAparelhoGuardaAsPermissoes() {
        val peer = Peer("aa", "Tablet", "1.2.3.4", 1, permissions = setOf(PeerPermission.COMMAND))
        assertEquals(setOf(PeerPermission.COMMAND), peer.copy(name = "Outro").permissions)
    }
}
