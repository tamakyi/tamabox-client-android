package one.shiroko.tamabox.client

import android.app.Application
import android.os.Build
import one.shiroko.tamabox.client.core.AndroidSecretCipher
import one.shiroko.tamabox.client.core.ApiClient
import one.shiroko.tamabox.client.core.AppHttp
import one.shiroko.tamabox.client.core.ClientApi
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.PrefsBaselineStore
import one.shiroko.tamabox.client.core.ProfileManager
import one.shiroko.tamabox.client.core.VisitorApi
import one.shiroko.tamabox.client.service.Notifications
import one.shiroko.tamabox.client.ui.ImageStore
import okhttp3.OkHttpClient
import java.io.File

/** 应用级单例：配置存储、网络客户端、通知基线。原生 API 模式不再加载网页/静态镜像。 */
class TamaBoxApplication : Application() {
    lateinit var profiles: ProfileManager
        private set
    lateinit var api: ApiClient
        private set
    lateinit var clientApi: ClientApi
        private set
    lateinit var visitorApi: VisitorApi
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var baselines: PrefsBaselineStore
        private set

    override fun onCreate() {
        super.onCreate()
        // 进程若上次被系统直接回收，持久化的“前台服务存活”标记可能残留；新进程先复位。
        Prefs.setNotificationServiceRunning(this, false)
        profiles = ProfileManager(File(filesDir, "client.key"), AndroidSecretCipher())
        http = AppHttp.create(this, ClientInfo.userAgent())
        ImageStore.configure(this, http, ClientInfo.userAgent())
        api = ApiClient(
            userAgent = ClientInfo.userAgent(),
            clientVersion = ClientInfo.versionName(),
            sharedHttp = http,
        )
        clientApi = ClientApi(ClientInfo.userAgent(), http)
        visitorApi = VisitorApi(this, ClientInfo.userAgent(), http)
        baselines = PrefsBaselineStore(this)
        Notifications.createChannels(this)
    }
}

object ClientInfo {
    fun versionName(): String = BuildConfig.VERSION_NAME

    /** 与桌面端一致的 UA 前缀，附带 Android 标识便于服务端日志区分平台。 */
    fun userAgent(): String =
        "TamaBoxClient/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE}; ${Build.MODEL})"

    fun defaultDeviceName(): String = "Android · ${Build.MODEL}"
}
