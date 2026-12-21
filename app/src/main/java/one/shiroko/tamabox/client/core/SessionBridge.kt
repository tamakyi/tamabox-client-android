package one.shiroko.tamabox.client.core

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 原生 HTTP 会话 ↔ WebView CookieManager 桥。
 *
 * 登录路径：原生 POST /api/v1/client/session（Origin 为空，服务端 allowedClientOrigin 放行）
 * 拿到 Set-Cookie 后写入 CookieManager，再让 WebView 加载站点页面即可带上登录态。
 * 与桌面端不同，这里不需要本地 127.0.0.1 引导服务。
 */
object SessionBridge {
    /**
     * 把 Set-Cookie 响应头逐条写入 WebView CookieManager。
     * 服务端 Cookie 为 HttpOnly + SameSite=Lax + Path=/（https 下带 Secure），
     * CookieManager.setCookie 接受完整 Set-Cookie 串，属性由 Chromium 解析。
     */
    fun applySetCookies(server: String, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val cm = CookieManager.getInstance()
        for (raw in setCookies) {
            val oneLine = raw.replace('\n', ' ').trim()
            if (oneLine.isNotEmpty()) cm.setCookie(server, oneLine)
        }
        cm.flush()
    }

    fun clearAll() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
    }

    /**
     * 首次打开站点（没有 theme Cookie）时，让网页主题跟随系统深浅色，
     * 避免深色系统下 App 外壳是深色而站点页面仍是白底。用户之后在站点里切换主题会写入
     * 自己的 theme Cookie，这里检测到已存在就不再覆盖。
     */
    fun ensureThemeCookie(server: String, dark: Boolean) {
        if (server.isEmpty()) return
        val cm = CookieManager.getInstance()
        val existing = cm.getCookie(server).orEmpty()
        if (existing.contains("theme=")) return
        cm.setCookie(server, "theme=${if (dark) "dark" else "light"}; path=/")
        cm.flush()
    }
}

/**
 * 让 OkHttp 复用 WebView 的 Cookie：读取 CookieManager.getCookie(url)，
 * 回写时转成 CookieManager.setCookie。仅在需要带会话 Cookie 的原生请求时使用。
 */
class WebViewCookieJar : CookieJar {
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val header = CookieManager.getInstance().getCookie(url.toString()) ?: return emptyList()
        val out = ArrayList<Cookie>()
        for (part in header.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.isEmpty()) continue
            val builder = Cookie.Builder().name(name).value(value).domain(url.host).path("/")
            if (url.isHttps) builder.secure()
            out.add(builder.build())
        }
        return out
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val cm = CookieManager.getInstance()
        for (cookie in cookies) {
            cm.setCookie(url.toString(), cookie.toString())
        }
        cm.flush()
    }
}
