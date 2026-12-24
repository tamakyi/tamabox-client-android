package one.shiroko.tamabox.client.core

import android.content.Context
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 应用级共享 OkHttpClient：API、图片、APK 下载都从这一个实例 newBuilder() 派生，
 * 共享连接池 / 调度器与 HTTP 磁盘缓存（服务端支持 ETag/304 时自动生效）。
 */
object AppHttp {
    private const val CACHE_BYTES = 32L * 1024 * 1024

    fun create(context: Context, userAgent: String): OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(File(context.applicationContext.cacheDir, "http_cache"), CACHE_BYTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val next = if (request.header("User-Agent") == null) {
                request.newBuilder().header("User-Agent", userAgent).build()
            } else request
            chain.proceed(next)
        }
        .build()
}
