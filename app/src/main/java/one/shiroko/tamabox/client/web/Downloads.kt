package one.shiroko.tamabox.client.web

import android.Manifest
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 网页下载落盘：
 * - 普通 http(s) GET 走系统 DownloadManager（带 WebView Cookie 与 UA，通知栏可见）；
 * - 网页 JS 生成的 blob:/data: 文件（如分享卡）经 Bridge 交回原生，按 MediaStore 写入「下载」目录；
 * - Android 9 及以下写公共下载目录需要 WRITE_EXTERNAL_STORAGE 运行时权限（由 AppController 申请）。
 */
object Downloads {
    /** JS 侧与原生侧的文件大小上限（Base64 解码后）。 */
    const val MAX_BLOB_BYTES = 16 * 1024 * 1024

    fun needsLegacyStoragePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return false
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
    }

    /** 清洗文件名：去掉路径分隔符与控制字符，避免目录穿越。 */
    fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString {
            for (ch in base) {
                if (ch == '/' || ch == '\\' || ch.code < 0x20 || ch == ':' || ch == '*' ||
                    ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|'
                ) {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }.trim().trim('.')
        val name = cleaned.ifEmpty { "download" }.take(120)
        return if (name == "." || name == "..") "download" else name
    }

    fun guessFileName(url: String, contentDisposition: String?, mimeType: String?): String {
        val guessed = runCatching { URLUtil.guessFileName(url, contentDisposition, mimeType) }.getOrNull().orEmpty()
        return sanitizeFileName(guessed.ifEmpty { "download" })
    }

    /** 用系统 DownloadManager 下载 http(s) 链接；返回保存的文件名，失败返回 null。 */
    fun enqueue(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val fileName = guessFileName(url, contentDisposition, mimeType)
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            val mime = mimeType?.takeIf { it.isNotBlank() } ?: mimeTypeFromName(fileName)
            if (!mime.isNullOrEmpty()) setMimeType(mime)
            if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
            if (!cookie.isNullOrEmpty()) addRequestHeader("Cookie", cookie)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        return runCatching {
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            fileName
        }.getOrNull()
    }

    /**
     * 保存 JS blob（Base64）到公共下载目录；API 29+ 走 MediaStore 无需权限，
     * API 26-28 需要 WRITE_EXTERNAL_STORAGE（调用前应已由调用方检查/申请）。
     */
    fun saveBlob(context: Context, rawName: String, mimeType: String, base64: String): Boolean {
        if (base64.isEmpty()) return false
        // Base64 解码前先按长度拦截，避免超大字符串耗尽内存（4/3 膨胀）。
        if (base64.length > (MAX_BLOB_BYTES * 4L / 3L + 16L)) return false
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return false
        if (bytes.isEmpty() || bytes.size > MAX_BLOB_BYTES) return false
        val fileName = sanitizeFileName(rawName.ifEmpty { "download" })
        val mime = mimeType.takeIf { it.isNotBlank() && it.contains('/') } ?: mimeTypeFromName(fileName) ?: "application/octet-stream"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(context, fileName, mime, bytes)
            } else {
                saveLegacy(context, fileName, mime, bytes)
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun saveWithMediaStore(context: Context, fileName: String, mime: String, bytes: ByteArray): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { out -> out.write(bytes) } ?: return false
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            true
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                // 清理失败不影响主流程
            }
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, fileName: String, mime: String, bytes: ByteArray): Boolean {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists() && !dir.mkdirs()) return false
        var target = File(dir, fileName)
        if (target.exists()) {
            val stem = fileName.substringBeforeLast('.', fileName)
            val ext = fileName.substringAfterLast('.', "").let { if (it.isEmpty() || it == fileName) "" else ".$it" }
            var i = 1
            while (target.exists() && i < 1000) {
                target = File(dir, "$stem-$i$ext")
                i++
            }
        }
        FileOutputStream(target).use { it.write(bytes) }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        return true
    }

    private fun mimeTypeFromName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }
}
