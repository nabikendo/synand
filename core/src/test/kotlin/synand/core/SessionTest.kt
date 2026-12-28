package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer

/** O que chegou na 0.4.0. */
class SessionTest {
    private fun decode(bytes: ByteArray) = Wire.read(DataInputStream(ByteArrayInputStream(bytes)))
    private fun roundTrip(message: Message) = decode(Wire.encode(message))

    @Test
    fun `mensagens da 0_4_0 vao e voltam`() {
        val messages = listOf(
            Message.Status(87, true, "0.4.0", DeviceKind.PHONE, 12_000, 3_000, -55, 600, 364),
            Message.Status(87, true, "0.4.0", DeviceKind.PHONE, 12_000, 3_000, -55, 600, -20),
            Message.Status(87, true, "0.4.0", DeviceKind.PHONE, 12_000, 3_000, -55, 600, null),
            Message.Pointer(PointerAction.MOVE, 100, 200, -65536, 90),
            Message.Levels(40, -1), Message.SetVolume(100), Message.SetBrightness(0),
            Message.AppListRequest,
            Message.AppList(listOf(AppEntry("com.exemplo", "Câmera"), AppEntry("a.b", "Mapa"))),
            Message.AppList(emptyList()), Message.OpenApp("com.exemplo"),
            Message.MediaWatch(true), Message.MediaState(access = false),
            Message.MediaState(true, "Player", "Música", "Banda", true, 1_000, 200_000, true, listOf(MediaExtra("cc", "Legenda"))),
            Message.MediaCommand(MediaAction.SEEK, 30_000), Message.MediaCommand(MediaAction.EXTRA, extra = "cc"),
            Message.NotificationWatch(true), Message.NotificationAccess(NotificationSharing.NEEDS_PERMISSION),
            Message.NotificationPosted("0|a|1", "Mensagens", "Ana", "oi\ntudo bem?"),
            Message.NotificationRemoved("0|a|1"), Message.NotificationOpen("0|a|1"),
            Message.Cursor(65535, 0, true),
        )
        for (message in messages) assertEquals(message, roundTrip(message))
    }

    @Test
    fun `status e ponteiro da 0_3 continuam valendo`() {
        fun shortened(message: Message, missing: Int): ByteArray {
            val bytes = Wire.encode(message)
            val old = bytes.copyOf(bytes.size - missing)
            ByteBuffer.wrap(old).putInt(1, old.size - 5)
            return old
        }
        val status = Message.Status(50, false, "0.3.1", DeviceKind.TABLET, 1, 2, -40, 3, 300)
        assertNull((decode(shortened(status, 2)) as Message.Status).temperatureTenths)
        val pointer = Message.Pointer(PointerAction.MOVE, 1, 2, 3, 10)
        assertEquals(FULL_PRESSURE, (decode(shortened(pointer, 1)) as Message.Pointer).pressure)
    }

    @Test
    fun `lista absurda e recusada e a grande e cortada`() {
        val forged = ByteBuffer.allocate(7).put(43).putInt(2).putShort(-1).array()
        assertThrows(IOException::class.java) { decode(forged) }
        val many = List(1_500) { AppEntry("app.$it", "App $it") }
        assertEquals(1_000, (roundTrip(Message.AppList(many)) as Message.AppList).apps.size)
    }

    @Test
    fun `barra da sessao guarda a escolha`() {
        assertEquals(SessionAction.DEFAULT_BAR, SessionAction.decodeBar(null))
        assertEquals(emptyList<SessionAction>(), SessionAction.decodeBar(""))
        val chosen = listOf(SessionAction.ANNOTATE, SessionAction.BACK)
        assertEquals(chosen, SessionAction.decodeBar(SessionAction.encodeBar(chosen)))
        assertEquals(listOf(SessionAction.HOME), SessionAction.decodeBar("HOME,NAO_EXISTE,HOME"))
        assertEquals(SessionAction.MAX_IN_BAR, SessionAction.decodeBar(SessionAction.encodeBar(SessionAction.entries)).size)
    }

    @Test
    fun `pressao muda a largura sem o traco sumir`() {
        assertEquals(10f, strokeWidth(10f, 1f), 0.01f)
        assertTrue(strokeWidth(10f, 0f) > 0f)
        assertTrue(strokeWidth(10f, 0.3f) < strokeWidth(10f, 0.6f))
        assertEquals(10f, strokeWidth(10f, 5f), 0.01f)
    }

    @Test
    fun `links da tela`() {
        assertEquals(
            listOf("https://exemplo.com/a?b=1", "http://x.org", "https://www.gov.br/pt", "https://github.com/a/b"),
            findLinks("Veja https://exemplo.com/a?b=1, (http://x.org) ou www.gov.br/pt. github.com/a/b\nhttps://exemplo.com/a?b=1"),
        )
        assertEquals(emptyList<String>(), findLinks("ana@exemplo.com foto.jpg versão 1.2.3 javascript:alert(1) fim.Novo"))
    }
}
