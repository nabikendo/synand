package synand.core

import org.junit.Test
import org.junit.Assert.assertEquals
import java.util.Locale

class FormatBytesTest {
    @Test
    fun `tamanho segue o idioma e dispensa casas vazias`() {
        val portuguese = Locale.forLanguageTag("pt-BR")
        assertEquals("500 MB", formatBytes(500L * 1024 * 1024, portuguese))
        assertEquals("1,5 KB", formatBytes(1536, portuguese))
        assertEquals("1.5 KB", formatBytes(1536, Locale.US))
        assertEquals("2,25 GB", formatBytes(2304L * 1024 * 1024, portuguese))
    }
}
