package one.shiroko.tamabox.client.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** 把导出的 CSV / 图片 / .tbkey 写入系统「下载」目录（API 29+ 走 MediaStore，无需存储权限）。 */
object ExportFiles {
    fun sanitizeName(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim('.')
        return (cleaned.ifEmpty { fallback }).take(120)
    }

    /** 返回可展示的保存位置；失败返回 null。 */
    fun save(context: Context, fileName: String, mimeType: String, bytes: ByteArray): String? {
        return saveStreamBlocking(context, fileName, mimeType) { it.write(bytes) }
    }

    /**
     * 流式写入系统下载目录：由 writer 直接把网络流写到输出流，不在内存缓冲整份文件。
     * 网络/服务端异常会向上抛出（调用方可处理 401 等语义），并清理未完成的 MediaStore 条目。
     */
    suspend fun saveStream(
        context: Context,
        fileName: String,
        mimeType: String,
        writer: suspend (OutputStream) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        val name = sanitizeName(fileName, "tamabox-export.bin")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            try {
                val out = resolver.openOutputStream(uri)
                if (out == null) {
                    runCatching { resolver.delete(uri, null, null) }
                    return@withContext null
                }
                out.use { writer(it) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            "下载/$name"
        } else {
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                "",
            ).apply { mkdirs() }
            val file = File(dir, name)
            val part = File(dir, "$name.part")
            try {
                part.outputStream().use { writer(it) }
                if (!part.renameTo(file)) {
                    file.delete()
                    if (!part.renameTo(file)) throw java.io.IOException("保存文件失败")
                }
            } catch (t: Throwable) {
                part.delete()
                throw t
            }
            file.absolutePath
        }
    }

    private inline fun saveStreamBlocking(
        context: Context,
        fileName: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ): String? {
        val name = sanitizeName(fileName, "tamabox-export.bin")
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                try {
                    val out = resolver.openOutputStream(uri)
                    if (out == null) {
                        runCatching { resolver.delete(uri, null, null) }
                        return null
                    }
                    out.use(write)
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    return null
                }
                "下载/$name"
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                    "",
                ).apply { mkdirs() }
                val file = File(dir, name)
                file.outputStream().use(write)
                file.absolutePath
            }
        }.getOrNull()
    }
}
