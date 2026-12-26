package one.shiroko.tamabox.client

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.service.Notifications
import one.shiroko.tamabox.client.ui.AppController
import one.shiroko.tamabox.client.ui.TamaBoxApp
import one.shiroko.tamabox.client.ui.TamaBoxTheme

class MainActivity : FragmentActivity() {
    private lateinit var controller: AppController

    /** 应用切到后台的时间点；离开不足 30 秒返回不锁（避免选图/跳系统设置回来就弹验证）。 */
    private var backgroundAt = 0L

    private val keyFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importKeyFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+ 强制 edge-to-edge（targetSdk 36 无法退出）：显式声明并让 Compose 根容器
        // 统一处理 systemBars / cutout 内边距，避免原生页面被状态栏压住。
        enableEdgeToEdge()
        // 外部分享/深链/通知点击冷启动时，落地页由 handleIntent 决定；
        // 控制器初始化若同时自动加载站点，异步完成时会把分享页或引导页覆盖掉。
        controller = AppController(this, skipAutoOpen = isExternalEntryIntent(intent))
        controller.setPickKeyFileLauncher {
            runCatching { keyFilePicker.launch(arrayOf("*/*")) }
        }
        controller.setUnlockRequester { showBiometricPrompt() }
        controller.setScreenSecurityUpdater { applyScreenSecurity() }
        applyScreenSecurity()
        setContent {
            // 进入 TOTP 密钥/恢复码页面（设置页内展示敏感内容）或开启防截屏时立即加 FLAG_SECURE，
            // 离开该页面后恢复用户设置。
            LaunchedEffect(controller.blockScreenshots, controller.sensitiveScreen) {
                applyScreenSecurity()
            }
            TamaBoxTheme {
                TamaBoxApp(controller)
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun isExternalEntryIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return when (intent.action) {
            Intent.ACTION_SEND -> intent.hasExtra(Intent.EXTRA_TEXT) ||
                intent.hasExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_SEND_MULTIPLE -> intent.hasExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_PROCESS_TEXT -> intent.hasExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_VIEW -> intent.data != null
            else -> intent.hasExtra(Notifications.EXTRA_PROFILE_ID) ||
                intent.hasExtra(Notifications.EXTRA_TARGET_URL)
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (stream != null) {
                    val name = displayName(stream)
                    val lowerName = name?.lowercase().orEmpty()
                    val looksLikeImage = type.startsWith("image/") ||
                        lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                        lowerName.endsWith(".png") || lowerName.endsWith(".webp") ||
                        lowerName.endsWith(".gif") || lowerName.endsWith(".heic")
                    if (looksLikeImage) {
                        controller.handleShareContent(text, stream, name)
                    } else if (lowerName.endsWith(".tbkey") ||
                        type == "application/octet-stream" || type == "application/json"
                    ) {
                        controller.importKeyFromUri(stream)
                    } else {
                        // 普通文本文件：读内容后按「密钥或提问文字」分流。
                        controller.importOrShareFromUri(stream)
                    }
                } else if (!text.isNullOrBlank()) {
                    controller.handleShareContent(text, null, null)
                } else {
                    // 空的分享 Intent：回到当前站点。
                    controller.openActiveSite()
                }
                clearShareExtras(intent)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: arrayListOf()
                val first = uris.firstOrNull()
                if (uris.size > 1) {
                    Toast.makeText(this, "每条提问目前只支持一张图片，已使用第一张", Toast.LENGTH_SHORT).show()
                }
                if (first != null || !intent.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank()) {
                    controller.handleShareContent(intent.getStringExtra(Intent.EXTRA_TEXT), first, displayName(first))
                } else {
                    controller.openActiveSite()
                }
                clearShareExtras(intent)
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!text.isNullOrBlank()) {
                    controller.handleShareContent(text, null, null)
                } else {
                    controller.openActiveSite()
                }
                clearShareExtras(intent)
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let { controller.handleLinkUri(it) }
                clearShareExtras(intent)
                intent.data = null
            }
            else -> {
                val profileId = intent.getStringExtra(Notifications.EXTRA_PROFILE_ID)
                val target = intent.getStringExtra(Notifications.EXTRA_TARGET_URL)
                if (!profileId.isNullOrEmpty() || !target.isNullOrEmpty()) {
                    controller.handleDeepLink(profileId, target)
                }
                intent.removeExtra(Notifications.EXTRA_PROFILE_ID)
                intent.removeExtra(Notifications.EXTRA_TARGET_URL)
            }
        }
    }

    private fun clearShareExtras(intent: Intent) {
        @Suppress("DEPRECATION")
        intent.removeExtra(Intent.EXTRA_TEXT)
        @Suppress("DEPRECATION")
        intent.removeExtra(Intent.EXTRA_STREAM)
        @Suppress("DEPRECATION")
        intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
    }

    private fun displayName(uri: Uri?): String? {
        if (uri == null) return null
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun showBiometricPrompt() {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val can = runCatching { BiometricManager.from(this).canAuthenticate(authenticators) }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            // 应用锁 fail-closed：不能因为系统验证暂不可用就自动放行已锁定的内容。
            controller.onUnlockError("设备验证不可用，请先在系统设置中设置锁屏后再解锁。")
            return
        }
        if (supportFragmentManager.findFragmentByTag(BIO_TAG) != null) return
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    controller.onUnlockSucceeded()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val msg = when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        BiometricPrompt.ERROR_CANCELED,
                        -> "已取消验证，点击解锁重试。"
                        BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
                        -> "尝试次数过多，请稍后再试。"
                        else -> errString.toString().ifBlank { "验证未通过，点击解锁重试。" }
                    }
                    controller.onUnlockError(msg)
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁狼的提问箱")
            .setSubtitle("验证身份后查看站点内容")
            .setAllowedAuthenticators(authenticators)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure {
            controller.onUnlockError("无法调起系统验证：${it.message ?: "未知错误"}")
        }
    }

    private fun applyScreenSecurity() {
        if (Prefs.blockScreenshotsEnabled(this) || controller.sensitiveScreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onStart() {
        super.onStart()
        controller.setAppInForeground(true)
        // 启动或从后台回到前台时静默检查更新；24 小时缓存会避免频繁请求。
        // 这里不依赖「已打开某个箱主站点」的成功加载，访客模式/未登录状态也会检查。
        controller.maybeCheckUpdateSilently()
        if (backgroundAt > 0L) {
            val away = SystemClock.elapsedRealtime() - backgroundAt
            backgroundAt = 0L
            if (away >= 30_000L) controller.lockNow()
        }
    }

    override fun onStop() {
        super.onStop()
        controller.setAppInForeground(false)
        if (!isChangingConfigurations) backgroundAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        applyScreenSecurity()
        // 用户可能刚从系统设置返回（关闭电池优化 / 开启通知 / 修改锁屏），刷新展示状态。
        controller.refreshSystemStatus()
    }

    override fun onDestroy() {
        controller.dispose()
        super.onDestroy()
    }

    companion object {
        private const val BIO_TAG = "tamabox_biometric_prompt"
    }
}
