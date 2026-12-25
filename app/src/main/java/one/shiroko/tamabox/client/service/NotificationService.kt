package one.shiroko.tamabox.client.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import one.shiroko.tamabox.client.TamaBoxApplication
import one.shiroko.tamabox.client.core.KeyFile
import one.shiroko.tamabox.client.core.NotificationPoller
import one.shiroko.tamabox.client.core.NotificationSummary
import one.shiroko.tamabox.client.core.PollerListener
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.ui.LocalPrivacy

/**
 * 前台服务：持有 SSE/轮询通知器，进程在后台时保持新提问提醒。
 *
 * Android 14+ 必须声明前台服务类型；这里用 specialUse（不是 dataSync）：
 * Android 15 对 dataSync 施加 6 小时/24 小时累计限制，持续监听通知会被系统掐断。
 */
class NotificationService : Service(), PollerListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poller: NotificationPoller? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        Prefs.setNotificationServiceRunning(this, true)
        NotificationFallback.cancel(this)
        Notifications.createChannels(this)
        foreground()
        startPoller()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Activity 切换站点后会再 startService，这里重启通知器让它立刻连到新的激活站点。
        foreground()
        startPoller()
        return START_STICKY
    }

    private fun foreground() {
        val app = application as TamaBoxApplication
        val label = app.profiles.active()?.device.orEmpty()
        val notification = Notifications.buildListenerNotification(this, label)
        // specialUse 类型只在 API 34+ 存在；低版本传 0（ServiceCompat 会退回旧版 startForeground）。
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            Notifications.LISTENER_NOTIFICATION_ID,
            notification,
            type,
        )
    }

    private fun startPoller() {
        val app = application as TamaBoxApplication
        poller?.stop()
        if (app.profiles.active() == null) return
        poller = NotificationPoller(
            api = app.api,
            baselines = app.baselines,
            listener = this,
            activeProfile = { app.profiles.active() },
        ).also { it.start(scope) }
    }

    override fun onNewQuestions(profile: KeyFile, summary: NotificationSummary) {
        Notifications.showNewQuestions(this, profile, summary)
    }

    override fun onKeyInvalid(profile: KeyFile) {
        val app = application as TamaBoxApplication
        // 401 回调携带发起轮询的 key 身份：只有它仍是当前激活站点时才清理，
        // 避免旧站点的延迟响应删掉用户刚刚切换到的新站点。
        val activeBefore = app.profiles.activeId()
        app.profiles.resetIfActive(profile.id, profile.token)
        val removed = app.profiles.profiles().none { it.id == profile.id }
        if (removed) LocalPrivacy.clearProfile(this, profile.id)
        Notifications.removeProfileNotifications(this, profile.id)
        if (app.profiles.activeId() != activeBefore) {
            Notifications.showSessionInvalid(this, app.profiles.active() != null)
        }
    }

    override fun onDestroy() {
        running = false
        Prefs.setNotificationServiceRunning(this, false)
        poller?.stop()
        poller = null
        scope.cancel()
        val app = application as TamaBoxApplication
        if (Prefs.backgroundListenerEnabled(this) && app.profiles.active() != null) {
            // 服务被系统回收后恢复 15 分钟兜底；服务存活期间由 start() 取消周期任务。
            NotificationFallback.schedule(this)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var running: Boolean = false
            private set

        fun start(context: Context) {
            val app = context.applicationContext as TamaBoxApplication
            if (!Prefs.backgroundListenerEnabled(context) || app.profiles.active() == null) {
                NotificationFallback.cancel(context)
                return
            }
            val started = runCatching {
                ContextCompat.startForegroundService(context, Intent(context, NotificationService::class.java))
            }.isSuccess
            if (started) {
                // 前台服务存活期间不叠加 15 分钟 Worker；服务 onDestroy 时再恢复兜底。
                Prefs.setNotificationServiceRunning(context, true)
                NotificationFallback.cancel(context)
            } else {
                // 系统禁止此时启动前台服务时，保留周期兜底。
                NotificationFallback.schedule(context)
            }
        }

        /** 站点切换后刷新：服务已在运行时走 onStartCommand 重启通知器。 */
        fun refresh(context: Context) {
            val app = context.applicationContext as TamaBoxApplication
            if (!Prefs.backgroundListenerEnabled(context) || app.profiles.active() == null) {
                stop(context)
                return
            }
            start(context)
        }

        fun stop(context: Context) {
            NotificationFallback.cancel(context)
            context.stopService(Intent(context, NotificationService::class.java))
        }
    }
}
