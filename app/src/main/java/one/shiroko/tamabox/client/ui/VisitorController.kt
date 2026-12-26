package one.shiroko.tamabox.client.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.shiroko.tamabox.client.core.UploadImage
import one.shiroko.tamabox.client.core.VisitorApi
import one.shiroko.tamabox.client.core.VisitorApiException
import one.shiroko.tamabox.client.core.VisitorAskResult
import one.shiroko.tamabox.client.core.VisitorBoxData
import one.shiroko.tamabox.client.core.VisitorCaptchaInfo
import one.shiroko.tamabox.client.core.VisitorQuestionEnvelope
import one.shiroko.tamabox.client.core.VisitorQuestionTokens
import one.shiroko.tamabox.client.core.VisitorVoteDetail
import one.shiroko.tamabox.client.core.solveAltchaChallenge
import org.json.JSONObject

data class VisitorCaptchaState(
    val key: String,
    val type: String,
    val supported: Boolean = true,
    val loading: Boolean = false,
    val mathId: String = "",
    val mathQuestion: String = "",
    val token: String = "",
    val error: String = "",
)

/**
 * 访客模式的全部状态与请求编排。与 AppController（箱主管理端）完全分离：
 * 这里只调用 /api/v1/visitor/... 与匿名验证码端点，不接触任何设备密钥/箱主数据。
 */
class VisitorController(private val context: Context, private val api: VisitorApi) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // ── 提问箱 ──
    var box by mutableStateOf<VisitorBoxData?>(null); private set
    var boxLoading by mutableStateOf(false); private set
    var boxLoadingMore by mutableStateOf(false); private set
    var boxError by mutableStateOf(""); private set
    var boxTab by mutableStateOf(0); private set
    private var boxServer = ""
    private var boxDomain = ""
    private var boxSeq = 0L

    // ── 页面密码解锁（提问箱页与直达单题页共用） ──
    var unlockBusy by mutableStateOf(false); private set
    var unlockError by mutableStateOf(""); private set

    // ── 单题详情 ──
    var questionEnvelope by mutableStateOf<VisitorQuestionEnvelope?>(null); private set
    var questionLoading by mutableStateOf(false); private set
    var questionError by mutableStateOf(""); private set
    var questionErrorCode by mutableStateOf(""); private set
    var followUpBusy by mutableStateOf(false); private set
    var followUpError by mutableStateOf(""); private set
    private var questionServer = ""
    private var questionDomain = ""
    private var questionId = 0L
    private var questionToken = ""
    private var questionSeq = 0L

    // ── 投票 ──
    var voteDetail by mutableStateOf<VisitorVoteDetail?>(null); private set
    var voteLoading by mutableStateOf(false); private set
    var voteError by mutableStateOf(""); private set
    var voteSubmitBusy by mutableStateOf(false); private set
    var voteSubmitError by mutableStateOf(""); private set
    var voteMessage by mutableStateOf(""); private set
    private var voteServer = ""
    private var voteToken = ""
    private var voteSeq = 0L

    // ── 验证码（math / altcha） ──
    var captcha by mutableStateOf<VisitorCaptchaState?>(null); private set
    private var captchaSeq = 0L

    // ── 提问 ──
    var askBusy by mutableStateOf(false); private set
    var askError by mutableStateOf(""); private set
    var askResult by mutableStateOf<VisitorAskResult?>(null); private set

    private fun messageOf(e: Throwable): String = when (e) {
        is VisitorApiException -> e.message?.takeIf { it.isNotBlank() } ?: "请求失败"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
    }

    fun selectBoxTab(index: Int) { boxTab = index }
    fun isBoxLoadedFor(server: String, domain: String): Boolean =
        box != null && boxServer == server && boxDomain == domain && !boxLoading

    // ─────────────── 提问箱 ───────────────

    fun openBox(server: String, domain: String) {
        boxServer = server; boxDomain = domain
        val seq = ++boxSeq
        box = null; boxError = ""; boxLoading = true; boxLoadingMore = false; boxTab = 0
        unlockError = ""
        // 提问结果属于上一次提问箱页面：切换/重新加载提问箱（包括解锁后重新加载）时必须清掉，
        // 否则会把上一个箱主的“提问已提交”卡片错误地带到当前箱主页面。
        askResult = null; askError = ""; askBusy = false
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) { api.getBox(server, domain, limit = 20) }
                if (seq != boxSeq) return@launch
                box = data
                boxLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != boxSeq) return@launch
                boxLoading = false
                boxError = messageOf(e)
            }
        }
    }

    fun retryBox() { if (boxServer.isNotBlank() && boxDomain.isNotBlank()) openBox(boxServer, boxDomain) }

    fun loadMoreBox() {
        val cur = box ?: return
        if (boxLoadingMore || !cur.questions.hasMore) return
        val seq = boxSeq
        val server = boxServer; val domain = boxDomain
        val cursor = cur.questions.nextCursor
        boxLoadingMore = true
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { api.listQuestions(server, domain, cursor, 20) }
                if (seq != boxSeq) return@launch
                val latest = box ?: return@launch
                box = latest.copy(questions = latest.questions.copy(
                    items = latest.questions.items + page.items,
                    hasMore = page.hasMore,
                    nextCursor = page.nextCursor,
                ))
                boxLoadingMore = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != boxSeq) return@launch
                boxLoadingMore = false
                boxError = messageOf(e)
            }
        }
    }

    /** 校验页面访问密码；成功后触发 onSuccess（在 Main 线程）。 */
    fun unlockBox(server: String, domain: String, password: String, onSuccess: () -> Unit = {}) {
        if (unlockBusy) return
        unlockBusy = true; unlockError = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.unlockBox(server, domain, password) }
                unlockBusy = false
                unlockError = ""
                onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                unlockBusy = false
                unlockError = messageOf(e)
            }
        }
    }

    // ─────────────── 单题详情 / 追问 ───────────────

    fun loadQuestion(server: String, domain: String, id: Long, tokenFromLink: String = "") {
        val token = tokenFromLink.trim().ifBlank {
            VisitorQuestionTokens.get(context, server, domain, id)
        }
        questionServer = server; questionDomain = domain; questionId = id; questionToken = token
        val seq = ++questionSeq
        questionEnvelope = null; questionError = ""; questionErrorCode = ""
        followUpError = ""
        questionLoading = true
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) { api.getQuestion(server, domain, id, token) }
                if (seq != questionSeq) return@launch
                questionEnvelope = data
                if (data.question.isQuestioner && token.isNotBlank()) {
                    VisitorQuestionTokens.save(context, server, domain, id, token)
                }
                questionLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != questionSeq) return@launch
                questionLoading = false
                questionError = messageOf(e)
                questionErrorCode = (e as? VisitorApiException)?.code.orEmpty()
            }
        }
    }

    fun retryQuestion() {
        if (questionId > 0) loadQuestion(questionServer, questionDomain, questionId, questionToken)
    }

    fun followUp(content: String) {
        val env = questionEnvelope ?: return
        if (followUpBusy) return
        val qid = questionId
        val seq = questionSeq
        followUpBusy = true; followUpError = ""
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    api.followUp(questionServer, questionDomain, qid, content, questionToken)
                }
                if (seq != questionSeq) return@launch
                questionEnvelope = data
                followUpBusy = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != questionSeq) return@launch
                followUpBusy = false
                followUpError = messageOf(e)
            }
        }
    }

    fun clearFollowUpError() { followUpError = "" }

    // ─────────────── 投票 ───────────────

    fun loadVote(server: String, token: String) {
        voteServer = server; voteToken = token
        val seq = ++voteSeq
        voteError = ""; voteSubmitError = ""; voteMessage = ""
        voteLoading = true
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) { api.getVote(server, token) }
                if (seq != voteSeq) return@launch
                voteDetail = data
                voteLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != voteSeq) return@launch
                voteLoading = false
                voteError = messageOf(e)
            }
        }
    }

    fun retryVote() { if (voteToken.isNotBlank()) loadVote(voteServer, voteToken) }

    /** payload 由界面构造（不包含 captcha 字段），这里负责附加当前验证码并重新拉取最新详情。 */
    fun submitVote(payload: JSONObject, captchaAnswer: String) {
        val detail = voteDetail ?: return
        if (voteSubmitBusy) return
        val key = "vote:$voteServer|$voteToken"
        val cap = captchaTokenFor(key, captchaAnswer)
        if (cap == null) {
            voteSubmitError = "请先完成验证码"
            return
        }
        val seq = voteSeq
        val body = JSONObject(payload.toString()).put("captcha", cap)
        voteSubmitBusy = true; voteSubmitError = ""; voteMessage = ""
        scope.launch {
            try {
                val message = withContext(Dispatchers.IO) { api.submitVote(voteServer, voteToken, body) }
                if (seq != voteSeq) return@launch
                voteSubmitBusy = false
                prepareCaptcha(voteServer, key, detail.captcha)
                loadVote(voteServer, voteToken)
                voteMessage = message.ifBlank { "已提交" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != voteSeq) return@launch
                voteSubmitBusy = false
                voteSubmitError = messageOf(e)
                prepareCaptcha(voteServer, key, detail.captcha)
            }
        }
    }

    // ─────────────── 提问 ───────────────

    fun ask(
        content: String,
        isPrivate: Boolean,
        askPassword: String,
        receiveReplyEmail: String,
        image: UploadImage?,
        captchaAnswer: String,
    ) {
        val data = box ?: return
        if (askBusy) return
        val key = "ask:$boxServer|$boxDomain"
        val cap = captchaTokenFor(key, captchaAnswer)
        if (cap == null) {
            askError = "请先完成验证码"
            return
        }
        val seq = boxSeq
        askBusy = true; askError = ""; askResult = null
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    api.askQuestion(
                        boxServer, boxDomain, content, isPrivate, askPassword, cap,
                        receiveReplyEmail, image,
                    )
                }
                if (seq != boxSeq) return@launch
                askBusy = false
                VisitorQuestionTokens.save(context, boxServer, boxDomain, res.question.id, res.question.token)
                askResult = res
                // 新提问尚未回答，公开列表不变；无需刷新提问箱。
                prepareCaptcha(boxServer, key, data.box.captcha)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != boxSeq) return@launch
                askBusy = false
                askError = messageOf(e)
                // 验证码为一次性消费，任何提交失败后都换一道新题。
                prepareCaptcha(boxServer, key, data.box.captcha)
            }
        }
    }

    fun clearAskResult() { askResult = null }
    fun clearAskError() { askError = "" }

    /** 重新进入某个提问箱的入口时清掉上一次提问的提交结果，避免把旧的“已提交”卡片带到新页面。 */
    fun clearAskFlow() {
        if (askBusy) return
        askResult = null
        askError = ""
    }

    // ─────────────── 验证码 ───────────────

    fun captchaKeyForBox(): String = "ask:$boxServer|$boxDomain"
    fun captchaKeyForVote(): String = "vote:$voteServer|$voteToken"

    fun prepareCaptcha(server: String, key: String, info: VisitorCaptchaInfo) {
        val seq = ++captchaSeq
        when {
            !info.supported -> {
                captcha = VisitorCaptchaState(key = key, type = info.type, supported = false)
                return
            }
            info.type.isBlank() || info.type == "none" -> {
                captcha = VisitorCaptchaState(key = key, type = "none")
                return
            }
        }
        captcha = VisitorCaptchaState(key = key, type = info.type, loading = true)
        scope.launch {
            try {
                val state = withContext(Dispatchers.IO) {
                    if (info.type == "math") {
                        val ch = api.fetchMathCaptcha(server)
                        VisitorCaptchaState(key = key, type = "math", mathId = ch.id, mathQuestion = ch.question)
                    } else if (info.type == "altcha") {
                        val ch = api.fetchAltchaChallenge(server)
                        val token = solveAltchaChallenge(ch)
                        VisitorCaptchaState(key = key, type = "altcha", token = token.orEmpty(),
                            error = if (token == null) "验证码求解失败，请重试" else "")
                    } else {
                        VisitorCaptchaState(key = key, type = info.type, supported = false)
                    }
                }
                if (seq != captchaSeq) return@launch
                captcha = state
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq != captchaSeq) return@launch
                captcha = VisitorCaptchaState(key = key, type = info.type, error = messageOf(e))
            }
        }
    }

    /**
     * 把界面输入转换为提交用验证码 token。
     * 返回 null 表示当前还没有可用的验证码（仍在加载/求解或用户未填写）。
     */
    fun captchaTokenFor(key: String, answer: String): String? {
        val st = captcha ?: return null
        if (st.key != key || st.loading || st.error.isNotBlank()) return null
        return when (st.type) {
            "none" -> ""
            "math" -> if (st.mathId.isBlank() || answer.isBlank()) null else st.mathId + ":" + answer.trim()
            "altcha" -> st.token.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    fun dispose() {
        scope.cancel()
        captchaSeq++
        boxSeq++
        questionSeq++
        voteSeq++
    }
}
