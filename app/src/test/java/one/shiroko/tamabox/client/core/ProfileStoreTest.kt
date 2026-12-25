package one.shiroko.tamabox.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeCipher : SecretCipher {
        override fun encode(plain: ByteArray): ByteArray = "FENC".toByteArray() + plain
        override fun decode(raw: ByteArray): ByteArray {
            val magic = "FENC".toByteArray()
            return if (raw.size >= magic.size && raw.copyOfRange(0, magic.size).contentEquals(magic)) {
                raw.copyOfRange(magic.size, raw.size)
            } else {
                raw
            }
        }
    }

    private fun key(vararg token: String): KeyFile = KeyFile(
        version = 1,
        server = "https://box.example.com",
        token = token.first(),
        device = "设备-${token.first()}",
    )

    @Test
    fun addActivateDeleteAndPersistence() {
        val file = tmp.newFile("client.key")
        val manager = ProfileManager(file, FakeCipher())
        assertNull(manager.active())
        assertNotNull(manager.message())

        assertNull(manager.addProfile(key("tbk_a")))
        assertNull(manager.addProfile(key("tbk_b")))
        assertEquals(2, manager.profiles().size)
        // 新添加的站点成为激活站点
        assertEquals("tbk_b", manager.active()?.token)

        val first = manager.profiles().first()
        assertNull(manager.activate(first.id))
        assertEquals("tbk_a", manager.active()?.token)

        // 重新加载文件：配置仍然存在（落盘加密 + 解析正确）
        val reloaded = ProfileManager(file, FakeCipher())
        assertEquals(2, reloaded.profiles().size)
        assertEquals("tbk_a", reloaded.active()?.token)
        // 文件不是明文 JSON
        val rawText = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue(rawText.startsWith("FENC"))

        // 按 server+token 去重：同密钥再次导入更新设备名且不新增条目
        assertNull(manager.addProfile(key("tbk_a").copy(device = "新名字")))
        assertEquals(2, manager.profiles().size)
        assertEquals("新名字", manager.active()?.device)

        // 删除激活站点后自动切换到剩余站点
        assertNull(manager.delete(first.id))
        assertEquals(1, manager.profiles().size)
        assertEquals("tbk_b", manager.active()?.token)
        // 仍有剩余站点时不能显示「还没有导入客户端密钥」
        assertEquals("", manager.message())

        // 删除最后一个站点：本地密钥文件被移除
        assertNull(manager.delete(manager.active()!!.id))
        assertNull(manager.active())
        assertTrue(!file.exists())
    }

    @Test
    fun resetActive_onlyRemovesInvalidSite() {
        val file = tmp.newFile("client.key")
        val manager = ProfileManager(file, FakeCipher())
        assertNull(manager.addProfile(key("tbk_a")))
        assertNull(manager.addProfile(key("tbk_b")))
        val activeId = manager.active()!!.id

        assertNull(manager.resetActive())
        assertEquals(1, manager.profiles().size)
        assertNotNull(manager.active())
        assertTrue(manager.active()!!.id != activeId)
        assertTrue(manager.message().contains("已切换到其他站点"))
    }

    @Test
    fun parseLegacyV1Store() {
        val legacy = """{"version":1,"server":"https://box.example.com","token":"tbk_legacy","device":"旧版"}"""
        val store = ProfileStoreFile.parse(legacy)
        assertEquals(1, store.profiles.size)
        assertEquals("tbk_legacy", store.activeProfile()?.token)
        assertTrue(store.activeProfile()?.id?.isNotEmpty() == true)
    }

    @Test
    fun resetIfActiveOnlyRemovesMatchingActiveKey() {
        val file = tmp.newFile("client.key")
        val manager = ProfileManager(file, FakeCipher())
        assertNull(manager.addProfile(key("tbk_a")))
        assertNull(manager.addProfile(key("tbk_b")))
        val first = manager.profiles().first { it.token == "tbk_a" }
        val second = manager.profiles().first { it.token == "tbk_b" }
        assertEquals("tbk_b", manager.active()?.token)

        // 延迟到达的旧站点 401 不得删掉后来切换激活的新站点。
        assertNull(manager.resetIfActive(first.id, first.token))
        assertEquals(2, manager.profiles().size)
        assertEquals("tbk_b", manager.active()?.token)
        assertNull(manager.resetIfActive(second.id, "wrong-token"))
        assertEquals("tbk_b", manager.active()?.token)

        assertNull(manager.resetIfActive(second.id, second.token))
        assertEquals(1, manager.profiles().size)
        assertEquals("tbk_a", manager.active()?.token)
    }
}
