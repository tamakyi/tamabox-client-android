package one.shiroko.tamabox.client.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import one.shiroko.tamabox.client.core.KeyFiles

/**
 * 在「外部浏览器」中打开链接。
 *
 * 站点通过 App Links 验证后，隐式 ACTION_VIEW 的 https://host/_/... 会被系统再路由回本应用
 * （对未登录箱主的链接就会变成「跳浏览器 → 又回应用」的死循环）。这里显式指定一个
 * 非本应用的浏览器包名；系统没有可查询的浏览器时退回选择器。
 */
fun openInExternalBrowser(context: Context, rawUrl: String): Boolean {
    val safe = KeyFiles.allowedExternalUrl(rawUrl) ?: return false
    val uri = Uri.parse(safe)
    val base = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val pm = context.packageManager
    val resolved = runCatching { pm.queryIntentActivities(base, 0) }.getOrDefault(emptyList())
        .mapNotNull { it.activityInfo?.packageName }
        .filter { it != context.packageName }
        .distinct()
    val preferred = listOf(
        "com.android.chrome", "com.microsoft.emmx", "org.mozilla.firefox",
        "com.sec.android.app.sbrowser", "com.android.browser", "com.miui.browser",
        "com.huawei.browser", "com.heytap.browser", "com.quark.browser",
    )
    val pkg = preferred.firstOrNull { it in resolved } ?: resolved.firstOrNull()
    return try {
        if (pkg != null) {
            context.startActivity(Intent(base).setPackage(pkg))
        } else {
            context.startActivity(Intent.createChooser(base, "在浏览器中打开").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        true
    } catch (_: Exception) {
        false
    }
}
