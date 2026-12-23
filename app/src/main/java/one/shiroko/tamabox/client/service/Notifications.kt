package one.shiroko.tamabox.client.service

import android.annotation.SuppressLint
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import one.shiroko.tamabox.client.MainActivity
import one.shiroko.tamabox.client.R
import one.shiroko.tamabox.client.core.KeyFile
import one.shiroko.tamabox.client.core.KeyFiles
import one.shiroko.tamabox.client.core.NotificationSummary
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.notificationProfileKey

/** 通知渠道与通知构建（标题/正文格式移植自桌面端 notifications.go 的 formatQuestionNotification）。 */
object Notifications {
    const val CHANNEL_NEW_QUESTIONS = "new_questions"
    const val CHANNEL_LISTENER = "listener"
    const val CHANNEL_UPDATES = "updates"
    const val LISTENER_NOTIFICATION_ID = 1001

    const val EXTRA_PROFILE_ID = "profile_id"
    const val EXTRA_TARGET_URL = "target_url"

    private const val APP_TITLE = "狼的提问箱"
    private const val PRIVACY_PUBLIC_TEXT = "收到新提问，解锁后查看"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        // 兼容旧版本已发出的通知；新版本每个站点使用独立渠道（见 ensureProfileChannel）。
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_NEW_QUESTIONS, "新提问", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "有人提出新提问时提醒，点击直达对应题目"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_LISTENER, "后台监听", NotificationManager.IMPORTANCE_LOW).apply {
                description = "常驻通知：保持后台连接以接收新提问"
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, "客户端更新与提示", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "客户端版本更新、登录失效等提示"
            },
        )
    }

    /** 站点显示名：优先使用设备名（导出密钥时填写），没有则退回到站点域名。 */
    fun profileLabel(profile: KeyFile): String {
        val device = profile.device.trim()
        if (device.isNotEmpty()) return device
        val host = runCatching { KeyFiles.hostOf(profile.server) }.getOrDefault("")
        return host.ifEmpty { "未命名站点" }
    }

    /** 每个站点一个独立通知渠道，用户可在系统通知设置里单独静音某个站点。 */
    fun channelIdFor(profileId: String): String {
        val cleaned = profileId.trim()
            .map { ch -> if (ch.isLetterOrDigit() || ch == '_') ch else '_' }
            .joinToString("")
            .trim('_')
            .take(24)
        val suffix = cleaned.ifEmpty { profileId.hashCode().toUInt().toString(16) }
        return "${CHANNEL_NEW_QUESTIONS}_$suffix"
    }

    private fun ensureProfileChannel(context: Context, profile: KeyFile): String {
        val profileKey = notificationProfileKey(profile)
        val id = channelIdFor(profileKey)
        val label = profileLabel(profile)
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching {
            nm?.createNotificationChannel(
                NotificationChannel(id, "新提问 · $label", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "站点「$label」有人提出新提问时提醒，点击直达对应题目"
                },
            )
        }
        return id
    }

    private fun notificationTag(profile: KeyFile): String = notificationProfileKey(profile)

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** 前台服务常驻通知（Android 13+ 用户无法划掉，属于规范要求）。 */
    fun buildListenerNotification(context: Context, deviceLabel: String): android.app.Notification {
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val privacy = Prefs.privacyLockScreenEnabled(context)
        val text = if (deviceLabel.isBlank() || privacy) "后台接收新提问并通知" else "站点：$deviceLabel"
        val builder = NotificationCompat.Builder(context, CHANNEL_LISTENER)
            .setSmallIcon(R.drawable.ic_stat_tamabox)
            .setContentTitle("正在监听新提问")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
        if (privacy) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            builder.setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_LISTENER)
                    .setSmallIcon(R.drawable.ic_stat_tamabox)
                    .setContentTitle("正在监听新提问")
                    .setContentText("后台接收新提问并通知")
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setLocalOnly(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setContentIntent(open)
                    .build(),
            )
        }
        return builder.build()
    }

    /** 标题/正文与桌面端完全一致，方便用户在两端口径一致。 */
    fun formatQuestionNotification(summary: NotificationSummary): Pair<String, String> {
        val content = summary.latest?.content?.trim().orEmpty().ifEmpty { "（无文字内容）" }
        return when {
            summary.count > 1L -> "$APP_TITLE · 收到 ${summary.count} 条新提问" to "最新一条：$content"
            summary.latest?.isPrivate == true -> "$APP_TITLE · 新的私密提问" to content
            else -> "$APP_TITLE · 收到新提问" to content
        }
    }

    @SuppressLint("MissingPermission")
    fun showNewQuestions(context: Context, profile: KeyFile, summary: NotificationSummary) {
        if (!canPostNotifications(context)) return
        val channelId = ensureProfileChannel(context, profile)
        val (title, body) = formatQuestionNotification(summary)
        val privacy = Prefs.privacyLockScreenEnabled(context)
        val link = summary.latest?.link.orEmpty()
        val profileId = profile.id.ifEmpty { notificationProfileKey(profile) }
        val tap = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_PROFILE_ID, profileId)
            if (link.isNotEmpty()) putExtra(EXTRA_TARGET_URL, profile.server.trimEnd('/') + link)
        }
        val id = notificationId(summary)
        // requestCode 必须按站点区分：PendingIntent 匹配忽略 extras，若两个站点同一题目 ID
        // 共用 requestCode，后发的会覆盖先发通知的跳转参数（点到别站题目）。
        val pending = PendingIntent.getActivity(
            context,
            pendingRequestCode(profile, id),
            tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_tamabox)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setLocalOnly(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pending)
        if (privacy) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            val publicVersion = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_tamabox)
                .setContentTitle(APP_TITLE)
                .setContentText(PRIVACY_PUBLIC_TEXT)
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pending)
                .build()
            builder.setPublicVersion(publicVersion)
        }
        runCatching { NotificationManagerCompat.from(context).notify(notificationTag(profile), id, builder.build()) }
    }

    @SuppressLint("MissingPermission")
    fun showSessionInvalid(context: Context, hasRemainingSite: Boolean) {
        if (!canPostNotifications(context)) return
        val title = APP_TITLE
        val body = if (hasRemainingSite) {
            "当前站点登录已失效，已切换到其他站点。"
        } else {
            "客户端登录已失效，请重新导入密钥文件或扫码授权登录。"
        }
        val open = PendingIntent.getActivity(
            context,
            9001,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_tamabox)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setLocalOnly(true)
            .setContentIntent(open)
        if (Prefs.privacyLockScreenEnabled(context)) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            builder.setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_UPDATES)
                    .setSmallIcon(R.drawable.ic_stat_tamabox)
                    .setContentTitle(title)
                    .setContentText("客户端登录状态有变化，请打开应用查看。")
                    .setAutoCancel(true)
                    .setLocalOnly(true)
                    .setContentIntent(open)
                    .build(),
            )
        }
        runCatching { NotificationManagerCompat.from(context).notify(9001, builder.build()) }
    }

    /** 站点被删除 / 密钥失效时：清掉该站点已弹出的通知并删除其独立渠道。 */
    fun removeProfileNotifications(context: Context, profileId: String) {
        if (profileId.isBlank()) return
        runCatching {
            val nm = NotificationManagerCompat.from(context)
            for (active in nm.activeNotifications) {
                if (active.tag == profileId) nm.cancel(active.tag, active.id)
            }
        }
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(channelIdFor(profileId))
        }
    }

    private fun pendingRequestCode(profile: KeyFile, id: Int): Int =
        (notificationProfileKey(profile).hashCode() * 31 + id) and 0x7fffffff

    private fun notificationId(summary: NotificationSummary): Int =
        (2000 + ((summary.latest?.id ?: summary.latestId) % 100000L)).toInt()
}
