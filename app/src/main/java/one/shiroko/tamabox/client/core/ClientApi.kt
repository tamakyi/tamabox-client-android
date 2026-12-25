package one.shiroko.tamabox.client.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

// ───────────────────────── JSON 解析小工具 ─────────────────────────

internal fun JSONObject.optText(key: String): String = if (isNull(key)) "" else optString(key, "")
internal fun JSONObject.optTextOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }
internal fun JSONObject.objOrNull(key: String): JSONObject? = if (isNull(key)) null else optJSONObject(key)
internal fun JSONObject.arr(key: String): JSONArray = optJSONArray(key) ?: JSONArray()
internal fun <T> JSONArray.mapObjects(block: (JSONObject) -> T): List<T> {
    val out = ArrayList<T>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { out.add(block(it)) }
    return out
}
internal fun JSONArray.toStringList(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        if (!isNull(i)) optString(i, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
    }
    return out
}

// ───────────────────────── 数据模型 ─────────────────────────

data class ProfileUser(
    val id: Long = 0,
    val name: String = "",
    val domain: String = "",
    val avatar: String = "",
    val language: String = "",
    val allowChat: Boolean = false,
    val chatMaxMessages: Int = 0,
)

data class FeatureState(
    val enabled: Boolean = false,
    val open: Boolean = false,
    val reason: String = "",
    val quotaLimit: Long = 0,
    val quotaCount: Long = 0,
)

data class ProfileLimits(
    val answerContentLen: Int = 0,
    val followUpContentLen: Int = 0,
    val chatMessageLen: Int = 0,
    val chatMaxMessages: Int = 0,
    val maxFollowUpCount: Int = 0,
)

data class ClientProfile(
    val user: ProfileUser,
    val features: Map<String, FeatureState>,
    val limits: ProfileLimits,
    val restrictionLevel: String,
    val serverTime: String,
)

data class QuestionListItem(
    val id: Long,
    val content: String,
    val isAnswered: Boolean,
    val isRead: Boolean,
    val isPrivate: Boolean,
    val isPinned: Boolean,
    val reportCount: Long,
    val createdAt: String,
)

data class QuestionStats(
    val total: Long,
    val answered: Long,
    val unanswered: Long,
    val read: Long,
    val unread: Long,
    val private: Long,
    val pinned: Long,
)

data class QuestionPage(
    val items: List<QuestionListItem>,
    val hasMore: Boolean,
    val nextCursor: String,
    val stats: QuestionStats?,
)

data class FollowUpItem(
    val id: Long,
    val content: String,
    val answer: String,
    val createdAt: String,
    val revision: String = "",
)

data class QuestionDetail(
    val id: Long,
    val content: String,
    val answer: String,
    val isAnswered: Boolean,
    val isRead: Boolean,
    val isPrivate: Boolean,
    val isPinned: Boolean,
    val reportCount: Long,
    val createdAt: String,
    val answeredAt: String?,
    val askImages: List<String>,
    val answerImages: List<String>,
    val followUps: List<FollowUpItem>,
    val followUpLimit: Int,
    val nextUnreadId: Long,
    val answerRevision: String = "",
)

data class ActionResult(
    val ok: Boolean,
    val isRead: Boolean? = null,
    val isPinned: Boolean? = null,
    val isPrivate: Boolean? = null,
    val nextUnreadId: Long = 0,
)

data class QuestionListFilter(
    val status: String = "",
    val type: String = "",
    val read: String = "",
    val reported: Boolean = false,
    val sort: String = "latest",
    val query: String = "",
    val cursor: String = "",
    val limit: Int = 30,
)

data class ConversationListItem(
    val token: String,
    val firstMessage: String,
    val isBlocked: Boolean,
    val isClosed: Boolean,
    val messageCount: Int,
    val maxMessages: Int,
    val createdAt: String,
)

data class ConversationPage(
    val items: List<ConversationListItem>,
    val total: Long,
    val hasMore: Boolean,
    val nextCursor: String,
)

data class ChatMessage(
    val id: Long,
    val senderId: Long,
    val mine: Boolean,
    val content: String,
    val images: List<String>,
    val blocked: Boolean,
    val createdAt: String,
)

data class ConversationDetail(
    val ok: Boolean,
    val token: String,
    val messageCount: Int,
    val maxMessages: Int,
    val isClosed: Boolean,
    val isBlocked: Boolean,
    val chatEnabled: Boolean,
    val canSend: Boolean,
    val chatMessageLimit: Int,
    val createdAt: String,
    val messages: List<ChatMessage>,
    val hasMore: Boolean = false,
    val nextCursor: String = "",
)

data class ChatSendResult(
    val message: ChatMessage?,
    val messageCount: Int,
    val maxMessages: Int,
    val isClosed: Boolean,
    val canSend: Boolean,
)

data class VoteSummary(
    val id: Long,
    val title: String,
    val description: String,
    val type: String,
    val status: String,
    val visibility: String,
    val voterScope: String,
    val showResult: String,
    val allowCustom: Boolean,
    val maxChoices: Int,
    val startAt: String?,
    val endAt: String?,
    val quotaLimit: Int,
    val linkToken: String,
    val shareUrl: String,
    val submissionCount: Long,
    val optionCount: Long,
    val effectiveStatus: String,
    val remainingText: String,
)

data class VoteListPage(
    val items: List<VoteSummary>,
    val hasMore: Boolean,
    val nextCursor: String,
)

data class VoteOption(
    val id: Long,
    val content: String,
)

data class VoteFormField(
    val id: Long,
    val fieldType: String,
    val label: String,
    val required: Boolean,
    val maxLength: Int,
    val options: List<String>,
    val sortOrder: Int,
    val allowCustom: Boolean,
)

data class VoteDetail(
    val vote: VoteSummary,
    val options: List<VoteOption>,
    val formFields: List<VoteFormField>,
    val lockedContent: Boolean,
    val canEdit: Boolean,
    val canPublish: Boolean,
    val canClose: Boolean,
    val canDelete: Boolean,
    val maxOptionLen: Int,
    val maxCustomLen: Int,
    val revision: String = "",
)

data class SettingsUser(
    val id: Long,
    val name: String,
    val email: String,
    val domain: String,
    val avatar: String,
    val language: String,
    val notifyEmail: Boolean,
    val telegramChatId: String,
    val allowChat: Boolean,
    val chatMaxMessages: Int,
    val dailyMessageLimit: Int,
    val showInHome: Boolean,
    val tags: String,
)

data class SettingsProfile(
    val intro: String,
    val introColor: String,
    val usernameColor: String,
    val background: String,
    val backgroundImage: String,
    val backgroundImageAlpha: String,
    val theme: String,
    val acfunLink: String,
    val biliLink: String,
    val weiboLink: String,
    val blogLink: String,
    val xiaohongshuLink: String,
)

data class SettingsSecurity(
    val hasPagePassword: Boolean,
    val hasAskPassword: Boolean,
    val totpEnabled: Boolean,
    val totpPending: Boolean,
    val moderationStrictness: String,
    val effectiveStrictness: String,
    val strictnessLocked: Boolean,
    val restrictionLevel: String,
    val harassmentRegisterOnly: Boolean,
    val blockWords: String,
)

data class FeatureSettings(
    val key: String,
    val enabled: Boolean,
    val open: Boolean,
    val reason: String,
    val openAt: String?,
    val closeAt: String?,
    val nextOpenAt: String?,
    val lastCloseAt: String?,
    val quotaLimit: Long,
    val quotaCount: Long,
    val quotaResetAt: String?,
    val scheduleDays: String,
    val scheduleStart: String,
    val scheduleEnd: String,
    val mode: String,
)

data class SettingsLimits(
    val questionContentLen: Int,
    val answerContentLen: Int,
    val followUpContentLen: Int,
    val chatMessageLen: Int,
    val chatMaxMessages: Int,
    val dailyMessageLimitMax: Int,
    val maxFollowUpCount: Int,
    val maxTags: Int,
    val maxTagLen: Int,
    val maxBlockWords: Int,
    val maxBlockWordLen: Int,
    val customAnswerLen: Int,
    val voteOptionLen: Int,
    val quotaLimitMax: Int,
)

data class ThemeOption(
    val slug: String,
    val name: String,
    val swatch: String,
)

data class KeyPolicy(
    val lifetimeDays: Int,
    val maxActive: Int,
)

data class ClientSettings(
    val user: SettingsUser,
    val profile: SettingsProfile,
    val security: SettingsSecurity,
    val features: Map<String, FeatureSettings>,
    val limits: SettingsLimits,
    val themes: List<ThemeOption>,
    val clientKeyPolicy: KeyPolicy,
    val serverTime: String,
    val revision: String = "",
)

data class ClientKeyItem(
    val id: Long,
    val deviceName: String,
    val createdAt: String,
    val expiresAt: String,
    val lastUsedAt: String?,
    val lastUsedIp: String,
    val lastUsedUa: String,
)

data class ClientKeysPage(
    val items: List<ClientKeyItem>,
    val policy: KeyPolicy,
)

data class ClientKeyFile(
    val version: Int,
    val server: String,
    val token: String,
    val device: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", version)
        put("server", server)
        put("token", token)
        if (device.isNotEmpty()) put("device", device)
    }
}

data class InsightWindow(
    val pv: Long,
    val uv: Long,
    val questions: Long,
    val answers: Long,
    val prevPv: Long,
    val hasPrev: Boolean,
    val delta: Double,
    val hasDelta: Boolean,
)

data class InsightDay(
    val key: String,
    val label: String,
    val weekday: String,
    val pv: Long,
    val uv: Long,
    val questions: Long,
    val answers: Long,
    val pvHeight: Double,
    val uvHeight: Double,
    val qHeight: Double,
    val isToday: Boolean,
)

data class InsightHour(
    val hour: Int,
    val n: Long,
    val height: Double,
)

data class InsightFunnel(
    val total: Long = 0,
    val answered: Long = 0,
    val readOnly: Long = 0,
    val unread: Long = 0,
    val private: Long = 0,
    val anonymous: Long = 0,
    val pinned: Long = 0,
    val repliedIn24h: Long = 0,
    val avgReplyHour: Double = 0.0,
    val lastQuestionAt: String? = null,
    val lastAnswerAt: String? = null,
)

data class Insights(
    val lang: String,
    val hasViews: Boolean,
    val since: String,
    val today: InsightWindow,
    val week: InsightWindow,
    val month: InsightWindow,
    val all: InsightWindow,
    val days: List<InsightDay>,
    val hours: List<InsightHour>,
    val peakHour: Int,
    val peakHourN: Long,
    val funnel: InsightFunnel,
    val conversion: Double,
    val answerRate: Double,
    val fastReply: Double,
    val bestDay: InsightDay?,
    val answerRateText: String,
    val conclusions: List<String>,
)

data class ExploreUser(
    val id: Long,
    val name: String,
    val domain: String,
    val avatar: String,
    val intro: String,
    val tagList: List<String>,
    val tagColor: List<String>,
)

data class ExploreVote(
    val id: Long,
    val title: String,
    val type: String,
    val linkToken: String,
    val url: String,
    val createdAt: String,
)

data class ExploreData(
    val users: List<ExploreUser>,
    val keyword: String,
    val sort: String,
    val page: Int,
    val pageSize: Int,
    val total: Long,
    val totalPages: Int,
    val hasPrev: Boolean,
    val hasNext: Boolean,
    val hotTags: List<String>,
    val recommendUsers: List<ExploreUser>,
    val hotVotes: List<ExploreVote>,
    val allVotes: List<ExploreVote>,
)

data class VoteFieldInput(
    val fieldType: String,
    val label: String,
    val required: Boolean,
    val maxLength: Int,
    val options: List<String>,
    val allowCustom: Boolean,
)

/** 上传图片的字节与元信息；由调用方从 ContentResolver 读取。 */
data class UploadImage(
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
)

/** 探索公开接口的查询参数（与 Windows 客户端 explore_api.go 对齐）。 */
internal fun buildExploreQuery(
    queryText: String,
    sort: String,
    page: Int,
    include: String? = null,
): Map<String, String?> =
    linkedMapOf(
        "q" to queryText.trim().ifBlank { null },
        "sort" to sort.takeIf { it == "oldest" || it == "latest" },
        "page" to page.takeIf { it > 1 }?.toString(),
        "include" to include?.trim()?.ifBlank { null },
    )

// ───────────────────────── API 客户端 ─────────────────────────

/**
 * 原生客户端 JSON API（/api/v1/client/），与 Windows 客户端 native_api.go /
 * explore_api.go / insights_api.go 对齐：全部用设备密钥 Bearer 鉴权，不依赖 Cookie、
 * Session 或 CSRF，也不加载任何网页。
 */
class ClientApi(private val userAgent: String, sharedHttp: OkHttpClient? = null) {
    private val base: OkHttpClient = sharedHttp ?: OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // JSON 请求有总超时上限；上传单独放宽。三者通过 newBuilder() 派生，共享连接池与调度器。
    private val http: OkHttpClient = base.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val uploadHttp: OkHttpClient = base.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
    private val streamHttp: OkHttpClient = base.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    // 无数据库加列的乐观并发：缓存最近一次 GET/写入返回的 revision，按 server+token+资源隔离。
    private val editRevisions = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun editKey(server: String, token: String, key: String): String =
        server.trim().trimEnd('/') + "|" + token.trim() + "|" + key

    private fun rememberEditRevision(server: String, token: String, key: String, revision: String) {
        if (revision.isNotBlank()) editRevisions[editKey(server, token, key)] = revision
    }

    private fun cachedEditRevision(server: String, token: String, key: String): String =
        editRevisions[editKey(server, token, key)].orEmpty()

    private suspend fun ensureEditRevision(
        server: String,
        token: String,
        key: String,
        loader: suspend () -> Unit,
    ): String {
        if (cachedEditRevision(server, token, key).isNotBlank()) return cachedEditRevision(server, token, key)
        loader()
        return cachedEditRevision(server, token, key)
    }

    private fun rememberQuestionRevisions(server: String, token: String, d: QuestionDetail) {
        rememberEditRevision(server, token, "answer:${d.id}", d.answerRevision)
        for (fu in d.followUps) {
            rememberEditRevision(server, token, "followup:${d.id}:${fu.id}", fu.revision)
        }
    }

    private class RawResponse(val code: Int, val body: ByteArray)

    /**
     * 用 OkHttp 的 enqueue 执行请求，协程取消时会真正 call.cancel() 中断网络与响应读取；
     * 阻塞 execute() 无法被协程取消，快速切换筛选时旧响应仍会下载并解析完整 JSON。
     */
    private suspend fun execute(client: OkHttpClient, request: Request): RawResponse =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    if (call.isCanceled()) cont.cancel() else cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val limit = if (resp.code in 200..299) 16L * 1024 * 1024 else 256L * 1024
                            val raw = try {
                                readLimited(resp.body, limit)
                            } catch (e: ApiException) {
                                throw e
                            } catch (e: IOException) {
                                throw ApiException("读取站点响应失败")
                            }
                            if (cont.isActive) cont.resume(RawResponse(resp.code, raw))
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }

    private suspend fun send(
        server: String,
        token: String,
        method: String,
        path: String,
        query: Map<String, String?> = emptyMap(),
        json: JSONObject? = null,
        multipart: MultipartBody? = null,
        accept: String = "application/json",
        editRevision: String? = null,
        editForce: Boolean = false,
    ): ByteArray {
        val base = server.trim().trimEnd('/') + path
        val url = base.toHttpUrlOrNull() ?: throw ApiException("站点地址无效")
        val builder = url.newBuilder()
        query.forEach { (k, v) -> if (!v.isNullOrEmpty()) builder.addQueryParameter(k, v) }
        val reqBuilder = Request.Builder()
            .url(builder.build())
            .header("User-Agent", userAgent)
            .header("Accept", accept)
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${token.trim()}")
        if (!editRevision.isNullOrBlank()) reqBuilder.header("X-Edit-Revision", editRevision)
        if (editForce) reqBuilder.header("X-Edit-Force", "1")
        val body = when {
            multipart != null -> multipart
            json != null -> json.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            method == "POST" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        reqBuilder.method(method, body)
        val request = reqBuilder.build()
        val client = if (multipart != null) uploadHttp else http
        // 仅幂等 GET 在网络异常 / 5xx 时自动重试一次；写操作绝不自动重放。
        val maxAttempts = if (method == "GET") 2 else 1
        var attempt = 0
        while (true) {
            val raw = try {
                execute(client, request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // 超时不重试：单次请求已有 20s 总超时，避免 GET 超时后把首屏最坏等待翻倍。
                val timedOut = e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException
                if (attempt + 1 < maxAttempts && !timedOut) {
                    attempt++
                    delay(300L + Random.nextLong(0L, 150L))
                    continue
                }
                throw ApiException("网络不可用或站点无法访问")
            }
            if (raw.code == 401) throw KeyInvalidException("客户端密钥无效或已过期")
            if (raw.code !in 200..299) {
                if (raw.code in 500..599 && attempt + 1 < maxAttempts) {
                    attempt++
                    delay(300L + Random.nextLong(0L, 150L))
                    continue
                }
                val text = raw.body.toString(Charsets.UTF_8)
                var conflict = false
                var conflictCode = ""
                var currentRevision = ""
                val message = runCatching {
                    val o = JSONObject(text)
                    conflict = o.optBoolean("conflict")
                    conflictCode = o.optText("code")
                    currentRevision = o.optText("revision")
                    o.optText("error").ifBlank { o.optText("message") }
                }.getOrDefault("")
                throw ApiException(
                    message.ifBlank { "站点返回 HTTP ${raw.code}" },
                    conflict = conflict,
                    conflictCode = conflictCode,
                    currentRevision = currentRevision,
                )
            }
            return raw.body
        }
    }

    /** 限制响应体大小，避免异常/恶意服务端返回超大响应拖垮客户端内存。 */
    private fun readLimited(body: okhttp3.ResponseBody?, maxBytes: Long): ByteArray {
        val input = body?.byteStream() ?: return ByteArray(0)
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw ApiException("站点响应过大")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun jsonOf(raw: ByteArray): JSONObject {
        if (raw.isEmpty()) return JSONObject()
        return try {
            JSONObject(raw.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw ApiException("站点返回的数据格式无效")
        }
    }

    private suspend fun getJson(server: String, token: String, path: String, query: Map<String, String?> = emptyMap()): JSONObject =
        jsonOf(send(server, token, "GET", path, query))

    private suspend fun postJson(
        server: String,
        token: String,
        path: String,
        payload: JSONObject? = null,
        editRevision: String? = null,
        editForce: Boolean = false,
    ): JSONObject = jsonOf(
        send(server, token, "POST", path, json = payload, multipart = null,
            editRevision = editRevision, editForce = editForce),
    )

    private fun multipart(parts: Map<String, String>, image: UploadImage?): MultipartBody {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
        parts.forEach { (k, v) -> b.addFormDataPart(k, v) }
        if (image != null) {
            b.addFormDataPart(
                "image",
                image.fileName.ifBlank { "image.jpg" },
                image.bytes.toRequestBody(image.mimeType.ifBlank { "image/jpeg" }.toMediaTypeOrNull()),
            )
        }
        return b.build()
    }

    private fun encodeSegment(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    // ── profile ──

    suspend fun profile(server: String, token: String): ClientProfile {
        val o = getJson(server, token, "/api/v1/client/profile")
        val u = o.optJSONObject("user") ?: JSONObject()
        val features = LinkedHashMap<String, FeatureState>()
        o.optJSONObject("features")?.let { fs ->
            val keys = fs.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val f = fs.optJSONObject(k) ?: continue
                features[k] = FeatureState(
                    enabled = f.optBoolean("enabled", false),
                    open = f.optBoolean("open", false),
                    reason = f.optText("reason"),
                    quotaLimit = f.optLong("quota_limit", 0),
                    quotaCount = f.optLong("quota_count", 0),
                )
            }
        }
        val l = o.optJSONObject("limits") ?: JSONObject()
        return ClientProfile(
            user = ProfileUser(
                id = u.optLong("id"), name = u.optText("name"), domain = u.optText("domain"),
                avatar = u.optText("avatar"), language = u.optText("language"),
                allowChat = u.optBoolean("allow_chat"), chatMaxMessages = u.optInt("chat_max_messages"),
            ),
            features = features,
            limits = ProfileLimits(
                answerContentLen = l.optInt("answer_content_len"),
                followUpContentLen = l.optInt("followup_content_len"),
                chatMessageLen = l.optInt("chat_message_len"),
                chatMaxMessages = l.optInt("chat_max_messages"),
                maxFollowUpCount = l.optInt("max_follow_up_count"),
            ),
            restrictionLevel = o.optText("restriction_level"),
            serverTime = o.optText("server_time"),
        )
    }

    // ── questions ──

    private fun parseQuestionItem(o: JSONObject) = QuestionListItem(
        id = o.optLong("id"), content = o.optText("content"),
        isAnswered = o.optBoolean("is_answered"), isRead = o.optBoolean("is_read"),
        isPrivate = o.optBoolean("is_private"), isPinned = o.optBoolean("is_pinned"),
        reportCount = o.optLong("report_count"), createdAt = o.optText("created_at"),
    )

    private fun parseQuestionDetail(o: JSONObject) = QuestionDetail(
        id = o.optLong("id"), content = o.optText("content"), answer = o.optText("answer"),
        isAnswered = o.optBoolean("is_answered"), isRead = o.optBoolean("is_read"),
        isPrivate = o.optBoolean("is_private"), isPinned = o.optBoolean("is_pinned"),
        reportCount = o.optLong("report_count"), createdAt = o.optText("created_at"),
        answeredAt = o.optTextOrNull("answered_at"),
        askImages = o.arr("ask_images").toStringList(),
        answerImages = o.arr("answer_images").toStringList(),
        followUps = o.arr("follow_ups").mapObjects {
            FollowUpItem(it.optLong("id"), it.optText("content"), it.optText("answer"), it.optText("created_at"), it.optText("revision"))
        },
        followUpLimit = o.optInt("follow_up_limit"),
        nextUnreadId = o.optLong("next_unread_id"),
        answerRevision = o.optText("answer_revision"),
    )

    suspend fun listQuestions(server: String, token: String, f: QuestionListFilter): QuestionPage {
        val q = linkedMapOf<String, String?>(
            "status" to f.status.ifBlank { null },
            "type" to f.type.ifBlank { null },
            "read" to f.read.ifBlank { null },
            "reported" to if (f.reported) "reported" else null,
            "sort" to f.sort.ifBlank { null },
            "q" to f.query.trim().ifBlank { null },
            "cursor" to f.cursor.ifBlank { null },
            "limit" to f.limit.takeIf { it > 0 }?.toString(),
            // 列表只显示摘要，截断 content 避免长文翻页时下载全文。
            "excerpt_len" to "120",
            // 翻页不重复执行统计 COUNT；首屏与刷新仍带 stats 供角标/概览。
            "with_stats" to if (f.cursor.isNotBlank()) "0" else null,
        )
        val o = getJson(server, token, "/api/v1/client/questions", q)
        val stats = o.optJSONObject("stats")?.let {
            QuestionStats(
                total = it.optLong("total"), answered = it.optLong("answered"),
                unanswered = it.optLong("unanswered"), read = it.optLong("read"),
                unread = it.optLong("unread"), private = it.optLong("private"),
                pinned = it.optLong("pinned"),
            )
        }
        return QuestionPage(
            items = o.arr("items").mapObjects(::parseQuestionItem),
            hasMore = o.optBoolean("has_more"),
            nextCursor = o.optText("next_cursor"),
            stats = stats,
        )
    }

    suspend fun getQuestion(server: String, token: String, id: Long): QuestionDetail {
        val detail = parseQuestionDetail(getJson(server, token, "/api/v1/client/questions/$id"))
        rememberQuestionRevisions(server, token, detail)
        return detail
    }

    suspend fun answerQuestion(server: String, token: String, id: Long, answer: String, image: UploadImage?, force: Boolean = false): Pair<String, QuestionDetail> {
        val path = "/api/v1/client/questions/$id/answer"
        val rev = ensureEditRevision(server, token, "answer:$id") { getQuestion(server, token, id) }
        val raw = if (image != null) {
            send(server, token, "POST", path, multipart = multipart(mapOf("answer" to answer), image), editRevision = rev, editForce = force)
        } else {
            send(server, token, "POST", path, json = JSONObject().put("answer", answer), editRevision = rev, editForce = force)
        }
        val o = jsonOf(raw)
        val detail = parseQuestionDetail(o.optJSONObject("question") ?: JSONObject())
        rememberQuestionRevisions(server, token, detail)
        return o.optText("message") to detail
    }

    suspend fun answerFollowUp(server: String, token: String, questionId: Long, followUpId: Long, answer: String, force: Boolean = false): Pair<String, QuestionDetail> {
        val rev = ensureEditRevision(server, token, "followup:$questionId:$followUpId") { getQuestion(server, token, questionId) }
        val o = postJson(
            server, token, "/api/v1/client/questions/$questionId/follow-ups/$followUpId/answer",
            JSONObject().put("answer", answer),
            editRevision = rev, editForce = force,
        )
        val detail = parseQuestionDetail(o.optJSONObject("question") ?: JSONObject())
        rememberQuestionRevisions(server, token, detail)
        return o.optText("message") to detail
    }

    private suspend fun action(server: String, token: String, path: String, payload: JSONObject? = null): ActionResult {
        val o = postJson(server, token, path, payload)
        return ActionResult(
            ok = o.optBoolean("ok", true),
            isRead = if (o.has("is_read") && !o.isNull("is_read")) o.optBoolean("is_read") else null,
            isPinned = if (o.has("is_pinned") && !o.isNull("is_pinned")) o.optBoolean("is_pinned") else null,
            isPrivate = if (o.has("is_private") && !o.isNull("is_private")) o.optBoolean("is_private") else null,
            nextUnreadId = o.optLong("next_unread_id"),
        )
    }

    suspend fun questionSetRead(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/read")
    suspend fun questionSetUnread(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/unread")
    suspend fun questionTogglePin(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/pin")
    suspend fun questionNextUnread(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/next-unread")
    suspend fun questionSetPrivate(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/private")
    suspend fun questionSetPublic(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/public")
    suspend fun questionDelete(server: String, token: String, id: Long) = action(server, token, "/api/v1/client/questions/$id/delete")

    // ── chats ──

    private fun parseChatMessage(o: JSONObject) = ChatMessage(
        id = o.optLong("id"), senderId = o.optLong("sender_id"), mine = o.optBoolean("mine"),
        content = o.optText("content"), images = o.arr("images").toStringList(),
        blocked = o.optBoolean("blocked"), createdAt = o.optText("created_at"),
    )

    private fun parseChatList(o: JSONObject) = o.arr("items").mapObjects {
        ConversationListItem(
            token = it.optText("token"), firstMessage = it.optText("first_message"),
            isBlocked = it.optBoolean("is_blocked"), isClosed = it.optBoolean("is_closed"),
            messageCount = it.optInt("message_count"), maxMessages = it.optInt("max_messages"),
            createdAt = it.optText("created_at"),
        )
    }

    suspend fun listChats(server: String, token: String, cursor: String = "", limit: Int = 30): ConversationPage {
        val o = getJson(
            server, token, "/api/v1/client/chats",
            mapOf("cursor" to cursor.ifBlank { null }, "limit" to limit.takeIf { it > 0 }?.toString()),
        )
        return ConversationPage(
            items = parseChatList(o),
            total = o.optLong("total"), hasMore = o.optBoolean("has_more"), nextCursor = o.optText("next_cursor"),
        )
    }

    suspend fun getChat(
        server: String,
        token: String,
        chatToken: String,
        limit: Int = 30,
        beforeId: Long? = null,
    ): ConversationDetail {
        val o = getJson(
            server, token, "/api/v1/client/chats/${encodeSegment(chatToken)}",
            linkedMapOf(
                "limit" to limit.takeIf { it > 0 }?.toString(),
                "before_id" to beforeId?.takeIf { it > 0 }?.toString(),
            ),
        )
        return ConversationDetail(
            ok = o.optBoolean("ok", true), token = o.optText("token"),
            messageCount = o.optInt("message_count"), maxMessages = o.optInt("max_messages"),
            isClosed = o.optBoolean("is_closed"), isBlocked = o.optBoolean("is_blocked"),
            chatEnabled = o.optBoolean("chat_enabled", true), canSend = o.optBoolean("can_send"),
            chatMessageLimit = o.optInt("chat_message_limit"), createdAt = o.optText("created_at"),
            messages = o.arr("messages").mapObjects(::parseChatMessage),
            hasMore = o.optBoolean("has_more"),
            nextCursor = o.optText("next_cursor"),
        )
    }

    suspend fun sendChatMessage(server: String, token: String, chatToken: String, content: String, image: UploadImage?): ChatSendResult {
        val path = "/api/v1/client/chats/${encodeSegment(chatToken)}/messages"
        val raw = if (image != null) {
            send(server, token, "POST", path, multipart = multipart(mapOf("content" to content), image))
        } else {
            send(server, token, "POST", path, json = JSONObject().put("content", content))
        }
        val o = jsonOf(raw)
        val conv = o.optJSONObject("conversation") ?: JSONObject()
        return ChatSendResult(
            message = o.optJSONObject("message")?.let(::parseChatMessage),
            messageCount = conv.optInt("message_count"),
            maxMessages = conv.optInt("max_messages"),
            isClosed = conv.optBoolean("is_closed"),
            canSend = conv.optBoolean("can_send"),
        )
    }

    suspend fun toggleChatBlock(server: String, token: String, chatToken: String): Boolean {
        val o = postJson(server, token, "/api/v1/client/chats/${encodeSegment(chatToken)}/block")
        return o.optBoolean("is_blocked")
    }

    suspend fun deleteChat(server: String, token: String, chatToken: String) {
        action(server, token, "/api/v1/client/chats/${encodeSegment(chatToken)}/delete")
    }

    // ── votes ──

    private fun parseVoteSummary(o: JSONObject) = VoteSummary(
        id = o.optLong("id"), title = o.optText("title"), description = o.optText("description"),
        type = o.optText("type"), status = o.optText("status"), visibility = o.optText("visibility"),
        voterScope = o.optText("voter_scope"), showResult = o.optText("show_result"),
        allowCustom = o.optBoolean("allow_custom"), maxChoices = o.optInt("max_choices", 1),
        startAt = o.optTextOrNull("start_at"), endAt = o.optTextOrNull("end_at"),
        quotaLimit = o.optInt("quota_limit"), linkToken = o.optText("link_token"),
        shareUrl = o.optText("share_url"), submissionCount = o.optLong("submission_count"),
        optionCount = o.optLong("option_count"), effectiveStatus = o.optText("effective_status"),
        remainingText = o.optText("remaining_text"),
    )

    private fun parseVoteDetail(o: JSONObject) = VoteDetail(
        vote = parseVoteSummary(o.optJSONObject("vote") ?: JSONObject()),
        options = o.arr("options").mapObjects { VoteOption(it.optLong("id"), it.optText("content")) },
        formFields = o.arr("form_fields").mapObjects {
            VoteFormField(
                id = it.optLong("id"), fieldType = it.optText("field_type"), label = it.optText("label"),
                required = it.optBoolean("required"), maxLength = it.optInt("max_length"),
                options = it.arr("options").toStringList(), sortOrder = it.optInt("sort_order"),
                allowCustom = it.optBoolean("allow_custom"),
            )
        },
        lockedContent = o.optBoolean("locked_content"), canEdit = o.optBoolean("can_edit"),
        canPublish = o.optBoolean("can_publish"), canClose = o.optBoolean("can_close"),
        canDelete = o.optBoolean("can_delete"), maxOptionLen = o.optInt("max_option_len"),
        maxCustomLen = o.optInt("max_custom_len"),
        revision = o.optText("revision"),
    )

    suspend fun listVotes(server: String, token: String, status: String = "", cursor: String = "", limit: Int = 30): VoteListPage {
        val o = getJson(
            server, token, "/api/v1/client/votes",
            mapOf("status" to status.ifBlank { null }, "cursor" to cursor.ifBlank { null }, "limit" to limit.takeIf { it > 0 }?.toString()),
        )
        return VoteListPage(
            items = o.arr("items").mapObjects(::parseVoteSummary),
            hasMore = o.optBoolean("has_more"), nextCursor = o.optText("next_cursor"),
        )
    }

    private fun rememberVoteRevision(server: String, token: String, d: VoteDetail): VoteDetail {
        val id = if (d.vote.id > 0) d.vote.id else 0L
        if (id > 0) rememberEditRevision(server, token, "vote:$id", d.revision)
        return d
    }

    suspend fun getVote(server: String, token: String, id: Long): VoteDetail =
        rememberVoteRevision(server, token, parseVoteDetail(getJson(server, token, "/api/v1/client/votes/$id")))

    suspend fun createVote(server: String, token: String, payload: JSONObject): VoteDetail =
        rememberVoteRevision(server, token, parseVoteDetail(postJson(server, token, "/api/v1/client/votes", payload)))

    suspend fun updateVote(server: String, token: String, id: Long, payload: JSONObject, force: Boolean = false): VoteDetail {
        val rev = ensureEditRevision(server, token, "vote:$id") { getVote(server, token, id) }
        val detail = parseVoteDetail(postJson(server, token, "/api/v1/client/votes/$id", payload, editRevision = rev, editForce = force))
        if (detail.vote.id <= 0) rememberEditRevision(server, token, "vote:$id", detail.revision)
        return rememberVoteRevision(server, token, detail)
    }

    suspend fun publishVote(server: String, token: String, id: Long): VoteDetail =
        rememberVoteRevision(server, token, parseVoteDetail(postJson(server, token, "/api/v1/client/votes/$id/publish")))

    suspend fun closeVote(server: String, token: String, id: Long): VoteDetail =
        rememberVoteRevision(server, token, parseVoteDetail(postJson(server, token, "/api/v1/client/votes/$id/close")))

    suspend fun deleteVote(server: String, token: String, id: Long) {
        action(server, token, "/api/v1/client/votes/$id/delete")
    }

    suspend fun voteResults(
        server: String,
        token: String,
        id: Long,
        textLimit: Int? = null,
        textOffset: Int = 0,
        textQuery: String? = null,
    ): JSONObject = getJson(
        server, token, "/api/v1/client/votes/$id/results",
        linkedMapOf(
            "text_limit" to textLimit?.takeIf { it > 0 }?.toString(),
            "text_offset" to textOffset.takeIf { it > 0 }?.toString(),
            "text_q" to textQuery?.trim()?.ifBlank { null },
        ),
    )

    /**
     * 把 /votes/{id}/export 的响应流式写入 out，不在内存里缓冲整份 CSV。
     */
    suspend fun exportVoteCsvTo(server: String, token: String, id: Long, out: OutputStream) {
        val url = (server.trim().trimEnd('/') + "/api/v1/client/votes/$id/export").toHttpUrlOrNull()
            ?: throw ApiException("站点地址无效")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/csv")
            .header("Authorization", "Bearer ${token.trim()}")
            .get()
            .build()
        val call = streamHttp.newCall(request)
        suspendCancellableCoroutine<Unit> { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    if (call.isCanceled()) cont.cancel()
                    else cont.resumeWithException(ApiException("网络不可用或站点无法访问"))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            if (resp.code == 401) throw KeyInvalidException("客户端密钥无效或已过期")
                            if (resp.code !in 200..299) {
                                val text = try {
                                    readLimited(resp.body, 256L * 1024).toString(Charsets.UTF_8)
                                } catch (e: Exception) {
                                    ""
                                }
                                val message = runCatching {
                                    val o = JSONObject(text)
                                    o.optText("error").ifBlank { o.optText("message") }
                                }.getOrDefault("")
                                throw ApiException(message.ifBlank { "站点返回 HTTP ${resp.code}" })
                            }
                            val input = resp.body?.byteStream() ?: throw ApiException("导出的 CSV 为空")
                            var total = 0L
                            input.use { stream ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    val n = stream.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > 256L * 1024 * 1024) throw ApiException("导出的 CSV 过大")
                                    out.write(buf, 0, n)
                                }
                            }
                            out.flush()
                            if (total == 0L) throw ApiException("导出的 CSV 为空")
                            if (cont.isActive) cont.resume(Unit)
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }
    }

    // ── settings ──

    private fun parseSettings(o: JSONObject): ClientSettings {
        val u = o.optJSONObject("user") ?: JSONObject()
        val p = o.optJSONObject("profile") ?: JSONObject()
        val s = o.optJSONObject("security") ?: JSONObject()
        val l = o.optJSONObject("limits") ?: JSONObject()
        val features = LinkedHashMap<String, FeatureSettings>()
        o.optJSONObject("features")?.let { fs ->
            val keys = fs.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val f = fs.optJSONObject(k) ?: continue
                features[k] = FeatureSettings(
                    key = k, enabled = f.optBoolean("enabled"), open = f.optBoolean("open"),
                    reason = f.optText("reason"), openAt = f.optTextOrNull("open_at"),
                    closeAt = f.optTextOrNull("close_at"), nextOpenAt = f.optTextOrNull("next_open_at"),
                    lastCloseAt = f.optTextOrNull("last_close_at"), quotaLimit = f.optLong("quota_limit"),
                    quotaCount = f.optLong("quota_count"), quotaResetAt = f.optTextOrNull("quota_reset_at"),
                    scheduleDays = f.optText("schedule_days"), scheduleStart = f.optText("schedule_start"),
                    scheduleEnd = f.optText("schedule_end"), mode = f.optText("mode"),
                )
            }
        }
        val policy = o.optJSONObject("client_key_policy") ?: JSONObject()
        return ClientSettings(
            user = SettingsUser(
                id = u.optLong("id"), name = u.optText("name"), email = u.optText("email"),
                domain = u.optText("domain"), avatar = u.optText("avatar"), language = u.optText("language"),
                notifyEmail = u.optBoolean("notify_email"), telegramChatId = u.optText("telegram_chat_id"),
                allowChat = u.optBoolean("allow_chat"), chatMaxMessages = u.optInt("chat_max_messages"),
                dailyMessageLimit = u.optInt("daily_message_limit"), showInHome = u.optBoolean("show_in_home"),
                tags = u.optText("tags"),
            ),
            profile = SettingsProfile(
                intro = p.optText("intro"), introColor = p.optText("intro_color"),
                usernameColor = p.optText("username_color"), background = p.optText("background"),
                backgroundImage = p.optText("background_image"), backgroundImageAlpha = p.optText("background_image_alpha"),
                theme = p.optText("theme"), acfunLink = p.optText("acfunlink"), biliLink = p.optText("bililink"),
                weiboLink = p.optText("weibolink"), blogLink = p.optText("bloglink"),
                xiaohongshuLink = p.optText("xiaohongshulink"),
            ),
            security = SettingsSecurity(
                hasPagePassword = s.optBoolean("has_page_password"), hasAskPassword = s.optBoolean("has_ask_password"),
                totpEnabled = s.optBoolean("totp_enabled"), totpPending = s.optBoolean("totp_pending"),
                moderationStrictness = s.optText("moderation_strictness"),
                effectiveStrictness = s.optText("effective_strictness"),
                strictnessLocked = s.optBoolean("strictness_locked"),
                restrictionLevel = s.optText("restriction_level"),
                harassmentRegisterOnly = s.optBoolean("harassment_register_only"),
                blockWords = s.optText("block_words"),
            ),
            features = features,
            limits = SettingsLimits(
                questionContentLen = l.optInt("question_content_len"), answerContentLen = l.optInt("answer_content_len"),
                followUpContentLen = l.optInt("followup_content_len"), chatMessageLen = l.optInt("chat_message_len"),
                chatMaxMessages = l.optInt("chat_max_messages"), dailyMessageLimitMax = l.optInt("daily_message_limit_max"),
                maxFollowUpCount = l.optInt("max_follow_up_count"), maxTags = l.optInt("max_tags"),
                maxTagLen = l.optInt("max_tag_len"), maxBlockWords = l.optInt("max_block_words"),
                maxBlockWordLen = l.optInt("max_block_word_len"), customAnswerLen = l.optInt("custom_answer_len"),
                voteOptionLen = l.optInt("vote_option_len"), quotaLimitMax = l.optInt("quota_limit_max"),
            ),
            themes = o.arr("themes").mapObjects { ThemeOption(it.optText("slug"), it.optText("name"), it.optText("swatch")) },
            clientKeyPolicy = KeyPolicy(policy.optInt("lifetime_days"), policy.optInt("max_active")),
            serverTime = o.optText("server_time"),
            revision = o.optText("revision"),
        )
    }

    suspend fun getSettings(server: String, token: String): ClientSettings {
        val data = parseSettings(getJson(server, token, "/api/v1/client/settings"))
        rememberEditRevision(server, token, "settings", data.revision)
        return data
    }

    private suspend fun settingsPost(server: String, token: String, path: String, payload: JSONObject, force: Boolean = false): JSONObject {
        val rev = ensureEditRevision(server, token, "settings") { getSettings(server, token) }
        val o = postJson(server, token, path, payload, editRevision = rev, editForce = force)
        val next = o.optText("revision")
        if (next.isNotBlank()) rememberEditRevision(server, token, "settings", next)
        return o
    }

    suspend fun updateProfile(server: String, token: String, payload: JSONObject, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/profile", payload, force)

    suspend fun changePassword(server: String, token: String, oldPassword: String, newPassword: String, code: String) {
        postJson(server, token, "/api/v1/client/settings/password", JSONObject().apply {
            put("old_password", oldPassword); put("new_password", newPassword); put("code", code)
        })
    }

    suspend fun updateTheme(server: String, token: String, slug: String, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/theme", JSONObject().put("theme", slug), force)

    suspend fun updateChatSettings(server: String, token: String, maxMessages: Int, dailyLimit: Int, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/chat", JSONObject().apply {
            put("chat_max_messages", maxMessages); put("chat_daily_limit", dailyLimit)
        }, force)

    suspend fun updateFeature(server: String, token: String, payload: JSONObject, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/features/update", payload, force)

    suspend fun resetFeatureQuota(server: String, token: String, feature: String): JSONObject =
        postJson(server, token, "/api/v1/client/settings/features/reset-quota", JSONObject().put("feature", feature))

    suspend fun updatePagePassword(server: String, token: String, password: String, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/security/page-password", JSONObject().put("password", password), force)

    suspend fun updateAskPassword(server: String, token: String, password: String, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/security/ask-password", JSONObject().put("password", password), force)

    suspend fun updateHarassment(server: String, token: String, registerOnly: Boolean, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/security/harassment", JSONObject().put("register_only", registerOnly), force)

    suspend fun updateBlockWords(server: String, token: String, words: String, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/security/block-words", JSONObject().put("block_words", words), force)

    suspend fun updateModerationStrictness(server: String, token: String, strictness: String, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/security/moderation-strictness", JSONObject().put("strictness", strictness), force)

    suspend fun updateTags(server: String, token: String, tags: String, showInHome: Boolean, force: Boolean = false): JSONObject =
        settingsPost(server, token, "/api/v1/client/settings/tags", JSONObject().apply {
            put("tags", tags); put("show_in_home", showInHome)
        }, force)

    suspend fun listClientKeys(server: String, token: String): ClientKeysPage {
        val o = getJson(server, token, "/api/v1/client/client-keys")
        val policy = o.optJSONObject("policy") ?: JSONObject()
        return ClientKeysPage(
            items = o.arr("items").mapObjects {
                ClientKeyItem(
                    id = it.optLong("id"), deviceName = it.optText("device_name"),
                    createdAt = it.optText("created_at"), expiresAt = it.optText("expires_at"),
                    lastUsedAt = it.optTextOrNull("last_used_at"), lastUsedIp = it.optText("last_used_ip"),
                    lastUsedUa = it.optText("last_used_ua"),
                )
            },
            policy = KeyPolicy(policy.optInt("lifetime_days"), policy.optInt("max_active")),
        )
    }

    suspend fun createClientKey(server: String, token: String, device: String, password: String, code: String): ClientKeyFile {
        val o = postJson(server, token, "/api/v1/client/client-keys", JSONObject().apply {
            put("device", device); put("password", password); put("code", code)
        })
        return ClientKeyFile(
            version = o.optInt("version", 1), server = o.optText("server"),
            token = o.optText("token"), device = o.optText("device"),
        )
    }

    suspend fun revokeClientKey(server: String, token: String, id: Long) {
        postJson(server, token, "/api/v1/client/client-keys/$id/revoke")
    }

    suspend fun revokeAllClientKeys(server: String, token: String, password: String, code: String) {
        postJson(server, token, "/api/v1/client/client-keys/revoke-all", JSONObject().apply {
            put("password", password); put("code", code)
            // 这是「撤销其他设备」入口：明确让服务端保留当前调用密钥，不能把本机踢下线。
            put("keep_current", true)
        })
    }

    suspend fun totpSetup(server: String, token: String, password: String, code: String): Pair<String, String> {
        val o = postJson(server, token, "/api/v1/client/settings/totp/setup", JSONObject().apply {
            put("password", password); put("code", code)
        })
        return o.optText("secret") to o.optText("provisioning_uri")
    }

    suspend fun totpEnable(server: String, token: String, code: String): List<String> =
        postJson(server, token, "/api/v1/client/settings/totp/enable", JSONObject().put("code", code))
            .arr("recovery_codes").toStringList()

    suspend fun totpDisable(server: String, token: String, code: String) {
        postJson(server, token, "/api/v1/client/settings/totp/disable", JSONObject().put("code", code))
    }

    suspend fun totpRegenerateRecoveryCodes(server: String, token: String, code: String): List<String> =
        postJson(server, token, "/api/v1/client/settings/totp/recovery-codes/regenerate", JSONObject().put("code", code))
            .arr("recovery_codes").toStringList()

    suspend fun deactivate(server: String, token: String, password: String, code: String) {
        postJson(server, token, "/api/v1/client/settings/deactivate", JSONObject().apply {
            put("password", password); put("code", code)
        })
    }

    // ── insights ──

    private fun parseWindow(o: JSONObject?) = InsightWindow(
        pv = o?.optLong("pv") ?: 0, uv = o?.optLong("uv") ?: 0,
        questions = o?.optLong("questions") ?: 0, answers = o?.optLong("answers") ?: 0,
        prevPv = o?.optLong("prev_pv") ?: 0, hasPrev = o?.optBoolean("has_prev") ?: false,
        delta = o?.optDouble("delta", 0.0) ?: 0.0, hasDelta = o?.optBoolean("has_delta") ?: false,
    )

    private fun parseDay(o: JSONObject) = InsightDay(
        key = o.optText("key"), label = o.optText("label"), weekday = o.optText("weekday"),
        pv = o.optLong("pv"), uv = o.optLong("uv"), questions = o.optLong("questions"),
        answers = o.optLong("answers"), pvHeight = o.optDouble("pv_height", 0.0),
        uvHeight = o.optDouble("uv_height", 0.0), qHeight = o.optDouble("q_height", 0.0),
        isToday = o.optBoolean("is_today"),
    )

    suspend fun insights(server: String, token: String): Insights {
        val o = getJson(server, token, "/api/v1/client/insights")
        val f = o.optJSONObject("funnel")
        return Insights(
            lang = o.optText("lang"), hasViews = o.optBoolean("has_views"), since = o.optText("since"),
            today = parseWindow(o.optJSONObject("today")), week = parseWindow(o.optJSONObject("week")),
            month = parseWindow(o.optJSONObject("month")), all = parseWindow(o.optJSONObject("all")),
            days = o.arr("days").mapObjects(::parseDay),
            hours = o.arr("hours").mapObjects { InsightHour(it.optInt("hour"), it.optLong("n"), it.optDouble("height", 0.0)) },
            peakHour = o.optInt("peak_hour"), peakHourN = o.optLong("peak_hour_n"),
            funnel = InsightFunnel(
                total = f?.optLong("total") ?: 0, answered = f?.optLong("answered") ?: 0,
                readOnly = f?.optLong("read_only") ?: 0, unread = f?.optLong("unread") ?: 0,
                private = f?.optLong("private") ?: 0, anonymous = f?.optLong("anonymous") ?: 0,
                pinned = f?.optLong("pinned") ?: 0, repliedIn24h = f?.optLong("replied_in_24h") ?: 0,
                avgReplyHour = f?.optDouble("avg_reply_hour", 0.0) ?: 0.0,
                lastQuestionAt = f?.optTextOrNull("last_question_at"), lastAnswerAt = f?.optTextOrNull("last_answer_at"),
            ),
            conversion = o.optDouble("conversion", 0.0), answerRate = o.optDouble("answer_rate", 0.0),
            fastReply = o.optDouble("fast_reply", 0.0),
            bestDay = o.optJSONObject("best_day")?.let(::parseDay),
            answerRateText = o.optText("answer_rate_text"),
            conclusions = o.arr("conclusions").toStringList(),
        )
    }

    // ── explore（公开 AJAX 接口，code/data/message 包装） ──

    private suspend fun exploreData(server: String, query: Map<String, String?>): Any {
        val raw = send(server, "", "GET", "/api/v1/explore", query)
        val env = jsonOf(raw)
        if (env.optInt("code", 0) != 0) {
            throw ApiException(env.optText("message").ifBlank { "站点返回错误码 ${env.optInt("code")}" })
        }
        val data = env.opt("data") ?: throw ApiException("站点返回的数据格式无效")
        return data
    }

    private fun parseExploreUser(o: JSONObject) = ExploreUser(
        id = o.optLong("id"), name = o.optText("name"), domain = o.optText("domain"),
        avatar = o.optText("avatar"), intro = o.optText("intro"),
        tagList = o.arr("tag_list").toStringList(), tagColor = o.arr("tag_color").toStringList(),
    )

    private fun parseExploreVote(o: JSONObject) = ExploreVote(
        id = o.optLong("id"), title = o.optText("title"), type = o.optText("type"),
        linkToken = o.optText("link_token"), url = o.optText("url"), createdAt = o.optText("created_at"),
    )

    suspend fun explore(
        server: String,
        queryText: String,
        sort: String,
        page: Int,
        include: String? = null,
    ): ExploreData {
        val data = exploreData(server, buildExploreQuery(queryText, sort, page, include)) as? JSONObject
            ?: throw ApiException("站点返回的数据格式无效")
        return ExploreData(
            users = data.arr("users").mapObjects(::parseExploreUser),
            keyword = data.optText("keyword"), sort = data.optText("sort").ifBlank { "latest" },
            page = data.optInt("page", 1).coerceAtLeast(1), pageSize = data.optInt("page_size", 20).coerceAtLeast(1),
            total = data.optLong("total"), totalPages = data.optInt("total_pages"),
            hasPrev = data.optBoolean("has_prev"), hasNext = data.optBoolean("has_next"),
            hotTags = data.arr("hot_tags").toStringList(),
            recommendUsers = data.arr("recommend_users").mapObjects(::parseExploreUser),
            hotVotes = data.arr("hot_votes").mapObjects(::parseExploreVote),
            allVotes = data.arr("all_votes").mapObjects(::parseExploreVote),
        )
    }

    suspend fun exploreRandom(server: String): List<ExploreUser> {
        val raw = send(server, "", "GET", "/api/v1/explore/random")
        val env = jsonOf(raw)
        if (env.optInt("code", 0) != 0) {
            throw ApiException(env.optText("message").ifBlank { "站点返回错误码 ${env.optInt("code")}" })
        }
        val arr = env.optJSONArray("data") ?: JSONArray()
        return arr.mapObjects(::parseExploreUser)
    }
}
