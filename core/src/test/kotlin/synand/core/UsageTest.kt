package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream

class UsageTest {
    private fun roundTrip(message: Message) = Wire.read(DataInputStream(Wire.encode(message).inputStream()))

    @Test
    fun `mensagens da 0_5_0 vao e voltam iguais`() {
        listOf(
            Message.Highlight(65535, 0), Message.StartAudio, Message.Invite(InviteMode.CONTINUE, "abc"),
            Message.InviteReply(InviteAnswer.NEEDS_TAP), Message.HandOver("abc"), Message.HandOverReply(true),
            Message.Quality(2_000, 1280, 720, 24),
        ).forEach { assertEquals(it, roundTrip(it)) }
    }

    @Test
    fun `qualidade enviada pela 0_4_0 nao limita os quadros`() {
        val old = byteArrayOf(34, 0, 0, 0, 8, 0, 0, 0x0B, 0xB8.toByte(), 5, 0, 2, 0xD0.toByte())
        assertEquals(Message.Quality(3_000, 1280, 720, 0), Wire.read(DataInputStream(old.inputStream())))
    }

    @Test
    fun `economia automatica olha a bateria dos dois`() {
        assertFalse(savesBattery(EcoMode.AUTO, 80, false, 80, false))
        assertTrue(savesBattery(EcoMode.AUTO, 20, false, 80, false))
        assertTrue(savesBattery(EcoMode.AUTO, 80, false, 5, false))
        assertFalse(savesBattery(EcoMode.AUTO, 5, true, -1, false))
        assertFalse(savesBattery(EcoMode.OFF, 1, false, 1, false))
        assertTrue(savesBattery(EcoMode.ON, 100, true, 100, true))
    }

    @Test
    fun `economia nunca pede mais do que a rede aguenta`() {
        val worst = AdaptiveQuality.LEVELS.first()
        assertEquals(Message.Quality(1_200, 960, 540, 24), qualityRequest(worst, saving = true))
        assertEquals(Message.Quality(2_000, 1280, 720, 24), qualityRequest(AdaptiveQuality.LEVELS.last(), saving = true))
        assertEquals(Message.Quality(0, 3840, 2160, 0), qualityRequest(AdaptiveQuality.LEVELS.last(), saving = false))
    }

    @Test
    fun `relatorio resume atraso, dados e bateria`() {
        val meter = SessionMeter("Tablet", 1_000, Route.WIFI)
        meter.latency(-1)
        repeat(100) { meter.latency(if (it < 50) 20 else 40) }
        meter.own.sample(80, false)
        meter.own.sample(77, false)
        meter.peer.sample(50, false)
        meter.peer.sample(60, true)
        val report = meter.report(121_000, 5_000)
        assertEquals(48, report.latency.size)
        assertEquals(20 to 40, report.latency.first() to report.latency.last())
        assertEquals(30 to 40, report.averageLatencyMs to report.worstLatencyMs)
        assertEquals(LinkQuality.GREAT, report.quality)
        assertEquals(3, report.batteryUsed)
        assertNull(report.peerBatteryUsed)
        assertEquals(2L, report.durationMin)
        assertNull(SessionMeter("Tablet", 0, Route.WIFI).report(0, 0).quality)
    }

    @Test
    fun `passar a sessao vale uma vez, so para o escolhido e por pouco tempo`() {
        var now = 0L
        val pass = HandOverPass({ now })
        assertFalse(pass.redeem("a"))
        pass.allow("a")
        assertFalse(pass.redeem("b"))
        assertTrue(pass.redeem("a"))
        assertFalse(pass.redeem("a"))
        pass.allow("a")
        now = 60_000
        assertFalse(pass.redeem("a"))
    }

    @Test
    fun `itens da casa nao se repetem e so abrem pagina na rede local`() {
        val merged = mergeHome(
            listOf(
                HomeItem(HomeKind.PRINTER, "HP da sala"), HomeItem(HomeKind.PRINTER, "hp da sala", "192.168.0.9"),
                HomeItem(HomeKind.ROUTER, "Roteador", "192.168.0.1"),
            ),
        )
        assertEquals(listOf(HomeKind.ROUTER, HomeKind.PRINTER), merged.map { it.kind })
        assertEquals("http://192.168.0.9", merged[1].page)
        assertNull(HomeItem(HomeKind.ROUTER, "x", "8.8.8.8").page)
        assertNull(HomeItem(HomeKind.CAST, "x", "192.168.0.2").page)
        assertNull(HomeItem(HomeKind.ROUTER, "x", "192.168.0.1@evil.com").page)
        assertEquals("Sala", homeName("A1B2@Sala"))
    }

    @Test
    fun `codigo leva a rede direta e recusa dados estranhos`() {
        val network = DirectNetwork.create()
        assertEquals(network, DirectNetwork.of(network.name, network.passphrase))
        val fingerprint = Identity.generate().fingerprint
        fun code(direct: DirectNetwork?) =
            PairingCode.parse(PairingCode("Oi", listOf("192.168.49.1"), 47800, fingerprint, ByteArray(16), direct = direct).toUri())!!
        assertEquals(network, code(network).direct)
        assertNull(code(null).direct)
        assertNull(code(DirectNetwork("MinhaRede", "12345678")).direct)
        assertNull(code(DirectNetwork("DIRECT-ab", "curta")).direct)
    }

    @Test
    fun `caminho da conexao vem do endereco`() {
        assertEquals(Route.CABLE, routeOf("127.0.0.1"))
        assertEquals(Route.DIRECT, routeOf("192.168.49.1"))
        assertEquals(Route.WIFI, routeOf("192.168.4.9"))
    }
}
