package synand.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer

class TogetherTest {
    private fun roundTrip(message: Message) = Wire.read(DataInputStream(ByteArrayInputStream(Wire.encode(message))))

    @Test
    fun `mensagens da 0_7_0 vao e voltam iguais`() {
        val messages = listOf(
            Message.StartMirror(2340, 1080, singleApp = true),
            Message.FileOffer(3, "conta.pdf", 999, "application/pdf", print = true),
            Message.StartCamera(front = true),
            Message.CameraControl(CameraAction.TORCH_ON),
            Message.StartRemote,
            Message.Focus(true),
            Message.Invite(InviteMode.SCAN, ""),
        )
        for (message in messages) assertEquals(message, roundTrip(message))
    }

    @Test
    fun `pedido de tela de uma versao antiga e da tela inteira`() {
        val old = ByteBuffer.allocate(9).put(4).putInt(4).putShort(2340).putShort(1080).array()
        assertEquals(Message.StartMirror(2340, 1080), Wire.read(DataInputStream(ByteArrayInputStream(old))))
    }

    @Test
    fun `papel de parede chega inteiro e tamanho errado e recusado`() {
        val day = ByteArray(700_000) { it.toByte() }
        val night = ByteArray(300) { 7 }
        val look = roundTrip(Message.Look(LookSchedule(400, 1_200), day, night)) as Message.Look
        assertEquals(LookSchedule(400, 1_200), look.schedule)
        assertArrayEquals(day, look.day)
        assertArrayEquals(night, look.night)

        fun packet(dayStart: Int, nightStart: Int, size: Int) =
            ByteBuffer.allocate(5 + 8 + 4).put(64).putInt(12).putShort(dayStart.toShort()).putShort(nightStart.toShort()).putInt(size).putInt(0).array()
        for (bad in listOf(packet(400, 400, 2), packet(400, 1_500, 2), packet(400, 1_200, -1), packet(400, 1_200, 4), packet(400, 1_200, Int.MAX_VALUE))) {
            assertThrows(IOException::class.java) { Wire.read(DataInputStream(ByteArrayInputStream(bad))) }
        }
    }

    @Test
    fun `visual muda na hora marcada, inclusive quando a noite passa da meia-noite`() {
        val usual = LookSchedule(7 * 60, 19 * 60)
        assertEquals(LookSlot.NIGHT, usual.slotAt(0))
        assertEquals(LookSlot.NIGHT, usual.slotAt(7 * 60 - 1))
        assertEquals(LookSlot.DAY, usual.slotAt(7 * 60))
        assertEquals(LookSlot.DAY, usual.slotAt(19 * 60 - 1))
        assertEquals(LookSlot.NIGHT, usual.slotAt(19 * 60))
        val nightShift = LookSchedule(20 * 60, 4 * 60)
        assertEquals(LookSlot.DAY, nightShift.slotAt(23 * 60))
        assertEquals(LookSlot.DAY, nightShift.slotAt(60))
        assertEquals(LookSlot.NIGHT, nightShift.slotAt(12 * 60))
    }

    @Test
    fun `proxima troca nunca e agora`() {
        val schedule = LookSchedule(7 * 60, 19 * 60)
        assertEquals(12 * 60, schedule.minutesToChange(7 * 60))
        assertEquals(1, schedule.minutesToChange(7 * 60 - 1))
        assertEquals(8 * 60, schedule.minutesToChange(23 * 60))
        assertNull(LookSchedule.of(60, 60))
        assertNull(LookSchedule.of(-1, 60))
    }

    @Test
    fun `nao perturbe nao fica indo e voltando entre dois aparelhos`() {
        val here = FocusSync(false)
        val there = FocusSync(false)
        assertTrue(here.changedHere(true))
        assertTrue(there.changedThere(true))
        // O Android de lá avisa da mudança que o próprio app fez.
        assertFalse(there.changedHere(true))
        // Aviso repetido.
        assertFalse(here.changedHere(true))
        assertTrue(there.changedHere(false))
        assertTrue(here.changedThere(false))
        assertFalse(here.changedHere(false))
    }
}
