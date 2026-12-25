package one.shiroko.tamabox.client.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 两级图片缓存：
 * - 内存 LRU：按“URL + 目标尺寸桶”缓存已解码位图，避免缩略图按 1400px 常驻；
 * - 磁盘 LRU：缓存原始图片字节，进程重启后仍可直接解码，不再重复下载；
 * - 同一 URL 的并发请求合并为一次下载（in-flight 去重）。
 *
 * 网络客户端由 Application 注入，与 API 共用连接池，UA 统一为 ClientInfo.userAgent()。
 */
object ImageStore {
    private const val MAX_MEMORY_BYTES = 32 * 1024 * 1024
    private const val MAX_DISK_BYTES = 64L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 12L * 1024 * 1024

    private val memory = object : LruCache<String, ImageBitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val downloads = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()

    @Volatile
    private var configured = false
    /** 清理代次：清理开始后，旧代次仍在途的下载不得把图片重新写回磁盘。 */
    @Volatile
    private var generation = 0L
    private lateinit var diskDir: File
    private lateinit var http: OkHttpClient

    fun configure(context: Context, shared: OkHttpClient, userAgent: String) {
        diskDir = File(context.applicationContext.cacheDir, "image_cache").apply { mkdirs() }
        http = shared.newBuilder()
            .callTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val next = if (request.header("User-Agent") == null) {
                    request.newBuilder().header("User-Agent", userAgent).build()
                } else request
                chain.proceed(next)
            }
            .build()
        configured = true
    }

    /**
     * 清空全部图片缓存（内存 + 磁盘）。图片 URL 不带 profileId，无法可靠按站点过滤，
     * 删除站点/密钥失效时整体清空最安全；清理后下次按需重新下载。LruCache/ConcurrentHashMap 线程安全。
     */
    fun clearAll() {
        generation += 1
        memory.evictAll()
        downloads.clear()
        if (configured) {
            runCatching { diskDir.listFiles()?.forEach { it.delete() } }
        }
    }

    private fun bucketFor(targetPx: Int): Int {
        var bucket = 64
        val wanted = targetPx.coerceIn(64, 4096)
        while (bucket < wanted) bucket *= 2
        return bucket
    }

    private fun memoryKey(url: String, bucket: Int) = "$url@$bucket"

    fun cached(url: String, targetPx: Int): ImageBitmap? {
        if (url.isEmpty()) return null
        return memory.get(memoryKey(url, bucketFor(targetPx)))
    }

    private fun diskKey(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun readDisk(url: String): ByteArray? {
        if (!configured) return null
        return runCatching {
            val file = File(diskDir, diskKey(url))
            if (!file.isFile || file.length() <= 0L) return@runCatching null
            file.setLastModified(System.currentTimeMillis())
            file.readBytes()
        }.getOrNull()
    }

    private fun writeDisk(url: String, bytes: ByteArray) {
        if (!configured) return
        runCatching {
            val dir = diskDir.apply { mkdirs() }
            val target = File(dir, diskKey(url))
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
            target.setLastModified(System.currentTimeMillis())
            evictDisk(dir)
        }
    }

    private fun evictDisk(dir: File) {
        val files = dir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= MAX_DISK_BYTES) break
            total -= file.length()
            runCatching { file.delete() }
        }
    }

    /** 阻塞下载只发生在 IO 线程；调用方通过 CompletableDeferred 合并并发请求。 */
    private fun downloadSync(url: String): ByteArray? {
        if (!configured) return null
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "image/*")
                .build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                if (body.contentLength() > MAX_IMAGE_BYTES) return@use null
                val input = body.byteStream()
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_IMAGE_BYTES) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private suspend fun fetchBytes(url: String): ByteArray? {
        downloads[url]?.let { return it.await() }
        val gate = CompletableDeferred<ByteArray?>()
        val existing = downloads.putIfAbsent(url, gate)
        if (existing != null) return existing.await()
        var result: ByteArray? = null
        val startedGeneration = generation
        try {
            result = withContext(NonCancellable + Dispatchers.IO) { downloadSync(url) }
            if (result != null && startedGeneration == generation) {
                withContext(NonCancellable + Dispatchers.IO) { writeDisk(url, result!!) }
            }
            return result
        } finally {
            gate.complete(result)
            downloads.remove(url, gate)
        }
    }

    private fun decode(bytes: ByteArray, bucket: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxSide / (sample * 2) >= bucket) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }

    /** 读取图片：内存命中 → 磁盘命中 → 去重下载 → 按目标尺寸采样解码。 */
    suspend fun load(url: String, targetPx: Int): ImageBitmap? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        if (!configured) return null
        val bucket = bucketFor(targetPx)
        val key = memoryKey(url, bucket)
        memory.get(key)?.let { return it }
        val startedGeneration = generation
        val bytes = readDisk(url) ?: fetchBytes(url) ?: return null
        return withContext(Dispatchers.Default) {
            decode(bytes, bucket)?.also { if (startedGeneration == generation) memory.put(key, it) }
        }
    }
}
