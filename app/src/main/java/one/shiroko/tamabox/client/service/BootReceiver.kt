package one.shiroko.tamabox.client.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import one.shiroko.tamabox.client.core.Prefs

/** 开机后仅在用户开启「后台监听」且存在激活站点时恢复前台监听服务。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (Prefs.backgroundListenerEnabled(context)) {
            NotificationService.start(context)
        }
    }
}
