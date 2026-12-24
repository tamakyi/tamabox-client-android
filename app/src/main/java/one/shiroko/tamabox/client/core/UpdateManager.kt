package one.shiroko.tamabox.client.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateSpec(
    val version: String,
    val downloadUrl: String,
    val checksumUrl: String = "",
)

data class UpdateSnapshot(
    val state: String = STATE_IDLE,
    val version: String = "",
    val downloaded: Long = 0,
    val total: Long = -1,
    val percent: Int = -1,
    val speed: Long = 0,
    val mirrorUsed: Boolean = false,
    val checksumVerified: Boolean = false,
    val message: String = "",
    val error: String = "",
) {
    companion object {
        const val STATE_IDLE = "idle"
        const val STATE_CONNECTING = "connecting"
        const val STATE_DOWNLOADING = "downloading"
        const val STATE_SWITCHING_MIRROR = "switching_mirror"
        const val STATE_VERIFYING = "verifying"
        const val STATE_DONE = "done"
        const val STATE_ERROR = "error"
    }
}

/** APK 完整性校验结论。UNAVAILABLE 表示拿不到可信的期望哈希，必须按失败处理。 */
internal enum class ChecksumVerdict { OK, MISMATCH, UNAVAILABLE }

/**
 * 纯函数：比较服务端下发的期望 SHA-256 与实际下载内容的哈希。
 * 期望值为空或不是 64 位十六进制时一律 UNAVAILABLE —— 调用方必须 fail-closed，
 * 绝不能因为「取校验文件失败」就静默安装未校验的 APK（直连路径曾踩过这个坑）。
 */
internal fun verifySha256(expected: String?, actualHex: String): ChecksumVerdict {
    val exp = expected?.trim()?.lowercase()
    if (exp.isNullOrEmpty() || exp.length != 64 || exp.any { it !in '0'..'9' && it !in 'a'..'f' }) {
        return ChecksumVerdict.UNAVAILABLE
    }
    return if (exp == actualHex.trim().lowercase()) ChecksumVerdict.OK else ChecksumVerdict.MISMATCH
}

/**
 * 应用内更新下载器（骨架）：
 * 复用桌面端 download.go 的镜像回退 + 强制 SHA-256 思路，安装环节换成 APK + FileProvider。
 * GitHub Release 优先、站点 /api/v1/client/version?platform=android 兜底由 ApiClient 负责。
 */
class UpdateManager(
    private val context: Context,
    private val api: ApiClient,
    sharedHttp: OkHttpClient? = null,
) {
    private val http = (sharedHttp ?: OkHttpClient.Builder().build()).newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val updatesDir: File
        get() = File(context.filesDir, "updates").apply { mkdirs() }

    fun updatesDir(): File = updatesDir

    suspend fun download(
        spec: UpdateSpec,
        onProgress: (UpdateSnapshot) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val version = sanitizeVersionName(spec.version)
        val finalFile = File(updatesDir, "tamabox-client-$version.apk")
        val partFile = File(updatesDir, "tamabox-client-$version.apk.part")
        if (partFile.exists()) partFile.delete()

        onProgress(UpdateSnapshot(state = UpdateSnapshot.STATE_CONNECTING, version = version, message = "正在连接下载服务器…"))
        val direct = runCatching { attempt(spec, spec.downloadUrl, partFile, mirrorUsed = false, onProgress) }
        val outcome = direct.getOrNull() ?: run {
            var lastError = direct.exceptionOrNull()
            var success: DownloadOutcome? = null
            for (prefix in MIRRORS) {
                partFile.delete()
                onProgress(
                    UpdateSnapshot(
                        state = UpdateSnapshot.STATE_SWITCHING_MIRROR,
                        version = version,
                        mirrorUsed = true,
                        percent = -1,
                        message = "直连失败，正在使用国内镜像重试…",
                    ),
                )
                val mirrored = prefix.trimEnd('/') + "/" + spec.downloadUrl
                val res = runCatching { attempt(spec, mirrored, partFile, mirrorUsed = true, onProgress) }
                if (res.isSuccess) {
                    success = res.getOrNull()
                    break
                }
                lastError = res.exceptionOrNull()
            }
            success ?: return@withContext Result.failure(lastError ?: IllegalStateException("下载失败"))
        }

        if (!partFile.renameTo(finalFile)) {
            partFile.delete()
            return@withContext Result.failure(IllegalStateException("保存安装包失败"))
        }

        var verified = false
        if (spec.checksumUrl.isNotEmpty()) {
            onProgress(UpdateSnapshot(state = UpdateSnapshot.STATE_VERIFYING, version = version, message = "正在校验安装包…"))
            val expected = runCatching { fetchExpectedSha256(spec.checksumUrl) }.getOrNull()
            when (verifySha256(expected, outcome.sha256Hex)) {
                ChecksumVerdict.OK -> verified = true
                ChecksumVerdict.MISMATCH -> {
                    finalFile.delete()
                    return@withContext Result.failure(IllegalStateException("安装包 SHA-256 校验失败，已删除下载文件"))
                }
                ChecksumVerdict.UNAVAILABLE -> {
                    // 配了校验地址却拿不到期望哈希：无论直连还是镜像，一律 fail-closed。
                    // 不能因为「取校验文件失败」就静默安装未校验的 APK。
                    finalFile.delete()
                    return@withContext Result.failure(IllegalStateException("无法获取校验文件，已取消安装（不安装未校验的安装包）"))
                }
            }
        }
        onProgress(
            UpdateSnapshot(
                state = UpdateSnapshot.STATE_DONE,
                version = version,
                downloaded = outcome.bytes,
                total = outcome.bytes,
                percent = 100,
                mirrorUsed = outcome.mirrorUsed,
                checksumVerified = verified,
                message = "下载完成，点击安装",
            ),
        )
        Result.success(finalFile)
    }

    private fun attempt(
        spec: UpdateSpec,
        sourceUrl: String,
        dest: File,
        mirrorUsed: Boolean,
        onProgress: (UpdateSnapshot) -> Unit,
    ): DownloadOutcome {
        val req = Request.Builder().url(sourceUrl).header("User-Agent", api.userAgent).get().build()
        http.newCall(req).execute().use { resp ->
            if (resp.code != 200) throw IllegalStateException("下载地址返回 HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("下载响应为空")
            val total = body.contentLength()
            if (total > MAX_PACKAGE_BYTES) throw IllegalStateException("安装包超过大小限制")
            val digest = MessageDigest.getInstance("SHA-256")
            val start = System.currentTimeMillis()
            var downloaded = 0L
            var lastReport = 0L
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        downloaded += n
                        if (downloaded > MAX_PACKAGE_BYTES) throw IllegalStateException("安装包超过大小限制")
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150) {
                            lastReport = now
                            val elapsed = (now - start).coerceAtLeast(1) / 1000.0
                            onProgress(
                                UpdateSnapshot(
                                    state = UpdateSnapshot.STATE_DOWNLOADING,
                                    version = spec.version,
                                    downloaded = downloaded,
                                    total = total,
                                    percent = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else -1,
                                    speed = (downloaded / elapsed).toLong(),
                                    mirrorUsed = mirrorUsed,
                                    message = "正在下载更新…",
                                ),
                            )
                        }
                    }
                }
            }
            if (total >= 0 && downloaded != total) {
                throw IllegalStateException("下载不完整（$downloaded / $total 字节）")
            }
            return DownloadOutcome(
                bytes = downloaded,
                sha256Hex = digest.digest().joinToString("") { "%02x".format(it) },
                mirrorUsed = mirrorUsed,
            )
        }
    }

    private fun fetchExpectedSha256(checksumUrl: String): String? {
        val req = Request.Builder().url(checksumUrl).header("User-Agent", api.userAgent).get().build()
        http.newCall(req).execute().use { resp ->
            if (resp.code != 200) return null
            val text = resp.body?.string().orEmpty().trim()
            val hash = text.split(Regex("\\s+")).firstOrNull()?.lowercase() ?: return null
            if (hash.length != 64 || hash.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
            return hash
        }
    }

    /** 调起系统安装器；Android 8+ 需用户已为本应用开启「安装未知应用」。 */
    fun install(apk: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun sanitizeVersionName(v: String): String {
        val cleaned = v.trim().filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }.take(40).trim('.')
        return cleaned.ifEmpty { "latest" }
    }

    private data class DownloadOutcome(val bytes: Long, val sha256Hex: String, val mirrorUsed: Boolean)

    companion object {
        const val MAX_PACKAGE_BYTES = 200L shl 20
        val MIRRORS = listOf(
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://ghproxy.net/",
            "https://github.moeyy.xyz/",
        )
    }
}
