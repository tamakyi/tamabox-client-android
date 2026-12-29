package one.shiroko.tamabox.client.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.shiroko.tamabox.client.ClientInfo
import one.shiroko.tamabox.client.TamaBoxApplication
import one.shiroko.tamabox.client.core.ApiException
import one.shiroko.tamabox.client.core.BoxLinkTarget
import one.shiroko.tamabox.client.core.boxDomainOfProfile
import one.shiroko.tamabox.client.core.ChatMessage
import one.shiroko.tamabox.client.core.ClientKeyFile
import one.shiroko.tamabox.client.core.ClientKeyItem
import one.shiroko.tamabox.client.core.ClientProfile
import one.shiroko.tamabox.client.core.ClientSettings
import one.shiroko.tamabox.client.core.ConversationDetail
import one.shiroko.tamabox.client.core.ConversationListItem
import one.shiroko.tamabox.client.core.ExploreData
import one.shiroko.tamabox.client.core.ExploreUser
import one.shiroko.tamabox.client.core.ExportFiles
import one.shiroko.tamabox.client.core.findVoteAcrossPages
import one.shiroko.tamabox.client.core.Insights
import one.shiroko.tamabox.client.core.isTrustedChecksumUrl
import one.shiroko.tamabox.client.core.KeyFile
import one.shiroko.tamabox.client.core.KeyFileException
import one.shiroko.tamabox.client.core.KeyFiles
import one.shiroko.tamabox.client.core.KeyInvalidException
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.parseBoxLink
import one.shiroko.tamabox.client.core.parseBoxLinkSegments
import one.shiroko.tamabox.client.core.QuestionDetail
import one.shiroko.tamabox.client.core.QuestionListItem
import one.shiroko.tamabox.client.core.QuestionListFilter
import one.shiroko.tamabox.client.core.QuestionStats
import one.shiroko.tamabox.client.core.sameServerOrigin
import one.shiroko.tamabox.client.core.selectProfileForLink
import one.shiroko.tamabox.client.core.UpdateManager
import one.shiroko.tamabox.client.core.UpdateSnapshot
import one.shiroko.tamabox.client.core.UpdateSpec
import one.shiroko.tamabox.client.core.encodeUpdateNotice
import one.shiroko.tamabox.client.core.parseUpdateNotice
import one.shiroko.tamabox.client.core.requiresUpdate
import one.shiroko.tamabox.client.core.UploadImage
import one.shiroko.tamabox.client.core.VersionStatus
import one.shiroko.tamabox.client.core.VisitorLinkTarget
import one.shiroko.tamabox.client.core.VoteDetail
import one.shiroko.tamabox.client.core.VoteResultsFormatter
import one.shiroko.tamabox.client.core.VoteSummary
import one.shiroko.tamabox.client.core.visitorLinkFor
import one.shiroko.tamabox.client.core.optText
import one.shiroko.tamabox.client.service.NotificationService
import one.shiroko.tamabox.client.service.Notifications
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

const val TAB_QUESTIONS = 0
const val TAB_CHATS = 1
const val TAB_VOTES = 2
const val TAB_EXPLORE = 3
const val TAB_ME = 4

/** 全局并发编辑冲突提示：覆盖/加载最新/取消均由用户明确选择，不静默覆盖。 */
data class EditConflictPrompt(
    val title: String,
    val message: String,
    val onOverwrite: () -> Unit,
    val onLoadLatest: () -> Unit,
    val onCancel: () -> Unit = {},
)

sealed interface Screen {
    data object Onboarding : Screen
    data object Main : Screen
    data class QuestionDetail(val id: Long) : Screen
    data class ChatDetail(val token: String) : Screen
    data class VoteDetail(val id: Long) : Screen
    data class VoteEdit(val id: Long) : Screen
    data object Insights : Screen
    data object Settings : Screen
    data class Scan(val server: String) : Screen
    data class ShareAsk(val text: String, val imageUri: Uri?, val imageName: String) : Screen
    data object QrScanner : Screen
    /** 访客模式：查看别人的提问箱（不需要也不使用设备密钥）。 */
    data class VisitorBox(val server: String, val domain: String) : Screen
    data class VisitorQuestion(
        val server: String,
        val domain: String,
        val id: Long,
        val token: String = "",
    ) : Screen
    data class VisitorVote(val server: String, val token: String) : Screen
}

enum class QuestionBatchOperation {
    MARK_READ, MARK_UNREAD, PIN, UNPIN, MAKE_PRIVATE, MAKE_PUBLIC, DELETE,
}

/** 回答必须包含非空白文字；图片只是可选附件，不能单独作为回答提交（与服务端一致）。 */
internal fun answerSubmittable(text: String): Boolean = text.isNotBlank()

/** 扫码授权登录页的状态。terminal 为空表示仍可扫码（pending）。 */
data class ScanUiState(
    val server: String,
    val loading: Boolean = true,
    val qrPngBase64: String = "",
    val url: String = "",
    val expiresAtMs: Long = 0L,
    val terminal: String = "",
    val hint: String = "正在生成二维码…",
)

/**
 * 应用控制器：原生 Compose + /api/v1/client/ JSON API。
 * 所有业务数据都通过设备密钥 Bearer 直连服务端，不再创建 WebView、Cookie 或静态网页资源请求。
 */
class AppController(private val context: Context, private val skipAutoOpen: Boolean = false) {
    private val app = context.applicationContext as TamaBoxApplication
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val backStack = ArrayDeque<Screen>()
    /** 访客模式控制器（独立于箱主设备密钥）。 */
    val visitor = VisitorController(context, app.visitorApi)

    // ── 通用状态 ────────────────────────────────────────────────────
    var screen by mutableStateOf<Screen>(
        if (app.profiles.active() != null) Screen.Main else Screen.Onboarding,
    )
        private set

    /** 设置页正在展示 TOTP 密钥/恢复码时强制 FLAG_SECURE（即使未开启全局防截屏）。 */
    val sensitiveScreen: Boolean
        get() = screen == Screen.Settings &&
            (totpSecret.isNotBlank() || totpUri.isNotBlank() || recoveryCodes.isNotEmpty())

    var tab by mutableStateOf(TAB_QUESTIONS)
        private set
    var statusMessage by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var profiles by mutableStateOf(app.profiles.profiles())
        private set
    var activeId by mutableStateOf(app.profiles.activeId())
        private set
    var updateStatus by mutableStateOf<VersionStatus?>(null)
        private set
    /** 检测到更新或当前版本已不受支持时为 true：整个主界面被强制更新页覆盖，只能更新或退出。 */
    val forceUpdateRequired: Boolean
        get() = updateStatus?.requiresUpdate == true
    var updateMessage by mutableStateOf("")
        private set
    var updateSnapshot by mutableStateOf<UpdateSnapshot?>(null)
        private set
    var updateReady by mutableStateOf(false)
        private set
    var updateBusy by mutableStateOf(false)
        private set
    var backgroundListener by mutableStateOf(Prefs.backgroundListenerEnabled(context))
        private set
    var privacyLockScreen by mutableStateOf(Prefs.privacyLockScreenEnabled(context))
        private set
    var appLockEnabled by mutableStateOf(Prefs.appLockEnabled(context))
        private set
    var blockScreenshots by mutableStateOf(Prefs.blockScreenshotsEnabled(context))
        private set
    var biometricAvailable by mutableStateOf(false)
        private set
    var locked by mutableStateOf(false)
        private set
    var unlockMessage by mutableStateOf("")
        private set
    var shareTargetId by mutableStateOf("")
        private set
    var batteryOptimizationIgnored by mutableStateOf(false)
        private set
    var notificationsAllowed by mutableStateOf(true)
        private set

    private var pickKeyFileLauncher: (() -> Unit)? = null
    private var unlockRequester: (() -> Unit)? = null
    private var screenSecurityUpdater: (() -> Unit)? = null
    private var scanJob: Job? = null

    /** 扫码授权登录页状态；非 Scan 页面时为 null。 */
    var scanState by mutableStateOf<ScanUiState?>(null)
        private set

    // ── 工作区状态 ──────────────────────────────────────────────────
    var workspaceLoading by mutableStateOf(false)
        private set
    var workspaceError by mutableStateOf("")
        private set
    var profile by mutableStateOf<ClientProfile?>(null)
        private set

    // 列表滚动状态提升到控制器：进入详情页时 MainScaffold 会离开组合树，局部 rememberLazyListState 会丢失，
    // 返回后就会跳回顶部。保存在控制器生命周期内可保持原来的访问进度。
    var questionsListState by mutableStateOf(LazyListState())
        private set
    var chatsListState by mutableStateOf(LazyListState())
        private set
    var votesListState by mutableStateOf(LazyListState())
        private set
    var exploreListState by mutableStateOf(LazyListState())
        private set
    /** 「我的」聚合页滚动位置；进入站点管理（独立 Screen）再返回时也要保留。 */
    var meScrollState by mutableStateOf(ScrollState(0))
        private set

    var questions by mutableStateOf<List<QuestionListItem>>(emptyList())
        private set
    var questionStats by mutableStateOf<QuestionStats?>(null)
        private set
    var questionsLoading by mutableStateOf(false)
        private set
    var questionsLoaded by mutableStateOf(false)
        private set
    var questionsHasMore by mutableStateOf(false)
        private set
    private var questionsCursor = ""
    var questionsError by mutableStateOf("")
        private set
    var questionQuery by mutableStateOf("")
        private set
    var questionStatus by mutableStateOf("")
        private set
    var questionType by mutableStateOf("")
        private set
    var questionRead by mutableStateOf("")
        private set
    var questionReported by mutableStateOf(false)
        private set
    var questionSort by mutableStateOf("latest")
        private set
    var questionSelectionMode by mutableStateOf(false)
        private set
    var selectedQuestionIds by mutableStateOf<Set<Long>>(emptySet())
        private set
    var questionBatchBusy by mutableStateOf(false)
        private set

    var question by mutableStateOf<QuestionDetail?>(null)
        private set
    var questionId by mutableStateOf(0L)
        private set
    var questionLoading by mutableStateOf(false)
        private set
    var questionError by mutableStateOf("")
        private set
    var answering by mutableStateOf(false)
        private set
    /** 每次回答/追问回答成功后自增，供详情页关闭编辑器并清空输入。 */
    var answerSuccessTick by mutableStateOf(0)
        private set

    var chats by mutableStateOf<List<ConversationListItem>>(emptyList())
        private set
    var chatsLoading by mutableStateOf(false)
        private set
    var chatsLoaded by mutableStateOf(false)
        private set
    var chatsHasMore by mutableStateOf(false)
        private set
    var chatsTotal by mutableStateOf(0L)
        private set
    private var chatsCursor = ""
    var chatsError by mutableStateOf("")
        private set

    var chat by mutableStateOf<ConversationDetail?>(null)
        private set
    var chatToken by mutableStateOf("")
        private set
    var chatLoading by mutableStateOf(false)
        private set
    var chatError by mutableStateOf("")
        private set
    var chatLoadingOlder by mutableStateOf(false)
        private set
    var sendingChat by mutableStateOf(false)
        private set

    var votes by mutableStateOf<List<VoteSummary>>(emptyList())
        private set
    var votesLoading by mutableStateOf(false)
        private set
    var votesLoaded by mutableStateOf(false)
        private set
    var votesHasMore by mutableStateOf(false)
        private set
    private var votesCursor = ""
    var votesError by mutableStateOf("")
        private set
    var voteFilter by mutableStateOf("")
        private set

    var vote by mutableStateOf<VoteDetail?>(null)
        private set
    var voteId by mutableStateOf(0L)
        private set
    var voteLoading by mutableStateOf(false)
        private set
    var voteError by mutableStateOf("")
        private set
    var voteResultsText by mutableStateOf("")
        private set
    var voteResultsJson by mutableStateOf<JSONObject?>(null)
        private set
    var voteResultsLoading by mutableStateOf(false)
        private set
    var voteRepliesLoading by mutableStateOf(false)
        private set
    var voteReplyQuery by mutableStateOf("")
        private set
    var editorVoteId by mutableStateOf(0L)
        private set

    var explore by mutableStateOf<ExploreData?>(null)
        private set
    var exploreLoading by mutableStateOf(false)
        private set
    var exploreLoaded by mutableStateOf(false)
        private set
    var exploreError by mutableStateOf("")
        private set
    var exploreQuery by mutableStateOf("")
        private set
    var exploreSort by mutableStateOf("latest")
        private set
    var explorePage by mutableStateOf(1)
        private set
    var exploreRandomLoading by mutableStateOf(false)
        private set

    var insights by mutableStateOf<Insights?>(null)
        private set
    var insightsLoading by mutableStateOf(false)
        private set
    var insightsError by mutableStateOf("")
        private set
    var insightsLoaded by mutableStateOf(false)
        private set

    var settings by mutableStateOf<ClientSettings?>(null)
        private set
    var settingsLoading by mutableStateOf(false)
        private set
    var settingsError by mutableStateOf("")
        private set
    var settingsLoaded by mutableStateOf(false)
        private set
    var clientKeys by mutableStateOf<List<ClientKeyItem>>(emptyList())
        private set
    var keysLoading by mutableStateOf(false)
        private set
    var totpSecret by mutableStateOf("")
        private set
    var totpUri by mutableStateOf("")
        private set
    var recoveryCodes by mutableStateOf<List<String>>(emptyList())
        private set
    var editConflictPrompt by mutableStateOf<EditConflictPrompt?>(null)
        private set

    private var pendingFocusQuestionId: Long? = null
    private var pendingVoteToken: String? = null
    /** profileId -> 服务端确认的箱主 domain；用于把 /_/{domain}/{id} 深链路由到正确的站点。 */
    private val profileDomains = mutableMapOf<String, String>()
    private var questionsJob: Job? = null
    private var questionsRequestSeq = 0L
    private var chatsJob: Job? = null
    private var chatsRequestSeq = 0L
    private var votesJob: Job? = null
    private var votesRequestSeq = 0L
    private var exploreJob: Job? = null
    private var exploreRequestSeq = 0L
    private var insightsRequestSeq = 0L
    private var settingsRequestSeq = 0L
    private var questionsLoadedAt = 0L
    private var chatsLoadedAt = 0L
    private var votesLoadedAt = 0L
    private var exploreLoadedAt = 0L
    private var settingsLoadedAt = 0L
    private var questionsRefreshJob: Job? = null
    private var pendingAutoReadId: Long? = null
    private var updateCheckSeq = 0L
    private var exploreAggregates: ExploreData? = null
    private var exploreAggregatesAt = 0L
    private var exploreAggregatesServer = ""
    private var exploreAllUsers: List<ExploreUser> = emptyList()
    private var exploreKnownTags: List<String> = emptyList()
    @Volatile
    private var appInForeground = true

    private fun isStale(loadedAt: Long, ttlMs: Long = 60_000L): Boolean =
        loadedAt <= 0L || System.currentTimeMillis() - loadedAt > ttlMs

    init {
        refreshSystemStatus()
        locked = appLockEnabled && biometricAvailable
        NotificationService.refresh(context)
        if (!skipAutoOpen && app.profiles.active() != null) openActiveSite()
    }

    // ── 导航 ────────────────────────────────────────────────────────

    private fun navigate(target: Screen) {
        if (screen == target) return
        backStack.addLast(screen)
        screen = target
    }

    /** 返回 true 表示已消费返回键。 */
    fun goBack(): Boolean {
        if (screen == Screen.Main && questionSelectionMode) {
            exitQuestionSelection()
            return true
        }
        if (screen == Screen.Main) {
            if (tab != TAB_QUESTIONS) {
                tab = TAB_QUESTIONS
                return true
            }
            return false
        }
        val prev = backStack.removeLastOrNull()
        if (screen == Screen.Settings) clearSensitiveState()
        screen = prev ?: if (app.profiles.active() != null) Screen.Main else Screen.Onboarding
        if (screen is Screen.Main && prev == null) tab = TAB_QUESTIONS
        return true
    }

    /** 离开设置页/锁定时丢弃内存里的 TOTP 密钥与一次性恢复码，避免其长期驻留或被再次展示。 */
    private fun clearSensitiveState() {
        totpSecret = ""
        totpUri = ""
        recoveryCodes = emptyList()
    }

    fun selectTab(index: Int) {
        if (index !in 0..TAB_ME) return
        if (index != TAB_QUESTIONS && questionSelectionMode) exitQuestionSelection()
        tab = index
        statusMessage = ""
        when (index) {
            TAB_QUESTIONS -> when {
                !questionsLoaded -> openActiveSite()
                isStale(questionsLoadedAt) -> loadQuestions(true, silent = true)
            }
            TAB_CHATS -> when {
                !chatsLoaded -> loadChats(true)
                isStale(chatsLoadedAt) -> loadChats(true, silent = true)
            }
            TAB_VOTES -> when {
                !votesLoaded -> loadVotes(true)
                isStale(votesLoadedAt) -> loadVotes(true, silent = true)
            }
            TAB_EXPLORE -> if (!exploreLoaded || isStale(exploreLoadedAt)) loadExplore()
            TAB_ME -> when {
                !settingsLoaded -> loadSettings()
                isStale(settingsLoadedAt) -> loadSettings(showLoading = false)
            }
        }
    }

    // ── 站点切换与初始加载 ──────────────────────────────────────────

    private fun isCurrent(key: KeyFile): Boolean {
        val active = app.profiles.active() ?: return false
        return active.id == key.id && active.token == key.token
    }

    private fun toast(message: String) {
        if (message.isNotBlank()) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun resetWorkspace() {
        updateCheckSeq += 1
        silentUpdateJob?.cancel()
        silentUpdateJob = null
        questionsRefreshJob?.cancel()
        questionsRefreshJob = null
        pendingAutoReadId = null
        questionsJob?.cancel()
        questionsJob = null
        questionsRequestSeq += 1
        chatsJob?.cancel()
        chatsJob = null
        chatsRequestSeq += 1
        votesJob?.cancel()
        votesJob = null
        votesRequestSeq += 1
        exploreJob?.cancel()
        exploreJob = null
        exploreRequestSeq += 1
        insightsRequestSeq += 1
        settingsRequestSeq += 1
        questionsLoadedAt = 0L
        chatsLoadedAt = 0L
        votesLoadedAt = 0L
        exploreLoadedAt = 0L
        settingsLoadedAt = 0L
        exploreRandomLoading = false
        workspaceError = ""
        workspaceLoading = false
        busy = false
        answering = false
        sendingChat = false
        questionBatchBusy = false
        questionSelectionMode = false
        selectedQuestionIds = emptySet()
        questionsListState = LazyListState()
        chatsListState = LazyListState()
        votesListState = LazyListState()
        exploreListState = LazyListState()
        meScrollState = ScrollState(0)
        profile = null
        questions = emptyList()
        questionStats = null
        questionsLoading = false
        questionsLoaded = false
        questionsHasMore = false
        questionsCursor = ""
        questionsError = ""
        question = null
        questionId = 0
        questionLoading = false
        questionError = ""
        chats = emptyList()
        chatsLoading = false
        chatsLoaded = false
        chatsHasMore = false
        chatsCursor = ""
        chatsTotal = 0
        chatsError = ""
        chat = null
        chatToken = ""
        chatLoading = false
        chatLoadingOlder = false
        chatError = ""
        votes = emptyList()
        votesLoading = false
        votesLoaded = false
        votesHasMore = false
        votesCursor = ""
        votesError = ""
        vote = null
        voteId = 0
        voteLoading = false
        voteError = ""
        voteResultsText = ""
        voteResultsJson = null
        voteResultsLoading = false
        voteRepliesLoading = false
        voteReplyQuery = ""
        explore = null
        exploreLoading = false
        exploreLoaded = false
        exploreError = ""
        explorePage = 1
        exploreAggregates = null
        exploreAggregatesAt = 0L
        exploreAggregatesServer = ""
        exploreAllUsers = emptyList()
        exploreKnownTags = emptyList()
        exploreQuery = ""
        exploreSort = "latest"
        insights = null
        insightsLoading = false
        insightsError = ""
        insightsLoaded = false
        settings = null
        settingsLoading = false
        settingsError = ""
        settingsLoaded = false
        clientKeys = emptyList()
        keysLoading = false
        totpSecret = ""
        totpUri = ""
        recoveryCodes = emptyList()
        questionQuery = ""
        questionStatus = ""
        questionType = ""
        questionRead = ""
        questionReported = false
        questionSort = "latest"
        voteFilter = ""
        pendingFocusQuestionId = null
        pendingVoteToken = null
    }

    /**
     * 用激活站点的设备密钥直连原生 API，加载资料与首页提问列表。
     * focusQuestionId / voteToken 用于通知、深链、扫码直达。
     */
    fun openActiveSite(focusQuestionId: Long? = null, voteToken: String? = null) {
        val key = app.profiles.active()
        if (key == null) {
            statusMessage = app.profiles.message()
            screen = Screen.Onboarding
            return
        }
        resetWorkspace()
        pendingFocusQuestionId = focusQuestionId
        pendingVoteToken = voteToken
        screen = Screen.Main
        tab = TAB_QUESTIONS
        backStack.clear()
        workspaceLoading = true
        workspaceError = ""
        val keyId = key.id
        scope.launch {
            try {
                // 资料与首页提问并行请求，缩短首屏等待；用 runCatching 收住单个子任务异常，
                // 避免 async 子任务异常提前取消父协程而跳过失效密钥处理。
                val profileDeferred = async(Dispatchers.IO) {
                    runCatching { app.clientApi.profile(key.server, key.token) }
                }
                val questionsDeferred = async(Dispatchers.IO) {
                    runCatching {
                        app.clientApi.listQuestions(
                            key.server, key.token, QuestionListFilter(sort = questionSort, limit = 30),
                        )
                    }
                }
                val p = profileDeferred.await().getOrThrow()
                if (!isCurrent(key)) return@launch
                profile = p
                if (p.user.domain.isNotBlank()) profileDomains[key.id] = p.user.domain.trim()
                val page = questionsDeferred.await().getOrThrow()
                if (!isCurrent(key)) return@launch
                questions = page.items
                questionsCursor = page.nextCursor
                questionsHasMore = page.hasMore
                questionStats = page.stats
                questionsLoaded = true
                questionsLoadedAt = System.currentTimeMillis()
                workspaceLoading = false
                maybeCheckUpdateSilently()
                val focus = pendingFocusQuestionId
                pendingFocusQuestionId = null
                if (focus != null) {
                    openQuestion(focus)
                } else if (voteToken != null) {
                    // 进入投票 tab 并加载列表后按 link_token 匹配。
                    tab = TAB_VOTES
                    loadVotes(true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: Exception) {
                if (!isCurrent(key)) return@launch
                workspaceLoading = false
                workspaceError = e.message ?: "加载失败"
                statusMessage = workspaceError
                toast(workspaceError)
            }
        }
    }

    private fun handleKeyInvalid(key: KeyFile) {
        // 可能多个并发请求同时收到 401：只有第一次真正清理，后续请求直接忽略。
        if (!isCurrent(key)) return
        if (app.profiles.profiles().none { it.id == key.id }) return
        app.profiles.resetIfActive(key.id, key.token)
        val removed = app.profiles.profiles().none { it.id == key.id }
        if (removed) {
            profileDomains.remove(key.id)
            LocalPrivacy.clearProfile(context, key.id)
        }
        Notifications.removeProfileNotifications(context, key.id)
        refreshProfiles()
        NotificationService.refresh(context)
        resetWorkspace()
        statusMessage = app.profiles.message()
        toast(statusMessage)
        if (app.profiles.active() != null) openActiveSite() else screen = Screen.Onboarding
    }

    private fun refreshProfiles() {
        profiles = app.profiles.profiles()
        activeId = app.profiles.activeId()
    }

    /** 统一的异步 API 调用：401 清理失效密钥，其他错误提示重试。回调在主线程。 */
    private fun <T> apiCall(
        key: KeyFile,
        block: suspend (KeyFile) -> T,
        onOk: (T) -> Unit,
        onErr: (String) -> Unit = { toast(it) },
    ) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { block(key) }
                if (!isCurrent(key)) return@launch
                onOk(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: Exception) {
                if (isCurrent(key)) onErr(e.message ?: "操作失败")
            }
        }
    }

    private fun <T> apiCallEdit(
        key: KeyFile,
        block: suspend (KeyFile) -> T,
        onOk: (T) -> Unit,
        onErr: (String) -> Unit,
        onConflict: (ApiException) -> Unit,
    ) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { block(key) }
                if (!isCurrent(key)) return@launch
                onOk(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: ApiException) {
                if (!isCurrent(key)) return@launch
                if (e.conflict) onConflict(e) else onErr(e.message ?: "操作失败")
            } catch (e: Exception) {
                if (isCurrent(key)) onErr(e.message ?: "操作失败")
            }
        }
    }

    private fun askEditConflict(
        title: String,
        onOverwrite: () -> Unit,
        onLoadLatest: () -> Unit,
        onCancel: () -> Unit = {},
    ) {
        editConflictPrompt = EditConflictPrompt(
            title = title,
            message = "内容已在其他设备更新。\n\n用我的修改覆盖：以本机当前编辑内容明确覆盖最新版本。\n放弃并加载最新：丢弃本次修改，读取其他设备保存的最新内容。",
            onOverwrite = onOverwrite,
            onLoadLatest = onLoadLatest,
            onCancel = onCancel,
        )
    }

    fun resolveConflictOverwrite() {
        val p = editConflictPrompt ?: return
        editConflictPrompt = null
        p.onOverwrite()
    }

    fun resolveConflictLoadLatest() {
        val p = editConflictPrompt ?: return
        editConflictPrompt = null
        p.onLoadLatest()
    }

    fun dismissEditConflict() {
        val p = editConflictPrompt ?: return
        editConflictPrompt = null
        p.onCancel()
    }

    // ── 提问列表 ────────────────────────────────────────────────────

    private fun currentFilter(cursor: String) = QuestionListFilter(
        status = questionStatus, type = questionType, read = questionRead,
        reported = questionReported, sort = questionSort, query = questionQuery,
        cursor = cursor, limit = 30,
    )

    fun updateQuestionQuery(value: String) { questionQuery = value }

    /** 筛选/搜索条件变化时回到列表顶部（下拉刷新、静默校准不重置用户浏览位置）。 */
    private fun resetQuestionsScrollToTop() {
        scope.launch { questionsListState.scrollToItem(0) }
    }

    fun searchQuestionsFromTop() {
        resetQuestionsScrollToTop()
        loadQuestions(true)
    }

    fun applyQuestionStatus(value: String) {
        exitQuestionSelection(); questionStatus = value; resetQuestionsScrollToTop(); loadQuestions(true)
    }
    fun applyQuestionType(value: String) {
        exitQuestionSelection(); questionType = value; resetQuestionsScrollToTop(); loadQuestions(true)
    }
    fun applyQuestionRead(value: String) {
        exitQuestionSelection(); questionRead = value; resetQuestionsScrollToTop(); loadQuestions(true)
    }
    fun toggleQuestionReported() {
        exitQuestionSelection(); questionReported = !questionReported; resetQuestionsScrollToTop(); loadQuestions(true)
    }
    fun toggleQuestionSort() {
        exitQuestionSelection()
        questionSort = if (questionSort == "latest") "oldest" else "latest"
        resetQuestionsScrollToTop()
        loadQuestions(true)
    }
    /** 筛选面板一次性应用多个条件，只触发一次请求。 */
    fun applyQuestionFilters(type: String, read: String, reported: Boolean, sort: String) {
        exitQuestionSelection()
        questionType = type
        questionRead = read
        questionReported = reported
        questionSort = sort
        resetQuestionsScrollToTop()
        loadQuestions(true)
    }

    fun loadQuestions(reset: Boolean = true, silent: Boolean = false) {
        val key = app.profiles.active() ?: return
        if (!reset && !questionsHasMore) return
        // 加载更多时避免重复翻页；刷新/筛选变化则取消旧请求并以最新条件重新请求。
        if (!reset && questionsJob?.isActive == true) return
        questionsLoading = true
        if (reset) questionsError = ""
        val requestId = ++questionsRequestSeq
        val filter = currentFilter(if (reset) "" else questionsCursor)
        questionsJob?.cancel()
        questionsJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    app.clientApi.listQuestions(key.server, key.token, filter)
                }
                if (!isCurrent(key) || requestId != questionsRequestSeq) return@launch
                if (reset) {
                    questions = page.items
                    if (questionSelectionMode) {
                        val visible = questions.map { it.id }.toSet()
                        selectedQuestionIds = selectedQuestionIds.intersect(visible)
                    }
                } else {
                    questions = questions + page.items
                }
                questionsCursor = page.nextCursor
                questionsHasMore = page.hasMore
                page.stats?.let { questionStats = it }
                questionsLoading = false
                questionsLoaded = true
                questionsLoadedAt = System.currentTimeMillis()
                questionsError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: Exception) {
                if (!isCurrent(key) || requestId != questionsRequestSeq) return@launch
                questionsLoading = false
                questionsError = e.message ?: "加载提问失败"
                if (!silent) toast(questionsError)
            }
        }
    }

    fun loadMoreQuestions() = loadQuestions(false)

    // ── 提问批量操作 ────────────────────────────────────────────────

    fun enterQuestionSelection() {
        if (questionBatchBusy || questions.isEmpty()) return
        questionSelectionMode = true
        selectedQuestionIds = emptySet()
    }

    fun exitQuestionSelection() {
        if (questionBatchBusy) return
        questionSelectionMode = false
        selectedQuestionIds = emptySet()
    }

    fun toggleQuestionSelection(id: Long) {
        if (!questionSelectionMode || questionBatchBusy) return
        selectedQuestionIds = if (id in selectedQuestionIds) selectedQuestionIds - id else selectedQuestionIds + id
    }

    fun selectAllQuestions() {
        if (!questionSelectionMode || questionBatchBusy) return
        selectedQuestionIds = questions.map { it.id }.toSet()
    }

    fun clearQuestionSelection() {
        if (questionBatchBusy) return
        selectedQuestionIds = emptySet()
    }

    /**
     * 批量执行提问操作：复用现有单条写接口逐项提交，成功一项就本地 patch 一项，
     * 全部结束后统一做一次防抖列表校准；失败项保留勾选便于重试。
     */
    fun applyQuestionBatch(operation: QuestionBatchOperation) {
        if (questionBatchBusy) return
        val key = app.profiles.active() ?: return
        val byId = questions.associateBy { it.id }
        val selected = selectedQuestionIds.filter { it in byId }
        if (selected.isEmpty()) {
            toast("请先勾选提问")
            return
        }
        val targets = questionBatchTargetIds(operation, questions, selectedQuestionIds)
        if (targets.isEmpty()) {
            val message = when (operation) {
                QuestionBatchOperation.MARK_READ -> "所选提问均已读"
                QuestionBatchOperation.MARK_UNREAD -> "没有可标为未读的未回答提问"
                QuestionBatchOperation.PIN -> "所选提问均已置顶"
                QuestionBatchOperation.UNPIN -> "所选提问均未置顶"
                QuestionBatchOperation.MAKE_PRIVATE -> "所选提问均已私密"
                QuestionBatchOperation.MAKE_PUBLIC -> "所选提问均已公开"
                QuestionBatchOperation.DELETE -> "请先勾选提问"
            }
            toast(message)
            return
        }
        questionBatchBusy = true
        scope.launch {
            var succeeded = 0
            val failedIds = mutableListOf<Long>()
            try {
                for (id in targets) {
                    try {
                        when (operation) {
                            QuestionBatchOperation.MARK_READ -> {
                                val res = app.clientApi.questionSetRead(key.server, key.token, id)
                                applyQuestionFlags(id, isRead = res.isRead ?: true)
                            }
                            QuestionBatchOperation.MARK_UNREAD -> {
                                val res = app.clientApi.questionSetUnread(key.server, key.token, id)
                                applyQuestionFlags(id, isRead = res.isRead ?: false)
                            }
                            QuestionBatchOperation.PIN -> {
                                val res = app.clientApi.questionTogglePin(key.server, key.token, id)
                                applyQuestionFlags(id, isPinned = res.isPinned ?: true)
                            }
                            QuestionBatchOperation.UNPIN -> {
                                val res = app.clientApi.questionTogglePin(key.server, key.token, id)
                                applyQuestionFlags(id, isPinned = res.isPinned ?: false)
                            }
                            QuestionBatchOperation.MAKE_PRIVATE -> {
                                val res = app.clientApi.questionSetPrivate(key.server, key.token, id)
                                applyQuestionFlags(id, isPrivate = res.isPrivate ?: true)
                            }
                            QuestionBatchOperation.MAKE_PUBLIC -> {
                                val res = app.clientApi.questionSetPublic(key.server, key.token, id)
                                applyQuestionFlags(id, isPrivate = res.isPrivate ?: false)
                            }
                            QuestionBatchOperation.DELETE -> {
                                app.clientApi.questionDelete(key.server, key.token, id)
                                removeQuestionLocally(id)
                            }
                        }
                        succeeded++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: KeyInvalidException) {
                        throw e
                    } catch (e: Exception) {
                        failedIds.add(id)
                    }
                }
            } catch (e: KeyInvalidException) {
                questionBatchBusy = false
                if (isCurrent(key)) handleKeyInvalid(key)
                return@launch
            } catch (e: CancellationException) {
                questionBatchBusy = false
                throw e
            }
            if (!isCurrent(key)) {
                questionBatchBusy = false
                return@launch
            }
            questionBatchBusy = false
            if (failedIds.isEmpty()) {
                questionSelectionMode = false
                selectedQuestionIds = emptySet()
            } else {
                selectedQuestionIds = failedIds.toSet()
            }
            val skipped = selected.size - targets.size
            val msg = buildString {
                append("已完成 $succeeded 项")
                if (failedIds.isNotEmpty()) append("，失败 ${failedIds.size} 项")
                if (skipped > 0) append("，${skipped} 项已是目标状态或不适用")
            }
            toast(msg)
            if (succeeded > 0) scheduleQuestionListRefresh()
        }
    }

    // ── 提问详情与操作 ──────────────────────────────────────────────

    fun openQuestion(id: Long) {
        questionId = id
        question = null
        questionError = ""
        pendingAutoReadId = id
        navigate(Screen.QuestionDetail(id))
        loadQuestion(id)
    }

    fun loadQuestion(id: Long = questionId, showLoading: Boolean = true) {
        val key = app.profiles.active() ?: return
        if (showLoading) {
            questionLoading = true
            questionError = ""
        }
        apiCall(
            key,
            { k -> app.clientApi.getQuestion(k.server, k.token, id) },
            { d ->
                if (id == questionId) {
                    question = d
                    questionLoading = false
                    questionError = ""
                    if (pendingAutoReadId == id) {
                        pendingAutoReadId = null
                        // 打开未读提问详情即自动标为已读，并同步列表/统计，不再额外拉详情与列表。
                        if (!d.isRead) markQuestionRead(id)
                    }
                }
            },
            { msg ->
                if (id == questionId) {
                    questionLoading = false
                    questionError = msg
                    if (showLoading) toast(msg)
                }
            },
        )
    }

    private fun readImage(uri: Uri): UploadImage {
        val resolver = context.contentResolver
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "image.jpg"
        val mime = resolver.getType(uri) ?: "image/jpeg"
        // GIF 保留原图交由服务端转动画 WebP：Bitmap 只能编码静态帧，客户端转码会丢动画。
        if (mime.equals("image/gif", ignoreCase = true) || name.endsWith(".gif", ignoreCase = true)) {
            val bytes = readLimitedBytes(uri, 12L * 1024 * 1024)
            if (bytes.isEmpty()) throw ApiException("选择的图片为空")
            return UploadImage(name, mime, bytes)
        }
        // 上传前压成 ≤1600px 的 WebP（质量 80，与服务端 GeneralEncodeSpec 对齐），
        // 服务端看到合规 WebP 会直接透传，不再二次编码。
        val originalSize = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        val compressed = compressImage(uri)
        if (compressed != null && compressed.isNotEmpty() &&
            compressed.size <= 12 * 1024 * 1024 &&
            (originalSize <= 0 || compressed.size < originalSize)) {
            val base = name.substringBeforeLast('.', name).ifBlank { "image" }
            return UploadImage("$base.webp", "image/webp", compressed)
        }
        val bytes = readLimitedBytes(uri, 12L * 1024 * 1024)
        if (bytes.isEmpty()) throw ApiException("选择的图片为空")
        return UploadImage(name, mime, bytes)
    }

    /** 访客提问同样复用箱主回答的图片压缩逻辑（≤1600px WebP80），避免原图直传。 */
    fun readUploadImage(uri: Uri): UploadImage = readImage(uri)

    /** 边读边限制大小，避免选择超大文件时先 readBytes() 占用大量内存。 */
    private fun readLimitedBytes(uri: Uri, maxBytes: Long): ByteArray {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw ApiException("无法读取选择的图片")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw ApiException("图片过大（最大 12MB）")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    /** 读取分享/导入的文本文件（上限 1MB，防止异常大文件拖垮内存）。 */
    private fun readTextFromUri(uri: Uri, maxChars: Int = 1_000_000): String? = runCatching {
        val input = context.contentResolver.openInputStream(uri) ?: return@runCatching null
        input.bufferedReader().use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            var total = 0
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                total += n
                if (total > maxChars) return@runCatching null
                sb.append(buf, 0, n)
            }
            sb.toString()
        }
    }.getOrNull()

    /**
     * 提交回答（文本 + 可选单图）。imageUri 来自系统图片选择器，直传 multipart，
     * 不经过任何网页表单或 JS。
     */
    fun submitAnswer(id: Long, answer: String, imageUri: Uri?) {
        val key = app.profiles.active() ?: return
        if (answering) return
        if (!answerSubmittable(answer)) {
            // 服务端要求回答正文非空；纯图片提交必被拒绝，客户端先行拦截并提示。
            toast("请填写回答文字（图片只能作为附加内容）")
            return
        }
        answering = true
        sendAnswer(key, id, answer, imageUri, false)
    }

    private fun sendAnswer(key: KeyFile, id: Long, answer: String, imageUri: Uri?, force: Boolean) {
        apiCallEdit(
            key,
            { k ->
                val image = imageUri?.let { readImage(it) }
                app.clientApi.answerQuestion(k.server, k.token, id, answer, image, force)
            },
            onOk = { (msg, detail) ->
                answering = false
                if (id == questionId) {
                    question = detail
                    answerSuccessTick += 1
                }
                applyQuestionDetail(detail)
                toast(msg.ifBlank { "回答已发布" })
                scheduleQuestionListRefresh()
            },
            onErr = { msg -> answering = false; toast(msg) },
            onConflict = {
                askEditConflict(
                    title = "回答已被其他设备更新",
                    onOverwrite = { sendAnswer(key, id, answer, imageUri, true) },
                    onLoadLatest = {
                        answering = false
                        loadQuestion(id, showLoading = false)
                        toast("已加载其他设备的最新回答")
                    },
                    onCancel = { answering = false },
                )
            },
        )
    }

    fun submitFollowUpAnswer(qid: Long, followUpId: Long, answer: String) {
        val key = app.profiles.active() ?: return
        if (answering) return
        if (answer.isBlank()) {
            toast("请填写追问回答")
            return
        }
        answering = true
        sendFollowUpAnswer(key, qid, followUpId, answer, false)
    }

    private fun sendFollowUpAnswer(key: KeyFile, qid: Long, followUpId: Long, answer: String, force: Boolean) {
        apiCallEdit(
            key,
            { k -> app.clientApi.answerFollowUp(k.server, k.token, qid, followUpId, answer, force) },
            onOk = { (msg, detail) ->
                answering = false
                if (questionId == qid) {
                    question = detail
                    answerSuccessTick += 1
                }
                applyQuestionDetail(detail)
                toast(msg.ifBlank { "追问回答已发布" })
                scheduleQuestionListRefresh()
            },
            onErr = { msg -> answering = false; toast(msg) },
            onConflict = {
                askEditConflict(
                    title = "追问回答已被其他设备更新",
                    onOverwrite = { sendFollowUpAnswer(key, qid, followUpId, answer, true) },
                    onLoadLatest = {
                        answering = false
                        loadQuestion(qid, showLoading = false)
                        toast("已加载其他设备的最新追问回答")
                    },
                    onCancel = { answering = false },
                )
            },
        )
    }

    /** 本地合并服务端返回的最新详情，并同步列表条目与统计。 */
    private fun applyQuestionDetail(detail: QuestionDetail) {
        if (detail.id <= 0) return
        if (question?.id == detail.id) question = detail
        val old = questions.firstOrNull { it.id == detail.id } ?: return
        val updated = old.copy(
            isAnswered = detail.isAnswered,
            isRead = detail.isRead,
            isPrivate = detail.isPrivate,
            isPinned = detail.isPinned,
            reportCount = detail.reportCount,
        )
        questions = questions.map { if (it.id == detail.id) updated else it }
        adjustQuestionStats(old, updated)
    }

    /** 仅就地修改已读/置顶/私密标记，不触发任何重取。 */
    private fun applyQuestionFlags(
        id: Long,
        isRead: Boolean? = null,
        isPinned: Boolean? = null,
        isPrivate: Boolean? = null,
    ) {
        val d = question
        if (d != null && d.id == id) {
            question = d.copy(
                isRead = isRead ?: d.isRead,
                isPinned = isPinned ?: d.isPinned,
                isPrivate = isPrivate ?: d.isPrivate,
            )
        }
        val old = questions.firstOrNull { it.id == id } ?: return
        val updated = old.copy(
            isRead = isRead ?: old.isRead,
            isPinned = isPinned ?: old.isPinned,
            isPrivate = isPrivate ?: old.isPrivate,
        )
        if (updated != old) {
            questions = questions.map { if (it.id == id) updated else it }
            adjustQuestionStats(old, updated)
        }
    }

    private fun adjustQuestionStats(old: QuestionListItem, new: QuestionListItem) {
        val s = questionStats ?: return
        var out = s
        if (old.isRead != new.isRead) {
            out = if (new.isRead) out.copy(read = out.read + 1, unread = (out.unread - 1).coerceAtLeast(0))
            else out.copy(read = (out.read - 1).coerceAtLeast(0), unread = out.unread + 1)
        }
        if (old.isAnswered != new.isAnswered) {
            out = if (new.isAnswered) out.copy(answered = out.answered + 1, unanswered = (out.unanswered - 1).coerceAtLeast(0))
            else out.copy(answered = (out.answered - 1).coerceAtLeast(0), unanswered = out.unanswered + 1)
        }
        if (old.isPinned != new.isPinned) {
            out = out.copy(pinned = if (new.isPinned) out.pinned + 1 else (out.pinned - 1).coerceAtLeast(0))
        }
        if (old.isPrivate != new.isPrivate) {
            out = out.copy(private = if (new.isPrivate) out.private + 1 else (out.private - 1).coerceAtLeast(0))
        }
        questionStats = out
    }

    private fun removeQuestionLocally(id: Long) {
        val old = questions.firstOrNull { it.id == id }
        questions = questions.filterNot { it.id == id }
        if (old != null) {
            questionStats = questionStats?.let { s ->
                s.copy(
                    total = (s.total - 1).coerceAtLeast(0),
                    answered = if (old.isAnswered) (s.answered - 1).coerceAtLeast(0) else s.answered,
                    unanswered = if (!old.isAnswered) (s.unanswered - 1).coerceAtLeast(0) else s.unanswered,
                    read = if (old.isRead) (s.read - 1).coerceAtLeast(0) else s.read,
                    unread = if (!old.isRead) (s.unread - 1).coerceAtLeast(0) else s.unread,
                    private = if (old.isPrivate) (s.private - 1).coerceAtLeast(0) else s.private,
                    pinned = if (old.isPinned) (s.pinned - 1).coerceAtLeast(0) else s.pinned,
                )
            }
        }
        if (questionId == id) question = null
    }

    /** 写操作后只做一次 2 秒防抖的静默列表校准，批量操作合并为一个请求。 */
    private fun scheduleQuestionListRefresh() {
        if (!questionsLoaded) return
        questionsRefreshJob?.cancel()
        questionsRefreshJob = scope.launch {
            delay(2_000)
            loadQuestions(true, silent = true)
        }
    }

    private fun markQuestionRead(id: Long) {
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k -> app.clientApi.questionSetRead(k.server, k.token, id) },
            { res -> applyQuestionFlags(id, isRead = res.isRead ?: true); scheduleQuestionListRefresh() },
            { _ -> /* 自动已读失败保持未读，不打断阅读 */ },
        )
    }

    fun toggleQuestionRead() {
        val q = question ?: return
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k ->
                if (q.isRead) app.clientApi.questionSetUnread(k.server, k.token, q.id)
                else app.clientApi.questionSetRead(k.server, k.token, q.id)
            },
            { res ->
                applyQuestionFlags(q.id, isRead = res.isRead ?: !q.isRead)
                scheduleQuestionListRefresh()
            },
        )
    }

    fun toggleQuestionPin() {
        val q = question ?: return
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k -> app.clientApi.questionTogglePin(k.server, k.token, q.id) },
            { res ->
                applyQuestionFlags(q.id, isPinned = res.isPinned ?: !q.isPinned)
                scheduleQuestionListRefresh()
            },
        )
    }

    fun toggleQuestionPrivate() {
        val q = question ?: return
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k ->
                if (q.isPrivate) app.clientApi.questionSetPublic(k.server, k.token, q.id)
                else app.clientApi.questionSetPrivate(k.server, k.token, q.id)
            },
            { res ->
                applyQuestionFlags(q.id, isPrivate = res.isPrivate ?: !q.isPrivate)
                scheduleQuestionListRefresh()
            },
        )
    }

    fun deleteQuestion() {
        val q = question ?: return
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k -> app.clientApi.questionDelete(k.server, k.token, q.id) },
            {
                toast("提问已删除")
                if (screen is Screen.QuestionDetail && questionId == q.id) goBack()
                removeQuestionLocally(q.id)
                scheduleQuestionListRefresh()
            },
        )
    }

    fun openNextUnread() {
        val q = question ?: return
        val key = app.profiles.active() ?: return
        apiCall(
            key,
            { k -> app.clientApi.questionNextUnread(k.server, k.token, q.id) },
            { res ->
                if (screen !is Screen.QuestionDetail || questionId != q.id) return@apiCall
                if (res.nextUnreadId > 0) {
                    openQuestion(res.nextUnreadId)
                    scheduleQuestionListRefresh()
                } else toast("没有更多未读提问")
            },
        )
    }

    // ── 私聊 ────────────────────────────────────────────────────────

    fun loadChats(reset: Boolean = true, silent: Boolean = false) {
        val key = app.profiles.active() ?: return
        if (!reset && !chatsHasMore) return
        if (!reset && chatsJob?.isActive == true) return
        chatsLoading = true
        if (reset) chatsError = ""
        val requestId = ++chatsRequestSeq
        val cursor = if (reset) "" else chatsCursor
        chatsJob?.cancel()
        chatsJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    app.clientApi.listChats(key.server, key.token, cursor, 30)
                }
                if (!isCurrent(key) || requestId != chatsRequestSeq) return@launch
                chats = if (reset) page.items else chats + page.items
                chatsCursor = page.nextCursor
                chatsHasMore = page.hasMore
                chatsTotal = page.total
                chatsLoading = false
                chatsLoaded = true
                chatsLoadedAt = System.currentTimeMillis()
                chatsError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: Exception) {
                if (!isCurrent(key) || requestId != chatsRequestSeq) return@launch
                chatsLoading = false
                chatsError = e.message ?: "加载私聊失败"
                if (!silent) toast(chatsError)
            }
        }
    }

    fun openChat(token: String) {
        chatToken = token
        chat = null
        chatError = ""
        chatLoadingOlder = false
        chatLoading = false
        navigate(Screen.ChatDetail(token))
        loadChat(token)
    }

    fun loadChat(token: String = chatToken, showLoading: Boolean = true, beforeId: Long? = null) {
        val key = app.profiles.active() ?: return
        if (showLoading && beforeId == null) {
            chatLoading = true
            chatError = ""
        }
        apiCall(
            key,
            { k -> app.clientApi.getChat(k.server, k.token, token, limit = 30, beforeId = beforeId) },
            { d ->
                if (token == chatToken) {
                    if (beforeId != null) {
                        val current = chat
                        if (current != null && current.token == token) {
                            // 服务端按 id 倒序取一页后反转为时间正序；合并后按 id 去重排序。
                            val merged = LinkedHashMap<Long, ChatMessage>()
                            d.messages.forEach { merged[it.id] = it }
                            current.messages.forEach { merged[it.id] = it }
                            chat = d.copy(messages = merged.values.sortedBy { it.id })
                        } else {
                            chat = d
                        }
                        chatLoadingOlder = false
                    } else {
                        chat = d
                        chatLoading = false
                        chatError = ""
                        chatLoadingOlder = false
                    }
                }
            },
            { msg ->
                if (token == chatToken) {
                    if (beforeId != null) {
                        chatLoadingOlder = false
                        toast(msg)
                    } else {
                        chatLoading = false
                        chatError = msg
                        if (showLoading) toast(msg)
                    }
                }
            },
        )
    }

    fun loadChatOlder() {
        val current = chat ?: return
        if (chatLoadingOlder || !current.hasMore) return
        val cursor = current.nextCursor.toLongOrNull() ?: return
        chatLoadingOlder = true
        loadChat(chatToken, showLoading = false, beforeId = cursor)
    }

    fun sendChatMessage(content: String, imageUri: Uri?) {
        val key = app.profiles.active() ?: return
        val token = chatToken
        if (sendingChat || token.isEmpty()) return
        if (content.isBlank() && imageUri == null) {
            toast("请填写消息内容或选择图片")
            return
        }
        sendingChat = true
        apiCall(
            key,
            { k ->
                val image = imageUri?.let { readImage(it) }
                app.clientApi.sendChatMessage(k.server, k.token, token, content, image)
            },
            { res ->
                sendingChat = false
                // 发送期间若已切到别的会话，不要把旧消息追加到新会话里。
                if (token == chatToken) {
                    val current = chat
                    val message = res.message
                    if (current != null && current.token == token) {
                        val appended = message != null && current.messages.none { it.id == message.id }
                        val messages = if (appended) current.messages + message!! else current.messages
                        val newCount = res.messageCount.takeIf { it > 0 } ?: messages.size
                        chat = current.copy(
                            messages = messages,
                            messageCount = newCount,
                            maxMessages = res.maxMessages.takeIf { it > 0 } ?: current.maxMessages,
                            isClosed = if (res.messageCount > 0) res.isClosed else current.isClosed,
                            canSend = if (res.messageCount > 0) res.canSend else current.canSend,
                        )
                        if (appended) {
                            // 只增量更新会话列表摘要，不再重取整份会话与列表。
                            chats = chats.map { item ->
                                if (item.token != token) item
                                else item.copy(
                                    messageCount = newCount,
                                    maxMessages = res.maxMessages.takeIf { it > 0 } ?: item.maxMessages,
                                    isClosed = if (res.messageCount > 0) res.isClosed else item.isClosed,
                                )
                            }
                        }
                    }
                }
            },
            { msg -> sendingChat = false; toast(msg) },
        )
    }

    fun toggleChatBlock() {
        val key = app.profiles.active() ?: return
        val token = chatToken
        if (token.isEmpty()) return
        apiCall(
            key,
            { k -> app.clientApi.toggleChatBlock(k.server, k.token, token) },
            { blocked ->
                if (token == chatToken) {
                    chat = chat?.copy(isBlocked = blocked)
                    chats = chats.map { if (it.token == token) it.copy(isBlocked = blocked) else it }
                    // 拉黑后服务端会隐藏对方消息内容，需要一次详情刷新以应用脱敏结果。
                    loadChat(token, showLoading = false)
                }
                toast(if (blocked) "已拉黑该会话" else "已取消拉黑")
            },
        )
    }

    fun deleteChat() {
        val key = app.profiles.active() ?: return
        val token = chatToken
        if (token.isEmpty()) return
        apiCall(
            key,
            { k -> app.clientApi.deleteChat(k.server, k.token, token) },
            {
                toast("会话已删除")
                if (screen is Screen.ChatDetail && chatToken == token) goBack()
                chats = chats.filterNot { it.token == token }
                chatsTotal = (chatsTotal - 1).coerceAtLeast(0)
            },
        )
    }

    // ── 投票 ────────────────────────────────────────────────────────

    fun applyVoteFilter(status: String) {
        if (voteFilter == status) return
        voteFilter = status
        loadVotes(true)
    }

    fun loadVotes(reset: Boolean = true, silent: Boolean = false) {
        val key = app.profiles.active() ?: return
        if (!reset && !votesHasMore) return
        if (!reset && votesJob?.isActive == true) return
        votesLoading = true
        if (reset) votesError = ""
        val requestId = ++votesRequestSeq
        val filter = voteFilter
        val cursor = if (reset) "" else votesCursor
        votesJob?.cancel()
        votesJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    app.clientApi.listVotes(key.server, key.token, filter, cursor, 30)
                }
                if (!isCurrent(key) || requestId != votesRequestSeq) return@launch
                votes = if (reset) page.items else votes + page.items
                votesCursor = page.nextCursor
                votesHasMore = page.hasMore
                votesLoading = false
                votesLoaded = true
                votesLoadedAt = System.currentTimeMillis()
                votesError = ""
                val token = pendingVoteToken
                if (token != null) {
                    pendingVoteToken = null
                    val found = votes.firstOrNull { it.linkToken == token }
                    if (found != null) {
                        openVote(found.id)
                    } else if (page.hasMore && page.nextCursor.isNotBlank()) {
                        // link_token 可能不在第一页：沿 next_cursor 继续向后搜索，找到即打开。
                        val nextCursor = page.nextCursor
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    findVoteAcrossPages(token, startCursor = nextCursor) { cursor ->
                                        app.clientApi.listVotes(key.server, key.token, "", cursor, 30)
                                    }
                                }
                            }
                            if (!isCurrent(key)) return@launch
                            result.onSuccess { matched ->
                                if (matched != null) openVote(matched.id)
                                else openVisitorVote(key.server, token)
                            }.onFailure { e ->
                                if (e is KeyInvalidException) handleKeyInvalid(key)
                                else toast("查找投票失败：${e.message ?: "网络错误"}")
                            }
                        }
                    } else {
                        // 不属于当前登录箱主：按公开投票访客模式打开（可能是同站其他箱主的投票）。
                        openVisitorVote(key.server, token)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyInvalidException) {
                if (isCurrent(key)) handleKeyInvalid(key)
            } catch (e: Exception) {
                if (!isCurrent(key) || requestId != votesRequestSeq) return@launch
                votesLoading = false
                votesError = e.message ?: "加载投票失败"
                if (!silent) toast(votesError)
            }
        }
    }

    fun openVote(id: Long) {
        voteId = id
        vote = null
        voteError = ""
        voteResultsText = ""
        voteResultsJson = null
        voteResultsLoading = false
        voteRepliesLoading = false
        voteReplyQuery = ""
        navigate(Screen.VoteDetail(id))
        loadVote(id)
    }

    fun loadVote(id: Long = voteId, showLoading: Boolean = true) {
        val key = app.profiles.active() ?: return
        if (showLoading) {
            voteLoading = true
            voteError = ""
        }
        apiCall(
            key,
            { k -> app.clientApi.getVote(k.server, k.token, id) },
            { d ->
                if (id == voteId) {
                    vote = d
                    voteLoading = false
                    voteError = ""
                }
            },
            { msg ->
                if (id == voteId) {
                    voteLoading = false
                    voteError = msg
                    if (showLoading) toast(msg)
                }
            },
        )
    }

    fun loadVoteResults() = loadVoteResultsPage(query = "", offset = 0, append = false)

    fun searchVoteReplies(query: String) {
        val q = query.trim()
        voteReplyQuery = q
        loadVoteResultsPage(q, offset = 0, append = false)
    }

    fun loadMoreVoteReplies() {
        val obj = voteResultsJson ?: return
        if (!obj.optBoolean("text_reply_paged", false) || !obj.optBoolean("text_reply_has_more", false)) return
        val next = obj.optInt("text_reply_next_offset", -1)
        val offset = if (next >= 0) next else (obj.optJSONArray("text_reply_items")?.length() ?: 0)
        loadVoteResultsPage(voteReplyQuery, offset, append = true)
    }

    private fun mergeVoteReplyPages(base: JSONObject?, next: JSONObject): JSONObject {
        if (base == null || !base.optBoolean("text_reply_paged", false)) return next
        val merged = JSONObject(base.toString())
        val items = JSONArray()
        base.optJSONArray("text_reply_items")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items.put(it) }
        }
        next.optJSONArray("text_reply_items")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items.put(it) }
        }
        merged.put("text_reply_items", items)
        merged.put("text_reply_total", next.optLong("text_reply_total", base.optLong("text_reply_total", 0)))
        merged.put("text_reply_has_more", next.optBoolean("text_reply_has_more", false))
        if (next.has("text_reply_next_offset")) {
            merged.put("text_reply_next_offset", next.optInt("text_reply_next_offset"))
        } else {
            merged.remove("text_reply_next_offset")
        }
        merged.put("text_reply_paged", true)
        return merged
    }

    private fun loadVoteResultsPage(query: String, offset: Int, append: Boolean) {
        val key = app.profiles.active() ?: return
        val id = voteId
        if (id <= 0 || voteResultsLoading || voteRepliesLoading) return
        if (append) {
            val current = voteResultsJson ?: return
            if (!current.optBoolean("text_reply_paged", false)) return
            voteRepliesLoading = true
        } else {
            voteResultsLoading = true
        }
        apiCall(
            key,
            { k ->
                app.clientApi.voteResults(
                    k.server, k.token, id,
                    textLimit = 20, textOffset = offset, textQuery = query.ifBlank { null },
                )
            },
            { obj ->
                if (id == voteId) {
                    val merged = if (append) mergeVoteReplyPages(voteResultsJson, obj) else obj
                    voteResultsText = VoteResultsFormatter.format(merged)
                    voteResultsJson = merged
                    voteResultsLoading = false
                    voteRepliesLoading = false
                }
            },
            { msg ->
                if (id == voteId) {
                    voteResultsLoading = false
                    voteRepliesLoading = false
                }
                toast(msg)
            },
        )
    }

    fun exportVoteCsv() {
        val key = app.profiles.active() ?: return
        val id = voteId
        if (id <= 0) return
        apiCall(
            key,
            { k ->
                ExportFiles.saveStream(context, "vote_${id}.csv", "text/csv") { out ->
                    app.clientApi.exportVoteCsvTo(k.server, k.token, id, out)
                }
            },
            { saved -> toast(if (saved != null) "已导出：$saved" else "保存 CSV 失败") },
        )
    }

    private fun upsertVoteSummary(summary: VoteSummary) {
        val matchesFilter = voteFilter.isBlank() ||
            summary.status == voteFilter || summary.effectiveStatus == voteFilter
        if (!matchesFilter) {
            votes = votes.filterNot { it.id == summary.id }
            return
        }
        val index = votes.indexOfFirst { it.id == summary.id }
        votes = if (index >= 0) {
            votes.map { if (it.id == summary.id) summary else it }
        } else {
            listOf(summary) + votes
        }
    }

    private fun showSavedVoteDetail(detail: VoteDetail) {
        voteId = detail.vote.id
        vote = detail
        voteLoading = false
        voteError = ""
        voteResultsText = ""
        voteResultsJson = null
        voteResultsLoading = false
        voteRepliesLoading = false
        voteReplyQuery = ""
    }

    fun publishVote() {
        val key = app.profiles.active() ?: return
        val id = voteId
        apiCall(
            key,
            { k -> app.clientApi.publishVote(k.server, k.token, id) },
            { d ->
                if (id == voteId) vote = d
                upsertVoteSummary(d.vote)
                toast("投票已发布")
            },
        )
    }

    fun closeVote() {
        val key = app.profiles.active() ?: return
        val id = voteId
        apiCall(
            key,
            { k -> app.clientApi.closeVote(k.server, k.token, id) },
            { d ->
                if (id == voteId) vote = d
                upsertVoteSummary(d.vote)
                toast("投票已结束")
            },
        )
    }

    fun deleteVote() {
        val key = app.profiles.active() ?: return
        val id = voteId
        apiCall(
            key,
            { k -> app.clientApi.deleteVote(k.server, k.token, id) },
            {
                toast("投票已删除")
                if (screen is Screen.VoteDetail && voteId == id) goBack()
                votes = votes.filterNot { it.id == id }
                if (voteId == id) vote = null
            },
        )
    }

    fun openVoteEditor(id: Long) {
        editorVoteId = id
        navigate(Screen.VoteEdit(id))
        if (id > 0) loadVote(id)
    }

    /**
     * 保存投票（新建或编辑）。payload 已按服务端字段组装；publish=true 时保存后立即发布。
     */
    fun saveVote(id: Long, payload: JSONObject, publish: Boolean) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        val body = JSONObject(payload.toString())
        if (!body.has("action")) body.put("action", if (publish) "publish" else "draft")
        sendVote(key, id, body, publish, false)
    }

    private fun sendVote(key: KeyFile, id: Long, body: JSONObject, publish: Boolean, force: Boolean) {
        apiCallEdit(
            key,
            { k ->
                val out = if (id > 0) app.clientApi.updateVote(k.server, k.token, id, body, force)
                else app.clientApi.createVote(k.server, k.token, body)
                if (publish && out.vote.status == "draft") {
                    app.clientApi.publishVote(k.server, k.token, out.vote.id)
                } else out
            },
            onOk = { out ->
                busy = false
                toast(if (publish) "投票已发布" else "投票已保存")
                upsertVoteSummary(out.vote)
                if (screen is Screen.VoteEdit) {
                    goBack()
                    if (screen is Screen.VoteDetail && voteId == out.vote.id) {
                        showSavedVoteDetail(out)
                    } else if (screen is Screen.Main) {
                        showSavedVoteDetail(out)
                        navigate(Screen.VoteDetail(out.vote.id))
                    } else {
                        showSavedVoteDetail(out)
                    }
                }
            },
            onErr = { msg -> busy = false; toast(msg) },
            onConflict = {
                askEditConflict(
                    title = "投票已被其他设备更新",
                    onOverwrite = { sendVote(key, id, body, publish, true) },
                    onLoadLatest = {
                        busy = false
                        if (id > 0) loadVote(id, showLoading = false)
                        toast("已加载其他设备的最新投票内容")
                    },
                    onCancel = { busy = false },
                )
            },
        )
    }

    // ── 探索（公开接口，不需要设备密钥） ──────────────────────────

    /**
     * 探索接口生产端按完整标签精确匹配。用户输入大小写或部分标签时，优先映射到
     * 已加载过的标准标签（热门标签/已展示箱主标签）；仍无结果时 loadExplore 会再用
     * 缓存箱主做名称/域名/标签的本地模糊兜底，避免“输入了却完全没结果”。
     */
    private fun canonicalExploreTag(raw: String): String? {
        val q = raw.trim()
        if (q.isEmpty()) return null
        exploreKnownTags.firstOrNull { it == q }?.let { return it }
        exploreKnownTags.firstOrNull { it.equals(q, ignoreCase = true) }?.let { return it }
        return exploreKnownTags.firstOrNull { it.contains(q, ignoreCase = true) || q.contains(it, ignoreCase = true) }
    }

    fun searchExplore(query: String) {
        exploreQuery = canonicalExploreTag(query) ?: query.trim()
        explorePage = 1
        loadExplore()
    }

    fun applyExploreSort(sort: String) {
        exploreSort = if (sort == "oldest") "oldest" else "latest"
        explorePage = 1
        loadExplore()
    }

    fun exploreToPage(page: Int) {
        if (page < 1) return
        explorePage = page
        loadExplore()
    }

    fun exploreSearchTag(tag: String) {
        exploreQuery = tag
        explorePage = 1
        exploreSort = "latest"
        loadExplore()
    }

    fun loadExplore() {
        val key = app.profiles.active() ?: return
        exploreLoading = true
        exploreError = ""
        val server = key.server
        val query = exploreQuery
        val sort = exploreSort
        val page = explorePage
        val now = System.currentTimeMillis()
        // 热门标签/推荐箱主/热门投票/公开投票是全局聚合块，与搜索词、排序、页码无关：
        // 首次或缓存过期时取全量，之后 10 分钟内翻页/改排序/搜索只发 include=users。
        val needAggregates = exploreAggregates == null ||
            exploreAggregatesServer != server ||
            now - exploreAggregatesAt > 10 * 60 * 1000L
        val include = if (needAggregates) null else "users"
        val requestId = ++exploreRequestSeq
        // 筛选条件变化时取消旧请求，避免旧结果覆盖新筛选，也避免加载中被丢弃。
        exploreJob?.cancel()
        exploreJob = scope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    app.clientApi.explore(server, query, sort, page, include)
                }
                if (!isCurrent(key) || requestId != exploreRequestSeq) return@launch
                var viewData = if (needAggregates) {
                    exploreAggregates = data.copy(users = emptyList())
                    exploreAggregatesAt = System.currentTimeMillis()
                    exploreAggregatesServer = server
                    data
                } else {
                    val agg = exploreAggregates
                    data.copy(
                        hotTags = agg?.hotTags.orEmpty(),
                        recommendUsers = agg?.recommendUsers.orEmpty(),
                        hotVotes = agg?.hotVotes.orEmpty(),
                        allVotes = agg?.allVotes.orEmpty(),
                    )
                }
                // 记住见过的完整标签与箱主，供后续部分标签/大小写/名称搜索兜底。
                val known = LinkedHashSet<String>()
                known.addAll(exploreKnownTags)
                known.addAll(viewData.hotTags)
                viewData.users.forEach { known.addAll(it.tagList) }
                viewData.recommendUsers.forEach { known.addAll(it.tagList) }
                exploreKnownTags = known.toList()
                val seenUsers = LinkedHashMap<Long, ExploreUser>()
                exploreAllUsers.forEach { seenUsers[it.id] = it }
                data.users.forEach { seenUsers[it.id] = it }
                exploreAllUsers = seenUsers.values.toList()

                if (query.isNotBlank() && page == 1 && viewData.users.isEmpty() && exploreAllUsers.isNotEmpty()) {
                    val q = query.trim()
                    val localMatches = exploreAllUsers.filter { u ->
                        u.name.contains(q, ignoreCase = true) ||
                            u.domain.contains(q, ignoreCase = true) ||
                            u.tagList.any { it.contains(q, ignoreCase = true) } ||
                            u.intro.contains(q, ignoreCase = true)
                    }
                    if (localMatches.isNotEmpty()) {
                        val totalMatches = localMatches.size.toLong()
                        val pageSize = viewData.pageSize.coerceAtLeast(1)
                        viewData = viewData.copy(
                            users = localMatches,
                            total = totalMatches,
                            totalPages = ((totalMatches + pageSize - 1) / pageSize).toInt().coerceAtLeast(1),
                            page = 1,
                            hasPrev = false,
                            hasNext = false,
                        )
                    }
                }
                explore = viewData
                explorePage = viewData.page
                exploreSort = viewData.sort.ifBlank { sort }
                exploreQuery = viewData.keyword
                exploreLoaded = true
                exploreLoadedAt = System.currentTimeMillis()
                exploreLoading = false
                exploreError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent(key) || requestId != exploreRequestSeq) return@launch
                exploreLoading = false
                exploreError = e.message ?: "加载探索页失败"
                toast(exploreError)
            }
        }
    }

    fun exploreRandom() {
        val key = app.profiles.active() ?: return
        if (exploreRandomLoading) return
        exploreRandomLoading = true
        scope.launch {
            try {
                val users = withContext(Dispatchers.IO) { app.clientApi.exploreRandom(key.server) }
                if (!isCurrent(key)) return@launch
                explore = explore?.copy(recommendUsers = users)
                exploreAggregates = exploreAggregates?.copy(recommendUsers = users)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent(key)) return@launch
                toast(e.message ?: "获取推荐失败")
            } finally {
                if (isCurrent(key)) exploreRandomLoading = false
            }
        }
    }

    // ── 数据洞察 ────────────────────────────────────────────────────

    fun openInsights() {
        navigate(Screen.Insights)
        loadInsights()
    }

    fun loadInsights(showLoading: Boolean = true) {
        val key = app.profiles.active() ?: return
        val requestId = ++insightsRequestSeq
        if (showLoading) {
            insightsLoading = true
            insightsError = ""
        }
        apiCall(
            key,
            { k -> app.clientApi.insights(k.server, k.token) },
            { data ->
                if (requestId != insightsRequestSeq) return@apiCall
                insights = data
                insightsLoaded = true
                insightsLoading = false
                insightsError = ""
            },
            { msg ->
                if (requestId != insightsRequestSeq) return@apiCall
                insightsLoading = false
                insightsError = msg
                if (showLoading) toast(msg)
            },
        )
    }

    // ── 站点资料与安全设置 ──────────────────────────────────────────

    fun loadSettings(showLoading: Boolean = true) {
        val key = app.profiles.active() ?: return
        val requestId = ++settingsRequestSeq
        if (showLoading) {
            settingsLoading = true
            settingsError = ""
        }
        apiCall(
            key,
            { k -> app.clientApi.getSettings(k.server, k.token) },
            { data ->
                if (requestId != settingsRequestSeq) return@apiCall
                settings = data
                settingsLoaded = true
                settingsLoadedAt = System.currentTimeMillis()
                settingsLoading = false
                settingsError = ""
            },
            { msg ->
                if (requestId != settingsRequestSeq) return@apiCall
                settingsLoading = false
                settingsError = msg
                if (showLoading) toast(msg)
            },
        )
    }

    /**
     * 设置保存统一入口：POST 成功后只用返回值/提交值就地 patch 本地 settings，
     * 不再重拉整份 settings（避免双倍请求，也避免覆盖其他字段未保存的输入）。
     */
    private fun settingsAction(
        okMessage: String,
        block: suspend (KeyFile, Boolean) -> ((ClientSettings) -> ClientSettings)?,
    ) {
        val key = app.profiles.active() ?: return
        if (busy) return
        fun send(force: Boolean) {
            busy = true
            apiCallEdit(
                key,
                { k -> block(k, force) },
                onOk = { patch ->
                    busy = false
                    toast(okMessage)
                    val current = settings
                    if (patch != null && current != null) settings = patch(current)
                },
                onErr = { msg -> busy = false; toast(msg) },
                onConflict = {
                    askEditConflict(
                        title = "设置已被其他设备更新",
                        onOverwrite = { send(true) },
                        onLoadLatest = {
                            busy = false
                            loadSettings(showLoading = false)
                            toast("已加载其他设备的最新设置")
                        },
                        onCancel = { busy = false },
                    )
                },
            )
        }
        send(false)
    }

    fun saveProfileDetails(
        name: String,
        intro: String,
        language: String,
        notifyEmail: Boolean,
        telegramChatId: String,
        theme: String,
    ) {
        val previousTheme = settings?.profile?.theme.orEmpty()
        settingsAction("资料已保存") { k, force ->
            val payload = JSONObject().apply {
                put("name", name.trim())
                put("intro", intro.trim())
                put("language", language)
                put("notify_email", notifyEmail)
                put("telegram_chat_id", telegramChatId.trim())
            }
            app.clientApi.updateProfile(k.server, k.token, payload, force)
            var savedTheme = previousTheme
            if (theme != previousTheme) {
                val o = app.clientApi.updateTheme(k.server, k.token, theme, force)
                savedTheme = if (o.has("theme")) o.optText("theme") else theme
            }
            val finalTheme = savedTheme;
            { s: ClientSettings ->
                s.copy(
                    user = s.user.copy(
                        name = name.trim(),
                        language = language,
                        notifyEmail = notifyEmail,
                        telegramChatId = telegramChatId.trim(),
                    ),
                    profile = s.profile.copy(intro = intro.trim(), theme = finalTheme),
                )
            }
        }
    }

    fun saveChatSettings(maxMessages: Int, dailyLimit: Int) {
        settingsAction("私聊设置已保存") { k, force ->
            val o = app.clientApi.updateChatSettings(k.server, k.token, maxMessages, dailyLimit, force)
            val savedMax = if (o.has("chat_max_messages")) o.optInt("chat_max_messages", maxMessages) else maxMessages
            val savedDaily = if (o.has("chat_daily_limit")) o.optInt("chat_daily_limit", dailyLimit) else dailyLimit;
            { s: ClientSettings ->
                s.copy(user = s.user.copy(chatMaxMessages = savedMax, dailyMessageLimit = savedDaily))
            }
        }
    }

    fun saveFeature(payload: JSONObject) {
        val featureKey = payload.optString("feature")
        val enabled = payload.optBoolean("enabled")
        val quota = payload.optLong("quota_limit", 0)
        settingsAction("功能设置已保存") { k, force ->
            app.clientApi.updateFeature(k.server, k.token, payload, force);
            { s: ClientSettings ->
                val f = s.features[featureKey]
                if (f == null) s else {
                    val toggled = f.enabled != enabled
                    s.copy(
                        features = s.features + (featureKey to f.copy(
                            enabled = enabled,
                            quotaLimit = quota,
                            open = if (!enabled) false else if (toggled) true else f.open,
                            reason = if (toggled && enabled) "" else f.reason,
                        )),
                    )
                }
            }
        }
    }

    fun resetFeatureQuota(feature: String) {
        settingsAction("收集计数已清零") { k, _ ->
            app.clientApi.resetFeatureQuota(k.server, k.token, feature);
            { s: ClientSettings ->
                val f = s.features[feature]
                if (f == null) s else s.copy(features = s.features + (feature to f.copy(quotaCount = 0)))
            }
        }
    }

    fun savePagePassword(password: String) {
        settingsAction("页面访问密码已更新") { k, force ->
            val o = app.clientApi.updatePagePassword(k.server, k.token, password, force)
            val has = if (o.has("has_page_password")) o.optBoolean("has_page_password") else password.isNotBlank();
            { s: ClientSettings -> s.copy(security = s.security.copy(hasPagePassword = has)) }
        }
    }

    fun saveAskPassword(password: String) {
        settingsAction("提问密码已更新") { k, force ->
            val o = app.clientApi.updateAskPassword(k.server, k.token, password, force)
            val has = if (o.has("has_ask_password")) o.optBoolean("has_ask_password") else password.isNotBlank();
            { s: ClientSettings -> s.copy(security = s.security.copy(hasAskPassword = has)) }
        }
    }

    fun saveHarassment(registerOnly: Boolean) {
        settingsAction("防骚扰设置已保存") { k, force ->
            val o = app.clientApi.updateHarassment(k.server, k.token, registerOnly, force)
            val saved = if (o.has("register_only")) o.optBoolean("register_only") else registerOnly;
            { s: ClientSettings -> s.copy(security = s.security.copy(harassmentRegisterOnly = saved)) }
        }
    }

    fun saveBlockWords(words: String) {
        settingsAction("屏蔽词已保存") { k, force ->
            val o = app.clientApi.updateBlockWords(k.server, k.token, words, force)
            val saved = if (o.has("block_words")) o.optText("block_words") else words;
            { s: ClientSettings -> s.copy(security = s.security.copy(blockWords = saved)) }
        }
    }

    fun saveStrictness(strictness: String) {
        settingsAction("审核严格度已保存") { k, force ->
            val o = app.clientApi.updateModerationStrictness(k.server, k.token, strictness, force)
            val saved = o.optText("strictness").ifBlank { strictness };
            { s: ClientSettings ->
                s.copy(security = s.security.copy(moderationStrictness = saved, effectiveStrictness = saved))
            }
        }
    }

    fun saveTags(tags: String, showInHome: Boolean) {
        settingsAction("标签已保存") { k, force ->
            val o = app.clientApi.updateTags(k.server, k.token, tags, showInHome, force)
            val savedTags = if (o.has("tags")) o.optText("tags") else tags
            val savedShow = if (o.has("show_in_home")) o.optBoolean("show_in_home") else showInHome;
            { s: ClientSettings ->
                s.copy(user = s.user.copy(tags = savedTags, showInHome = savedShow))
            }
        }
    }

    fun changePassword(oldPassword: String, newPassword: String, code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.changePassword(k.server, k.token, oldPassword, newPassword, code) },
            {
                busy = false
                toast("密码已修改，请重新登录")
                handleKeyInvalid(key)
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun loadClientKeys() {
        val key = app.profiles.active() ?: return
        if (keysLoading) return
        keysLoading = true
        apiCall(
            key,
            { k -> app.clientApi.listClientKeys(k.server, k.token) },
            { page ->
                clientKeys = page.items
                keysLoading = false
                settings = settings?.copy(clientKeyPolicy = page.policy)
            },
            { msg -> keysLoading = false; toast(msg) },
        )
    }

    fun createClientKey(device: String, password: String, code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.createClientKey(k.server, k.token, device.ifBlank { ClientInfo.defaultDeviceName() }, password, code) },
            { newKey ->
                busy = false
                val saved = saveKeyFile(newKey)
                toast(if (saved != null) "新密钥已保存：$saved" else "保存密钥文件失败")
                loadClientKeys()
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    private fun saveKeyFile(key: ClientKeyFile): String? {
        val raw = (key.toJson().toString(2) + "\n").toByteArray(Charsets.UTF_8)
        val base = key.device.ifBlank { "tamabox-client" }.replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fff._-]"), "_")
        return ExportFiles.save(context, "$base.tbkey", "application/json", raw)
    }

    fun revokeClientKey(id: Long) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.revokeClientKey(k.server, k.token, id) },
            {
                busy = false
                toast("设备密钥已撤销")
                loadClientKeys()
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun revokeAllClientKeys(password: String, code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.revokeAllClientKeys(k.server, k.token, password, code) },
            {
                busy = false
                toast("已撤销全部其他设备密钥")
                loadClientKeys()
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun setupTotp(password: String, code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.totpSetup(k.server, k.token, password, code) },
            { (secret, uri) ->
                busy = false
                totpSecret = secret
                totpUri = uri
                toast("已生成两步验证密钥，请扫码或手动输入后确认开启")
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun enableTotp(code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.totpEnable(k.server, k.token, code) },
            { codes ->
                busy = false
                recoveryCodes = codes
                totpSecret = ""
                totpUri = ""
                toast("两步验证已开启，请妥善保存恢复码")
                settings = settings?.let { s ->
                    s.copy(security = s.security.copy(totpEnabled = true, totpPending = false))
                }
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun disableTotp(code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.totpDisable(k.server, k.token, code) },
            {
                busy = false
                recoveryCodes = emptyList()
                toast("两步验证已关闭")
                settings = settings?.let { s ->
                    s.copy(security = s.security.copy(totpEnabled = false, totpPending = false))
                }
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun regenerateRecoveryCodes(code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.totpRegenerateRecoveryCodes(k.server, k.token, code) },
            { codes -> busy = false; recoveryCodes = codes; toast("恢复码已重新生成") },
            { msg -> busy = false; toast(msg) },
        )
    }

    fun deactivateAccount(password: String, code: String) {
        val key = app.profiles.active() ?: return
        if (busy) return
        busy = true
        apiCall(
            key,
            { k -> app.clientApi.deactivate(k.server, k.token, password, code) },
            {
                busy = false
                toast("账号已注销")
                handleKeyInvalid(key)
            },
            { msg -> busy = false; toast(msg) },
        )
    }

    // ── 密钥导入 / 扫码授权 / 站点管理 ──────────────────────────────

    fun setPickKeyFileLauncher(block: () -> Unit) {
        pickKeyFileLauncher = block
    }

    fun pickKeyFile() {
        pickKeyFileLauncher?.invoke()
    }

    fun importKeyText(text: String) {
        scope.launch {
            val key = try {
                KeyFiles.parse(text)
            } catch (e: Exception) {
                statusMessage = e.message ?: "导入失败"
                toast(statusMessage)
                return@launch
            }
            val err = withContext(Dispatchers.IO) { app.profiles.addProfile(key) }
            if (err != null) {
                statusMessage = err
                toast(err)
                return@launch
            }
            refreshProfiles()
            statusMessage = ""
            toast("导入成功，正在登录…")
            NotificationService.refresh(context)
            openActiveSite()
        }
    }

    fun importKeyFromUri(uri: Uri) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                readTextFromUri(uri)
            }
            if (text == null) {
                toast("无法读取密钥文件")
                return@launch
            }
            importKeyText(text)
        }
    }

    /** 分享进来的文本文件：内容是合法 .tbkey 就导入，否则当作提问草稿。 */
    fun importOrShareFromUri(uri: Uri) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                readTextFromUri(uri)
            }
            if (text == null) {
                toast("无法读取分享的文件")
                return@launch
            }
            handleShareContent(text, null, null)
        }
    }

    fun openScan(serverRaw: String) {
        val server = try {
            KeyFiles.validateServerUrl(serverRaw)
        } catch (e: KeyFileException) {
            statusMessage = e.message ?: "站点地址无效"
            toast(statusMessage)
            return
        }
        statusMessage = ""
        screen = Screen.Scan(server)
        startScanFlow(server)
    }

    private fun startScanFlow(server: String) {
        scanJob?.cancel()
        scanJob = null
        scanState = ScanUiState(server = server)
        scanJob = scope.launch {
            val device = ClientInfo.defaultDeviceName()
            val startRes = runCatching {
                withContext(Dispatchers.IO) { app.api.startScan(server, device) }
            }
            val started = startRes.getOrElse { e ->
                scanState = ScanUiState(
                    server = server, loading = false, terminal = "error",
                    hint = e.message ?: "无法获取扫码授权信息",
                )
                return@launch
            }
            val expiresAt = System.currentTimeMillis() + started.expiresIn.coerceAtLeast(30) * 1000L
            scanState = ScanUiState(
                server = server, loading = false, qrPngBase64 = started.qrPngBase64,
                url = started.url, expiresAtMs = expiresAt, hint = "等待扫码授权…",
            )
            while (isActive) {
                if (System.currentTimeMillis() >= expiresAt) {
                    scanState = scanState?.copy(terminal = "expired", hint = "二维码已过期，请重新获取")
                    return@launch
                }
                delay(3_000)
                if (!isActive) return@launch
                // 应用在后台/熄屏时暂停扫码轮询（过期判断仍会继续），回到前台再恢复。
                if (!appInForeground) continue
                val polled = runCatching {
                    withContext(Dispatchers.IO) { app.api.pollScan(server, started.code) }
                }
                val result = polled.getOrNull()
                if (result == null) {
                    scanState = scanState?.copy(hint = polled.exceptionOrNull()?.message ?: "网络抖动，正在重试…")
                    continue
                }
                when (result.status) {
                    "pending" -> if (scanState?.hint != "等待扫码授权…") {
                        scanState = scanState?.copy(hint = "等待扫码授权…")
                    }
                    "approved" -> {
                        val key = result.key
                        if (key == null) {
                            scanState = scanState?.copy(terminal = "invalid", hint = "站点未返回客户端密钥，请重新获取二维码")
                            return@launch
                        }
                        scanState = scanState?.copy(terminal = "approved", hint = "授权成功，正在进入站点…")
                        saveScannedKey(key)
                        return@launch
                    }
                    "rejected" -> {
                        scanState = scanState?.copy(terminal = "rejected", hint = "已在浏览器上拒绝授权")
                        return@launch
                    }
                    "expired" -> {
                        scanState = scanState?.copy(terminal = "expired", hint = "二维码已过期，请重新获取")
                        return@launch
                    }
                    "consumed" -> {
                        scanState = scanState?.copy(terminal = "invalid", hint = "该二维码已被使用，请重新获取")
                        return@launch
                    }
                    "invalid" -> {
                        scanState = scanState?.copy(terminal = "invalid", hint = "授权请求已失效，请重新获取")
                        return@launch
                    }
                    else -> scanState = scanState?.copy(hint = "站点暂时不可用（${result.status}），正在重试…")
                }
            }
        }
    }

    private suspend fun saveScannedKey(key: KeyFile) {
        val err = withContext(Dispatchers.IO) { app.profiles.addProfile(key) }
        if (err != null) {
            scanState = scanState?.copy(terminal = "error", hint = "保存密钥失败：$err")
            return
        }
        refreshProfiles()
        statusMessage = ""
        NotificationService.refresh(context)
        scanState = null
        openActiveSite()
    }

    fun restartScan() {
        val server = scanState?.server ?: (screen as? Screen.Scan)?.server ?: return
        startScanFlow(server)
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        scanState = null
        if (app.profiles.active() != null) {
            backStack.clear()
            screen = Screen.Main
        } else {
            screen = Screen.Onboarding
        }
    }

    fun openProfiles() {
        statusMessage = ""
        navigate(Screen.Settings)
    }

    fun openSettings() {
        navigate(Screen.Settings)
    }

    fun addSite() {
        statusMessage = ""
        backStack.clear()
        screen = Screen.Onboarding
    }

    fun openOnboardingFromSettings() {
        statusMessage = ""
        backStack.clear()
        screen = Screen.Onboarding
    }

    fun activateSite(id: String) {
        val err = app.profiles.activate(id)
        if (err != null) {
            statusMessage = err
            toast(err)
            return
        }
        refreshProfiles()
        statusMessage = ""
        NotificationService.refresh(context)
        openActiveSite()
    }

    fun deleteSite(id: String) {
        val wasActive = id == app.profiles.activeId()
        val err = app.profiles.delete(id)
        if (err != null) {
            statusMessage = err
            toast(err)
            return
        }
        profileDomains.remove(id)
        // 删除站点后立即清理该站点的草稿、HTTP 缓存与图片缓存，避免共享设备上残留隐私内容。
        LocalPrivacy.clearProfile(context, id)
        Notifications.removeProfileNotifications(context, id)
        refreshProfiles()
        statusMessage = app.profiles.message()
        if (app.profiles.active() == null) {
            NotificationService.stop(context)
            resetWorkspace()
            backStack.clear()
            screen = Screen.Onboarding
        } else {
            NotificationService.refresh(context)
            if (wasActive) openActiveSite()
        }
    }

    // ── 分享提问 ────────────────────────────────────────────────────

    fun handleShareContent(text: String?, imageUri: Uri?, imageName: String?) {
        if (imageUri != null) {
            startShareAsk(text?.trim().orEmpty(), imageUri, imageName?.takeIf { it.isNotBlank() } ?: "shared-image.jpg")
            return
        }
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return
        if (raw.startsWith("{") && runCatching { KeyFiles.parse(raw) }.isSuccess) {
            importKeyText(raw)
            return
        }
        startShareAsk(raw, null, "")
    }

    private fun startShareAsk(text: String, imageUri: Uri?, imageName: String) {
        if (text.isBlank() && imageUri == null) return
        statusMessage = ""
        val list = app.profiles.profiles()
        if (list.isEmpty()) {
            val msg = "请先登录站点后再分享提问。"
            statusMessage = msg
            toast(msg)
            screen = Screen.Onboarding
            return
        }
        val only = list.singleOrNull()
        if (only != null) {
            openShareAsk(only.id, text, imageUri, imageName)
            return
        }
        shareTargetId = app.profiles.activeId().takeIf { id -> list.any { it.id == id } } ?: list.first().id
        screen = Screen.ShareAsk(text, imageUri, imageName)
    }

    fun selectShareTarget(id: String) {
        shareTargetId = id
    }

    fun confirmShareAsk() {
        val s = screen as? Screen.ShareAsk ?: return
        openShareAsk(shareTargetId, s.text, s.imageUri, s.imageName)
    }

    fun cancelShareAsk() {
        backStack.clear()
        screen = if (app.profiles.active() != null) Screen.Main else Screen.Onboarding
    }

    /**
     * 原生分享提问：切换到目标站点，把文字写入剪贴板（有图片则压缩后保存到下载目录），
     * 再用系统浏览器打开该站点的公开提问页。客户端内不再加载任何网页。
     */
    fun openShareAsk(profileId: String, text: String, imageUri: Uri?, imageName: String) {
        if (busy) return
        scope.launch {
            val key = app.profiles.profiles().firstOrNull { it.id == profileId }
            if (key == null) {
                toast("目标站点已不存在")
                cancelShareAsk()
                return@launch
            }
            if (profileId != app.profiles.activeId()) {
                val err = app.profiles.activate(profileId)
                if (err != null) {
                    toast(err)
                    return@launch
                }
                refreshProfiles()
                NotificationService.refresh(context)
            }
            if (text.isNotBlank()) copyToClipboard("TamaBox 提问内容", text)
            var imageSaved: String? = null
            if (imageUri != null) {
                busy = true
                val bytes = withContext(Dispatchers.IO) { compressImage(imageUri) }
                busy = false
                if (bytes != null) {
                    val shareBase = imageName.substringBeforeLast('.', imageName).ifBlank { "tamabox-share" }
                    imageSaved = withContext(Dispatchers.IO) {
                        ExportFiles.save(context, "$shareBase.webp", "image/webp", bytes)
                    }
                }
                if (imageSaved == null) {
                    if (text.isBlank()) {
                        toast("无法读取分享的图片")
                        cancelShareAsk()
                        return@launch
                    }
                    toast("无法读取分享的图片，已改为只复制文字")
                }
            }
            val target = key.target.trim().ifBlank { "/" }
            val url = key.server.trimEnd('/') + if (target.startsWith("/")) target else "/$target"
            statusMessage = buildString {
                if (text.isNotBlank()) append("提问文字已复制到剪贴板")
                if (imageSaved != null) {
                    if (isNotEmpty()) append("；")
                    append("图片已保存到 $imageSaved")
                }
                append("。请在浏览器打开的提问页粘贴并提交。")
            }
            toast(statusMessage)
            openExternal(Uri.parse(url))
            backStack.clear()
            screen = Screen.Main
            openActiveSite()
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        }
    }

    /** 把分享图片压缩为 ≤1600px 的 WebP 字节（保留 EXIF 旋转方向）。 */
    @Suppress("DEPRECATION")
    private fun compressImage(uri: Uri): ByteArray? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxSide / sample > 1600) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                when (ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated != bmp) bmp.recycle()
            bmp = rotated
        }
        val out = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        bmp.compress(format, 80, out)
        bmp.recycle()
        out.toByteArray()
    }.getOrNull()

    // ── 外部链接直达与扫码 ──────────────────────────────────────────

    fun handleLinkUri(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "tamabox") {
            val target = if (uri.host.equals("open", ignoreCase = true)) uri.getQueryParameter("url") else null
            if (target.isNullOrBlank()) {
                toast("无法识别的客户端链接")
                return
            }
            openExternalLink(target)
            return
        }
        openExternalLink(uri.toString())
    }

    /**
     * 打开外部提问箱链接：只接受 http/https；匹配本机已登录站点（同源）就切站点并
     * 在原生页面直达题目/投票/首页，绝不加载 WebView。未登录站点提示先行登录。
     *
     * /_/{domain}/{id} 必须匹配同源且箱主 domain 一致的 profile，不能落到同源第一个站点，
     * 否则同一台服务器上的多个箱主会打开到别人的同号问题。domain 优先读服务端 profile 的 user.domain，
     * 其次才看手工密钥文件里可能携带的 target；未知 domain 时按需查询同源候选站点后再决定。
     */
    fun openExternalLink(raw: String) {
        val safe = KeyFiles.allowedExternalUrl(raw)
        if (safe == null) {
            toast("不支持的链接")
            return
        }
        if (!safe.startsWith("http://", ignoreCase = true) && !safe.startsWith("https://", ignoreCase = true)) {
            openExternal(Uri.parse(safe))
            return
        }
        val target = runCatching { Uri.parse(safe) }.getOrNull()
        if (target == null || target.host.isNullOrEmpty()) {
            toast("链接格式不正确")
            return
        }
        val link = parseBoxLink(safe)
        // 访客模式目标（另一箱主 / 未在本机登录的箱主）：无需设备密钥即可原生查看/提问/投票。
        val visitorTarget = visitorLinkFor(safe)
        val list = app.profiles.profiles()
        val sameOrigin = list.filter { sameServerOrigin(it.server, safe) }
        if (sameOrigin.isEmpty()) {
            openVisitorOrBrowser(safe, visitorTarget)
            return
        }
        if (link.domain.isBlank()) {
            // /vote/{token} 等没有 domain 的链接维持旧行为：同源第一个站点。
            if (link.voteToken.isNotBlank()) openMatchedProfileLink(sameOrigin.first(), link)
            else openVisitorOrBrowser(safe, visitorTarget)
            return
        }
        val knownMatch = selectProfileForLink(list, safe) { profileDomains[it.id] ?: boxDomainOfProfile(it) }
        if (knownMatch != null) {
            openMatchedProfileLink(knownMatch, link)
            return
        }
        if (sameOrigin.none { profileDomains[it.id].isNullOrBlank() }) {
            // 所有同源站点的 domain 都已知且都不匹配：绝不回退打开其他箱主。
            openVisitorOrBrowser(safe, visitorTarget)
            return
        }
        // 同源候选的 domain 尚未知：拉取 profile 确认后再路由；仍无法确认则按访客模式打开。
        scope.launch {
            withContext(Dispatchers.IO) {
                for (candidate in sameOrigin) {
                    if (!profileDomains[candidate.id].isNullOrBlank()) continue
                    runCatching { app.clientApi.profile(candidate.server, candidate.token) }
                        .onSuccess { p ->
                            val d = p.user.domain.trim()
                            if (d.isNotEmpty() && app.profiles.profiles().any { it.id == candidate.id }) {
                                profileDomains[candidate.id] = d
                            }
                        }
                }
            }
            val match = selectProfileForLink(list, safe) { profileDomains[it.id] ?: boxDomainOfProfile(it) }
            if (match == null) {
                openVisitorOrBrowser(safe, visitorTarget)
            } else {
                openMatchedProfileLink(match, link)
            }
        }
    }

    /**
     * 未匹配到本机箱主设备密钥的链接：进入原生访客模式。
     * 只有非提问箱/投票的外部链接或不可用于访客 API 的站点地址才交给外部浏览器（显式指定浏览器包名，避免被 App Links 再路由回本应用）。
     */
    private fun openVisitorOrBrowser(rawUrl: String, target: VisitorLinkTarget?) {
        if (target == null) {
            if (!openInExternalBrowser(context, rawUrl)) toast("无法打开外部浏览器")
            return
        }
        val server = runCatching { KeyFiles.validateServerUrl(target.server) }.getOrNull()
        if (server == null) {
            if (!openInExternalBrowser(context, rawUrl)) toast("无法打开外部浏览器")
            return
        }
        when {
            target.voteToken.isNotBlank() -> openVisitorVote(server, target.voteToken)
            target.questionId != null -> openVisitorQuestion(
                server, target.domain, target.questionId, target.questionToken,
            )
            target.domain.isNotBlank() -> openVisitorBox(server, target.domain)
            else -> if (!openInExternalBrowser(context, rawUrl)) toast("无法打开外部浏览器")
        }
    }

    // ── 访客模式入口（其他箱主 / 未登录箱主，不需要设备密钥） ──────────────

    fun openVisitorBox(server: String, domain: String) {
        // domain 在服务端区分大小写（实际用户存在 Lanius 这类大小写混合的 domain），
        // 访客请求必须保留原始大小写；大小写归一化只用于已登录站点的匹配。
        val cleanDomain = domain.trim().trimStart('@')
        if (cleanDomain.isBlank()) { toast("提问箱地址无效"); return }
        statusMessage = ""
        visitor.clearAskFlow()
        navigate(Screen.VisitorBox(server.trim().trimEnd('/'), cleanDomain))
    }

    fun openVisitorQuestion(server: String, domain: String, id: Long, token: String = "") {
        val cleanDomain = domain.trim().trimStart('@')
        if (cleanDomain.isBlank() || id <= 0) { toast("提问链接无效"); return }
        statusMessage = ""
        navigate(Screen.VisitorQuestion(server.trim().trimEnd('/'), cleanDomain, id, token.trim()))
    }

    fun openVisitorVote(server: String, token: String) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) { toast("投票链接无效"); return }
        statusMessage = ""
        navigate(Screen.VisitorVote(server.trim().trimEnd('/'), cleanToken))
    }

    /**
     * 探索页/投票入口：同站点且正好是本机已登录箱主的提问箱，仍走箱主模式；
     * 其他箱主一律原生访客模式（不再跳系统浏览器，避免 App Links 再路由回客户端）。
     */
    fun openBoxFromApp(server: String, domain: String) {
        val linkUrl = server.trim().trimEnd('/') + "/_/" + domain.trim().trimStart('@')
        val match = selectProfileForLink(app.profiles.profiles(), linkUrl) {
            profileDomains[it.id] ?: boxDomainOfProfile(it)
        }
        if (match != null) openMatchedProfileLink(match, BoxLinkTarget(domain = domain.trim().trimStart('@').lowercase()))
        else openVisitorBox(server, domain)
    }

    fun openVoteFromApp(server: String, linkTokenOrUrl: String) {
        val raw = linkTokenOrUrl.trim()
        if (raw.isBlank()) return
        val token = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            visitorLinkFor(raw)?.voteToken.orEmpty()
        } else {
            raw.trim('/').substringAfterLast('/')
        }
        if (token.isNotBlank()) openVisitorVote(server, token)
    }

    private fun openMatchedProfileLink(match: KeyFile, link: BoxLinkTarget) {
        if (match.id != app.profiles.activeId()) {
            val err = app.profiles.activate(match.id)
            if (err != null) {
                toast(err)
                return
            }
            refreshProfiles()
            NotificationService.refresh(context)
        }
        statusMessage = ""
        backStack.clear()
        openActiveSite(
            focusQuestionId = link.questionId,
            voteToken = link.voteToken.takeIf { it.isNotBlank() },
        )
    }

    private fun parseQuestionId(segments: List<String>): Long? = parseBoxLinkSegments(segments).questionId

    fun openExternal(uri: Uri) {
        val safe = KeyFiles.allowedExternalUrl(uri.toString()) ?: return
        runCatching {
            val intent = if (safe.startsWith("mailto:", ignoreCase = true)) {
                Intent(Intent.ACTION_SENDTO, Uri.parse(safe))
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(safe))
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { toast("无法打开外部应用") }
    }

    fun openQrScanner() {
        statusMessage = ""
        navigate(Screen.QrScanner)
    }

    fun closeQrScanner() {
        if (!goBack()) {
            backStack.clear()
            screen = if (app.profiles.active() != null) Screen.Main else Screen.Onboarding
        }
    }

    fun onQrScanned(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()
        if (lower.startsWith("tamabox://") || lower.startsWith("http://") || lower.startsWith("https://")) {
            closeQrScanner()
            handleLinkUri(Uri.parse(text))
            return
        }
        if (runCatching { KeyFiles.parse(text) }.isSuccess) {
            closeQrScanner()
            importKeyText(text)
            return
        }
        toast("未识别到提问箱链接")
        closeQrScanner()
    }

    // ── 应用锁与防截屏 ──────────────────────────────────────────────

    private fun checkBiometricAvailable(): Boolean = runCatching {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun setUnlockRequester(block: () -> Unit) {
        unlockRequester = block
    }

    fun setScreenSecurityUpdater(block: () -> Unit) {
        screenSecurityUpdater = block
    }

    fun lockNow() {
        if (appLockEnabled && biometricAvailable && !locked) {
            ImageViewer.close()
            locked = true
            unlockMessage = ""
        }
    }

    fun requestUnlock() {
        if (!locked) return
        if (!biometricAvailable) biometricAvailable = checkBiometricAvailable()
        if (!biometricAvailable) {
            locked = false
            unlockMessage = ""
            return
        }
        unlockMessage = ""
        val requester = unlockRequester
        if (requester == null) {
            unlockMessage = "当前无法调起系统验证，请点击解锁重试。"
            return
        }
        requester()
    }

    fun onUnlockSucceeded() {
        locked = false
        unlockMessage = ""
    }

    fun onUnlockError(message: String) {
        unlockMessage = message.ifBlank { "验证未通过，点击解锁重试。" }
    }

    fun updateAppLock(enabled: Boolean) {
        if (enabled && !biometricAvailable) {
            statusMessage = "设备未设置锁屏，无法启用应用锁。"
            return
        }
        Prefs.setAppLockEnabled(context, enabled)
        appLockEnabled = enabled
        if (!enabled) {
            locked = false
            unlockMessage = ""
        }
    }

    fun updateBlockScreenshots(enabled: Boolean) {
        Prefs.setBlockScreenshotsEnabled(context, enabled)
        blockScreenshots = enabled
        screenSecurityUpdater?.invoke()
    }

    // ── 设置与更新 ──────────────────────────────────────────────────

    fun updateBackgroundListener(enabled: Boolean) {
        Prefs.setBackgroundListenerEnabled(context, enabled)
        backgroundListener = enabled
        if (enabled) NotificationService.refresh(context) else NotificationService.stop(context)
    }

    fun updatePrivacyLockScreen(enabled: Boolean) {
        Prefs.setPrivacyLockScreenEnabled(context, enabled)
        privacyLockScreen = enabled
        if (backgroundListener) NotificationService.refresh(context)
    }

    fun refreshSystemStatus() {
        batteryOptimizationIgnored = runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        notificationsAllowed = Notifications.canPostNotifications(context)
        biometricAvailable = checkBiometricAvailable()
        if (locked && !biometricAvailable) {
            locked = false
            unlockMessage = ""
        }
    }

    fun setAppInForeground(active: Boolean) {
        appInForeground = active
    }

    fun requestIgnoreBatteryOptimization() {
        val pkg = context.packageName
        val launched = runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$pkg"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    fun openAppDetails() {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    operator fun get(s: Screen): Boolean = screen == s

    private val updateManager = UpdateManager(context.applicationContext, app.api, app.http)
    private var downloadedApk: File? = null
    /** 只有 downloadUpdate 收到校验通过的 DownloadedUpdate 后才为 true；安装入口强制检查。 */
    private var downloadedApkVerified = false
    private var silentUpdateJob: Job? = null

    private fun updateMessageFor(st: VersionStatus): String = when {
        st.unsupported ->
            "当前版本 ${st.current} 已不再受支持，请升级到 ${st.latest.ifEmpty { st.min }}。"
        st.updateAvailable -> "发现新版本 ${st.latest}（当前 ${st.current}）。"
        st.latest.isEmpty() -> "未获取到版本信息（站点未配置 Android 版本，GitHub 也不可达）。"
        else -> "当前已是最新版本（${st.current}）。"
    }

    private fun saveUpdateNotice(st: VersionStatus, server: String) {
        Prefs.setUpdateNoticeState(context, encodeUpdateNotice(st, server, System.currentTimeMillis()))
    }

    /**
     * 启动/回到前台时静默检查更新：24 小时内且版本与站点都没变才复用缓存；
     * 升级安装后旧缓存里的 current 与当前版本不一致会立即失效并重新检查。
     * 有更新时“我的”页显示角标，不打断用户。
     */
    fun maybeCheckUpdateSilently() {
        val server = app.profiles.active()?.server?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val cached = parseUpdateNotice(Prefs.updateNoticeState(context), ClientInfo.versionName(), server)
        if (cached != null && now >= cached.checkedAt && now - cached.checkedAt < 24L * 60 * 60 * 1000) {
            updateStatus = cached.status
            if (updateMessage.isBlank()) updateMessage = updateMessageFor(cached.status)
            return
        }
        if (silentUpdateJob?.isActive == true || busy || updateBusy) return
        val seq = ++updateCheckSeq
        silentUpdateJob = scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) { app.api.fetchVersionStatus(server) }
            }
            if (seq != updateCheckSeq) return@launch
            res.onSuccess { st ->
                updateStatus = st
                if (updateMessage.isBlank() || updateMessage.startsWith("正在检查更新")) {
                    updateMessage = updateMessageFor(st)
                }
                saveUpdateNotice(st, server)
            }
            // 静默检查失败不弹 Toast、不覆盖已有提示。
        }
    }

    fun checkUpdate() {
        if (busy || updateBusy) return
        val seq = ++updateCheckSeq
        silentUpdateJob?.cancel()
        scope.launch {
            busy = true
            updateMessage = "正在检查更新…"
            val server = app.profiles.active()?.server.orEmpty()
            val res = runCatching { withContext(Dispatchers.IO) { app.api.fetchVersionStatus(server) } }
            busy = false
            res.onSuccess { st ->
                if (seq != updateCheckSeq) return@onSuccess
                updateStatus = st
                updateSnapshot = null
                updateReady = false
                downloadedApk = null
                downloadedApkVerified = false
                updateMessage = updateMessageFor(st)
                saveUpdateNotice(st, server)
            }.onFailure { e ->
                updateMessage = "检查更新失败：${e.message ?: "网络错误"}"
            }
        }
    }

    fun downloadUpdate() {
        if (updateBusy) return
        val st = updateStatus ?: return
        if (!st.requiresUpdate || st.downloadUrl.isEmpty()) return
        if (!isTrustedChecksumUrl(st.checksumUrl)) {
            // 没有可信校验源时禁止自动下载/安装，只能引导用户去浏览器手动下载。
            updateReady = false
            downloadedApk = null
            downloadedApkVerified = false
            updateMessage = "该版本缺少可信的 SHA-256 校验信息，已禁用自动更新，请使用「浏览器手动下载」。"
            openUpdateDownloadPage()
            return
        }
        scope.launch {
            updateBusy = true
            updateReady = false
            downloadedApk = null
            downloadedApkVerified = false
            updateMessage = "正在准备下载…"
            val spec = UpdateSpec(
                version = st.latest.ifBlank { st.min },
                downloadUrl = st.downloadUrl,
                checksumUrl = st.checksumUrl,
            )
            val res = withContext(Dispatchers.IO) {
                updateManager.download(spec) { snap ->
                    mainHandler.post {
                        updateSnapshot = snap
                        updateMessage = when (snap.state) {
                            UpdateSnapshot.STATE_DOWNLOADING ->
                                if (snap.percent >= 0) "正在下载 ${snap.percent}%（${snap.speed / 1024} KB/s）" else "正在下载…"
                            UpdateSnapshot.STATE_VERIFYING -> "正在校验安装包…"
                            UpdateSnapshot.STATE_SWITCHING_MIRROR -> "直连失败，正在使用国内镜像重试…"
                            UpdateSnapshot.STATE_DONE -> "下载完成，点击安装"
                            UpdateSnapshot.STATE_ERROR -> snap.error.ifEmpty { "下载失败" }
                            else -> snap.message.ifEmpty { "正在下载…" }
                        }
                    }
                }
            }
            updateBusy = false
            res.onSuccess { downloaded ->
                if (!downloaded.checksumVerified || !downloaded.signerVerified) {
                    downloadedApk = null
                    downloadedApkVerified = false
                    updateReady = false
                    updateMessage = "安装包未通过完整性校验，已阻止安装。请重新检查更新。"
                } else {
                    downloadedApk = downloaded.file
                    downloadedApkVerified = true
                    updateReady = true
                    updateMessage = "下载完成，已通过 SHA-256 与签名校验，点击「安装更新」。"
                }
            }.onFailure { e ->
                downloadedApk = null
                downloadedApkVerified = false
                updateReady = false
                updateMessage = "更新下载失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 没有可信校验信息（或用户主动想手动安装）时，用浏览器打开官方下载地址。 */
    fun openUpdateDownloadPage() {
        val st = updateStatus ?: return
        if (!st.requiresUpdate || st.downloadUrl.isEmpty()) return
        openExternal(Uri.parse(st.downloadUrl))
    }

    /** 强制更新页的「退出应用」：停止后台监听并结束任务，不留下旧版本继续运行。 */
    fun exitApp() {
        runCatching { NotificationService.stop(context) }
        (context as? Activity)?.finishAndRemoveTask()
    }

    fun installUpdate() {
        val file = downloadedApk ?: return
        if (!downloadedApkVerified) {
            // 防回归：任何未通过 SHA-256/签名门禁的文件都不得进入系统安装器。
            downloadedApk = null
            updateReady = false
            downloadedApkVerified = false
            updateMessage = "安装包未通过完整性校验，已阻止安装。请重新检查更新并下载。"
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            updateMessage = "请先允许本应用「安装未知应用」，返回后再点「安装更新」。"
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        updateManager.install(file)
            .onSuccess { updateMessage = "已打开系统安装器。" }
            .onFailure { updateMessage = "无法调起安装器：${it.message ?: "未知错误"}" }
    }

    /**
     * 通知点击 / 深链：按通知里的站点 ID 切换激活站点并直达题目。
     * 站点已被删除/密钥失效时提示并回到当前站点，不把旧题目路径带到别的站点。
     */
    fun handleDeepLink(profileId: String?, targetUrl: String?) {
        var effectiveTarget = targetUrl
        var focusId: Long? = null
        var voteToken: String? = null
        if (!profileId.isNullOrEmpty()) {
            val target = app.profiles.profiles().firstOrNull { it.id == profileId }
            if (target == null) {
                statusMessage = if (app.profiles.active() != null) {
                    "通知对应的站点已不在本机，已打开当前站点。"
                } else {
                    "通知对应的站点已不在本机，请重新登录站点。"
                }
                toast(statusMessage)
                if (app.profiles.active() != null) {
                    backStack.clear()
                    openActiveSite()
                } else {
                    screen = Screen.Onboarding
                }
                return
            }
            if (profileId != app.profiles.activeId()) {
                val err = app.profiles.activate(profileId)
                if (err != null) {
                    statusMessage = err
                    toast(err)
                    if (app.profiles.active() != null) openActiveSite() else screen = Screen.Onboarding
                    return
                }
                refreshProfiles()
                NotificationService.refresh(context)
            }
        }
        val active = app.profiles.active()
        if (active != null) {
            if (!effectiveTarget.isNullOrBlank()) {
                val raw = effectiveTarget.trim()
                val full = when {
                    raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
                    raw.startsWith("/") && !raw.startsWith("//") -> active.server.trimEnd('/') + raw
                    else -> ""
                }
                if (full.isNotEmpty()) {
                    if (!sameServerOrigin(active.server, full)) {
                        // 通知附加的绝对 URL 可能被篡改/来自旧站点：跨源一律不解析、不打开。
                        statusMessage = "通知链接不属于当前站点，已忽略目标页面。"
                        toast(statusMessage)
                    } else {
                        val link = parseBoxLink(full)
                        focusId = link.questionId
                        voteToken = link.voteToken.takeIf { it.isNotBlank() }
                    }
                }
                effectiveTarget = null
            }
            backStack.clear()
            openActiveSite(focusQuestionId = focusId, voteToken = voteToken)
        } else {
            statusMessage = "请先登录站点。"
            screen = Screen.Onboarding
        }
    }

    fun dispose() {
        scope.cancel()
        visitor.dispose()
    }
}
