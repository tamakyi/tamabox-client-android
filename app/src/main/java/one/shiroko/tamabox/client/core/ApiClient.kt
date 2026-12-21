package one.shiroko.tamabox.client.core

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 普通接口错误（非密钥失效）；调用方应保留本地密钥并提示重试。 */
class ApiException(message: String) : IOException(message)

/** 服务端明确判定密钥失效（401 / 重定向到 /reset-key/），只有它能触发清理本地密钥。 */
class KeyInvalidException(message: String) : IOException(message)

data class ScanStartResult(
    val code: String,
    val url: String,
    val qrPngBase64: String,
    val expiresIn: Int,
)

data class ScanPollResult(val status: String, val key: KeyFile?)

data class VersionInfo(
    val latestVersion: String = "",
    val minVersion: String = "",
    val downloadUrl: String = "",
    val checksumUrl: String = "",
    val staticVersion: String = "",
    val staticDigest: String = "",
    val staticManifest: String = "",
)

data class VersionStatus(
    val current: String,
    val latest: String,
    val min: String,
    val updateAvailable: Boolean,
    val unsupported: Boolean,
    val downloadUrl: String,
    val checksumUrl: String,
)

data class NotificationItem(
    val id: Long,
    val content: String,
    val isPrivate: Boolean,
    val link: String,
)

data class NotificationSummary(
    val latestId: Long,
    val count: Long,
    val latest: NotificationItem?,
)

/** POST /api/v1/client/session 的结果。invalid=true 才允许清理本地密钥。 */
data class SessionResult(
    val ok: Boolean,
    val invalid: Boolean,
    val setCookies: List<String>,
    val location: String,
    val message: String,
)

/**
 * TamaBox 客户端端点封装（移植自桌面端 api.go + notifications.go + static_sync.go 的网络部分）。
 * 只使用服务端现有客户端端点：session / scan / notifications / notifications/stream / version。
 */
class ApiClient(
    val userAgent: String,
    val clientVersion: String,
) {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    /** SSE 长连接专用：不能把 readTimeout 设太短，服务端每 25s 发心跳，75s 容忍两次丢包。 */
    private val sseHttp: OkHttpClient = http.newBuilder()
        .readTimeout(75, TimeUnit.SECONDS)
        .build()

    /** 会话建立不自动跟随 303：需要读取 Set-Cookie 与 Location（站内首页路径）。 */
    private val noRedirectHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun url(server: String, path: String): String = server.trimEnd('/') + path

    private fun builder(target: String): Request.Builder =
        Request.Builder().url(target).header("User-Agent", userAgent)

    /** 探测站点可达性：GET /healthz，5 秒超时。 */
    fun probe(server: String): String? {
        val probeClient = http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
        val req = builder(url(server, "/healthz")).get().build()
        return try {
            probeClient.newCall(req).execute().use { resp ->
                if (resp.code in 200..399) null else "站点返回 HTTP ${resp.code}"
            }
        } catch (e: IOException) {
            "网络不可用或站点无法访问"
        }
    }

    /** 扫码授权登录：申请一次性授权码、确认页地址与二维码 PNG（base64）。 */
    fun startScan(server: String, device: String): ScanStartResult {
        val form = FormBody.Builder().add("device", device).build()
        val req = builder(url(server, "/api/v1/client/scan/start")).post(form).build()
        try {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code != 200) {
                    val msg = try {
                        JSONObject(body).optString("error", "")
                    } catch (e: Exception) {
                        ""
                    }
                    throw ApiException(msg.ifEmpty { "站点返回 HTTP ${resp.code}" })
                }
                val obj = try {
                    JSONObject(body)
                } catch (e: Exception) {
                    throw ApiException("站点返回的扫码授权结果无效")
                }
                val code = obj.optString("code", "")
                val qr = obj.optString("qr_png", "")
                if (code.isEmpty() || qr.isEmpty()) throw ApiException("站点返回的扫码授权结果无效")
                return ScanStartResult(code, obj.optString("url", ""), qr, obj.optInt("expires_in", 180))
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("网络不可用或站点无法访问")
        }
    }

    /** 轮询扫码授权状态；approved 时携带一次性下发的站点密钥。 */
    fun pollScan(server: String, code: String): ScanPollResult {
        val req = builder(url(server, "/api/v1/client/scan/${encodePathSegment(code)}")).get().build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) return ScanPollResult("invalid", null)
                val body = resp.body?.string().orEmpty()
                if (resp.code != 200) throw ApiException("站点返回 HTTP ${resp.code}")
                val obj = try {
                    JSONObject(body)
                } catch (e: Exception) {
                    throw ApiException("站点返回的授权状态无效")
                }
                val status = obj.optString("status", "")
                if (status == "approved") {
                    val keyObj = obj.optJSONObject("key") ?: throw ApiException("站点未返回客户端密钥")
                    return ScanPollResult("approved", KeyFiles.parse(keyObj))
                }
                return ScanPollResult(status, null)
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("网络不可用或站点无法访问")
        }
    }

    /** 用长期设备密钥换取普通会话 Cookie（POST /api/v1/client/session，不跟随重定向）。 */
    fun fetchSession(server: String, token: String, target: String = ""): SessionResult {
        val form = FormBody.Builder().add("token", token).apply {
            if (target.isNotEmpty()) add("to", target)
        }.build()
        val req = builder(url(server, "/api/v1/client/session")).post(form).build()
        return try {
            noRedirectHttp.newCall(req).execute().use { resp ->
                val setCookies = resp.headers("Set-Cookie")
                val location = resp.header("Location") ?: ""
                val code = resp.code
                val body = resp.body?.string().orEmpty()
                when {
                    code == 401 || location.startsWith("/reset-key/") ->
                        SessionResult(false, true, setCookies, location, "客户端密钥无效或已过期")
                    code == 400 || code == 403 ->
                        SessionResult(false, false, emptyList(), location, body.ifBlank { "站点返回 HTTP $code" })
                    code in 200..399 -> if (setCookies.isEmpty() && code == 303) {
                        SessionResult(false, false, emptyList(), location, "站点未下发会话 Cookie")
                    } else {
                        SessionResult(true, false, setCookies, location, "")
                    }
                    code == 503 ->
                        SessionResult(false, false, emptyList(), location, "服务暂不可用，请稍后重试")
                    else ->
                        SessionResult(false, false, emptyList(), location, "站点返回 HTTP $code")
                }
            }
        } catch (e: IOException) {
            SessionResult(false, false, emptyList(), "", "网络不可用或站点无法访问")
        }
    }

    /**
     * 轮询新提问摘要（降级路径 / 基线）。after=null 表示只取基线。
     * 401 抛 KeyInvalidException；其他失败抛 ApiException。
     */
    @Throws(IOException::class)
    fun pollNotifications(server: String, token: String, after: Long?): NotificationSummary {
        val form = FormBody.Builder().add("token", token).apply {
            if (after != null) add("after", after.toString())
        }.build()
        val req = builder(url(server, "/api/v1/client/notifications")).post(form).build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw KeyInvalidException("客户端密钥无效或已过期")
                val body = resp.body?.string().orEmpty()
                if (resp.code != 200) throw ApiException("站点返回 HTTP ${resp.code}")
                return parseSummary(body)
            }
        } catch (e: KeyInvalidException) {
            throw e
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("网络不可用或站点无法访问")
        }
    }

    /**
     * 建立 SSE 长连接（GET /api/v1/client/notifications/stream）。
     * 设备密钥只进 Authorization 头，不进 URL。调用方负责 close。
     */
    @Throws(IOException::class)
    fun openNotificationStream(server: String, token: String, lastId: Long?): Response {
        val req = builder(url(server, "/api/v1/client/notifications/stream"))
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .apply { if (lastId != null && lastId > 0) header("Last-Event-ID", lastId.toString()) }
            .get()
            .build()
        val resp = try {
            sseHttp.newCall(req).execute()
        } catch (e: IOException) {
            throw ApiException("网络不可用或站点无法访问")
        }
        if (resp.code == 401) {
            resp.close()
            throw KeyInvalidException("客户端密钥无效或已过期")
        }
        if (resp.code != 200) {
            val code = resp.code
            resp.close()
            throw ApiException("SSE 不可用（HTTP $code）")
        }
        return resp
    }

    /**
     * 读取同源 GET 资源的原始字节（静态资源清单 / 单个资源）。
     * 超过 maxBytes 立即中止，防止异常响应拖垮内存；非 200 抛 ApiException。
     */
    @Throws(IOException::class)
    fun httpGetBytes(url: String, maxBytes: Long): ByteArray {
        val req = builder(url).get().build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code != 200) throw ApiException("站点返回 HTTP ${resp.code}")
                val body = resp.body ?: throw ApiException("站点响应为空")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw ApiException("站点响应过大")
                        out.write(buf, 0, n)
                    }
                }
                return out.toByteArray()
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("网络不可用或站点无法访问")
        }
    }

    /** 站点版本接口（Android 平台）：Android 客户端也先查 GitHub Release，站点作为兜底与 min_version 来源。 */
    fun fetchServerVersion(server: String): VersionInfo {
        val req = builder(url(server, "/api/v1/client/version?platform=android")).get().build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code != 200) throw ApiException("站点返回 HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                return VersionInfo(
                    latestVersion = obj.optString("latest_version", "").trim(),
                    minVersion = obj.optString("min_version", "").trim(),
                    downloadUrl = safeDownloadUrl(obj.optString("download_url", "")),
                    checksumUrl = safeDownloadUrl(obj.optString("checksum_url", "")),
                    staticVersion = obj.optString("static_version", "").trim(),
                    staticDigest = obj.optString("static_digest", "").trim(),
                    staticManifest = obj.optString("static_manifest", "").trim(),
                )
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("站点无法访问")
        } catch (e: Exception) {
            throw ApiException("站点返回的版本信息无效")
        }
    }

    /** 直接读取 GitHub 最新 Release（Android 资产）。 */
    fun fetchGitHubLatestVersion(): VersionInfo {
        val req = builder(githubLatestReleaseUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code != 200) throw ApiException("GitHub 返回 HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val tag = obj.optString("tag_name", "").trim()
                val version = tag.removePrefix("v").removePrefix("V")
                if (tag.isEmpty() || version.isEmpty() || version[0] !in '0'..'9') {
                    throw ApiException("GitHub Release 版本号无效")
                }
                var downloadUrl = githubAssetUrl(tag, GITHUB_ASSET_APK)
                var checksumUrl = githubAssetUrl(tag, GITHUB_ASSET_SHA256)
                val assets = obj.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val safe = safeDownloadUrl(asset.optString("browser_download_url", ""))
                        if (safe.isEmpty()) continue
                        when (asset.optString("name", "")) {
                            GITHUB_ASSET_APK -> downloadUrl = safe
                            GITHUB_ASSET_SHA256 -> checksumUrl = safe
                        }
                    }
                }
                return VersionInfo(latestVersion = version, downloadUrl = downloadUrl, checksumUrl = checksumUrl)
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("GitHub 不可达")
        } catch (e: Exception) {
            throw ApiException("GitHub Release 数据无效")
        }
    }

    /**
     * 检查更新：GitHub Release 优先，站点接口作兜底并补充 min_version / 下载地址。
     * 与桌面端 fetchVersionStatus 的合并规则一致。
     */
    fun fetchVersionStatus(server: String): VersionStatus {
        var gh: VersionInfo? = null
        var srv: VersionInfo? = null
        var ghErr: Throwable? = null
        var srvErr: Throwable? = null
        try {
            gh = fetchGitHubLatestVersion()
        } catch (e: Exception) {
            ghErr = e
        }
        if (server.isNotEmpty()) {
            try {
                srv = fetchServerVersion(server)
            } catch (e: Exception) {
                srvErr = e
            }
        }
        if (gh == null && srv == null) {
            if (server.isEmpty()) throw ApiException("GitHub 不可达")
            if (ghErr != null && srvErr != null) throw ApiException("GitHub 与站点均无法访问")
            throw ApiException(ghErr?.message ?: srvErr?.message ?: "检查更新失败")
        }
        val merged = VersionInfo(
            latestVersion = gh?.latestVersion ?: "",
            downloadUrl = gh?.downloadUrl ?: "",
            checksumUrl = gh?.checksumUrl ?: "",
        )
        var latest = merged.latestVersion
        var downloadUrl = merged.downloadUrl
        var checksumUrl = merged.checksumUrl
        var minVersion = ""
        if (srv != null) {
            if (latest.isEmpty() || (srv.latestVersion.isNotEmpty() && compareVersions(srv.latestVersion, latest) > 0)) {
                latest = srv.latestVersion
            }
            minVersion = srv.minVersion
            if (downloadUrl.isEmpty()) downloadUrl = srv.downloadUrl
            if (checksumUrl.isEmpty()) checksumUrl = srv.checksumUrl
        }
        return buildVersionStatus(
            VersionInfo(latestVersion = latest, minVersion = minVersion, downloadUrl = downloadUrl, checksumUrl = checksumUrl),
        )
    }

    fun buildVersionStatus(info: VersionInfo): VersionStatus = VersionStatus(
        current = clientVersion,
        latest = info.latestVersion,
        min = info.minVersion,
        updateAvailable = info.latestVersion.isNotEmpty() && compareVersions(clientVersion, info.latestVersion) < 0,
        unsupported = info.minVersion.isNotEmpty() && compareVersions(clientVersion, info.minVersion) < 0,
        downloadUrl = info.downloadUrl,
        checksumUrl = info.checksumUrl,
    )

    private fun parseSummary(body: String): NotificationSummary {
        val obj = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw ApiException("站点返回的通知结果无效")
        }
        val latest = obj.optJSONObject("latest")?.let {
            NotificationItem(
                id = it.optLong("id", 0),
                content = it.optString("content", ""),
                isPrivate = it.optBoolean("is_private", false),
                link = it.optString("link", ""),
            )
        }
        return NotificationSummary(obj.optLong("latest_id", 0), obj.optLong("count", 0), latest)
    }

    private fun encodePathSegment(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    companion object {
        const val GITHUB_REPO = "tamakyi/tamabox-client-android"
        const val GITHUB_ASSET_APK = "tamabox-client-android-latest.apk"
        const val GITHUB_ASSET_SHA256 = "tamabox-client-android-latest.apk.sha256"
        const val githubLatestReleaseUrl = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

        fun githubAssetUrl(tag: String, asset: String): String =
            if (tag.isEmpty()) {
                "https://github.com/$GITHUB_REPO/releases/latest/download/$asset"
            } else {
                "https://github.com/$GITHUB_REPO/releases/download/$tag/$asset"
            }

        fun safeDownloadUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val uri = try {
                java.net.URI(trimmed)
            } catch (e: Exception) {
                return ""
            }
            val scheme = uri.scheme?.lowercase()
            return if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrEmpty()) trimmed else ""
        }

        /** 把 "v1.2.3" 解析为整数片段（非数字尾部忽略），移植自桌面端 parseVersionSegments。 */
        fun parseVersionSegments(v: String): List<Int> {
            var s = v.trim().removePrefix("v").removePrefix("V")
            val cut = s.indexOfAny(charArrayOf('-', '+', ' '))
            if (cut >= 0) s = s.substring(0, cut)
            if (s.isEmpty()) return listOf(0)
            return s.split('.').map { part ->
                var n = 0
                for (ch in part) {
                    if (ch !in '0'..'9') break
                    n = n * 10 + (ch - '0')
                }
                n
            }
        }

        /** a<b 返回 -1，相等 0，a>b 返回 1。 */
        fun compareVersions(a: String, b: String): Int {
            val asList = parseVersionSegments(a)
            val bsList = parseVersionSegments(b)
            val n = maxOf(asList.size, bsList.size)
            for (i in 0 until n) {
                val av = asList.getOrElse(i) { 0 }
                val bv = bsList.getOrElse(i) { 0 }
                if (av < bv) return -1
                if (av > bv) return 1
            }
            return 0
        }
    }
}
