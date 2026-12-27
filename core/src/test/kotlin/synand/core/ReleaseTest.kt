package synand.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private fun releaseJson(
        tag: String = "v0.2.0",
        assetName: String = "Synand-0.2.0.apk",
        url: String = "https://github.com/nabikendo/synand/releases/download/v0.2.0/Synand-0.2.0.apk",
        size: Long = 12_345_678,
        extra: String = "",
        assetExtra: String = "",
    ) = """
        {
          "tag_name": "$tag",
          "name": "Synand 0.2.0",
          "draft": false,
          "prerelease": false,
          "body": "Synand 0.2.0\n\nNovidades \"boas\" e barra \\ fim.",
          $extra
          "assets": [
            {"name": "notas.txt", "size": 10, "browser_download_url": "https://github.com/x"},
            {
              "name": "$assetName",
              "size": $size,
              "digest": "sha256:${"a".repeat(64)}",
              $assetExtra
              "browser_download_url": "$url"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `versao nova e comparada por numero, nao por texto`() {
        assertTrue(ReleasePolicy.isNewerVersion("0.2.0", "0.1.0"))
        assertTrue(ReleasePolicy.isNewerVersion("0.10.0", "0.9.9"))
        assertTrue(ReleasePolicy.isNewerVersion("1.0.0", "0.99.99"))
        assertFalse(ReleasePolicy.isNewerVersion("0.1.0", "0.1.0"))
        assertFalse(ReleasePolicy.isNewerVersion("0.1.0", "0.2.0"))
        assertFalse(ReleasePolicy.isNewerVersion("0.2", "0.1.0"))
        assertFalse(ReleasePolicy.isNewerVersion("0.2.0-beta", "0.1.0"))
        assertFalse(ReleasePolicy.isNewerVersion("", "0.1.0"))
    }

    @Test
    fun `consulta respeita o intervalo de 12 horas`() {
        val hour = 60L * 60 * 1000
        assertTrue(ReleasePolicy.shouldCheck(0, 1_000))
        assertFalse(ReleasePolicy.shouldCheck(1_000, 1_000 + 11 * hour))
        assertTrue(ReleasePolicy.shouldCheck(1_000, 1_000 + 12 * hour))
        // Relógio ajustado para trás não pode calar a consulta para sempre.
        assertTrue(ReleasePolicy.shouldCheck(10_000, 1_000))
    }

    @Test
    fun `mais tarde cala so aquela versao, por um dia`() {
        val hour = 60L * 60 * 1000
        assertTrue(ReleasePolicy.isDismissed("0.2.0", 1_000, "0.2.0", 1_000 + 23 * hour))
        assertFalse(ReleasePolicy.isDismissed("0.2.0", 1_000, "0.2.0", 1_000 + 24 * hour))
        assertFalse(ReleasePolicy.isDismissed("0.2.0", 1_000, "0.3.0", 1_000 + hour))
        assertFalse(ReleasePolicy.isDismissed(null, 0, "0.2.0", 1_000))
    }

    @Test
    fun `release nova vira oferta com apk e resumo`() {
        val offer = ReleasePolicy.parseLatestRelease(releaseJson(), "0.1.0")!!
        assertEquals("0.2.0", offer.version)
        assertEquals(12_345_678L, offer.apkSize)
        assertEquals("a".repeat(64), offer.sha256)
        assertTrue(offer.notes.contains("Novidades \"boas\""))
    }

    @Test
    fun `release igual, antiga, rascunho ou pre-lancamento nao oferece nada`() {
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(), "0.2.0"))
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(tag = "v0.1.0"), "0.1.0"))
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(extra = "\"draft\": true,"), "0.1.0"))
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(extra = "\"prerelease\": true,"), "0.1.0"))
        assertNull(ReleasePolicy.parseLatestRelease("não é json", "0.1.0"))
        assertNull(ReleasePolicy.parseLatestRelease("{}", "0.1.0"))
    }

    @Test
    fun `apk fora do padrao de publicacao e recusado`() {
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(assetName = "outro.apk"), "0.1.0"))
        assertNull(
            ReleasePolicy.parseLatestRelease(
                releaseJson(url = "https://example.com/Synand-0.2.0.apk"), "0.1.0",
            ),
        )
        assertNull(
            ReleasePolicy.parseLatestRelease(
                releaseJson(url = "http://github.com/nabikendo/synand/releases/download/v0.2.0/Synand-0.2.0.apk"),
                "0.1.0",
            ),
        )
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(size = 0), "0.1.0"))
        assertNull(ReleasePolicy.parseLatestRelease(releaseJson(size = 500_000_000), "0.1.0"))
    }

    @Test
    fun `assinatura igual ou rotacao declarada passa, troca nao`() {
        assertTrue(ReleasePolicy.signatureAllowed(setOf("a"), setOf("a"), setOf("a")))
        assertTrue(ReleasePolicy.signatureAllowed(setOf("a"), setOf("b"), setOf("a", "b")))
        assertFalse(ReleasePolicy.signatureAllowed(setOf("a"), setOf("b"), setOf("b")))
        assertFalse(ReleasePolicy.signatureAllowed(setOf("a"), emptySet(), emptySet()))
        assertFalse(ReleasePolicy.signatureAllowed(setOf("a", "b"), setOf("c"), setOf("a", "b", "c")))
    }
}
