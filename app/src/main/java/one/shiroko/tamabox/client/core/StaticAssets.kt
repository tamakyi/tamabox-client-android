package one.shiroko.tamabox.client.core

import android.content.Context
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** 静态资源清单条目（与服务端 internal/staticmanifest.File 对齐）。 */
data class StaticManifestFile(val size: Long, val sha256: String)

/** 静态资源清单（与服务端 internal/staticmanifest.Manifest 对齐）。 */
data class StaticManifest(
    val version: String,
    val digest: String,
    val files: Map<String, StaticManifestFile>,
)

/** 纯规则：与桌面端 / 服务端共享同一套校验与摘要算法，可在 JVM 单测直接覆盖。 */
object StaticManifestRules {
    const val MAX_MANIFEST_BYTES = 2L * 1024 * 1024
    const val MAX_FILES = 2000
    const val MAX_FILE_SIZE = 10L * 1024 * 1024
    const val MAX_TOTAL_SIZE = 50L * 1024 * 1024

    fun validHexSha256(s: String): Boolean {
        if (s.length != 64) return false
        return s.all { it in '0'..'9' || it in 'a'..'f' }
    }

    fun validBundleVersion(v: String): Boolean {
        if (v.isEmpty() || v.length > 64 || v.startsWith(".")) return false
        return v.all {
            it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' || it == '.' || it == '_' || it == '-'
        }
    }

    fun bundleDirName(version: String, digest: String): String =
        if (digest.length < 12) version else "$version-${digest.take(12)}"

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** 摘要算法：路径字典序，每行「path\0sha256\0size\n」（必须与服务端 ComputeDigest 完全一致）。 */
    fun computeDigest(files: Map<String, StaticManifestFile>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (name in files.keys.sorted()) {
            val f = files.getValue(name)
            md.update("$name\u0000${f.sha256}\u0000${f.size}\n".toByteArray(Charsets.UTF_8))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 资源相对路径校验：与 Go 侧 validAssetRelPath 一致，拒绝目录穿越与隐藏文件。 */
    fun validRelPath(rel: String): Boolean {
        if (rel.isEmpty() || rel.contains('\\') || rel.startsWith("/") || rel.endsWith("/")) return false
        return rel.split('/').all { seg ->
            seg.isNotEmpty() && seg != "." && seg != ".." && !seg.startsWith(".")
        }
    }

    fun parseManifest(raw: String): StaticManifest {
        val obj = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw IllegalStateException("静态资源清单格式无效")
        }
        val version = obj.optString("version", "").trim()
        if (!validBundleVersion(version)) throw IllegalStateException("静态资源版本号无效")
        val digest = obj.optString("digest", "").trim()
        if (!validHexSha256(digest)) throw IllegalStateException("静态资源清单摘要无效")
        val filesObj = obj.optJSONObject("files") ?: throw IllegalStateException("静态资源清单为空")
        val files = HashMap<String, StaticManifestFile>()
        val keys = filesObj.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            if (!validRelPath(name)) throw IllegalStateException("静态资源清单包含非法路径：$name")
            val entry = filesObj.optJSONObject(name) ?: throw IllegalStateException("静态资源条目异常：$name")
            val sha = entry.optString("sha256", "").trim()
            val size = entry.optLong("size", -1L)
            if (!validHexSha256(sha) || size < 0 || size > MAX_FILE_SIZE) {
                throw IllegalStateException("静态资源条目异常：$name")
            }
            files[name] = StaticManifestFile(size, sha)
        }
        if (files.isEmpty() || files.size > MAX_FILES) throw IllegalStateException("静态资源清单文件数量异常")
        val total = files.values.sumOf { it.size }
        if (total > MAX_TOTAL_SIZE) throw IllegalStateException("静态资源清单总体积超限")
        if (computeDigest(files) != digest) throw IllegalStateException("静态资源清单摘要不匹配")
        return StaticManifest(version, digest, files)
    }
}

/**
 * 静态资源本地镜像（移植自桌面端 baseline.go + static_sync.go）：
 * - 内置基线：assets/baseline/static 下的文件随 APK 发布，解压到 filesDir/static/<version>/；
 * - 运行时同步：从站点版本接口 + /static/manifest.json 增量下载到 <version>-<digest前12位>/，
 *   每个文件校验大小与 SHA-256，全部完成后原子重命名并写 .ready 标记；
 * - 命中规则：请求 URL 的 ?v= 等于某个已注册版本时，若本地存在该文件则由 WebView 直接返回，
 *   否则回源；版本号不匹配绝不返回旧文件，避免升级后样式错乱。
 */
class StaticMirror(context: Context, private val api: ApiClient) {
    private val appContext = context.applicationContext
    private val baseDir = File(appContext.filesDir, "static")
    private val lock = Any()
    private val roots = HashMap<String, MutableList<File>>()
    @Volatile
    private var initialized = false
    private val initLock = Any()
    @Volatile
    private var baselineVersion = ""

    data class CacheMeta(val version: String, val digest: String)

    fun ensureInitialized() {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            runCatching {
                baseDir.mkdirs()
                cleanTempDirs()
                prepareBaselineLocked()
                loadCachedBundlesLocked()
            }
            initialized = true
        }
    }

    private fun cleanTempDirs() {
        runCatching {
            baseDir.listFiles()?.forEach { f ->
                if (f.isDirectory && (f.name.startsWith(".tmp-assets-") || f.name.startsWith(".baseline-"))) {
                    f.deleteRecursively()
                }
            }
        }
    }

    // ── 内置基线 ────────────────────────────────────────────────────

    private fun prepareBaselineLocked() {
        val assets = appContext.assets
        val version = runCatching {
            assets.open("baseline/version.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
        }.getOrNull().orEmpty()
        if (!StaticManifestRules.validBundleVersion(version)) return
        baselineVersion = version
        val target = File(baseDir, version)
        val marker = File(target, ".ready")
        if (marker.isFile && runCatching { marker.readText().trim() }.getOrNull() == version) {
            registerRoot(version, target, primary = false)
            return
        }
        val tmp = File(baseDir, ".baseline-${System.nanoTime()}")
        try {
            if (!tmp.mkdirs()) return
            copyAssetTree(assets, "baseline/static", tmp)
            File(tmp, ".ready").writeText(version)
            if (!tmp.renameTo(target)) {
                if (!(marker.isFile && runCatching { marker.readText().trim() }.getOrNull() == version)) return
                tmp.deleteRecursively()
            }
            registerRoot(version, target, primary = false)
        } catch (e: Exception) {
            tmp.deleteRecursively()
        }
    }

    private fun copyAssetTree(assets: android.content.res.AssetManager, assetPath: String, destDir: File) {
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            // 文件（空目录不会出现在内置基线里）
            destDir.parentFile?.mkdirs()
            assets.open(assetPath).use { input -> destDir.outputStream().use { out -> input.copyTo(out) } }
            return
        }
        if (!destDir.exists() && !destDir.mkdirs()) throw IllegalStateException("无法创建基线目录")
        for (child in children) {
            copyAssetTree(assets, "$assetPath/$child", File(destDir, child))
        }
    }

    // ── 已下载版本缓存 ──────────────────────────────────────────────

    private fun readCacheMeta(dir: File): CacheMeta? {
        val raw = runCatching { File(dir, ".ready").readText() }.getOrNull() ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val version = obj.optString("version", "").trim()
        val digest = obj.optString("digest", "").trim()
        if (!StaticManifestRules.validBundleVersion(version) || !StaticManifestRules.validHexSha256(digest)) return null
        return CacheMeta(version, digest)
    }

    private fun findCachedBundle(version: String, digest: String): File? {
        val dir = File(baseDir, StaticManifestRules.bundleDirName(version, digest))
        val meta = readCacheMeta(dir) ?: return null
        if (meta.version != version || meta.digest != digest) return null
        return dir
    }

    private fun loadCachedBundlesLocked() {
        val entries = baseDir.listFiles() ?: return
        for (entry in entries) {
            if (!entry.isDirectory || entry.name.startsWith(".")) continue
            val meta = readCacheMeta(entry) ?: continue
            if (StaticManifestRules.bundleDirName(meta.version, meta.digest) != entry.name) continue
            registerRoot(meta.version, entry, primary = true)
        }
    }

    private fun registerRoot(version: String, dir: File, primary: Boolean) {
        val clean = dir.absoluteFile
        synchronized(lock) {
            val list = roots.getOrPut(version) { mutableListOf() }
            list.removeAll { it.absolutePath == clean.absolutePath }
            if (primary) list.add(0, clean) else list.add(clean)
        }
    }

    private fun registeredRoots(): List<File> = synchronized(lock) {
        val seen = LinkedHashSet<File>()
        for (list in roots.values) seen.addAll(list)
        seen.toList()
    }

    private fun prune(keepVersion: String, keepDigest: String) {
        val keepDir = StaticManifestRules.bundleDirName(keepVersion, keepDigest)
        val entries = baseDir.listFiles() ?: return
        for (entry in entries) {
            if (!entry.isDirectory || entry.name.startsWith(".")) continue
            if (entry.name == keepDir) continue
            if (baselineVersion.isNotEmpty() && entry.name == baselineVersion) continue
            runCatching { entry.deleteRecursively() }
        }
    }

    // ── 请求命中 ────────────────────────────────────────────────────

    fun resolveLocalAsset(rawUrl: String, allowedOrigin: String): File? {
        if (allowedOrigin.isEmpty()) return null
        ensureInitialized()
        val url = rawUrl.toHttpUrlOrNull() ?: return null
        val scheme = url.scheme
        if (scheme != "http" && scheme != "https") return null
        val portPart = if (url.port == HttpUrl.defaultPort(scheme)) "" else ":${url.port}"
        val origin = "$scheme://${url.host}$portPart"
        if (!origin.equals(allowedOrigin, ignoreCase = true)) return null
        // 静态资源路径均为纯 ASCII；含百分号转义的路径不走本地（规避编码绕过目录校验）。
        if (url.encodedPath.contains('%')) return null
        val path = url.encodedPath
        if (!path.startsWith("/static/")) return null
        val rel = path.removePrefix("/static/")
        if (!StaticManifestRules.validRelPath(rel)) return null
        val version = url.queryParameter("v")?.trim().orEmpty()
        if (!StaticManifestRules.validBundleVersion(version)) return null
        val list = synchronized(lock) { roots[version]?.toList() } ?: return null
        for (root in list) {
            val candidate = File(root, rel)
            val canonical = runCatching { candidate.canonicalPath }.getOrNull() ?: continue
            val rootPrefix = runCatching { root.canonicalPath + File.separator }.getOrNull() ?: continue
            if (!canonical.startsWith(rootPrefix)) continue
            if (candidate.isFile) return candidate
        }
        return null
    }

    // ── 同步 ────────────────────────────────────────────────────────

    /** 同步指定站点的静态资源；失败抛异常，由 [runSyncLoop] 决定退避。 */
    fun sync(serverRaw: String) {
        ensureInitialized()
        val server = serverRaw.trim().trimEnd('/')
        if (server.isEmpty()) return
        val info = api.fetchServerVersion(server)
        val version = info.staticVersion.trim()
        val digest = info.staticDigest.trim()
        if (version.isEmpty() || digest.isEmpty()) return
        if (!StaticManifestRules.validBundleVersion(version) || !StaticManifestRules.validHexSha256(digest)) {
            throw IllegalStateException("站点返回的静态资源版本无效")
        }
        findCachedBundle(version, digest)?.let {
            registerRoot(version, it, primary = true)
            prune(version, digest)
            return
        }
        val manifestPath = info.staticManifest.trim().ifEmpty { "/static/manifest.json" }
        val manifestUrl = resolveSameOrigin(server, manifestPath)
            ?: throw IllegalStateException("静态资源清单地址无效")
        val rawBytes = api.httpGetBytes(manifestUrl, StaticManifestRules.MAX_MANIFEST_BYTES)
        val raw = String(rawBytes, Charsets.UTF_8)
        val manifest = StaticManifestRules.parseManifest(raw)
        if (manifest.version != version || manifest.digest != digest) {
            throw IllegalStateException("静态资源清单与版本接口不一致")
        }
        baseDir.mkdirs()
        val target = File(baseDir, StaticManifestRules.bundleDirName(version, digest))
        val tmp = File(baseDir, ".tmp-assets-${System.nanoTime()}")
        if (!tmp.mkdirs()) throw IllegalStateException("无法创建静态资源缓存目录")
        try {
            val candidates = registeredRoots()
            for (rel in manifest.files.keys.sorted()) {
                val want = manifest.files.getValue(rel)
                val dest = File(tmp, rel)
                dest.parentFile?.mkdirs()
                if (copyLocalIfMatching(candidates, rel, want, dest)) continue
                uploadAsset(server, version, rel, want, dest)
            }
            File(tmp, ".manifest.json").writeText(raw)
            File(tmp, ".ready").writeText(
                JSONObject().put("version", version).put("digest", digest).toString(),
            )
            if (!tmp.renameTo(target)) {
                val existing = findCachedBundle(version, digest)
                if (existing != null) {
                    registerRoot(version, existing, primary = true)
                } else {
                    throw IllegalStateException("保存静态资源缓存失败")
                }
            } else {
                registerRoot(version, target, primary = true)
            }
            prune(version, digest)
        } finally {
            if (tmp.exists()) runCatching { tmp.deleteRecursively() }
        }
    }

    private fun uploadAsset(server: String, version: String, rel: String, want: StaticManifestFile, dest: File) {
        val url = assetUrl(server, rel, version) ?: throw IllegalStateException("静态资源地址无效：$rel")
        val data = api.httpGetBytes(url, want.size)
        if (data.size.toLong() != want.size) throw IllegalStateException("下载 $rel 大小不符")
        if (StaticManifestRules.sha256Hex(data) != want.sha256) throw IllegalStateException("下载 $rel 校验和不匹配")
        dest.writeBytes(data)
    }

    private fun copyLocalIfMatching(
        candidates: List<File>,
        rel: String,
        want: StaticManifestFile,
        dest: File,
    ): Boolean {
        for (root in candidates) {
            val src = File(root, rel)
            if (!src.isFile || src.length() != want.size) continue
            val data = runCatching { src.readBytes() }.getOrNull() ?: continue
            if (data.size.toLong() != want.size) continue
            if (StaticManifestRules.sha256Hex(data) != want.sha256) continue
            return runCatching { dest.writeBytes(data); true }.getOrDefault(false)
        }
        return false
    }

    private fun resolveSameOrigin(server: String, ref: String): String? {
        val base = server.toHttpUrlOrNull() ?: return null
        val resolved = runCatching { base.resolve(ref) }.getOrNull() ?: return null
        if (!resolved.scheme.equals(base.scheme, ignoreCase = true) ||
            !resolved.host.equals(base.host, ignoreCase = true) ||
            resolved.port != base.port
        ) {
            return null
        }
        return resolved.toString()
    }

    private fun assetUrl(server: String, rel: String, version: String): String? {
        val base = server.toHttpUrlOrNull() ?: return null
        val built = runCatching {
            base.newBuilder()
                .encodedPath("/")
                .addPathSegments("static/$rel")
                .query("v=$version")
                .build()
        }.getOrNull() ?: return null
        return built.toString()
    }

    /**
     * 后台同步循环：激活站点变化时立即同步；成功 10 分钟后复查，失败 5 分钟后重试。
     * 放在 Application 级协程中，不阻塞 WebView 与通知轮询。
     */
    suspend fun runSyncLoop(activeServer: () -> String?) {
        ensureInitialized()
        var currentServer = ""
        var nextCheckAt = 0L
        while (true) {
            val server = activeServer()?.trim()?.trimEnd('/') ?: ""
            if (server != currentServer) {
                currentServer = server
                nextCheckAt = 0L
            }
            if (server.isNotEmpty() && System.currentTimeMillis() >= nextCheckAt) {
                val ok = try {
                    sync(server)
                    true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                nextCheckAt = System.currentTimeMillis() +
                    if (ok) SYNC_INTERVAL_MS else SYNC_RETRY_MS
            }
            kotlinx.coroutines.delay(3_000)
        }
    }

    companion object {
        private const val SYNC_INTERVAL_MS = 10 * 60 * 1000L
        private const val SYNC_RETRY_MS = 5 * 60 * 1000L

        /** 供单测/诊断：把 URL 路径解析为相对资源路径，不合法返回 null。 */
        fun relativePathOf(url: HttpUrl): String? {
            if (url.encodedPath.contains('%')) return null
            val path = url.encodedPath
            if (!path.startsWith("/static/")) return null
            val rel = path.removePrefix("/static/")
            return rel.takeIf { StaticManifestRules.validRelPath(it) }
        }
    }
}
