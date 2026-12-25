package one.shiroko.tamabox.client.ui

import android.content.Context
import one.shiroko.tamabox.client.TamaBoxApplication
import one.shiroko.tamabox.client.core.Prefs

/**
 * 站点被删除或密钥失效时的本地隐私清理：
 * - 按 profileId 删除回答/追问/私聊草稿（SharedPreferences tamabox_drafts 与旧版主 prefs 副本）；
 * - 清空共享 OkHttp 磁盘缓存（Cache.evictAll 线程安全；缓存不按站点隔离，整体清空最稳妥）；
 * - 清空图片内存/磁盘缓存（ImageStore.clearAll 线程安全，不区分站点）。
 *
 * 网络缓存清空失败不影响已完成的密钥删除与草稿清理；每一步相互独立、尽力而为。
 */
object LocalPrivacy {
    fun clearProfile(context: Context, profileId: String) {
        if (profileId.isBlank()) return
        runCatching { Prefs.clearDraftsForProfile(context.applicationContext, profileId) }
        val app = context.applicationContext as? TamaBoxApplication
        runCatching { app?.http?.cache?.evictAll() }
        runCatching { ImageStore.clearAll() }
    }
}
