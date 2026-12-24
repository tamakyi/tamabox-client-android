package one.shiroko.tamabox.client.core

import android.content.Context

/** 轻量本地偏好（SharedPreferences）：通知基线、后台监听开关、更新提醒去重。 */
interface BaselineStore {
    fun getLastId(profileKey: String): Long?
    fun setLastId(profileKey: String, id: Long)
    fun clear(profileKey: String)
}

class PrefsBaselineStore(context: Context) : BaselineStore {
    private val prefs = context.applicationContext.getSharedPreferences("notification_baselines", Context.MODE_PRIVATE)

    override fun getLastId(profileKey: String): Long? {
        if (!prefs.contains(profileKey)) return null
        return prefs.getLong(profileKey, 0L)
    }

    override fun setLastId(profileKey: String, id: Long) {
        prefs.edit().putLong(profileKey, id).apply()
    }

    override fun clear(profileKey: String) {
        prefs.edit().remove(profileKey).apply()
    }
}

object Prefs {
    private const val PREFS_NAME = "tamabox_client"
    private const val KEY_BACKGROUND_LISTENER = "background_listener"
    private const val KEY_PRIVACY_LOCK_SCREEN = "privacy_lock_screen"
    private const val KEY_APP_LOCK = "app_lock_enabled"
    private const val KEY_BLOCK_SCREENSHOTS = "block_screenshots"
    private const val KEY_NOTIFICATION_SERVICE_RUNNING = "notification_service_running"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun backgroundListenerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BACKGROUND_LISTENER, true)

    fun setBackgroundListenerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BACKGROUND_LISTENER, enabled).apply()
    }

    /** 锁屏隐藏通知内容：开启后锁屏只显示通用提示，不显示提问正文与站点名。默认关闭。 */
    fun privacyLockScreenEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PRIVACY_LOCK_SCREEN, false)

    fun setPrivacyLockScreenEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PRIVACY_LOCK_SCREEN, enabled).apply()
    }

    /** 应用锁：启动或从后台返回时需要指纹/人脸/锁屏密码验证。默认关闭。 */
    fun appLockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_APP_LOCK, false)

    fun setAppLockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_APP_LOCK, enabled).apply()
    }

    /** 防截屏：FLAG_SECURE 阻止截屏/录屏，并让最近任务卡片显示空白。默认关闭。 */
    fun blockScreenshotsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_SCREENSHOTS, false)

    fun setBlockScreenshotsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLOCK_SCREENSHOTS, enabled).apply()
    }

    /** 通知前台服务是否存活（供兜底 Worker 与服务互斥；新进程启动时复位）。 */
    fun notificationServiceRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATION_SERVICE_RUNNING, false)

    fun setNotificationServiceRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATION_SERVICE_RUNNING, running).apply()
    }

    fun updateNoticeState(context: Context): String = prefs(context).getString("update_notice_state", "") ?: ""

    fun setUpdateNoticeState(context: Context, state: String) {
        prefs(context).edit().putString("update_notice_state", state).apply()
    }

    // ── 回答 / 私聊草稿（按站点与题目/会话隔离，本地明文保存以便异常退出后恢复） ──
    private const val KEY_DRAFT_PREFIX = "draft_"
    private const val DRAFT_PREFS_NAME = "tamabox_drafts"

    private fun draftPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(DRAFT_PREFS_NAME, Context.MODE_PRIVATE)

    fun draft(context: Context, key: String): String {
        val name = KEY_DRAFT_PREFIX + key
        // 兼容旧版把草稿写在主 prefs 里的数据，读到后顺手迁移到独立文件。
        draftPrefs(context).getString(name, null)?.let { return it }
        val legacy = prefs(context).getString(name, null) ?: return ""
        draftPrefs(context).edit().putString(name, legacy).apply()
        prefs(context).edit().remove(name).apply()
        return legacy
    }

    fun setDraft(context: Context, key: String, text: String) {
        val name = KEY_DRAFT_PREFIX + key
        val editor = draftPrefs(context).edit()
        if (text.isEmpty()) editor.remove(name)
        else editor.putString(name, text.take(20_000))
        editor.apply()
    }

    fun clearDraft(context: Context, key: String) {
        val name = KEY_DRAFT_PREFIX + key
        draftPrefs(context).edit().remove(name).apply()
        prefs(context).edit().remove(name).apply()
    }
}
