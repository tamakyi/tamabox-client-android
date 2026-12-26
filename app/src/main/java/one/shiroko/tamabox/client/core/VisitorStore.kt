package one.shiroko.tamabox.client.core

import android.content.Context
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

/**
 * 访客模式的匿名 Cookie 存储（页面访问密码授权、math/gocaptcha/goslide 验证码会话、
 * 匿名投票防重指纹）。这些都不是登录态，只属于本站公开访客页面；与箱主设备密钥完全隔离。
 */
class VisitorCookieJar(context: Context) : CookieJar {
    private val prefs = context.applicationContext
        .getSharedPreferences("tamabox_visitor_cookies", Context.MODE_PRIVATE)
    private val lock = Any()
    private val cookies = mutableListOf<Cookie>()

    init {
        runCatching {
            val raw = prefs.getString(KEY_COOKIES, null) ?: return@runCatching
            val list = JSONArray(raw)
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                decodeCookie(o)?.let { cookies.add(it) }
            }
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            this.cookies.removeAll { it.expiresAt < now }
            for (cookie in cookies) {
                this.cookies.removeAll {
                    it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                }
                if (cookie.expiresAt >= now) this.cookies.add(cookie)
            }
            persist()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            this.cookies.removeAll { it.expiresAt < now }
            return this.cookies.filter { it.matches(url) }
        }
    }

    private fun persist() {
        val arr = JSONArray()
        for (c in cookies) arr.put(encodeCookie(c))
        prefs.edit().putString(KEY_COOKIES, arr.toString()).apply()
    }

    private fun encodeCookie(c: Cookie): JSONObject = JSONObject().apply {
        put("name", c.name)
        put("value", c.value)
        put("expiresAt", c.expiresAt)
        put("domain", c.domain)
        put("path", c.path)
        put("secure", c.secure)
        put("httpOnly", c.httpOnly)
        put("persistent", c.persistent)
        put("hostOnly", c.hostOnly)
    }

    private fun decodeCookie(o: JSONObject): Cookie? = runCatching {
        val builder = Cookie.Builder()
            .name(o.optString("name"))
            .value(o.optString("value"))
            .path(o.optString("path", "/"))
        if (o.optBoolean("hostOnly", true)) builder.hostOnlyDomain(o.optString("domain"))
        else builder.domain(o.optString("domain"))
        if (o.optBoolean("persistent", false)) builder.expiresAt(o.optLong("expiresAt"))
        if (o.optBoolean("secure", false)) builder.secure()
        if (o.optBoolean("httpOnly", false)) builder.httpOnly()
        builder.build()
    }.getOrNull()

    companion object {
        private const val KEY_COOKIES = "cookies_v1"
    }
}

/**
 * 匿名提问后拿到的题目 token（私密/未回答问题唯一钥匙）只保存在本机应用私有目录，
 * 用于重新打开自己的提问、继续追问；按「站点 + 箱主 domain + 题目 ID」隔离。
 */
object VisitorQuestionTokens {
    private const val PREFS = "tamabox_visitor_questions"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(server: String, domain: String, questionId: Long): String =
        server.trim().trimEnd('/') + "|" + domain.trim().lowercase() + "|" + questionId

    fun save(context: Context, server: String, domain: String, questionId: Long, token: String) {
        if (questionId <= 0 || token.isBlank()) return
        prefs(context).edit().putString(key(server, domain, questionId), token.trim()).apply()
    }

    fun get(context: Context, server: String, domain: String, questionId: Long): String =
        if (questionId <= 0) "" else prefs(context).getString(key(server, domain, questionId), "").orEmpty()

    fun remove(context: Context, server: String, domain: String, questionId: Long) {
        prefs(context).edit().remove(key(server, domain, questionId)).apply()
    }
}
