package io.github.nabikendo.synand

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import synand.core.SettingsBackup

/** Padronização no aparelho: backup só com ajustes seguros e diagnóstico sem dado pessoal. */
class StandardAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun backupNaoLevaOptInSensivelNemIdentidade() {
        val preferences = Preferences(context)
        val before = preferences.themeMode.value
        try {
            val applied = preferences.importSettings(
                mapOf(
                    "theme_mode" to "AMOLED",
                    "biometric_lock" to "true",
                    "clipboard_sync" to "true",
                    "identity" to "segredo",
                ),
            )
            assertEquals(1, applied)
            assertEquals(ThemeMode.AMOLED, preferences.themeMode.value)
            assertFalse(preferences.exportSettings().containsKey("biometric_lock"))
            assertFalse(preferences.exportSettings().containsKey("clipboard_sync"))
            val decoded = SettingsBackup.decode(SettingsBackup.encode(preferences.exportSettings()))
            assertEquals(preferences.exportSettings(), decoded)
        } finally {
            preferences.setThemeMode(before)
        }
    }

    @Test
    fun diagnosticoNaoTemNomeEnderecoNemIdentificador() {
        val report = diagnosticReport(context)
        assertTrue(report.contains(context.graph.updater.installedVersion))
        assertFalse(report.contains(context.graph.identity.fingerprint))
        assertFalse(report.contains(context.graph.deviceName()))
    }
}
