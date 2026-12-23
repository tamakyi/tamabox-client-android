package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFilesTest {
    @Test
    fun sanitizeNameReplacesIllegalCharactersAndKeepsExtension() {
        val name = ExportFiles.sanitizeName("vote:2026/01*?.csv", "fallback.csv")
        assertFalse(name.contains(':'))
        assertFalse(name.contains('/'))
        assertFalse(name.contains('*'))
        assertFalse(name.contains('?'))
        assertTrue(name.endsWith(".csv"))
    }

    @Test
    fun sanitizeNameFallsBackForBlankInput() {
        assertEquals("fallback.csv", ExportFiles.sanitizeName("   ", "fallback.csv"))
        assertEquals("fallback.csv", ExportFiles.sanitizeName("...", "fallback.csv"))
    }
}
