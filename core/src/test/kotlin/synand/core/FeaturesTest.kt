package synand.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream

class FeaturesTest {
    private fun roundTrip(message: Message) = Wire.read(DataInputStream(ByteArrayInputStream(Wire.encode(message))))

    @Test
    fun `mensagens novas vao e voltam`() {
        val messages = listOf(
            Message.Ping(7, 123), Message.Pong(7, 123), Message.StatusRequest,
            Message.Status(87, true, "0.3.0", DeviceKind.TV, 12_000, 3_000, -55, 600),
            Message.TextInput(TextAction.INSERT, "olá"),
            Message.Clipboard("texto"), Message.ClipboardRequest,
            Message.FileOffer(3, "foto.jpg", 999, "image/jpeg"),
            Message.FileAck(3, 65_536),
            Message.FileResult(3, FileState.DONE, ""),
            Message.SetAudio(true), Message.AudioState(false, "permission"),
            Message.Invert, Message.InvertAccepted, Message.Ring,
            Message.Pointer(PointerAction.MOVE, 100, 200, -65536),
            Message.Quality(3000, 1280, 720),
            Message.Orientation(OrientationMode.LANDSCAPE),
            Message.Recording(true), Message.DimLevel(0f),
            Message.RemoteKey(TvKey.OK),
        )
        for (message in messages) assertEquals(message, roundTrip(message))
        val chunk = roundTrip(Message.FileChunk(1, 10, byteArrayOf(1, 2, 3))) as Message.FileChunk
        assertArrayEquals(byteArrayOf(1, 2, 3), chunk.data)
        val audio = roundTrip(Message.AudioFrame(9, byteArrayOf(4, 5))) as Message.AudioFrame
        assertArrayEquals(byteArrayOf(4, 5), audio.data)
        val config = roundTrip(Message.AudioConfig(48_000, 2, byteArrayOf(0x11, 0x90.toByte()))) as Message.AudioConfig
        assertEquals(48_000, config.sampleRate)
    }

    @Test
    fun `apresentacao nova e antiga se entendem`() {
        val hello = roundTrip(
            Message.Hello(1, DeviceInfo("TV da sala", false, DeviceKind.TV, "0.3.0", Caps.ALL), 47800, null),
        ) as Message.Hello
        assertEquals(DeviceKind.TV, hello.device.kind)
        assertEquals("0.3.0", hello.device.appVersion)
        assertTrue(hello.device.has(Caps.AUDIO))
        // Formato da 0.2.0: nome + isTablet, sem o resto.
        val old = Wire.read(
            DataInputStream(ByteArrayInputStream(byteArrayOf(2, 0, 0, 0, 5, 0, 2, 'O'.code.toByte(), 'i'.code.toByte(), 1))),
        ) as Message.Welcome
        assertEquals(DeviceInfo("Oi", isTablet = true), old.device)
        assertEquals(0, old.device.capabilities)
    }

    @Test
    fun `convidado expira e pode ser revogado`() {
        var now = 0L
        val guests = GuestTokens { now }
        val token = guests.issue(60_000)
        assertTrue(guests.redeem(token))
        assertTrue(guests.redeem(token)) // reconectar dentro do prazo pode
        now = 61_000
        assertFalse(guests.redeem(token))
        val second = guests.issue(60_000)
        guests.revoke()
        assertFalse(guests.redeem(second))
    }

    @Test
    fun `codigo de convidado vai e volta no QR`() {
        val code = PairingCode("Tablet", listOf("192.168.0.2"), 47800, "A".repeat(43), ByteArray(16) { 1 }, guest = true)
        // fingerprint precisa ser base64 de 32 bytes para o parse aceitar
        val parsed = PairingCode.parse(
            code.copyForTest(),
        )
        assertTrue(parsed!!.guest)
        val normal = PairingCode.parse(code.copyForTest().replace("&g=1", ""))
        assertFalse(normal!!.guest)
    }

    private fun PairingCode.copyForTest(): String {
        val fingerprint = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 2 })
        return PairingCode(name, hosts, port, fingerprint, token, guest).toUri()
    }

    @Test
    fun `versoes desencontradas sao detectadas`() {
        assertTrue(compareVersions("0.3.0", "0.2.0") > 0)
        assertEquals(0, compareVersions("v0.2.0", "0.2"))
        assertTrue(versionMismatch("0.3.0", "", 0))
        assertTrue(versionMismatch("0.3.0", "0.2.0", Caps.ALL))
        assertFalse(versionMismatch("0.3.0", "0.3.0", Caps.ALL))
    }

    @Test
    fun `qualidade adaptativa desce rapido e sobe devagar`() {
        val quality = AdaptiveQuality()
        assertEquals("Nítida", quality.level.label)
        assertEquals("Equilibrada", quality.onSample(400, 30.0, 1_000)?.label)
        assertNull(quality.onSample(50, 30.0, 2_000))
        assertNull(quality.onSample(50, 30.0, 7_000))
        assertEquals("Nítida", quality.onSample(50, 30.0, 8_500)?.label)
    }

    @Test
    fun `tela parada nao derruba a qualidade nem impede de voltar`() {
        val quality = AdaptiveQuality()
        for (second in 1..30) assertNull(quality.onSample(20, if (second % 2 == 0) 5.0 else 0.0, second * 1_000L))
        assertEquals("Nítida", quality.level.label)
        // Rede ruim de verdade: atraso subindo e poucos quadros.
        assertEquals("Equilibrada", quality.onSample(150, 8.0, 31_000)?.label)
        assertNull(quality.onSample(20, 0.0, 32_000))
        assertEquals("Nítida", quality.onSample(20, 0.0, 38_500)?.label)
    }

    @Test
    fun `texto copiado longo e cortado no limite do fio sem quebrar`() {
        fun roundTrip(text: String): String {
            val input = java.io.DataInputStream(java.io.ByteArrayInputStream(Wire.encode(Message.Clipboard(text))))
            return (Wire.read(input) as Message.Clipboard).text
        }
        assertEquals("ç".repeat(30_000), roundTrip("ç".repeat(30_000)))
        assertEquals("ç".repeat(32_767), roundTrip("ç".repeat(40_000)))
        assertEquals("a" + "😀".repeat(10_922), roundTrip("a" + "😀".repeat(20_000)))
        assertEquals("a".repeat(65_535), roundTrip("a".repeat(70_000)))
    }

    @Test
    fun `nome longo de arquivo mantem a extensao`() {
        val name = "Contrato de prestação de serviços assinado em 2026-12-27 (revisado).pdf"
        val input = java.io.DataInputStream(java.io.ByteArrayInputStream(Wire.encode(Message.FileOffer(1, name, 9, "application/pdf"))))
        assertEquals(name, (Wire.read(input) as Message.FileOffer).name)
        val cut = safeFileName("x".repeat(300) + ".jpeg")
        assertEquals(120, cut.length)
        assertEquals("x".repeat(115) + ".jpeg", cut)
    }

    @Test
    fun `descricao da TV so e buscada na propria TV`() {
        fun tv(location: String) = DetectedTv("TV", "192.168.0.9", location)
        assertEquals(9197 to "/dmr?a=1", Ssdp.descriptionTarget(tv("http://192.168.0.9:9197/dmr?a=1")))
        assertEquals(80 to "/", Ssdp.descriptionTarget(tv("http://192.168.0.9")))
        assertNull(Ssdp.descriptionTarget(tv("http://192.168.0.1/admin")))
        assertNull(Ssdp.descriptionTarget(tv("file:///etc/passwd")))
        assertNull(Ssdp.descriptionTarget(tv("nada disso")))
    }

    @Test
    fun `zoom mantem o ponto sob os dedos e nao foge da tela`() {
        val zoom = Zoom().pinch(500f, 500f, 2f, 0f, 0f, 1000f, 1000f)
        assertEquals(2f, zoom.scale)
        val (x, y) = zoom.toImage(500f, 500f)
        assertEquals(500f, x, 0.01f)
        assertEquals(500f, y, 0.01f)
        val dragged = zoom.pinch(500f, 500f, 1f, 5000f, 5000f, 1000f, 1000f)
        assertEquals(0f, dragged.offsetX)
        assertEquals(Zoom(), zoom.pinch(0f, 0f, 0.1f, 0f, 0f, 1000f, 1000f))
    }

    @Test
    fun `cursor do touchpad respeita as bordas`() {
        val cursor = TouchpadCursor()
        cursor.move(10_000f, -10_000f, 1000f, 1000f)
        assertEquals(1f, cursor.x)
        assertEquals(0f, cursor.y)
    }

    @Test
    fun `tres dedos viram botoes do sistema`() {
        val gesture = ThreeFingerGesture()
        gesture.begin(500f, 500f)
        assertNull(gesture.move(510f, 505f, 80f))
        assertEquals(ThreeFinger.BACK, gesture.move(300f, 500f, 80f))
        assertNull(gesture.move(100f, 500f, 80f)) // uma vez só
        gesture.begin(500f, 500f)
        assertEquals(ThreeFinger.NOTIFICATIONS, gesture.move(500f, 700f, 80f))
    }

    @Test
    fun `nome de arquivo recebido e limpo`() {
        assertEquals("foto.jpg", safeFileName("../../foto.jpg"))
        assertEquals("arquivo", safeFileName("..."))
        assertEquals("a b.txt", safeFileName("a b.txt"))
    }

    @Test
    fun `ssdp reconhece TV e monta pacote de acordar`() {
        val response = "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.0.9:9197/dmr\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\nSERVER: Linux UPnP/1.0 Samsung\r\n" +
            "WAKEUP: MAC=AA:BB:CC:DD:EE:FF;Timeout=10\r\n\r\n"
        val tv = Ssdp.parseResponse(response, "192.168.0.9")!!
        assertEquals("AA:BB:CC:DD:EE:FF", tv.mac)
        assertTrue(tv.canWake)
        val described = Ssdp.parseDescription(
            "<root><device><friendlyName>TV da sala</friendlyName><manufacturer>Samsung</manufacturer>" +
                "<modelName>Crystal UHD</modelName></device></root>",
            tv,
        )
        assertEquals("TV da sala", described.name)
        assertEquals("Crystal UHD", described.model)
        val packet = Ssdp.wakePacket(tv.mac)!!
        assertEquals(102, packet.size)
        assertEquals(0xFF.toByte(), packet[0])
        assertEquals(0xAA.toByte(), packet[6])
        assertNull(Ssdp.wakePacket("não é mac"))
        assertNull(Ssdp.parseResponse("HTTP/1.1 200 OK\r\nLOCATION: http://x/\r\nST: urn:other\r\n\r\n", "1.2.3.4"))
    }
}
