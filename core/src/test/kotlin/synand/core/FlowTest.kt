package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTest {
    private fun frame(key: Boolean = false) = Message.VideoFrame(0, key, ByteArray(0))

    @Test
    fun `comandos passam na frente do video`() {
        val queue = OutQueue()
        val video = frame(key = true)
        queue.offer(video)
        queue.offer(Message.RequestKeyFrame)
        assertEquals(Message.RequestKeyFrame, queue.poll(0))
        assertSame(video, queue.poll(0))
        assertNull(queue.poll(0))
    }

    @Test
    fun `video atrasado e descartado ate o proximo quadro completo`() {
        val queue = OutQueue(maxPendingFrames = 3)
        repeat(3) { assertTrue(queue.offer(frame())) }
        assertFalse(queue.offer(frame()))
        assertTrue("não deve pedir de novo", queue.offer(frame()))
        assertNull(queue.poll(0))

        val key = frame(key = true)
        val next = frame()
        queue.offer(key)
        queue.offer(next)
        assertSame(key, queue.poll(0))
        assertSame(next, queue.poll(0))
    }

    @Test
    fun `quadros da configuracao antiga nao saem depois da nova`() {
        val queue = OutQueue()
        queue.offer(frame())
        val config = Message.VideoConfig(8, 8, ByteArray(0), ByteArray(0))
        queue.offer(config)
        assertSame(config, queue.poll(0))
        assertNull(queue.poll(0))
    }

    @Test
    fun `qualidade cai rapido e volta devagar`() {
        val bitrate = BitrateController(max = 10_000_000, min = 5_000_000)
        assertEquals(6_500_000, bitrate.onCongestion(1_000))
        assertNull(bitrate.onCongestion(1_100))
        assertEquals(5_000_000, bitrate.onCongestion(2_000))
        assertNull(bitrate.onSteady(3_000))
        assertEquals(6_000_000, bitrate.onSteady(7_100))
        var now = 7_100L
        repeat(10) { now += 5_000; bitrate.onSteady(now) }
        assertEquals(10_000_000, bitrate.current)
    }

    @Test
    fun `video cabe na tela de quem assiste sem ampliar`() {
        // Tablet deitado, visto no celular.
        assertEquals(Size(1728, 1080), streamSize(Size(2304, 1440), 2340, 1080))
        assertEquals(Size(1080, 1728), streamSize(Size(1440, 2304), 2340, 1080))
        // Celular em pé, visto no tablet: reduz só o que falta para caber e alinha em 8.
        assertEquals(Size(1064, 2304), streamSize(Size(1080, 2340), 2304, 1440))
        // Tela menor que a de quem assiste não é ampliada.
        assertEquals(Size(720, 1280), streamSize(Size(720, 1280), 4000, 4000))
    }

    @Test
    fun `coordenadas alcancam os cantos da tela`() {
        assertEquals(0, fromWireCoordinate(toWireCoordinate(0f, 800), 2304))
        assertEquals(2303, fromWireCoordinate(toWireCoordinate(799f, 800), 2304))
        assertEquals(0, toWireCoordinate(-50f, 800))
        assertEquals(65535, toWireCoordinate(9000f, 800))
        for (pixel in 0 until 2304) assertEquals(pixel, fromWireCoordinate(toWireCoordinate(pixel.toFloat(), 2304), 2304))
    }
}
