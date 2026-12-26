package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCacheTest {
    private val status = VersionStatus(
        current = "1.0.4.7",
        latest = "1.0.4.8",
        min = "1.0.4.0",
        updateAvailable = true,
        unsupported = false,
        downloadUrl = "https://example.com/app.apk",
        checksumUrl = "https://example.com/app.apk.sha256",
    )

    @Test
    fun sameVersionAndServerReusesCache() {
        val raw = encodeUpdateNotice(status, "https://box.example.com/", checkedAt = 123456L)
        val cached = parseUpdateNotice(raw, "1.0.4.7", "https://box.example.com")
        assertNotNull(cached)
        assertEquals(123456L, cached?.checkedAt)
        assertEquals("1.0.4.8", cached?.status?.latest)
        assertEquals("1.0.4.0", cached?.status?.min)
        assertTrue(cached?.status?.updateAvailable == true)
        assertFalse(cached?.status?.unsupported == true)
        assertEquals("https://example.com/app.apk", cached?.status?.downloadUrl)
        assertEquals("https://example.com/app.apk.sha256", cached?.status?.checksumUrl)
    }

    @Test
    fun appUpdateInvalidatesOldUpdateAvailableNotice() {
        // 旧版本检查到 1.0.4.8 可用，安装 1.0.4.8 后启动：旧缓存不得再显示“发现新版本”。
        val raw = encodeUpdateNotice(status, "https://box.example.com", checkedAt = 123456L)
        assertNull(parseUpdateNotice(raw, "1.0.4.8", "https://box.example.com"))
    }

    @Test
    fun serverChangeInvalidatesCache() {
        val raw = encodeUpdateNotice(status, "https://a.example.com", checkedAt = 123456L)
        assertNull(parseUpdateNotice(raw, "1.0.4.7", "https://b.example.com"))
    }

    @Test
    fun invalidOrIncompleteCacheIsIgnored() {
        assertNull(parseUpdateNotice("", "1.0.4.7", ""))
        assertNull(parseUpdateNotice("not json", "1.0.4.7", ""))
        assertNull(parseUpdateNotice("""{"current":"1.0.4.7","server":""}""", "1.0.4.7", ""))
    }

    @Test
    fun githubOnlyNoticeWorksWithoutServer() {
        val raw = encodeUpdateNotice(status.copy(current = "1.0.4.7"), "", checkedAt = 999L)
        val cached = parseUpdateNotice(raw, "1.0.4.7", "")
        assertNotNull(cached)
        assertEquals(999L, cached?.checkedAt)
    }

    @Test
    fun anyAvailableUpdateOrUnsupportedVersionRequiresUpdate() {
        assertTrue(status.requiresUpdate)
        assertTrue(status.copy(updateAvailable = false, unsupported = true).requiresUpdate)
        assertTrue(status.copy(updateAvailable = true, unsupported = true).requiresUpdate)
        assertFalse(status.copy(updateAvailable = false, unsupported = false).requiresUpdate)
    }
}
