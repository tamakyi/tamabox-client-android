package one.shiroko.tamabox.client

import android.app.Application
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import one.shiroko.tamabox.client.core.AndroidSecretCipher
import one.shiroko.tamabox.client.core.ApiClient
import one.shiroko.tamabox.client.core.PrefsBaselineStore
import one.shiroko.tamabox.client.core.ProfileManager
import one.shiroko.tamabox.client.core.StaticMirror
import one.shiroko.tamabox.client.service.Notifications
import java.io.File

/** 应用级单例：配置存储、网络客户端、通知基线、静态资源镜像。 */
class TamaBoxApplication : Application() {
    lateinit var profiles: ProfileManager
        private set
    lateinit var api: ApiClient
        private set
    lateinit var baselines: PrefsBaselineStore
        private set
    lateinit var staticMirror: StaticMirror
        private set

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        profiles = ProfileManager(File(filesDir, "client.key"), AndroidSecretCipher())
        api = ApiClient(userAgent = ClientInfo.userAgent(), clientVersion = ClientInfo.versionName())
        baselines = PrefsBaselineStore(this)
        Notifications.createChannels(this)
        staticMirror = StaticMirror(this, api)
        // 基线解压 + 静态资源同步都在后台线程，失败不影响正常回源加载。
        backgroundScope.launch {
            staticMirror.runSyncLoop { profiles.active()?.server }
        }
    }
}

object ClientInfo {
    fun versionName(): String = BuildConfig.VERSION_NAME

    /** 与桌面端一致的 UA 前缀，附带 Android 标识便于服务端/日志区分平台。 */
    fun userAgent(): String =
        "TamaBoxClient/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE}; ${Build.MODEL})"

    fun defaultDeviceName(): String = "Android · ${Build.MODEL}"
}
