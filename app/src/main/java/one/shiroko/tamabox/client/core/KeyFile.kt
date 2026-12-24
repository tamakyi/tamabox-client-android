package one.shiroko.tamabox.client.core

import org.json.JSONObject
import java.net.URI
import one.shiroko.tamabox.client.BuildConfig

/** 密钥文件解析/校验失败。消息与桌面端 main.go 保持一致，便于用户对照文档排查。 */
class KeyFileException(message: String) : Exception(message)

/**
 * 设备密钥文件（与桌面端 keyFile 同构）：
 * `{"version":1,"id":"...","server":"https://...","token":"tbk_...","device":"...","target":"/_/..."}`
 */
data class KeyFile(
    val version: Int = VERSION,
    val id: String = "",
    val server: String,
    val token: String,
    val device: String = "",
    val target: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", version)
        if (id.isNotEmpty()) put("id", id)
        put("server", server)
        put("token", token)
        if (device.isNotEmpty()) put("device", device)
        if (target.isNotEmpty()) put("target", target)
    }

    companion object {
        const val VERSION = 1
    }
}

object KeyFiles {
    /**
     * 解析 .tbkey / 导出接口返回的 JSON。
     * 规则移植自桌面端 main.go 的 parseKeyFile：
     * - version 必须为 1；去掉 UTF-8 BOM；server 去掉尾随斜杠；
     * - token 非空；target 为空或是站内绝对路径（以 / 开头且不以 // 开头）。
     */
    fun parse(text: String): KeyFile {
        val cleaned = text.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) throw KeyFileException("密钥文件不是有效的 JSON")
        val obj = try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            throw KeyFileException("密钥文件不是有效的 JSON")
        }
        return parse(obj)
    }

    fun parse(obj: JSONObject): KeyFile {
        val version = obj.optInt("version", 0)
        if (version != KeyFile.VERSION) {
            throw KeyFileException("不支持的密钥文件版本：$version")
        }
        val server = validateServerUrl(obj.optString("server", ""))
        val token = obj.optString("token", "").trim()
        if (token.isEmpty()) throw KeyFileException("密钥文件缺少 token")
        val target = obj.optString("target", "").trim()
        if (target.isNotEmpty() && (!target.startsWith("/") || target.startsWith("//"))) {
            throw KeyFileException("密钥文件中的 target 必须是站内绝对路径")
        }
        return KeyFile(
            version = version,
            id = obj.optString("id", "").trim(),
            server = server,
            token = token,
            device = obj.optString("device", "").trim(),
            target = target,
        )
    }

    /**
     * 站点地址校验：非回环地址必须 https（避免密钥明文传输）；拒绝 userinfo/query/fragment/opaque。
     * 与 internal/shared/clienturl.go 的 ValidateClientServerURL 同一套规则。
     */
    fun validateServerUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            throw KeyFileException("密钥文件缺少有效的 server 地址")
        }
        val host = uri.host?.removeSurrounding("[", "]")?.lowercase()
        if (host.isNullOrEmpty() || uri.userInfo != null || uri.rawQuery != null ||
            uri.rawFragment != null || uri.isOpaque
        ) {
            throw KeyFileException("密钥文件缺少有效的 server 地址")
        }
        when (uri.scheme?.lowercase()) {
            "https" -> Unit
            "http" -> if (host != "127.0.0.1" && host != "localhost" && host != "::1" &&
                !(BuildConfig.DEBUG && host == "10.0.2.2")
            ) {
                throw KeyFileException("密钥文件中的 server 必须使用 https（仅本机回环地址允许 http）")
            }
            else -> throw KeyFileException("密钥文件中的 server 必须使用 https（仅本机回环地址允许 http）")
        }
        return trimmed
    }

    /** 外链白名单（移植自桌面端 url.go）：仅 http/https（需 host）与 mailto。 */
    fun allowedExternalUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            return null
        }
        return when (uri.scheme?.lowercase()) {
            "http", "https" -> if (uri.host.isNullOrEmpty()) null else trimmed
            "mailto" -> if (uri.schemeSpecificPart.isNullOrEmpty()) null else trimmed
            else -> null
        }
    }

    /** 用于日志/界面展示的域名（不包含 token 等敏感信息）。 */
    fun hostOf(server: String): String = try {
        URI(server).host ?: server
    } catch (e: Exception) {
        server
    }
}
