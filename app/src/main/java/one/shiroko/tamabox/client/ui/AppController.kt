package one.shiroko.tamabox.client.ui

import android.Manifest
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
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.shiroko.tamabox.client.ClientInfo
import one.shiroko.tamabox.client.TamaBoxApplication
import one.shiroko.tamabox.client.core.KeyFileException
import one.shiroko.tamabox.client.core.KeyFiles
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.SessionBridge
import one.shiroko.tamabox.client.core.UpdateManager
import one.shiroko.tamabox.client.core.UpdateSnapshot
import one.shiroko.tamabox.client.core.UpdateSpec
import one.shiroko.tamabox.client.core.VersionStatus
import one.shiroko.tamabox.client.service.NotificationService
import one.shiroko.tamabox.client.service.Notifications
import one.shiroko.tamabox.client.web.Downloads
import one.shiroko.tamabox.client.web.TamaBoxWebView
import one.shiroko.tamabox.client.web.WebHost
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed interface Screen {
    data object Onboarding : Screen
    data class WebLogin(val server: String) : Screen
    data class Web(val url: String?) : Screen
    data object Profiles : Screen
    data object Settings : Screen
    data class Scan(val server: String) : Screen
    data class ShareAsk(val text: String, val imageUri: Uri?, val imageName: String) : Screen
    data object QrScanner : Screen
}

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
 * 应用控制器（Compose 状态 + 业务编排）：
 * - 站点登录：原生 fetchSession → CookieManager → WebView 加载站点；
 * - 三条登录路径（内嵌网页登录导出、.tbkey 导入、扫码授权）均已打通；
 * - 通知/更新/扫码轮询等长耗时操作放到 IO 线程，状态回到主线程。
 */
class AppController(private val context: Context, private val skipAutoOpen: Boolean = false) : WebHost {
    private val app = context.applicationContext as TamaBoxApplication
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var screen by mutableStateOf<Screen>(
        if (app.profiles.active() != null) Screen.Web(null) else Screen.Onboarding,
    )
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
    var updateMessage by mutableStateOf("")
        private set

    /** 更新安装包下载进度（null 表示未在下载）。 */
    var updateSnapshot by mutableStateOf<UpdateSnapshot?>(null)
        private set

    /** 安装包已下载并通过校验，可点击安装。 */
    var updateReady by mutableStateOf(false)
        private set

    /** 是否有更新任务在进行（检查/下载），用于禁用按钮。 */
    var updateBusy by mutableStateOf(false)
        private set
    var backgroundListener by mutableStateOf(Prefs.backgroundListenerEnabled(context))
        private set

    /** 锁屏隐藏通知内容（系统设置里对每个站点的独立渠道也可见）。 */
    var privacyLockScreen by mutableStateOf(Prefs.privacyLockScreenEnabled(context))
        private set

    /** 应用锁：启动/从后台返回时需要指纹、人脸或锁屏密码。 */
    var appLockEnabled by mutableStateOf(Prefs.appLockEnabled(context))
        private set

    /** 防截屏：FLAG_SECURE 阻止截屏/录屏并隐藏最近任务预览。 */
    var blockScreenshots by mutableStateOf(Prefs.blockScreenshotsEnabled(context))
        private set

    /** 设备是否设置了可用的锁屏/生物识别（应用锁开关依赖它）。 */
    var biometricAvailable by mutableStateOf(false)
        private set

    /** 当前是否处于锁定遮罩状态。 */
    var locked by mutableStateOf(false)
        private set

    /** 解锁失败/取消时的提示。 */
    var unlockMessage by mutableStateOf("")
        private set

    /** 分享提问时在站点选择页选中的站点 ID。 */
    var shareTargetId by mutableStateOf("")
        private set

    /** 当前应用是否已忽略电池优化（系统省电不会限制后台连接）。 */
    var batteryOptimizationIgnored by mutableStateOf(false)
        private set

    /** 系统通知权限/总开关是否允许发通知；被拒绝时提示去设置。 */
    var notificationsAllowed by mutableStateOf(true)
        private set

    /** 正在用密钥换取 WebView 会话（冷启动/切换站点/重新登录时显示加载遮罩）。 */
    var webLoading by mutableStateOf(false)
        private set

    /** 会话换取失败且不是密钥失效时的错误信息（Web 页显示重试）。 */
    var webError by mutableStateOf("")
        private set

    private var webView: TamaBoxWebView? = null
    private var allowedServer: String = ""
    private var pendingUrl: String? = null
    private var loadedUrl: String? = null
    private var pickFileLauncher: ((Intent) -> Unit)? = null
    private var pickKeyFileLauncher: (() -> Unit)? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var scanJob: Job? = null
    private var storagePermissionRequester: ((String) -> Unit)? = null
    private var pendingDownload: PendingDownload? = null
    private var pendingBlob: PendingBlob? = null
    private var unlockRequester: (() -> Unit)? = null
    private var screenSecurityUpdater: (() -> Unit)? = null
    private var qrReturnScreen: Screen? = null

    /** 分享提问的待注入内容；imageFile 是同源临时地址提供的压缩图片。 */
    private data class PendingShare(
        val token: String,
        val text: String,
        val imageFile: File?,
        val imageName: String,
    )

    @Volatile
    private var pendingShare: PendingShare? = null
    private var prefillSent = false

    private data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
    )

    private data class PendingBlob(val filename: String, val mimeType: String, val base64: String)

    /** 扫码授权登录页状态；非 Scan 页面时为 null。 */
    var scanState by mutableStateOf<ScanUiState?>(null)
        private set

    init {
        refreshSystemStatus()
        locked = appLockEnabled && biometricAvailable
        NotificationService.refresh(context)
        // 冷启动已有保存的站点：必须立刻用密钥换会话并加载页面，
        // 否则 Web 页没有任何 pendingUrl，会停在空白。
        // 但外部分享/深链冷启动时交给 MainActivity.handleIntent 决定落地页，
        // 否则异步换会话完成后会把分享页/引导页覆盖回 Web 页。
        if (!skipAutoOpen && app.profiles.active() != null) openActiveSite()
    }

    // ── WebView 管理 ────────────────────────────────────────────────

    fun webView(): TamaBoxWebView {
        webView?.let { return it }
        return TamaBoxWebView(context, this).also { webView = it }
    }

    fun attachWebView(view: TamaBoxWebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        loadPending()
    }

    fun goBackInWeb(): Boolean {
        val view = webView ?: return false
        if (view.canGoBack()) {
            view.goBack()
            return true
        }
        return false
    }

    private fun loadPending() {
        val view = webView ?: return
        val target = pendingUrl ?: return
        if (allowedServer.isNotEmpty()) view.attachServer(allowedServer)
        if (loadedUrl == target) return
        loadedUrl = target
        view.loadUrl(target)
    }

    // ── 站点登录与切换 ──────────────────────────────────────────────

    /**
     * 用激活站点的设备密钥换取 WebView 会话并加载站点页面。
     * targetUrl 可来自通知点击（形如 https://server/_/domain/123），会作为 to 参数让服务端 303 直达。
     */
    fun openActiveSite(targetUrl: String? = null, shareToken: String? = null) {
        // 非分享流程打开站点时清掉可能残留的分享草稿（避免下次进提问页误注入旧内容）。
        if (shareToken == null) clearPendingShare()
        val key = app.profiles.active()
        if (key == null) {
            statusMessage = app.profiles.message()
            screen = Screen.Onboarding
            return
        }
        webError = ""
        webLoading = true
        scope.launch {
            busy = true
            statusMessage = ""
            val server = key.server.trimEnd('/')
            val targetPath = when {
                targetUrl == null -> ""
                targetUrl.startsWith(server) -> targetUrl.removePrefix(server)
                targetUrl.startsWith("/") && !targetUrl.startsWith("//") -> targetUrl
                else -> ""
            }
            val result = withContext(Dispatchers.IO) { app.api.fetchSession(server, key.token, targetPath) }
            busy = false
            webLoading = false
            if (result.ok) {
                SessionBridge.applySetCookies(server, result.setCookies)
                val dark = (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                SessionBridge.ensureThemeCookie(server, dark)
                allowedServer = server
                val location = result.location.ifEmpty { "/" }
                val url = if (location.startsWith("http://") || location.startsWith("https://")) {
                    location
                } else {
                    server + location
                }
                pendingUrl = url
                loadedUrl = null
                statusMessage = ""
                screen = Screen.Web(url)
                loadPending()
                return@launch
            }
            if (result.invalid) {
                // 只有服务端明确判定密钥失效才清理本地站点（桌面端同一规则）。
                app.profiles.resetActive()
                Notifications.removeProfileNotifications(context, key.id)
                refreshProfiles()
                NotificationService.refresh(context)
                statusMessage = app.profiles.message()
                if (app.profiles.active() != null) {
                    openActiveSite()
                } else {
                    pendingUrl = null
                    screen = Screen.Onboarding
                }
            } else {
                statusMessage = result.message
                webError = result.message
            }
        }
    }

    fun openWebLogin(serverRaw: String) {
        val server = try {
            KeyFiles.validateServerUrl(serverRaw)
        } catch (e: KeyFileException) {
            statusMessage = e.message ?: "站点地址无效"
            return
        }
        statusMessage = ""
        allowedServer = server
        pendingUrl = "$server/login"
        loadedUrl = null
        screen = Screen.WebLogin(server)
        loadPending()
    }

    fun cancelWebLogin() {
        statusMessage = ""
        if (app.profiles.active() != null) {
            backToWeb()
        } else {
            pendingUrl = null
            screen = Screen.Onboarding
        }
    }

    fun openScan(serverRaw: String) {
        val server = try {
            KeyFiles.validateServerUrl(serverRaw)
        } catch (e: KeyFileException) {
            statusMessage = e.message ?: "站点地址无效"
            return
        }
        statusMessage = ""
        screen = Screen.Scan(server)
        startScanFlow(server)
    }

    /** 扫码授权：申请一次性码 → 展示二维码 → 每 2 秒轮询授权结果（批准时一次下发密钥）。 */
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
                    server = server,
                    loading = false,
                    terminal = "error",
                    hint = e.message ?: "无法获取扫码授权信息",
                )
                return@launch
            }
            val expiresAt = System.currentTimeMillis() + started.expiresIn.coerceAtLeast(30) * 1000L
            scanState = ScanUiState(
                server = server,
                loading = false,
                qrPngBase64 = started.qrPngBase64,
                url = started.url,
                expiresAtMs = expiresAt,
                hint = "等待扫码授权…",
            )
            while (isActive) {
                if (System.currentTimeMillis() >= expiresAt) {
                    scanState = scanState?.copy(terminal = "expired", hint = "二维码已过期，请重新获取")
                    return@launch
                }
                delay(2_000)
                if (!isActive) return@launch
                val polled = runCatching {
                    withContext(Dispatchers.IO) { app.api.pollScan(server, started.code) }
                }
                val result = polled.getOrNull()
                if (result == null) {
                    scanState = scanState?.copy(hint = polled.exceptionOrNull()?.message ?: "网络抖动，正在重试…")
                    continue
                }
                when (result.status) {
                    "pending" -> {
                        // 仍在等待浏览器上确认；若之前有抖动提示则恢复。
                        if (scanState?.hint != "等待扫码授权…") scanState = scanState?.copy(hint = "等待扫码授权…")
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

    private suspend fun saveScannedKey(key: one.shiroko.tamabox.client.core.KeyFile) {
        val err = withContext(Dispatchers.IO) { app.profiles.addProfile(key) }
        if (err != null) {
            scanState = scanState?.copy(terminal = "error", hint = "保存密钥失败：$err")
            return
        }
        refreshProfiles()
        statusMessage = ""
        NotificationService.refresh(context)
        openActiveSite()
    }

    /** 重新申请一次性码（二维码过期 / 被拒绝 / 网络失败后）。 */
    fun restartScan() {
        val server = scanState?.server ?: (screen as? Screen.Scan)?.server ?: return
        startScanFlow(server)
    }

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        scanState = null
        if (app.profiles.active() != null) {
            backToWeb()
        } else {
            pendingUrl = null
            screen = Screen.Onboarding
        }
    }

    fun openProfiles() {
        statusMessage = ""
        screen = Screen.Profiles
    }

    fun openSettings() {
        screen = Screen.Settings
    }

    fun addSite() {
        statusMessage = ""
        screen = Screen.Onboarding
    }

    fun backToWeb() {
        if (app.profiles.active() == null) {
            screen = Screen.Onboarding
            return
        }
        val target = pendingUrl
        if (target != null) {
            screen = Screen.Web(target)
            loadPending()
        } else {
            openActiveSite()
        }
    }

    fun activateSite(id: String) {
        val err = app.profiles.activate(id)
        if (err != null) {
            statusMessage = err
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
            return
        }
        Notifications.removeProfileNotifications(context, id)
        refreshProfiles()
        statusMessage = app.profiles.message()
        if (app.profiles.active() == null) {
            pendingUrl = null
            loadedUrl = null
            NotificationService.stop(context)
            screen = Screen.Onboarding
        } else {
            NotificationService.refresh(context)
            // 删除非当前站点时留在原页面（站点管理/设置），避免无谓地跳回网站并重新换会话。
            if (wasActive) openActiveSite()
        }
    }

    // ── 密钥导入 ────────────────────────────────────────────────────

    fun setPickFileLauncher(block: (Intent) -> Unit) {
        pickFileLauncher = block
    }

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
                return@launch
            }
            val err = withContext(Dispatchers.IO) { app.profiles.addProfile(key) }
            if (err != null) {
                statusMessage = err
                return@launch
            }
            refreshProfiles()
            statusMessage = "导入成功，正在登录…"
            NotificationService.refresh(context)
            openActiveSite()
        }
    }

    fun importKeyFromUri(uri: Uri) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (text == null) {
                statusMessage = "无法读取密钥文件"
                return@launch
            }
            importKeyText(text)
        }
    }

    /** 分享进来的文本文件：内容是合法 .tbkey 就导入，否则当作提问草稿。 */
    fun importOrShareFromUri(uri: Uri) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (text == null) {
                Toast.makeText(context, "无法读取分享的文件", Toast.LENGTH_SHORT).show()
                return@launch
            }
            handleShareContent(text, null, null)
        }
    }

    /** 由注入脚本在「导出客户端密钥」成功后经 JavaBridge 线程调用。 */
    override fun onExportedKey(json: String): Boolean {
        val key = try {
            KeyFiles.parse(json)
        } catch (e: Exception) {
            return false
        }
        if (app.profiles.addProfile(key) != null) return false
        mainHandler.post {
            refreshProfiles()
            statusMessage = ""
            NotificationService.refresh(context)
            openActiveSite()
        }
        return true
    }

    /** 注入的「客户端设置」按钮：切回主线程打开原生设置页。 */
    override fun onOpenSettings() {
        mainHandler.post {
            statusMessage = ""
            updateMessage = ""
            screen = Screen.Settings
        }
    }

    // ── 分享 / 选中文本提问 ──────────────────────────────────────────

    /** 系统分享或文本选中菜单送来的内容：文字先尝试当 .tbkey 导入，否则作为提问草稿。 */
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
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            pendingUrl = null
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
        backToWeb()
    }

    /**
     * 切到目标站点并把分享内容预填进提问页：
     * 图片先压成 ≤1600px 的 JPEG 存缓存，页面加载完成后由注入脚本通过同源临时地址取回并塞进 input.files。
     */
    fun openShareAsk(profileId: String, text: String, imageUri: Uri?, imageName: String) {
        if (busy) return
        scope.launch {
            val key = app.profiles.profiles().firstOrNull { it.id == profileId }
            if (key == null) {
                Toast.makeText(context, "目标站点已不存在", Toast.LENGTH_SHORT).show()
                backToWeb()
                return@launch
            }
            if (profileId != app.profiles.activeId()) {
                val err = app.profiles.activate(profileId)
                if (err != null) {
                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    return@launch
                }
                refreshProfiles()
                NotificationService.refresh(context)
            }
            val token = UUID.randomUUID().toString().replace("-", "")
            var file: File? = null
            if (imageUri != null) {
                busy = true
                file = withContext(Dispatchers.IO) { prepareShareImage(imageUri, token) }
                busy = false
                if (file == null) {
                    Toast.makeText(context, "无法读取分享的图片，已改为只填入文字", Toast.LENGTH_SHORT).show()
                    if (text.isBlank()) {
                        backToWeb()
                        return@launch
                    }
                }
            }
            clearPendingShare()
            pendingShare = PendingShare(token, text, file, imageName.ifEmpty { "shared-image.jpg" })
            prefillSent = false
            statusMessage = ""
            openActiveSite(shareToken = token)
        }
    }

    private fun prepareShareImage(uri: Uri, token: String): File? {
        return runCatching {
            val dir = File(context.cacheDir, "share_uploads").apply { mkdirs() }
            dir.listFiles()?.forEach { if (it.isFile) it.delete() }
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                android.util.Log.w("TamaBoxShare", "decode bounds failed for $uri: ${bounds.outWidth}x${bounds.outHeight}")
                return null
            }
            var sample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / sample > 1600) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (bmp == null) {
                android.util.Log.w("TamaBoxShare", "decode bitmap failed for $uri")
                return null
            }
            val rotation = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    when (ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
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
            val out = File(dir, "share_$token.jpg")
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bmp.recycle()
            out
        }.onFailure { android.util.Log.w("TamaBoxShare", "prepareShareImage failed", it) }.getOrNull()
    }

    private fun clearPendingShare() {
        val old = pendingShare
        pendingShare = null
        prefillSent = false
        old?.imageFile?.let { runCatching { it.delete() } }
    }

    // ── 外部链接直达与扫码 ──────────────────────────────────────────

    /** MainActivity 收到 VIEW intent（tamabox:// 或 https://host/_/...）时调用。 */
    fun handleLinkUri(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "tamabox") {
            val target = if (uri.host.equals("open", ignoreCase = true)) uri.getQueryParameter("url") else null
            if (target.isNullOrBlank()) {
                Toast.makeText(context, "无法识别的客户端链接", Toast.LENGTH_SHORT).show()
                return
            }
            openExternalLink(target)
            return
        }
        openExternalLink(uri.toString())
    }

    /**
     * 打开外部提问箱链接：只接受 http/https；匹配本机已登录站点（同源）就切站点并直达该页面，
     * 未登录的站点跳到引导页并提示，不会把任意 URL 塞进 WebView。
     */
    fun openExternalLink(raw: String) {
        val safe = KeyFiles.allowedExternalUrl(raw)
        if (safe == null) {
            Toast.makeText(context, "不支持的链接", Toast.LENGTH_SHORT).show()
            return
        }
        if (!safe.startsWith("http://", ignoreCase = true) && !safe.startsWith("https://", ignoreCase = true)) {
            openExternal(Uri.parse(safe))
            return
        }
        val target = runCatching { Uri.parse(safe) }.getOrNull()
        if (target == null || target.host.isNullOrEmpty()) {
            Toast.makeText(context, "链接格式不正确", Toast.LENGTH_SHORT).show()
            return
        }
        val list = app.profiles.profiles()
        val match = list.firstOrNull { sameOrigin(it.server, target) }
        if (match == null) {
            val msg = "链接对应的站点（${target.host}）尚未在客户端登录，请先登录该站点。"
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            pendingUrl = null
            screen = Screen.Onboarding
            return
        }
        if (match.id != app.profiles.activeId()) {
            val err = app.profiles.activate(match.id)
            if (err != null) {
                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                return
            }
            refreshProfiles()
            NotificationService.refresh(context)
        }
        statusMessage = ""
        openActiveSite(safe)
    }

    private fun sameOrigin(server: String, target: Uri): Boolean {
        val s = runCatching { Uri.parse(server) }.getOrNull() ?: return false
        fun effectivePort(u: Uri): Int = when {
            u.port != -1 -> u.port
            u.scheme.equals("https", ignoreCase = true) -> 443
            u.scheme.equals("http", ignoreCase = true) -> 80
            else -> -1
        }
        return s.scheme.equals(target.scheme, ignoreCase = true) &&
            s.host.equals(target.host, ignoreCase = true) &&
            effectivePort(s) == effectivePort(target)
    }

    fun openQrScanner() {
        qrReturnScreen = screen
        statusMessage = ""
        screen = Screen.QrScanner
    }

    fun closeQrScanner() {
        val back = qrReturnScreen
        qrReturnScreen = null
        screen = when {
            back != null -> back
            app.profiles.active() != null -> Screen.Web(pendingUrl)
            else -> Screen.Onboarding
        }
        if (screen is Screen.Web) loadPending()
    }

    fun onQrScanned(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()
        if (lower.startsWith("tamabox://") || lower.startsWith("http://") || lower.startsWith("https://")) {
            qrReturnScreen = null
            handleLinkUri(Uri.parse(text))
            return
        }
        if (runCatching { KeyFiles.parse(text) }.isSuccess) {
            qrReturnScreen = null
            importKeyText(text)
            return
        }
        Toast.makeText(context, "未识别到提问箱链接", Toast.LENGTH_SHORT).show()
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

    /** 切到后台时由 Activity 调用：开启应用锁且设备支持时进入锁定态。 */
    fun lockNow() {
        if (appLockEnabled && biometricAvailable && !locked) {
            locked = true
            unlockMessage = ""
        }
    }

    fun requestUnlock() {
        if (!locked) return
        if (!biometricAvailable) biometricAvailable = checkBiometricAvailable()
        if (!biometricAvailable) {
            // 设备锁屏被移除时自动放行，避免把用户锁在门外。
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

    // ── WebView 宿主回调 ────────────────────────────────────────────

    override fun openExternal(uri: Uri) {
        val safe = KeyFiles.allowedExternalUrl(uri.toString()) ?: return
        runCatching {
            val intent = if (safe.startsWith("mailto:", ignoreCase = true)) {
                Intent(Intent.ACTION_SENDTO, Uri.parse(safe))
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(safe))
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = callback
        val intent = runCatching { params.createIntent() }.getOrNull()
        val launcher = pickFileLauncher
        if (intent == null || launcher == null) {
            fileChooserCallback = null
            callback.onReceiveValue(null)
            return
        }
        launcher(intent)
    }

    fun onFileChooserResult(data: Intent?) {
        val cb = fileChooserCallback ?: return
        fileChooserCallback = null
        // 支持多选（FileChooserParams.MODE_OPEN_MULTIPLE）：优先读 clipData，再退回 data。
        val uris = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }
        data?.data?.let { if (uris.isEmpty()) uris.add(it) }
        cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }

    // ── 网页下载 ────────────────────────────────────────────────────

    fun setStoragePermissionRequester(block: (String) -> Unit) {
        storagePermissionRequester = block
    }

    override fun onDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (Downloads.needsLegacyStoragePermission(context)) {
            pendingDownload = PendingDownload(url, userAgent, contentDisposition, mimeType)
            requestStoragePermission()
            return
        }
        val name = Downloads.enqueue(context, url, userAgent, contentDisposition, mimeType)
        val message = if (name != null) "已开始下载：$name" else "无法开始下载"
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    override fun onSaveBlob(filename: String, mimeType: String, base64: String): Boolean {
        if (base64.isEmpty()) return false
        if (Downloads.needsLegacyStoragePermission(context)) {
            pendingBlob = PendingBlob(filename, mimeType, base64)
            mainHandler.post { requestStoragePermission() }
            return true
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) { Downloads.saveBlob(context, filename, mimeType, base64) }
            Toast.makeText(
                context,
                if (ok) "已保存到下载目录" else "保存文件失败或文件过大",
                Toast.LENGTH_SHORT,
            ).show()
        }
        return true
    }

    override fun onDownloadMessage(message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    override fun resolveLocalAsset(rawUrl: String): File? =
        app.staticMirror.resolveLocalAsset(rawUrl, allowedServer)

    override fun onPageFinished(url: String?) {
        val pending = pendingShare ?: return
        if (prefillSent) return
        val path = runCatching { Uri.parse(url ?: "").path }.getOrNull() ?: return
        // 只在提问箱页面（/_/...）注入，避免登录页/错误页被误填。
        if (!path.startsWith("/_/")) return
        prefillSent = true
        val base = allowedServer
        val imageUrl = pending.imageFile?.let { "$base/__tamabox_share_image__?t=${pending.token}" }
        val js = TamaBoxWebView.buildSharePrefillJs(pending.text, imageUrl, pending.imageName)
        mainHandler.post { webView?.evaluateJavascript(js, null) }
    }

    override fun resolveTransientAsset(rawUrl: String): File? {
        val pending = pendingShare ?: return null
        val file = pending.imageFile ?: return null
        val server = allowedServer
        if (server.isEmpty() || !rawUrl.startsWith(server)) return null
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return null
        if (uri.path != "/__tamabox_share_image__") return null
        if (uri.getQueryParameter("t") != pending.token) return null
        return file.takeIf { it.exists() }
    }

    override fun onPrefillResult(ok: Boolean, message: String?) {
        mainHandler.post {
            val pending = pendingShare
            clearPendingShare()
            if (!ok) {
                if (!message.isNullOrEmpty()) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } else if (pending != null && (pending.text.isNotEmpty() || pending.imageFile != null)) {
                Toast.makeText(context, "已填入分享内容，确认后点击提交", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestStoragePermission() {
        val requester = storagePermissionRequester
        if (requester == null) {
            pendingDownload = null
            pendingBlob = null
            Toast.makeText(context, "需要存储权限才能保存到下载目录", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { requester(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
    }

    /** MainActivity 的存储权限请求结果（仅 Android 9 及以下会走到）。 */
    fun onStoragePermissionResult(granted: Boolean) {
        val dl = pendingDownload
        val blob = pendingBlob
        pendingDownload = null
        pendingBlob = null
        if (!granted) {
            if (dl != null || blob != null) {
                Toast.makeText(context, "需要存储权限才能保存到下载目录", Toast.LENGTH_SHORT).show()
            }
            return
        }
        dl?.let { d ->
            val name = Downloads.enqueue(context, d.url, d.userAgent, d.contentDisposition, d.mimeType)
            val message = if (name != null) "已开始下载：$name" else "无法开始下载"
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
        blob?.let { b ->
            scope.launch {
                val ok = withContext(Dispatchers.IO) { Downloads.saveBlob(context, b.filename, b.mimeType, b.base64) }
                Toast.makeText(
                    context,
                    if (ok) "已保存到下载目录" else "保存文件失败或文件过大",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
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
        // 常驻监听通知的锁屏文案随之切换。
        if (backgroundListener) NotificationService.refresh(context)
    }

    // ── 系统状态（电池优化 / 通知权限）──────────────────────────────

    /** 页面回到前台时刷新（用户可能刚在系统设置里改了授权）。 */
    fun refreshSystemStatus() {
        batteryOptimizationIgnored = runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        notificationsAllowed = Notifications.canPostNotifications(context)
        biometricAvailable = checkBiometricAvailable()
        // 设备锁屏被移除后不要把用户锁在门外。
        if (locked && !biometricAvailable) {
            locked = false
            unlockMessage = ""
        }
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

    private val updateManager = UpdateManager(context.applicationContext, app.api)
    private var downloadedApk: File? = null

    fun checkUpdate() {
        if (busy || updateBusy) return
        scope.launch {
            busy = true
            updateMessage = "正在检查更新…"
            val server = app.profiles.active()?.server.orEmpty()
            val res = runCatching { withContext(Dispatchers.IO) { app.api.fetchVersionStatus(server) } }
            busy = false
            res.onSuccess { st ->
                updateStatus = st
                updateSnapshot = null
                updateReady = false
                downloadedApk = null
                updateMessage = when {
                    st.unsupported ->
                        "当前版本 ${st.current} 已不再受支持，请升级到 ${st.latest.ifEmpty { st.min }}。"
                    st.updateAvailable -> "发现新版本 ${st.latest}（当前 ${st.current}）。"
                    st.latest.isEmpty() -> "未获取到版本信息（站点未配置 Android 版本，GitHub 也不可达）。"
                    else -> "当前已是最新版本（${st.current}）。"
                }
            }.onFailure { e ->
                updateMessage = "检查更新失败：${e.message ?: "网络错误"}"
            }
        }
    }

    /** 下载更新 APK（镜像回退 + SHA-256 校验由 UpdateManager 负责）。 */
    fun downloadUpdate() {
        if (updateBusy) return
        val st = updateStatus ?: return
        if (!st.updateAvailable || st.downloadUrl.isEmpty()) return
        scope.launch {
            updateBusy = true
            updateReady = false
            downloadedApk = null
            updateMessage = "正在准备下载…"
            val spec = UpdateSpec(version = st.latest, downloadUrl = st.downloadUrl, checksumUrl = st.checksumUrl)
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
            res.onSuccess { file ->
                downloadedApk = file
                updateReady = true
                updateMessage = "下载完成，点击「安装更新」。"
            }.onFailure { e ->
                updateMessage = "更新下载失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 调起系统安装器；未开启「安装未知应用」时先跳到系统授权页。 */
    fun installUpdate() {
        val file = downloadedApk ?: return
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
     * 边界处理：
     * - 站点已被删除/密钥失效被清理：不把旧题目地址带到别的站点，回到当前站点（或引导页）并提示；
     * - 通知来自非当前站点：切到该站点后再开页面；
     * - 目标地址不属于当前站点：openActiveSite 会忽略路径只开站点首页。
     */
    fun handleDeepLink(profileId: String?, targetUrl: String?) {
        var effectiveTarget = targetUrl
        if (!profileId.isNullOrEmpty()) {
            val target = app.profiles.profiles().firstOrNull { it.id == profileId }
            if (target == null) {
                effectiveTarget = null
                statusMessage = if (app.profiles.active() != null) {
                    "通知对应的站点已不在本机，已打开当前站点。"
                } else {
                    "通知对应的站点已不在本机，请重新登录站点。"
                }
                if (app.profiles.active() != null) {
                    // Web 页面不展示 statusMessage，用 Toast 明确告诉用户站点已不在本机。
                    Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
                    openActiveSite()
                } else {
                    pendingUrl = null
                    screen = Screen.Onboarding
                }
                return
            }
            if (profileId != app.profiles.activeId()) {
                val err = app.profiles.activate(profileId)
                if (err != null) {
                    statusMessage = err
                    if (app.profiles.active() != null) openActiveSite() else {
                        pendingUrl = null
                        screen = Screen.Onboarding
                    }
                    return
                }
                refreshProfiles()
                NotificationService.refresh(context)
            }
        }
        if (app.profiles.active() != null) {
            openActiveSite(effectiveTarget)
        } else {
            statusMessage = "请先登录站点。"
            pendingUrl = null
            screen = Screen.Onboarding
        }
    }

    private fun refreshProfiles() {
        profiles = app.profiles.profiles()
        activeId = app.profiles.activeId()
    }

    fun dispose() {
        clearPendingShare()
        scope.cancel()
        webView?.let { runCatching { it.destroy() } }
        webView = null
    }
}
