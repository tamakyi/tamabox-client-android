package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyFileTest {
    @Test
    fun parse_validKey() {
        val json = """
            {"version":1,"server":"https://box.example.com/","token":" tbk_abc ","device":"我的手机"}
        """.trimIndent()
        val key = KeyFiles.parse(json)
        assertEquals("https://box.example.com", key.server)
        assertEquals("tbk_abc", key.token)
        assertEquals("我的手机", key.device)
        assertEquals(1, key.version)
    }

    @Test
    fun parse_stripsBom() {
        val key = KeyFiles.parse("\uFEFF{\"version\":1,\"server\":\"https://box.example.com\",\"token\":\"tbk_x\"}")
        assertEquals("tbk_x", key.token)
    }

    @Test
    fun parse_rejectsBadVersionTokenAndTarget() {
        assertThrows(KeyFileException::class.java) {
            KeyFiles.parse("""{"version":2,"server":"https://a.example","token":"t"}""")
        }
        assertThrows(KeyFileException::class.java) {
            KeyFiles.parse("""{"version":1,"server":"https://a.example","token":"  "}""")
        }
        assertThrows(KeyFileException::class.java) {
            KeyFiles.parse("""{"version":1,"server":"https://a.example","token":"t","target":"//evil.example"}""")
        }
        assertThrows(KeyFileException::class.java) {
            KeyFiles.parse("not json")
        }
    }

    @Test
    fun serverUrl_requiresHttpsExceptLoopback() {
        assertEquals("https://box.example.com", KeyFiles.validateServerUrl(" https://box.example.com/ "))
        assertEquals("http://127.0.0.1:5877", KeyFiles.validateServerUrl("http://127.0.0.1:5877"))
        assertEquals("http://localhost:5877", KeyFiles.validateServerUrl("http://localhost:5877"))
        assertEquals("http://[::1]:5877", KeyFiles.validateServerUrl("http://[::1]:5877"))
        assertThrows(KeyFileException::class.java) { KeyFiles.validateServerUrl("http://box.example.com") }
        assertThrows(KeyFileException::class.java) { KeyFiles.validateServerUrl("ftp://box.example.com") }
        assertThrows(KeyFileException::class.java) { KeyFiles.validateServerUrl("https://user:pass@box.example.com") }
        assertThrows(KeyFileException::class.java) { KeyFiles.validateServerUrl("https://box.example.com?x=1") }
        assertThrows(KeyFileException::class.java) { KeyFiles.validateServerUrl("not-a-url") }
    }

    @Test
    fun externalUrl_onlyHttpHttpsMailto() {
        assertEquals("https://example.com/a", KeyFiles.allowedExternalUrl("https://example.com/a"))
        assertEquals("mailto:a@b.example", KeyFiles.allowedExternalUrl("mailto:a@b.example"))
        assertNull(KeyFiles.allowedExternalUrl("javascript:alert(1)"))
        assertNull(KeyFiles.allowedExternalUrl("file:///etc/passwd"))
        assertNull(KeyFiles.allowedExternalUrl("intent://x"))
        assertNull(KeyFiles.allowedExternalUrl(""))
    }

    @Test
    fun compareVersions_behavesLikeDesktop() {
        assertEquals(-1, ApiClient.compareVersions("1.0.0", "1.0.1"))
        assertEquals(0, ApiClient.compareVersions("v1.2", "1.2.0"))
        assertEquals(1, ApiClient.compareVersions("2.0.0", "1.9.9"))
        // 与桌面端 parseVersionSegments 一致：预发布后缀在 '-' 处截断，按 1.2.3 比较
        assertEquals(0, ApiClient.compareVersions("1.2.3-rc1", "1.2.3"))
        assertEquals(listOf(1, 2, 3), ApiClient.parseVersionSegments("v1.2.3-beta+4"))
        assertTrue(ApiClient.compareVersions("1.10.0", "1.9.0") > 0)
    }
}
