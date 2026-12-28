package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextLogicTest {

    // Item 4: grupos e perfis

    @Test
    fun `grupo ganha e perde aparelhos sem duplicar`() {
        val group = DeviceGroup("casa", "Casa").withDevice("tv").withDevice("tv").withDevice("tablet")
        assertEquals(setOf("tv", "tablet"), group.deviceIds)
        assertTrue("tv" in group)
        assertEquals(setOf("tablet"), group.withoutDevice("tv").deviceIds)
        assertEquals(group, group.withDevice("  "))
        assertEquals("Grupo", cleanGroupName("   "))
        assertEquals("Sala", group.renamed("  Sala  ").name)
    }

    @Test
    fun `grupos de um aparelho e perfil resolvido com queda segura`() {
        val groups = listOf(
            DeviceGroup("casa", "Casa", setOf("tv")),
            DeviceGroup("trabalho", "Trabalho", setOf("tablet")),
        )
        assertEquals(listOf("casa"), groupsContaining(groups, "tv").map { it.id })
        val profiles = SessionProfile.BUILTINS
        assertEquals("cinema", resolveProfile("casa", mapOf("casa" to "cinema"), profiles).id)
        // Atribuição para perfil apagado e grupo sem atribuição caem no padrão.
        assertEquals("nitida", resolveProfile("casa", mapOf("casa" to "sumiu"), profiles).id)
        assertEquals("nitida", resolveProfile(null, emptyMap(), profiles).id)
        val quality = SessionProfile.builtin("jogo")!!.quality()
        assertEquals(120, quality.maxFps)
        assertEquals(1920, quality.maxLong)
    }

    // Item 9: automação por SSID

    @Test
    fun `ssid vem com aspas e desconhecido vira null`() {
        assertEquals("Casa", normalizeSsid("\"Casa\""))
        assertEquals("Casa", normalizeSsid(" Casa "))
        assertNull(normalizeSsid("<unknown ssid>"))
        assertNull(normalizeSsid(null))
        assertNull(normalizeSsid("\"\""))
    }

    @Test
    fun `automacao dispara so na entrada da rede`() {
        val automation = SsidAutomation(
            listOf(
                SsidRule("Casa", SsidAction.CONNECT, "tv"),
                SsidRule("Trabalho", SsidAction.NOTIFY),
                SsidRule("Quebrada", SsidAction.CONNECT), // sem alvo: inválida, ignorada
            ),
        )
        assertEquals("tv", automation.onSsidChanged("\"Casa\"")?.targetDeviceId)
        assertNull(automation.onSsidChanged("Casa")) // continua na mesma rede
        assertNull(automation.onSsidChanged(null)) // saiu / sem permissão
        assertEquals(SsidAction.CONNECT, automation.onSsidChanged("casa")?.action) // voltou: dispara de novo
        assertEquals(SsidAction.NOTIFY, automation.onSsidChanged("Trabalho")?.action)
        assertNull(automation.onSsidChanged("Quebrada"))
    }

    // Item 17: timer

    @Test
    fun `timer conta pausa retoma e expira`() {
        val timer = CountdownTimer(60_000)
        assertEquals(60_000, timer.remainingMs(0))
        timer.start(1_000)
        assertEquals(45_000, timer.remainingMs(16_000))
        timer.pause(16_000)
        assertEquals(45_000, timer.remainingMs(999_000)) // pausado não anda
        timer.resume(100_000)
        assertFalse(timer.expired(144_999))
        assertTrue(timer.expired(145_000))
        assertEquals(1f, timer.fraction(145_000))
    }

    @Test
    fun `timer aceita tempo extra e formata a contagem`() {
        val timer = CountdownTimer(30_000)
        timer.start(0)
        timer.addTime(30_000, 10_000)
        assertEquals(50_000, timer.remainingMs(10_000))
        timer.addTime(-999_000, 10_000)
        assertEquals(0, timer.remainingMs(10_000))
        assertEquals("0:00", formatCountdown(0))
        assertEquals("0:01", formatCountdown(1))
        assertEquals("12:34", formatCountdown(754_000))
        assertEquals("1:02:03", formatCountdown(3_723_000))
    }

    // Item 28: quiosque

    @Test
    fun `quiosque so libera apps da lista e sai com pin certo`() {
        val policy = KioskPolicy(
            enabled = true,
            allowedPackages = setOf("com.exemplo.loja"),
            pinHash = kioskPinHash("2468", "sal"),
            pinSalt = "sal",
        )
        assertTrue(policy.canEnable)
        assertTrue(kioskAllows(policy, "com.exemplo.loja", "io.github.nabikendo.synand"))
        assertTrue(kioskAllows(policy, "io.github.nabikendo.synand", "io.github.nabikendo.synand"))
        assertFalse(kioskAllows(policy, "com.outro.app", "io.github.nabikendo.synand"))
        assertTrue(kioskAllows(policy.copy(enabled = false), "com.outro.app", "io.github.nabikendo.synand"))
        assertTrue(kioskExitAllowed(policy, "2468"))
        assertFalse(kioskExitAllowed(policy, "2469"))
        assertFalse(kioskExitAllowed(policy, "abc"))
        assertFalse(KioskPolicy(allowedPackages = setOf("x")).canEnable) // sem PIN não liga
        assertTrue(isValidKioskPin("1234"))
        assertFalse(isValidKioskPin("123"))
        assertFalse(isValidKioskPin("123456789"))
    }

    // Item 52: compatibilidade

    @Test
    fun `compatibilidade reconhece aparelho antigo parcial e completo`() {
        val mine = Caps.ALL
        val old = compatibility("0.7.0", mine, DeviceInfo("Antigo", false))
        assertEquals(CompatLevel.BASIC, old.level)
        assertTrue(old.canMirror)
        assertFalse(old.supportsNext)

        val partial = compatibility(
            "0.7.0", mine,
            DeviceInfo("Tablet", true, DeviceKind.TABLET, "0.6.0", Caps.STATUS or Caps.AUDIO),
        )
        assertEquals(CompatLevel.PARTIAL, partial.level)
        assertTrue(partial.missingHere.contains("Recursos da versão nova"))
        assertTrue(partial.notes.isNotEmpty())

        val full = compatibility(
            "0.7.0", mine,
            DeviceInfo("TV", false, DeviceKind.TV, "0.7.0", Caps.ALL),
        )
        assertEquals(CompatLevel.FULL, full.level)
        assertTrue(full.supportsNext)
        assertEquals(listOf("Som", "Arquivos"), capNames(Caps.AUDIO or Caps.FILES))
    }

    // Itens 181/110: nota e percentil

    @Test
    fun `nota de latencia segue os limites e sem medida e null`() {
        assertEquals(LatencyGrade.A, latencyGrade(50.0))
        assertEquals(LatencyGrade.B, latencyGrade(51.0))
        assertEquals(LatencyGrade.C, latencyGrade(150.0))
        assertEquals(LatencyGrade.D, latencyGrade(250.0))
        assertEquals(LatencyGrade.E, latencyGrade(251.0))
        assertNull(latencyGrade(-1.0))
        assertNull(latencyGrade(Double.NaN))
        assertEquals(95.0, percentile((1..100).map { it.toDouble() }, 95.0), 0.001)
        assertEquals(0.0, percentile(emptyList(), 95.0), 0.001)
        assertEquals(20.0, average(listOf(10.0, 20.0, 30.0)), 0.001)
    }

    // Item 63: diagnóstico

    @Test
    fun `diagnostico bom tira nota alta e ruim sugere conserto`() {
        val good = diagnose(
            DiagnosticInput(
                latencyMs = 30, wifiDbm = -45, batteryPercent = 90,
                freeStorageMb = 20_000, freeRamMb = 3_000, temperatureTenths = 320, fps = 60.0,
            ),
        )
        assertEquals(LatencyGrade.A, good.grade)
        assertTrue(good.score >= 90)
        assertEquals(7, good.measuredItems)

        val bad = diagnose(DiagnosticInput(latencyMs = 400, wifiDbm = -85, batteryPercent = 10))
        assertTrue(bad.score < 35)
        assertTrue(bad.suggestions.size >= 3)
        assertEquals(3, bad.measuredItems)
    }

    @Test
    fun `diagnostico sem medida nao inventa nota`() {
        val empty = diagnose(DiagnosticInput())
        assertEquals(0, empty.measuredItems)
        assertEquals(0, empty.score)
        assertTrue(empty.findings.isNotEmpty())
    }

    // Item 79: clipboard automático

    @Test
    fun `clipboard automatico respeita desligado repetido e segredo`() {
        assertEquals(ClipboardDecision.SKIP_DISABLED, clipboardDecision(false, "oi", null))
        assertEquals(ClipboardDecision.SKIP_EMPTY, clipboardDecision(true, "  ", null))
        assertEquals(ClipboardDecision.SEND, clipboardDecision(true, "endereço da reunião", null))
        val hash = clipboardHash("endereço da reunião")
        assertEquals(ClipboardDecision.SKIP_SAME, clipboardDecision(true, "endereço da reunião", hash))
        assertEquals(ClipboardDecision.SKIP_TOO_BIG, clipboardDecision(true, "a".repeat(100), null, maxChars = 50))
        assertEquals(ClipboardDecision.SKIP_SENSITIVE, clipboardDecision(true, "senha: hunter2", null))
        assertEquals(ClipboardDecision.SKIP_SENSITIVE, clipboardDecision(true, "123456", null)) // código solto
        assertTrue(looksLikeSecret("4111 1111 1111 1111")) // cartão válido no Luhn
        assertFalse(looksLikeSecret("4111 1111 1111 1112"))
        assertFalse(looksLikeSecret("reunião às 15h na sala 2"))
    }

    // Item 86: brilho ambiente

    @Test
    fun `brilho ambiente sobe com a luz e nao treme`() {
        assertEquals(0.05f, ambientBrightness(0f), 0.001f)
        assertTrue(ambientBrightness(10f) < ambientBrightness(100f))
        assertTrue(ambientBrightness(100f) < ambientBrightness(10_000f))
        assertEquals(1f, ambientBrightness(50_000f), 0.001f)
        val smoother = BrightnessSmoother(alpha = 0.5f)
        assertEquals(0.2f, smoother.next(0.2f), 0.001f) // primeira leitura vale direto
        assertEquals(0.6f, smoother.next(1f), 0.001f)
        assertNull(brightnessStep(0.50f, 0.52f))
        assertEquals(0.8f, brightnessStep(0.50f, 0.8f))
    }

    // Itens 109/125: baixa latência e 120 Hz

    @Test
    fun `taxa da tela e orcamento do quadro`() {
        assertEquals(listOf(60, 90, 120), supportedRefreshRates(listOf(59.94f, 90f, 120.01f, 60f)))
        assertEquals(120, bestRefreshRate(listOf(60f, 120f), batterySaver = false))
        assertEquals(60, bestRefreshRate(listOf(60f, 120f), batterySaver = true))
        assertEquals(60, bestRefreshRate(emptyList(), batterySaver = false))
        val budget = frameBudget(120)
        assertEquals(1000.0 / 120, budget.frameMs, 0.001)
        assertTrue(budget.encodeBudgetMs + budget.networkBudgetMs < budget.frameMs)
    }

    @Test
    fun `baixa latencia pede quadros na taxa da tela e desce com atraso`() {
        val fast = lowLatencyQuality(120, latencyMs = 30)
        assertEquals(120, fast.maxFps)
        val slow = lowLatencyQuality(120, latencyMs = 300)
        assertEquals(60, slow.maxFps)
        assertTrue(slow.maxLong < fast.maxLong)
        assertEquals(60, lowLatencyQuality(60, latencyMs = 30).maxFps)
    }

    // Item 126: região que mudou

    @Test
    fun `grade aponta so a celula que mudou`() {
        val grid = RegionGrid(cols = 4, rows = 2)
        val frame = ByteArray(40 * 20) { 100 }
        val before = grid.hashes(frame, 40, 20)
        assertTrue(grid.changedCells(before, grid.hashes(frame, 40, 20)).isEmpty())
        assertNull(grid.boundingBox(emptyList()))

        // Mexe num bloco dentro da célula (coluna 2, linha 1) = índice 6.
        for (y in 12 until 18) for (x in 22 until 28) frame[y * 40 + x] = 200.toByte()
        val after = grid.hashes(frame, 40, 20)
        assertEquals(listOf(6), grid.changedCells(before, after))
        assertEquals(GridRect(2, 1, 3, 2), grid.boundingBox(listOf(6)))
        assertEquals(1f / 8, grid.changedRatio(before, after), 0.001f)
        // Grade de outro tamanho conta como mudou tudo.
        assertEquals(8, grid.changedCells(IntArray(3), after).size)
    }

    // Item 38: frases comuns

    @Test
    fun `frases comuns traduzem entre pt en e es e o resto e null`() {
        assertEquals("thank you", Phrasebook.translate("Obrigado!", "pt-BR", "en"))
        assertEquals("gracias", Phrasebook.translate("obrigado", "pt", "es"))
        assertEquals("obrigado", Phrasebook.translate("Thank you", "en", "pt"))
        assertEquals("dónde está el baño", Phrasebook.translate("where is the bathroom", "en", "es"))
        assertNull(Phrasebook.translate("o relatório ficou pronto ontem à noite", "pt", "en"))
        assertNull(Phrasebook.translate("obrigado", "pt", "fr"))
        assertTrue(Phrasebook.knows("bom dia"))
        assertFalse(Phrasebook.knows("qualquer outra coisa"))
        assertEquals(Phrasebook.phraseCount, Phrasebook.phrases("pt").size)
        assertTrue(Phrasebook.phraseCount >= 40)
    }

    // Item 56: idiomas

    @Test
    fun `idiomas suportados reconhecem regiao e rtl`() {
        assertEquals("Português", languageFor("pt-BR")?.nativeName)
        assertEquals("en", languageFor("EN_us")?.code)
        assertNull(languageFor("xx"))
        assertNull(languageFor(null))
        assertTrue(isRtlLanguage("ar-EG"))
        assertFalse(isRtlLanguage("pt"))
        assertTrue(SUPPORTED_LANGUAGES.size >= 20)
        assertEquals(SUPPORTED_LANGUAGES.size, SUPPORTED_LANGUAGES.map { it.code }.distinct().size)
    }
}
