package one.shiroko.tamabox.client.core

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

// ───────────────────────── 访客模式数据模型 ─────────────────────────

data class VisitorCaptchaInfo(val type: String = "none", val supported: Boolean = true)

data class VisitorLimits(
    val questionContentLen: Int = 1000,
    val followUpContentLen: Int = 2000,
    val customAnswerLen: Int = 200,
    val maxFollowUpCount: Int = 3,
)

data class VisitorBoxInfo(
    val domain: String = "",
    val name: String = "",
    val avatar: String = "",
    val intro: String = "",
    val tagList: List<String> = emptyList(),
    val answeredCount: Long = 0,
    val pagePasswordRequired: Boolean = false,
    val canAsk: Boolean = false,
    val askEnabled: Boolean = false,
    val askRequiresPassword: Boolean = false,
    val askRequiresLogin: Boolean = false,
    val askBlockedReason: String = "",
    val askClosedMessage: String = "",
    val voteEnabled: Boolean = false,
    val voteClosedMessage: String = "",
    val limits: VisitorLimits = VisitorLimits(),
    val captcha: VisitorCaptchaInfo = VisitorCaptchaInfo(),
)

data class VisitorQuestionItem(
    val id: Long = 0,
    val content: String = "",
    val createdAt: String = "",
    val answeredAt: String? = null,
    val isPinned: Boolean = false,
    val isPrivate: Boolean = false,
)

data class VisitorQuestionPage(
    val items: List<VisitorQuestionItem> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String = "",
)

data class VisitorVoteCard(
    val id: Long = 0,
    val title: String = "",
    val type: String = "",
    val status: String = "",
    val effectiveStatus: String = "",
    val linkToken: String = "",
    val createdAt: String = "",
)

data class VisitorBoxData(
    val box: VisitorBoxInfo = VisitorBoxInfo(),
    val questions: VisitorQuestionPage = VisitorQuestionPage(),
    val votes: List<VisitorVoteCard> = emptyList(),
)

data class VisitorOwnerMini(val name: String = "", val domain: String = "", val avatar: String = "")

data class VisitorFollowUp(
    val id: Long = 0,
    val content: String = "",
    val answer: String = "",
    val createdAt: String = "",
)

data class VisitorQuestionDetail(
    val id: Long = 0,
    val content: String = "",
    val answer: String = "",
    val isAnswered: Boolean = false,
    val isPrivate: Boolean = false,
    val isPinned: Boolean = false,
    val isQuestioner: Boolean = false,
    val createdAt: String = "",
    val answeredAt: String? = null,
    val askImages: List<String> = emptyList(),
    val answerImages: List<String> = emptyList(),
    val followUps: List<VisitorFollowUp> = emptyList(),
    val followUpLimit: Int = 3,
    val followUpRemaining: Int = 0,
    val canFollowUp: Boolean = false,
    val waitingFollowUpReply: Boolean = false,
)

data class VisitorQuestionEnvelope(
    val owner: VisitorOwnerMini = VisitorOwnerMini(),
    val question: VisitorQuestionDetail = VisitorQuestionDetail(),
)

data class VisitorCreatedQuestion(
    val id: Long = 0,
    val token: String = "",
    val isPrivate: Boolean = false,
    val createdAt: String = "",
    val publicUrl: String = "",
    val privateUrl: String = "",
)

data class VisitorAskResult(val message: String = "", val question: VisitorCreatedQuestion = VisitorCreatedQuestion())

data class VisitorVoteDetail(
    val vote: VoteSummary = VoteSummary(
        id = 0, title = "", description = "", type = "", status = "", visibility = "", voterScope = "",
        showResult = "", allowCustom = false, maxChoices = 1, startAt = null, endAt = null, quotaLimit = 0,
        linkToken = "", shareUrl = "", submissionCount = 0, optionCount = 0, effectiveStatus = "", remainingText = "",
    ),
    val options: List<VoteOption> = emptyList(),
    val formFields: List<VoteFormField> = emptyList(),
    val hasVoted: Boolean = false,
    val canVote: Boolean = false,
    val notStarted: Boolean = false,
    val ended: Boolean = false,
    val showResults: Boolean = false,
    val results: JSONObject? = null,
    val voteEnabled: Boolean = true,
    val closedMessage: String = "",
    val requiresLogin: Boolean = false,
    val writeBlockedReason: String = "",
    val resultsHiddenReason: String = "",
    val captcha: VisitorCaptchaInfo = VisitorCaptchaInfo(),
    val customFieldMarker: String = "__tb_custom_option__",
    val maxCustomLen: Int = 200,
    val owner: VisitorOwnerMini = VisitorOwnerMini(),
)

data class VisitorMathChallenge(val id: String = "", val question: String = "")

data class VisitorAltchaChallenge(
    val algorithm: String = "",
    val challenge: String = "",
    val maxNumber: Long = 0,
    val salt: String = "",
    val signature: String = "",
)

class VisitorApiException(
    message: String,
    val code: String = "",
    val status: Int = 0,
) : IOException(message)

// ───────────────────────── 解析（internal 便于单测） ─────────────────────────

private fun JSONObject.visitorText(key: String, def: String = ""): String = if (isNull(key)) def else optString(key, def)
private fun JSONObject.visitorTextOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

internal fun parseVisitorCaptcha(o: JSONObject?): VisitorCaptchaInfo {
    if (o == null) return VisitorCaptchaInfo()
    return VisitorCaptchaInfo(
        type = o.optString("type", "none").ifBlank { "none" },
        supported = o.optBoolean("supported", false),
    )
}

private fun parseVisitorLimits(o: JSONObject?): VisitorLimits {
    if (o == null) return VisitorLimits()
    return VisitorLimits(
        questionContentLen = o.optInt("question_content_len", 1000),
        followUpContentLen = o.optInt("follow_up_content_len", 2000),
        customAnswerLen = o.optInt("custom_answer_len", 200),
        maxFollowUpCount = o.optInt("max_follow_up_count", 3),
    )
}

private fun parseVisitorQuestionItem(o: JSONObject)= VisitorQuestionItem(
    id = o.optLong("id"),
    content = o.visitorText("content"),
    createdAt = o.visitorText("created_at"),
    answeredAt = o.visitorTextOrNull("answered_at"),
    isPinned = o.optBoolean("is_pinned"),
    isPrivate = o.optBoolean("is_private"),
)

internal fun parseVisitorQuestionPage(o: JSONObject?): VisitorQuestionPage {
    if (o == null) return VisitorQuestionPage()
    return VisitorQuestionPage(
        items = o.optJSONArray("items")?.let { arr -> arr.mapObjects(::parseVisitorQuestionItem) } ?: emptyList(),
        hasMore = o.optBoolean("has_more"),
        nextCursor = o.visitorText("next_cursor"),
    )
}

private fun parseVisitorVoteCard(o: JSONObject) = VisitorVoteCard(
    id = o.optLong("id"),
    title = o.visitorText("title"),
    type = o.visitorText("type"),
    status = o.visitorText("status"),
    effectiveStatus = o.visitorText("effective_status"),
    linkToken = o.visitorText("link_token"),
    createdAt = o.visitorText("created_at"),
)

internal fun parseVisitorBoxData(o: JSONObject): VisitorBoxData {
    val b = o.optJSONObject("box") ?: JSONObject()
    val info = VisitorBoxInfo(
        domain = b.visitorText("domain"),
        name = b.visitorText("name"),
        avatar = b.visitorText("avatar"),
        intro = b.visitorText("intro"),
        tagList = b.optJSONArray("tag_list")?.toStringList() ?: emptyList(),
        answeredCount = b.optLong("answered_count"),
        pagePasswordRequired = b.optBoolean("page_password_required"),
        canAsk = b.optBoolean("can_ask"),
        askEnabled = b.optBoolean("ask_enabled"),
        askRequiresPassword = b.optBoolean("ask_requires_password"),
        askRequiresLogin = b.optBoolean("ask_requires_login"),
        askBlockedReason = b.visitorText("ask_blocked_reason"),
        askClosedMessage = b.visitorText("ask_closed_message"),
        voteEnabled = b.optBoolean("vote_enabled"),
        voteClosedMessage = b.visitorText("vote_closed_message"),
        limits = parseVisitorLimits(b.optJSONObject("limits")),
        captcha = parseVisitorCaptcha(b.optJSONObject("captcha")),
    )
    return VisitorBoxData(
        box = info,
        questions = parseVisitorQuestionPage(o.optJSONObject("questions")),
        votes = o.optJSONArray("votes")?.mapObjects(::parseVisitorVoteCard) ?: emptyList(),
    )
}

private fun parseVisitorOwnerMini(o: JSONObject?): VisitorOwnerMini {
    if (o == null) return VisitorOwnerMini()
    return VisitorOwnerMini(name = o.visitorText("name"), domain = o.visitorText("domain"), avatar = o.visitorText("avatar"))
}

private fun parseVisitorFollowUp(o: JSONObject) = VisitorFollowUp(
    id = o.optLong("id"), content = o.visitorText("content"), answer = o.visitorText("answer"),
    createdAt = o.visitorText("created_at"),
)

internal fun parseVisitorQuestionEnvelope(o: JSONObject): VisitorQuestionEnvelope {
    val q = o.optJSONObject("question") ?: JSONObject()
    val detail = VisitorQuestionDetail(
        id = q.optLong("id"),
        content = q.visitorText("content"),
        answer = q.visitorText("answer"),
        isAnswered = q.optBoolean("is_answered"),
        isPrivate = q.optBoolean("is_private"),
        isPinned = q.optBoolean("is_pinned"),
        isQuestioner = q.optBoolean("is_questioner"),
        createdAt = q.visitorText("created_at"),
        answeredAt = q.visitorTextOrNull("answered_at"),
        askImages = q.optJSONArray("ask_images")?.toStringList() ?: emptyList(),
        answerImages = q.optJSONArray("answer_images")?.toStringList() ?: emptyList(),
        followUps = q.optJSONArray("follow_ups")?.mapObjects(::parseVisitorFollowUp) ?: emptyList(),
        followUpLimit = q.optInt("follow_up_limit", 3),
        followUpRemaining = q.optInt("follow_up_remaining"),
        canFollowUp = q.optBoolean("can_follow_up"),
        waitingFollowUpReply = q.optBoolean("waiting_follow_up_reply"),
    )
    return VisitorQuestionEnvelope(owner = parseVisitorOwnerMini(o.optJSONObject("owner")), question = detail)
}

internal fun parseVisitorAskResult(o: JSONObject): VisitorAskResult {
    val q = o.optJSONObject("question") ?: JSONObject()
    return VisitorAskResult(
        message = o.visitorText("message"),
        question = VisitorCreatedQuestion(
            id = q.optLong("id"), token = q.visitorText("token"), isPrivate = q.optBoolean("is_private"),
            createdAt = q.visitorText("created_at"), publicUrl = q.visitorText("public_url"),
            privateUrl = q.visitorText("private_url"),
        ),
    )
}

private fun parseVisitorVoteSummary(o: JSONObject): VoteSummary = VoteSummary(
    id = o.optLong("id"), title = o.visitorText("title"), description = o.visitorText("description"),
    type = o.visitorText("type"), status = o.visitorText("status"), visibility = o.visitorText("visibility"),
    voterScope = o.visitorText("voter_scope"), showResult = o.visitorText("show_result"),
    allowCustom = o.optBoolean("allow_custom"), maxChoices = o.optInt("max_choices", 1),
    startAt = o.visitorTextOrNull("start_at"), endAt = o.visitorTextOrNull("end_at"),
    quotaLimit = o.optInt("quota_limit"), linkToken = o.visitorText("link_token"),
    shareUrl = o.visitorText("share_url"), submissionCount = o.optLong("submission_count"),
    optionCount = o.optLong("option_count"), effectiveStatus = o.visitorText("effective_status"),
    remainingText = o.visitorText("remaining_text"),
)

private fun parseVisitorVoteFormField(o: JSONObject) = VoteFormField(
    id = o.optLong("id"), fieldType = o.visitorText("field_type"), label = o.visitorText("label"),
    required = o.optBoolean("required"), maxLength = o.optInt("max_length"),
    options = o.optJSONArray("options")?.toStringList() ?: emptyList(), sortOrder = o.optInt("sort_order"),
    allowCustom = o.optBoolean("allow_custom"),
)

internal fun parseVisitorVoteDetail(o: JSONObject): VisitorVoteDetail {
    val voteObj = o.optJSONObject("vote") ?: JSONObject()
    return VisitorVoteDetail(
        vote = parseVisitorVoteSummary(voteObj),
        options = o.optJSONArray("options")?.mapObjects { VoteOption(it.optLong("id"), it.visitorText("content")) } ?: emptyList(),
        formFields = o.optJSONArray("form_fields")?.mapObjects(::parseVisitorVoteFormField) ?: emptyList(),
        hasVoted = o.optBoolean("has_voted"),
        canVote = o.optBoolean("can_vote"),
        notStarted = o.optBoolean("not_started"),
        ended = o.optBoolean("ended"),
        showResults = o.optBoolean("show_results"),
        results = if (o.isNull("results")) null else o.optJSONObject("results"),
        voteEnabled = o.optBoolean("vote_enabled", true),
        closedMessage = o.visitorText("closed_message"),
        requiresLogin = o.optBoolean("requires_login"),
        writeBlockedReason = o.visitorText("write_blocked_reason"),
        resultsHiddenReason = o.visitorText("results_hidden_reason"),
        captcha = parseVisitorCaptcha(o.optJSONObject("captcha")),
        customFieldMarker = o.visitorText("custom_field_marker", "__tb_custom_option__"),
        maxCustomLen = o.optInt("max_custom_len", 200),
        owner = parseVisitorOwnerMini(o.optJSONObject("owner")),
    )
}

// ───────────────────────── 访客 API 客户端 ─────────────────────────

/**
 * 访客模式客户端：只访问公开/匿名 `/api/v1/visitor/...` 与 `/api/captcha/...`，
 * 不带设备密钥。独立 CookieJar（持久化匿名会话）与设备密钥完全隔离。
 */
class VisitorApi(context: Context, private val userAgent: String, sharedHttp: OkHttpClient) {
    private val cookieJar = VisitorCookieJar(context)
    private val base: OkHttpClient = sharedHttp.newBuilder()
        .cookieJar(cookieJar)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    private val http: OkHttpClient = base.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val uploadHttp: OkHttpClient = base.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()

    private class RawResponse(val code: Int, val body: ByteArray)

    private fun encodeSegment(raw: String): String =
        java.net.URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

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
                            } catch (e: IOException) {
                                throw VisitorApiException("读取站点响应失败", status = resp.code)
                            }
                            if (cont.isActive) cont.resume(RawResponse(resp.code, raw))
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }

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
                if (total > maxBytes) throw VisitorApiException("站点响应过大")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private suspend fun send(
        method: String,
        server: String,
        path: String,
        query: Map<String, String?> = emptyMap(),
        json: JSONObject? = null,
        multipart: MultipartBody? = null,
        accept: String = "application/json",
    ): ByteArray {
        val baseUrl = server.trim().trimEnd('/') + path
        val url = baseUrl.toHttpUrlOrNull() ?: throw VisitorApiException("站点地址无效")
        val builder = url.newBuilder()
        query.forEach { (k, v) -> if (!v.isNullOrEmpty()) builder.addQueryParameter(k, v) }
        val reqBuilder = Request.Builder()
            .url(builder.build())
            .header("User-Agent", userAgent)
            .header("Accept", accept)
        val body = when {
            multipart != null -> multipart
            json != null -> json.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            method == "POST" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        reqBuilder.method(method, body)
        val request = reqBuilder.build()
        val client = if (multipart != null) uploadHttp else http
        val maxAttempts = if (method == "GET") 2 else 1
        var attempt = 0
        while (true) {
            val raw = try {
                execute(client, request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: VisitorApiException) {
                throw e
            } catch (e: IOException) {
                val timedOut = e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException
                if (attempt + 1 < maxAttempts && !timedOut) {
                    attempt++
                    delay(300L + Random.nextLong(0L, 150L))
                    continue
                }
                throw VisitorApiException("网络不可用或站点无法访问")
            }
            if (raw.code !in 200..299) {
                if (raw.code in 500..599 && attempt + 1 < maxAttempts) {
                    attempt++
                    delay(300L + Random.nextLong(0L, 150L))
                    continue
                }
                val text = raw.body.toString(Charsets.UTF_8)
                var code = ""
                val message = runCatching {
                    val o = JSONObject(text)
                    code = o.visitorText("code")
                    o.visitorText("error").ifBlank { o.visitorText("message") }
                }.getOrDefault("")
                throw VisitorApiException(
                    message.ifBlank { "站点返回 HTTP ${raw.code}" },
                    code = code,
                    status = raw.code,
                )
            }
            return raw.body
        }
    }

    private fun jsonOf(raw: ByteArray): JSONObject {
        if (raw.isEmpty()) return JSONObject()
        return try {
            JSONObject(raw.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw VisitorApiException("站点返回的数据格式无效")
        }
    }

    private fun boxPath(domain: String): String = "/api/v1/visitor/boxes/${encodeSegment(domain)}"

    suspend fun getBox(server: String, domain: String, cursor: String = "", limit: Int = 20): VisitorBoxData =
        parseVisitorBoxData(jsonOf(send("GET", server, boxPath(domain), mapOf(
            "cursor" to cursor.trim().ifBlank { null },
            "limit" to limit.takeIf { it > 0 }?.toString(),
        ))))

    suspend fun listQuestions(server: String, domain: String, cursor: String, limit: Int = 20): VisitorQuestionPage =
        parseVisitorQuestionPage(jsonOf(send("GET", server, boxPath(domain) + "/questions", mapOf(
            "cursor" to cursor.trim().ifBlank { null },
            "limit" to limit.takeIf { it > 0 }?.toString(),
        ))))

    suspend fun unlockBox(server: String, domain: String, password: String) {
        send("POST", server, boxPath(domain) + "/unlock", json = JSONObject().put("password", password))
    }

    suspend fun getQuestion(server: String, domain: String, questionId: Long, token: String = ""): VisitorQuestionEnvelope =
        parseVisitorQuestionEnvelope(jsonOf(send(
            "GET", server, boxPath(domain) + "/questions/$questionId",
            query = mapOf("t" to token.trim().ifBlank { null }),
        )))

    suspend fun askQuestion(
        server: String,
        domain: String,
        content: String,
        isPrivate: Boolean,
        askPassword: String,
        captcha: String,
        receiveReplyEmail: String = "",
        image: UploadImage? = null,
    ): VisitorAskResult {
        val path = boxPath(domain) + "/questions"
        val raw = if (image != null) {
            val b = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("content", content)
                .addFormDataPart("is_private", isPrivate.toString())
                .addFormDataPart("ask_password", askPassword)
                .addFormDataPart("captcha", captcha)
            if (receiveReplyEmail.isNotBlank()) b.addFormDataPart("receive_reply_email", receiveReplyEmail.trim())
            b.addFormDataPart(
                "image",
                image.fileName.ifBlank { "image.jpg" },
                image.bytes.toRequestBody(image.mimeType.ifBlank { "image/jpeg" }.toMediaTypeOrNull()),
            )
            val mp = b.build()
            send("POST", server, path, multipart = mp)
        } else {
            val payload = JSONObject().put("content", content)
                .put("is_private", isPrivate)
                .put("ask_password", askPassword)
                .put("captcha", captcha)
            if (receiveReplyEmail.isNotBlank()) payload.put("receive_reply_email", receiveReplyEmail.trim())
            send("POST", server, path, json = payload)
        }
        return parseVisitorAskResult(jsonOf(raw))
    }

    suspend fun followUp(server: String, domain: String, questionId: Long, content: String, token: String): VisitorQuestionEnvelope =
        parseVisitorQuestionEnvelope(jsonOf(send(
            "POST", server, boxPath(domain) + "/questions/$questionId/follow-ups",
            json = JSONObject().put("content", content).put("token", token),
        )))

    suspend fun report(server: String, domain: String, questionId: Long, reason: String, captcha: String): String {
        val o = jsonOf(send(
            "POST", server, boxPath(domain) + "/questions/$questionId/report",
            json = JSONObject().put("reason", reason).put("captcha", captcha),
        ))
        return o.visitorText("message")
    }

    suspend fun getVote(server: String, voteToken: String): VisitorVoteDetail =
        parseVisitorVoteDetail(jsonOf(send("GET", server, "/api/v1/visitor/votes/${encodeSegment(voteToken)}")))

    suspend fun submitVote(server: String, voteToken: String, payload: JSONObject): String {
        val o = jsonOf(send(
            "POST", server, "/api/v1/visitor/votes/${encodeSegment(voteToken)}/submit", json = payload,
        ))
        return o.visitorText("message")
    }

    /** 与 Web 共用匿名 session 的本地算式验证码；调用方必须持有同一 VisitorApi 的 CookieJar。 */
    suspend fun fetchMathCaptcha(server: String): VisitorMathChallenge {
        val o = jsonOf(send("GET", server, "/api/captcha/generate"))
        val data = o.optJSONObject("data")
            ?: throw VisitorApiException(o.visitorText("message").ifBlank { "验证码生成失败" })
        return VisitorMathChallenge(id = data.visitorText("id"), question = data.visitorText("question"))
    }

    suspend fun fetchAltchaChallenge(server: String): VisitorAltchaChallenge {
        val o = jsonOf(send("GET", server, "/api/captcha/altcha/challenge"))
        return VisitorAltchaChallenge(
            algorithm = o.visitorText("algorithm"),
            challenge = o.visitorText("challenge"),
            maxNumber = o.optLong("maxNumber", o.optLong("maxnumber", 0)),
            salt = o.visitorText("salt"),
            signature = o.visitorText("signature"),
        )
    }
}
