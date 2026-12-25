package one.shiroko.tamabox.client.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import one.shiroko.tamabox.client.TamaBoxApplication
import one.shiroko.tamabox.client.core.KeyInvalidException
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.notificationProfileKey
import one.shiroko.tamabox.client.ui.LocalPrivacy
import java.util.concurrent.TimeUnit

/**
 * WorkManager 兜底轮询：前台服务被系统回收或进程被冻结时，每 15 分钟检查一次新提问。
 *
 * 语义与 NotificationPoller 的降级轮询保持一致：
 * - 第一次只写基线不弹通知；只在最新 ID > 基线时弹一次并推进基线；
 * - 401 才清理失效站点并提示，网络错误/503 保留密钥（交给下次重试）；
 * - 与 SSE/轮询共用同一份基线，重复到达会覆盖同一通知（通知 ID 由题目 ID 决定）。
 */
class NotificationFallbackWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TamaBoxApplication
        if (!Prefs.backgroundListenerEnabled(applicationContext)) return Result.success()
        // 前台服务存活时由 SSE/30s 轮询负责通知，Worker 不重复请求同一端点。
        if (NotificationService.running || Prefs.notificationServiceRunning(applicationContext)) {
            return Result.success()
        }
        val key = app.profiles.active() ?: return Result.success()
        val profileKey = notificationProfileKey(key)
        val after = app.baselines.getLastId(profileKey)
        return try {
            val summary = app.api.pollNotifications(key.server, key.token, after)
            if (after == null) {
                app.baselines.setLastId(profileKey, summary.latestId)
                return Result.success()
            }
            if (summary.count > 0 && summary.latest != null && summary.latest.id > after) {
                Notifications.showNewQuestions(applicationContext, key, summary)
                app.baselines.setLastId(profileKey, maxOf(summary.latestId, summary.latest.id))
            } else if (summary.latestId in 0 until after) {
                // 站点数据被清理/重建导致 ID 回退：同步基线。
                app.baselines.setLastId(profileKey, summary.latestId)
            }
            Result.success()
        } catch (e: KeyInvalidException) {
            app.baselines.clear(profileKey)
            // 只清理本次轮询实际使用的那一把 key；旧 key 的 401 不能误删后来激活的新站点。
            val activeBefore = app.profiles.activeId()
            app.profiles.resetIfActive(key.id, key.token)
            val removed = app.profiles.profiles().none { it.id == key.id }
            if (removed) LocalPrivacy.clearProfile(applicationContext, key.id)
            Notifications.removeProfileNotifications(applicationContext, key.id)
            if (app.profiles.activeId() != activeBefore) {
                Notifications.showSessionInvalid(applicationContext, app.profiles.active() != null)
            }
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

object NotificationFallback {
    private const val UNIQUE_NAME = "tamabox_notification_fallback"
    private const val INTERVAL_MINUTES = 15L

    /** 开启后台监听且有激活站点时注册周期任务；否则取消。重复调用幂等。 */
    fun schedule(context: Context) {
        val app = context.applicationContext as TamaBoxApplication
        if (!Prefs.backgroundListenerEnabled(context) || app.profiles.active() == null) {
            cancel(context)
            return
        }
        val request = PeriodicWorkRequestBuilder<NotificationFallbackWorker>(
            INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        runCatching {
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME) }
    }
}
