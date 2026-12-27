package synand.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer

class MessageTest {
    private fun roundTrip(message: Message) = decode(Wire.encode(message))
    private fun decode(bytes: ByteArray) = Wire.read(DataInputStream(ByteArrayInputStream(bytes)))
    private fun packet(type: Int, vararg body: Int) =
        ByteBuffer.allocate(5 + body.size).put(type.toByte()).putInt(body.size).put(ByteArray(body.size) { body[it].toByte() }).array()

    @Test
    fun `mensagens simples vao e voltam iguais`() {
        val messages = listOf(
            Message.Denied(DenyReason.NOT_PAIRED),
            Message.StartMirror(2340, 1080),
            Message.HostState(awaitingConsent = true, controlEnabled = false),
            Message.RequestKeyFrame,
            Message.Touch(TouchAction.MOVE, 9, 65535, 0, 123_456_789_012L),
            Message.Press(RemoteButton.RECENTS),
            Message.Dim(true),
            Message.Lock,
            Message.End(EndReason.SCREEN_CAPTURE_STOPPED),
            Message.KeepAlive,
        )
        for (message in messages) assertEquals(message, roundTrip(message))
    }

    @Test
    fun `video vai e volta igual`() {
        val config = roundTrip(Message.VideoConfig(1728, 1080, byteArrayOf(1, 2), byteArrayOf(3))) as Message.VideoConfig
        assertEquals(1728 to 1080, config.width to config.height)
        assertArrayEquals(byteArrayOf(1, 2), config.sps)
        assertArrayEquals(byteArrayOf(3), config.pps)

        val data = ByteArray(200_000) { it.toByte() }
        val frame = roundTrip(Message.VideoFrame(42, true, data)) as Message.VideoFrame
        assertEquals(42L, frame.ptsUs)
        assertTrue(frame.key)
        assertArrayEquals(data, frame.data)
    }

    @Test
    fun `apresentacao da versao 0_1_0 continua valendo`() {
        val hello = decode(packet(1, 0, 1, 0, 2, 'O'.code, 'i'.code, 0x12, 0x34, 0, 1, 9)) as Message.Hello
        assertEquals(DeviceInfo("Oi", isTablet = false), hello.device)
        assertEquals(0x1234, hello.listenPort)
        assertArrayEquals(byteArrayOf(9), hello.token)
        val welcome = decode(packet(2, 0, 2, 'O'.code, 'i'.code)) as Message.Welcome
        assertEquals(DeviceInfo("Oi", isTablet = false), welcome.device)
    }

    @Test
    fun `mensagens invalidas geram erro de leitura`() {
        val invalid = listOf(
            ByteBuffer.allocate(5).put(7).putInt(Int.MAX_VALUE).array(),
            ByteBuffer.allocate(5).put(7).putInt(-1).array(),
            packet(7, 0),
            packet(3, 99),
            packet(9, 0, 1),
            packet(6, 0, 1, 0, 1, 0xFF, 0xFF),
        )
        for (bytes in invalid) assertThrows(IOException::class.java) { decode(bytes) }
    }

    @Test
    fun `tipo desconhecido e tolerado`() {
        assertEquals(Message.Unknown(200), decode(packet(200, 1, 2, 3)))
    }
}
