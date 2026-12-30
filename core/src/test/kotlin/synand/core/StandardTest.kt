package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardTest {
    @Test
    fun `tela rapida pede a maior taxa ate 120`() {
        assertEquals(120f, pickRefreshRate(listOf(60f, 90f, 120f), enabled = true, powerSaver = false))
        assertEquals(90f, pickRefreshRate(listOf(60f, 90f), enabled = true, powerSaver = false))
        assertEquals(120f, pickRefreshRate(listOf(60f, 144f), enabled = true, powerSaver = false))
    }

    @Test
    fun `aparelho de 60 economia e ajuste desligado nao pedem nada`() {
        assertNull(pickRefreshRate(listOf(60f), enabled = true, powerSaver = false))
        assertNull(pickRefreshRate(emptyList(), enabled = true, powerSaver = false))
        assertNull(pickRefreshRate(listOf(120f), enabled = true, powerSaver = true))
        assertNull(pickRefreshRate(listOf(120f), enabled = false, powerSaver = false))
    }

    @Test
    fun `busca ignora acento e caixa e exige todas as palavras`() {
        assertTrue(matchesSearch("diagnostico", "Diagnóstico", "O que pode derrubar a conexão"))
        assertTrue(matchesSearch("TELA apagada", "Privacidade na tela", "A tela apagada do outro"))
        assertFalse(matchesSearch("tela som", "Privacidade na tela", "Apagar a tela"))
        assertTrue(matchesSearch("", "Qualquer coisa"))
        assertTrue(matchesSearch("  ", "Qualquer coisa"))
    }

    @Test
    fun `backup de ajustes vai e volta`() {
        val settings = mapOf(
            "style" to "GLASS",
            "theme_mode" to "AMOLED",
            "device_name" to "Tablet da \"sala\"\n2",
            "biometric_lock" to "true",
        )
        assertEquals(settings, SettingsBackup.decode(SettingsBackup.encode(settings)))
    }

    @Test
    fun `backup recusa arquivo de outro app e lixo`() {
        assertNull(SettingsBackup.decode("não é json"))
        assertNull(SettingsBackup.decode("""{"app":"outro","kind":"settings","version":1,"settings":{}}"""))
        assertNull(SettingsBackup.decode("""{"app":"synand","kind":"settings","version":2,"settings":{}}"""))
        assertNull(SettingsBackup.decode("""{"app":"synand","kind":"settings","version":1,"settings":{"Chave Ruim":"x"}}"""))
        assertNull(SettingsBackup.decode("""{"app":"synand","kind":"settings","version":1,"settings":{"style":3}}"""))
        assertEquals(emptyMap<String, String>(), SettingsBackup.decode(SettingsBackup.encode(emptyMap())))
    }

    @Test
    fun `diagnostico so tem fatos sem dado pessoal`() {
        val facts = DiagnosticFacts(
            appVersion = "0.11.0", androidVersion = "16", deviceKind = "PHONE",
            pairedCount = 2, onlineCount = 1, refreshRateHz = 120,
            powerSaver = false, ecoMode = "AUTO", themeMode = "SYSTEM",
            checks = listOf("check_acessibilidade" to "OK"),
        )
        val lines = facts.lines()
        assertEquals("app" to "0.11.0", lines.first())
        assertTrue(lines.contains("paired" to "2"))
        assertTrue(lines.none { (key, _) -> "name" in key || "ip" in key || "ssid" in key || "fingerprint" in key })
    }

    @Test
    fun `novidades so para quem atualizou`() {
        assertFalse(shouldShowWhatsNew(null, "0.11.0"))
        assertFalse(shouldShowWhatsNew("", "0.11.0"))
        assertFalse(shouldShowWhatsNew("0.11.0", "0.11.0"))
        assertFalse(shouldShowWhatsNew("0.12.0", "0.11.0"))
        assertTrue(shouldShowWhatsNew("0.10.1", "0.11.0"))
    }

    @Test
    fun `economia do android conta menos para quem desligou`() {
        assertTrue(savesBattery(EcoMode.AUTO, 90, false, 90, false, powerSaver = true))
        assertFalse(savesBattery(EcoMode.OFF, 90, false, 90, false, powerSaver = true))
        assertFalse(savesBattery(EcoMode.AUTO, 90, false, 90, false, powerSaver = false))
    }
}
