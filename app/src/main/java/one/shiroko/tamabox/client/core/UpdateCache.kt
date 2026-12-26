package one.shiroko.tamabox.client.core

import org.json.JSONObject

internal data class CachedUpdateNotice(
    val status: VersionStatus,
    val checkedAt: Long,
)

/** 检测到任何可用更新或站点已宣告当前版本不再受支持时，都必须先更新才能继续使用客户端。 */
internal val VersionStatus.requiresUpdate: Boolean
    get() = updateAvailable || unsupported

/**
 * 保存最近一次版本检查结果。必须同时记录「当时运行的客户端版本」和「当时查询的站点」：
 * 客户端升级后旧结果里的 update_available 属于旧版本，继续复用会一直显示“发现新版本”；
 * 登录/切换站点后站点版本策略可能不同，也不能复用上一站点的缓存。
 */
internal fun encodeUpdateNotice(status: VersionStatus, server: String, checkedAt: Long): String =
    JSONObject().apply {
        put("checked_at", checkedAt)
        put("current", status.current)
        put("latest", status.latest)
        put("min", status.min)
        put("update_available", status.updateAvailable)
        put("unsupported", status.unsupported)
        put("download_url", status.downloadUrl)
        put("checksum_url", status.checksumUrl)
        put("server", server.trim().trimEnd('/'))
    }.toString()

/**
 * 解析缓存；只有「检查时的版本仍是当前安装版本」且「检查时使用的站点仍是当前站点」才可用。
 * 升级安装后旧缓存直接失效，触发一次新的静默检查，而不是继续展示旧的“发现新版本”。
 */
internal fun parseUpdateNotice(raw: String, currentVersion: String, server: String): CachedUpdateNotice? {
    if (raw.isBlank()) return null
    val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (o.optString("current", "") != currentVersion) return null
    if (o.optString("server", "").trim().trimEnd('/') != server.trim().trimEnd('/')) return null
    val checkedAt = o.optLong("checked_at", 0L)
    if (checkedAt <= 0L) return null
    return CachedUpdateNotice(
        status = VersionStatus(
            current = currentVersion,
            latest = o.optString("latest", ""),
            min = o.optString("min", ""),
            updateAvailable = o.optBoolean("update_available", false),
            unsupported = o.optBoolean("unsupported", false),
            downloadUrl = o.optString("download_url", ""),
            checksumUrl = o.optString("checksum_url", ""),
        ),
        checkedAt = checkedAt,
    )
}
