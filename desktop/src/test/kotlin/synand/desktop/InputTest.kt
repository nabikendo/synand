package synand.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import synand.core.TextAction
import java.io.File
import java.nio.file.Files

class InputTest {
    @Test
    fun `imagem cabe inteira com faixas dos lados`() {
        val rect = pictureRect(1000f, 500f, 1080, 2400)
        assertEquals(225f, rect.width, 0.1f)
        assertEquals(500f, rect.height, 0.1f)
        assertEquals(387.5f, rect.left, 0.1f)
        assertEquals(0.5f to 0.5f, rect.toFraction(500f, 250f))
        assertNull(rect.toFraction(10f, 250f))
    }

    @Test
    fun `coordenada do protocolo fica nos limites`() {
        assertEquals(0, wireCoordinate(-1f))
        assertEquals(65535, wireCoordinate(2f))
        assertEquals(32768, wireCoordinate(0.5f))
    }

    @Test
    fun `roda do mouse arrasta na direcao do dedo`() {
        val down = scrollGesture(1f)!!
        assertTrue(down.first > down.second)
        val up = scrollGesture(-1f)!!
        assertTrue(up.first < up.second)
        assertNull(scrollGesture(0f))
    }

    @Test
    fun `teclas viram texto, apagar, enter e botoes`() {
        assertEquals(KeyAction.Insert("a"), keyAction("A", 'a'))
        assertEquals(KeyAction.Special(TextAction.BACKSPACE), keyAction("Backspace", null))
        assertEquals(KeyAction.Special(TextAction.ENTER), keyAction("Enter", '\n'))
        assertEquals(KeyAction.Back, keyAction("Escape", null))
        assertEquals(KeyAction.Home, keyAction("F1", null))
        assertEquals(KeyAction.Recents, keyAction("F2", null))
        assertEquals(KeyAction.None, keyAction("ShiftLeft", null))
    }

    @Test
    fun `pareados e ajustes sobrevivem ao fechar e abrir`() {
        val dir = Files.createTempDirectory("synand-desktop-test").toFile()
        try {
            val store = Store(dir)
            val peer = synand.core.Peer(
                fingerprint = "abc123",
                name = "Celular\tcom tab",
                host = "192.168.0.10",
                port = 47800,
                kind = synand.core.DeviceKind.PHONE,
                appVersion = "0.10.1",
                nickname = "Meu celular",
                favorite = true,
            )
            store.savePeers(listOf(peer))
            store.setSetting("quality", "leve")

            val reopened = Store(dir)
            assertEquals(store.identity.fingerprint, reopened.identity.fingerprint)
            val loaded = reopened.loadPeers().single()
            assertEquals(peer.fingerprint, loaded.fingerprint)
            assertEquals(peer.name, loaded.name)
            assertEquals(peer.host, loaded.host)
            assertEquals(peer.port, loaded.port)
            assertEquals(peer.nickname, loaded.nickname)
            assertEquals(peer.favorite, loaded.favorite)
            assertEquals("leve", reopened.setting("quality", "auto"))
            assertTrue(File(dir, "identity").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
