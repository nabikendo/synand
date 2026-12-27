package synand.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val identity = Identity.generate()

    @Test
    fun `identidade sobrevive a salvar e carregar`() {
        val copy = Identity.decode(identity.encode())
        assertEquals(identity.fingerprint, copy.fingerprint)
        assertArrayEquals(identity.privateKey.encoded, copy.privateKey.encoded)
    }

    @Test
    fun `qr code vai e volta com acentos e simbolos`() {
        val code = PairingCode("Tablet da Zoé & cia = 100%", listOf("192.168.0.10", "10.0.0.2"), 47800, identity.fingerprint, ByteArray(16) { it.toByte() })
        val parsed = PairingCode.parse(code.toUri())!!
        assertEquals(code.name, parsed.name)
        assertEquals(code.hosts, parsed.hosts)
        assertEquals(47800, parsed.port)
        assertEquals(identity.fingerprint, parsed.fingerprint)
        assertArrayEquals(code.token, parsed.token)
    }

    @Test
    fun `qr codes de outras coisas sao ignorados`() {
        val valid = PairingCode("A", listOf("10.0.0.2"), 47800, identity.fingerprint, ByteArray(16)).toUri()
        assertNotNull(PairingCode.parse(valid))
        for (text in listOf(
            "", "https://example.com/?v=1", "WIFI:S:casa;T:WPA;P:123;;", "synand://pair", "synand://pair?v=1",
            valid.replace("v=1", "v=2"), valid.replace("p=47800", "p=0"), valid.replace("p=47800", "p=abc"),
            valid.replace("h=10.0.0.2", "h="), valid.substringBeforeLast("&t="), valid.replace("f=", "f=!"),
            valid.replace("n=A", "n=%ZZ"),
        )) assertNull(text, PairingCode.parse(text))
    }

    @Test
    fun `senha do qr code vale uma vez e expira`() {
        var now = 0L
        val tokens = PairingTokens({ now }, lifetimeMs = 1000)
        val first = tokens.issue()
        assertFalse(tokens.redeem(ByteArray(16)))
        assertTrue(tokens.redeem(first))
        assertFalse(tokens.redeem(first))

        val second = tokens.issue()
        now = 1000
        assertFalse(tokens.redeem(second))

        val third = tokens.issue()
        tokens.revoke()
        assertFalse(tokens.redeem(third))
    }

    @Test
    fun `nome recebido e limpo`() {
        assertEquals("Meu tablet", cleanName(" Meu\u0000 tablet\n"))
        assertEquals("Aparelho", cleanName("\n\t"))
        assertEquals(48, cleanName("x".repeat(500)).length)
    }
}
