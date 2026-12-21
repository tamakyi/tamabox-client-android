package one.shiroko.tamabox.client.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StaticAssetsTest {
    private fun sha256(data: String): String = StaticManifestRules.sha256Hex(data.toByteArray(Charsets.UTF_8))

    private fun manifestJson(
        version: String,
        files: Map<String, String>,
        digestOverride: String? = null,
        extraEntry: JSONObject? = null,
    ): String {
        val entries = HashMap<String, StaticManifestFile>()
        files.forEach { (name, content) ->
            entries[name] = StaticManifestFile(content.toByteArray(Charsets.UTF_8).size.toLong(), sha256(content))
        }
        val digest = digestOverride ?: StaticManifestRules.computeDigest(entries)
        val filesObj = JSONObject()
        entries.forEach { (name, f) ->
            filesObj.put(name, JSONObject().put("size", f.size).put("sha256", f.sha256))
        }
        extraEntry?.let { filesObj.put("extra.css", it) }
        return JSONObject()
            .put("version", version)
            .put("digest", digest)
            .put("files", filesObj)
            .toString()
    }

    @Test
    fun digestMatchesServerAlgorithm() {
        // 服务端：路径字典序，每行「path\0sha256\0size\n」
        val entries = mapOf(
            "css/base.css" to StaticManifestFile(15, sha256("body{color:red}")),
            "js/app.js" to StaticManifestFile(9, sha256("console.log(1,2)")),
        )
        val expectedBytes = (
            "css/base.css\u0000${entries.getValue("css/base.css").sha256}\u000015\n" +
                "js/app.js\u0000${entries.getValue("js/app.js").sha256}\u00009\n"
            ).toByteArray(Charsets.UTF_8)
        assertEquals(StaticManifestRules.sha256Hex(expectedBytes), StaticManifestRules.computeDigest(entries))
        // 顺序无关
        assertEquals(
            StaticManifestRules.computeDigest(entries),
            StaticManifestRules.computeDigest(entries.entries.reversed().associate { it.key to it.value }),
        )
    }

    @Test
    fun parseManifestAcceptsValidAndRejectsTampered() {
        val raw = manifestJson("20261220b", mapOf("css/base.css" to "body{}", "js/global.js" to "console.log(1)"))
        val m = StaticManifestRules.parseManifest(raw)
        assertEquals("20261220b", m.version)
        assertEquals(2, m.files.size)
        assertEquals(6, m.files.getValue("css/base.css").size)

        val badDigest = manifestJson("20261220b", mapOf("css/base.css" to "body{}"), digestOverride = "0".repeat(64))
        assertThrows { StaticManifestRules.parseManifest(badDigest) }

        val badSha = manifestJson("20261220b", mapOf("css/base.css" to "body{}"))
            .replace(sha256("body{}"), "z".repeat(64))
        assertThrows { StaticManifestRules.parseManifest(badSha) }
    }

    @Test
    fun parseManifestRejectsUnsafePathsAndOversize() {
        val raw = manifestJson("v1", mapOf("css/base.css" to "body{}"))
        val obj = JSONObject(raw)
        val digest = obj.getString("digest")
        for (badPath in listOf("../evil.css", "/abs.css", "a/../b.css", "a//b.css", ".hidden", "a\\b.css")) {
            val files = JSONObject().put(badPath, JSONObject().put("size", 1).put("sha256", sha256("x")))
            val tampered = JSONObject().put("version", "v1").put("digest", digest).put("files", files).toString()
            assertThrows("应拒绝路径 $badPath") { StaticManifestRules.parseManifest(tampered) }
        }
        val oversize = manifestJson(
            "v1",
            mapOf("css/base.css" to "body{}"),
            extraEntry = JSONObject().put("size", StaticManifestRules.MAX_FILE_SIZE + 1).put("sha256", sha256("x")),
        )
        assertThrows { StaticManifestRules.parseManifest(oversize) }
        assertThrows { StaticManifestRules.parseManifest("not json") }
    }

    @Test
    fun versionAndDigestValidation() {
        assertTrue(StaticManifestRules.validBundleVersion("20261220b"))
        assertTrue(StaticManifestRules.validBundleVersion("v1.2.3_x"))
        assertFalse(StaticManifestRules.validBundleVersion(""))
        assertFalse(StaticManifestRules.validBundleVersion(".hidden"))
        assertFalse(StaticManifestRules.validBundleVersion("a/b"))
        assertFalse(StaticManifestRules.validBundleVersion("a".repeat(65)))
        assertTrue(StaticManifestRules.validHexSha256("a".repeat(64)))
        assertFalse(StaticManifestRules.validHexSha256("A".repeat(64)))
        assertFalse(StaticManifestRules.validHexSha256("a".repeat(63)))
        assertEquals("20261220b-0123456789ab", StaticManifestRules.bundleDirName("20261220b", "0123456789abcdef".repeat(4)))
    }

    @Test
    fun relativePathOfRejectsEncodedAndNonStatic() {
        val ok = "https://box.example.org/static/css/base.css?v=20261220b".toHttpUrl()
        assertEquals("css/base.css", StaticMirror.relativePathOf(ok))
        assertNull(StaticMirror.relativePathOf("https://box.example.org/api/v1/client/version".toHttpUrl()))
        assertNull(StaticMirror.relativePathOf("https://box.example.org/static/../secret.css".toHttpUrl()))
        val encoded = "https://box.example.org/static/css%2Fbase.css?v=1".toHttpUrl()
        assertNull(StaticMirror.relativePathOf(encoded))
        assertNotNull(StaticMirror.relativePathOf("https://box.example.org/static/js/global.js".toHttpUrl()))
    }

    private fun assertThrows(message: String? = null, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            return
        }
        throw AssertionError(message ?: "预期抛出异常但没有抛出")
    }
}
