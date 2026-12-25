package one.shiroko.tamabox.client.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 本地密钥存储的加解密接口：Android 上用 Keystore AES-GCM，单测可注入假实现。 */
interface SecretCipher {
    fun encode(plain: ByteArray): ByteArray
    fun decode(raw: ByteArray): ByteArray
}

/**
 * Android Keystore AES-256-GCM 实现（替代桌面端 DPAPI）。
 * 密钥不可导出、与设备绑定；密文前缀 "TBKEYS1\n" + 12 字节 nonce + 密文/tag。
 * 无前缀输入按明文 JSON 读取（平滑升级/调试导入）。
 */
class AndroidSecretCipher : SecretCipher {
    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE)
        ks.load(null)
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encode(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val nonce = cipher.iv
        val sealed = cipher.doFinal(plain)
        return MAGIC.toByteArray(Charsets.UTF_8) + nonce + sealed
    }

    override fun decode(raw: ByteArray): ByteArray {
        val magic = MAGIC.toByteArray(Charsets.UTF_8)
        if (raw.size > magic.size + NONCE_SIZE && raw.copyOfRange(0, magic.size).contentEquals(magic)) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val nonce = raw.copyOfRange(magic.size, magic.size + NONCE_SIZE)
            val sealed = raw.copyOfRange(magic.size + NONCE_SIZE, raw.size)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, nonce))
            return cipher.doFinal(sealed)
        }
        return raw
    }

    private companion object {
        const val MAGIC = "TBKEYS1\n"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "tamabox-client-store"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
    }
}

/** 本地配置落盘结构（与桌面端 store.go 的 profileStoreFile v2 同构，兼容旧版 v1 单密钥 JSON）。 */
data class ProfileStoreFile(
    var version: Int = CURRENT_VERSION,
    var active: String = "",
    val profiles: MutableList<KeyFile> = mutableListOf(),
) {
    fun activeProfile(): KeyFile? = profiles.firstOrNull { it.id == active } ?: profiles.firstOrNull()

    fun clone(): ProfileStoreFile =
        ProfileStoreFile(version, active, profiles.map { it.copy() }.toMutableList())

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", version)
        if (active.isNotEmpty()) put("active", active)
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
    }

    companion object {
        const val CURRENT_VERSION = 2

        fun newProfileId(): String {
            val bytes = ByteArray(8)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /** 解析落盘明文：v1 单密钥自动迁移为单站点配置；v2 补齐缺失/重复 ID。 */
        fun parse(text: String): ProfileStoreFile {
            val cleaned = text.removePrefix("\uFEFF").trim()
            if (cleaned.isEmpty()) return ProfileStoreFile()
            val probe = try {
                JSONObject(cleaned)
            } catch (e: Exception) {
                throw KeyFileException("密钥文件不是有效的 JSON")
            }
            return when (val version = probe.optInt("version", 0)) {
                1 -> {
                    val key = KeyFiles.parse(cleaned).copy(id = newProfileId())
                    ProfileStoreFile(CURRENT_VERSION, key.id, mutableListOf(key))
                }
                CURRENT_VERSION -> {
                    val arr = probe.optJSONArray("profiles") ?: JSONArray()
                    val seen = mutableSetOf<String>()
                    val out = mutableListOf<KeyFile>()
                    for (i in 0 until arr.length()) {
                        var key = KeyFiles.parse(arr.getJSONObject(i))
                        if (key.id.isEmpty() || seen.contains(key.id)) {
                            key = key.copy(id = newProfileId())
                        }
                        seen.add(key.id)
                        out.add(key)
                    }
                    var active = probe.optString("active", "")
                    if (out.isEmpty()) active = ""
                    if (out.isNotEmpty() && !seen.contains(active)) active = out.first().id
                    ProfileStoreFile(CURRENT_VERSION, active, out)
                }
                else -> throw KeyFileException("不支持的密钥文件版本：$version")
            }
        }
    }
}

/**
 * 多站点配置管理（移植自桌面端 store.go 的 profileManager）：
 * 增删切换、按 server+token 去重、密钥失效时 ResetActive 只移除失效站点并切到下一个。
 * 每次变更同步落盘（原子写 + 加密）。
 */
class ProfileManager(
    private val file: File,
    private val cipher: SecretCipher,
) {
    private var data: ProfileStoreFile = ProfileStoreFile()
    private var message: String = ""

    init {
        loadInitial()
    }

    private fun loadInitial() {
        if (!file.exists()) {
            message = "还没有导入客户端密钥。"
            return
        }
        try {
            val plain = cipher.decode(file.readBytes())
            data = ProfileStoreFile.parse(String(plain, Charsets.UTF_8))
            if (data.activeProfile() == null) message = "还没有导入客户端密钥。"
        } catch (e: Exception) {
            message = "已保存的密钥文件无法读取：${e.message ?: "未知错误"}"
        }
    }

    @Synchronized
    fun active(): KeyFile? = data.activeProfile()?.copy()

    @Synchronized
    fun activeId(): String = data.activeProfile()?.id ?: ""

    @Synchronized
    fun profiles(): List<KeyFile> = data.profiles.map { it.copy() }

    @Synchronized
    fun message(): String = message

    /** 添加/更新站点；返回 null 表示成功，否则为错误消息。成功后自动设为激活站点。 */
    @Synchronized
    fun addProfile(input: KeyFile): String? {
        val next = data.clone()
        var key = input.copy(
            device = input.device.trim(),
            target = input.target.trim(),
            server = input.server.trimEnd('/'),
        )
        val existingIdx = next.profiles.indexOfFirst { it.server == key.server && it.token == key.token }
        if (existingIdx >= 0) {
            val existing = next.profiles[existingIdx]
            next.profiles[existingIdx] = existing.copy(device = key.device, target = key.target)
            key = key.copy(id = existing.id)
        } else {
            if (key.id.isEmpty()) key = key.copy(id = ProfileStoreFile.newProfileId())
            if (next.profiles.any { it.id == key.id }) key = key.copy(id = ProfileStoreFile.newProfileId())
            next.profiles.add(key)
        }
        next.version = ProfileStoreFile.CURRENT_VERSION
        next.active = key.id
        return saveOrError(next)
    }

    @Synchronized
    fun activate(id: String): String? {
        val next = data.clone()
        if (next.profiles.none { it.id == id }) return "找不到该站点配置"
        next.active = id
        return saveOrError(next)
    }

    /** 删除站点；返回 null 表示成功（调用方用 profiles().isEmpty() 判断是否已清空）。 */
    @Synchronized
    fun delete(id: String): String? {
        val next = data.clone()
        val kept = next.profiles.filter { it.id != id }.toMutableList()
        if (kept.size == next.profiles.size) return "找不到该站点配置"
        next.profiles.clear()
        next.profiles.addAll(kept)
        if (next.active == id) next.active = kept.firstOrNull()?.id ?: ""
        if (kept.isEmpty()) {
            if (file.exists() && !file.delete()) return "删除本地密钥文件失败"
            data = next
            message = "还没有导入客户端密钥。"
            return null
        }
        return saveOrError(next)
    }

    /**
     * 服务端明确判定当前站点密钥失效后的本机重置：只移除失效站点，其他站点保留并自动切换。
     * 注意：只有 401 才能调用；网络错误/503 不应清理本地密钥。
     */
    @Synchronized
    fun resetActive(): String? {
        val current = data.activeProfile() ?: return null
        return removeCurrent(current)
    }

    /**
     * 401 失效回调的身份限定版本：只有发起请求的站点仍是当前激活站点，
     * 且 token 一致时才清理。旧站点的延迟 401 绝不能删掉后来切换激活的新站点。
     */
    @Synchronized
    fun resetIfActive(profileId: String, token: String? = null): String? {
        val current = data.activeProfile() ?: return null
        if (current.id != profileId) return null
        if (!token.isNullOrEmpty() && current.token != token) return null
        return removeCurrent(current)
    }

    @Synchronized
    private fun removeCurrent(current: KeyFile): String? {
        val next = data.clone()
        val kept = next.profiles.filter { it.id != current.id }.toMutableList()
        next.profiles.clear()
        next.profiles.addAll(kept)
        next.active = kept.firstOrNull()?.id ?: ""
        if (kept.isEmpty()) {
            if (file.exists() && !file.delete()) return "删除本地密钥文件失败"
        } else {
            saveOrError(next)?.let { return it }
        }
        data = next
        message = if (kept.isNotEmpty()) {
            "客户端密钥已在后台失效或撤销，已切换到其他站点。"
        } else {
            "客户端密钥已在后台失效或撤销，请重新导出密钥文件或扫码登录。"
        }
        return null
    }

    private fun saveOrError(next: ProfileStoreFile): String? {
        return try {
            save(next)
            data = next
            message = ""
            null
        } catch (e: Exception) {
            "保存密钥文件失败：${e.message ?: "未知错误"}"
        }
    }

    private fun save(ps: ProfileStoreFile) {
        val plain = (ps.toJson().toString(2) + "\n").toByteArray(Charsets.UTF_8)
        val sealed = cipher.encode(plain)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IllegalStateException("无法写入密钥文件")
            }
        }
    }
}
