package one.shiroko.tamabox.client.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.delay
import one.shiroko.tamabox.client.ClientInfo
import one.shiroko.tamabox.client.core.KeyFiles

@Composable
fun TamaBoxApp(controller: AppController) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // 统一避让系统栏与挖孔（Android 15+ 强制 edge-to-edge）。键盘由 adjustResize 处理，
        // 这里不并入 ime，避免与窗口 resize 叠加。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            when (val s = controller.screen) {
                is Screen.Onboarding -> OnboardingScreen(controller)
                is Screen.WebLogin -> WebLoginScreen(controller)
                is Screen.Web -> WebScreen(controller)
                is Screen.Profiles -> ProfilesScreen(controller)
                is Screen.Settings -> SettingsScreen(controller)
                is Screen.Scan -> ScanScreen(controller, s.server)
                is Screen.ShareAsk -> ShareAskScreen(controller, s)
                is Screen.QrScanner -> QrScannerScreen(
                    onScanned = { controller.onQrScanned(it) },
                    onClose = { controller.closeQrScanner() },
                )
            }
            // 应用锁遮罩：盖住全部内容并拦截点击/返回，解锁后才恢复操作。
            if (controller.locked) {
                LockScreen(controller)
            }
        }
    }
}

@Composable
private fun LockScreen(c: AppController) {
    var prompted by remember { mutableStateOf(false) }
    LaunchedEffect(c.locked) {
        if (c.locked && !prompted) {
            prompted = true
            c.requestUnlock()
        }
    }
    BackHandler(enabled = true) { }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("狼的提问箱", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
            Text("应用已锁定", style = MaterialTheme.typography.titleMedium)
            Text(
                "需要验证指纹、人脸或锁屏密码后才能查看内容。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (c.unlockMessage.isNotEmpty()) {
                Text(c.unlockMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { c.requestUnlock() }, modifier = Modifier.fillMaxWidth()) { Text("解锁") }
        }
    }
}

@Composable
private fun ShareAskScreen(c: AppController, s: Screen.ShareAsk) {
    BackHandler { c.cancelShareAsk() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("分享到提问箱", style = MaterialTheme.typography.titleLarge)
        if (c.statusMessage.isNotEmpty()) {
            Text(c.statusMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.text.isNotBlank()) {
                    Text("提问内容", fontWeight = FontWeight.Medium)
                    Text(s.text, style = MaterialTheme.typography.bodyMedium, maxLines = 8)
                }
                if (s.imageUri != null) {
                    Text(
                        "附带图片：${s.imageName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "打开提问页后内容会自动填入提问框，确认无误再点提交。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text("选择要提问的站点", fontWeight = FontWeight.Medium)
        c.profiles.forEach { p ->
            val selected = p.id == c.shareTargetId
            Card(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { c.selectShareTarget(p.id) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = { c.selectShareTarget(p.id) })
                    Column(Modifier.weight(1f)) {
                        Text(p.device.ifEmpty { "未命名设备" }, fontWeight = FontWeight.Medium)
                        Text(KeyFiles.hostOf(p.server), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Button(
            onClick = { c.confirmShareAsk() },
            enabled = !c.busy && c.shareTargetId.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (c.busy) "正在准备…" else "打开提问页并填入") }
        OutlinedButton(onClick = { c.cancelShareAsk() }, modifier = Modifier.fillMaxWidth()) { Text("取消") }
    }
}

@Composable
private fun OnboardingScreen(c: AppController) {
    var server by rememberSaveable { mutableStateOf("https://box.shiroko.one") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("狼的提问箱", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
        Text("Android 客户端", style = MaterialTheme.typography.bodyMedium)
        if (c.statusMessage.isNotEmpty()) {
            Text(c.statusMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(
            value = server,
            onValueChange = { server = it },
            label = { Text("站点地址（https）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { c.openWebLogin(server) },
            enabled = !c.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("网页登录并导出密钥（推荐）") }
        OutlinedButton(onClick = { c.pickKeyFile() }, modifier = Modifier.fillMaxWidth()) {
            Text("导入 .tbkey 密钥文件")
        }
        OutlinedButton(onClick = { c.openScan(server) }, modifier = Modifier.fillMaxWidth()) {
            Text("扫码授权登录")
        }
        OutlinedButton(onClick = { c.openQrScanner() }, modifier = Modifier.fillMaxWidth()) {
            Text("扫码打开提问箱")
        }
        Text(
            "说明：在已登录的浏览器里打开站点 →「防护设置 → 客户端登录」导出密钥时，客户端会自动保存，无需下载文件。登录后也会在该处显示「客户端设置」按钮（后台提醒、检查更新、站点管理）。",
            style = MaterialTheme.typography.bodySmall,
        )
        if (c.profiles.isNotEmpty() && c.activeId.isNotEmpty()) {
            TextButton(onClick = { c.backToWeb() }) { Text("返回当前站点") }
        }
    }
}

@Composable
private fun WebScreen(c: AppController) {
    BackHandler {
        if (!c.goBackInWeb()) {
            // 根页面：保留当前状态（不退出应用）
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c.webView().also { c.attachWebView(it) } },
        )
        // 冷启动/重新登录用密钥换会话期间：WebView 里还是空白，盖一层加载提示。
        if (c.webLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("正在登录站点…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (c.webError.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("无法打开站点", style = MaterialTheme.typography.titleMedium)
                    Text(c.webError, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { c.openActiveSite() }) { Text("重试") }
                    OutlinedButton(onClick = { c.openSettings() }) { Text("客户端设置") }
                }
            }
        }
        // 原生设置的入口由注入脚本放到站点「设置 → 防护设置 → 客户端登录」小节里，
        // 不在页面上常驻悬浮按钮（会挡住题目页右下角的「标记为已读」等按钮）。
    }
}

@Composable
private fun WebLoginScreen(c: AppController) {
    BackHandler { c.cancelWebLogin() }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("登录并导出密钥", style = MaterialTheme.typography.titleMedium)
                Text(
                    "登录后在「防护设置 → 客户端登录」点导出，客户端自动保存密钥",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = { c.cancelWebLogin() }) { Text("取消") }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c.webView().also { c.attachWebView(it) } },
        )
    }
}

@Composable
private fun ProfilesScreen(c: AppController) {
    BackHandler { c.backToWeb() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("站点管理", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { c.backToWeb() }) { Text("返回") }
        }
        if (c.statusMessage.isNotEmpty()) {
            Text(c.statusMessage, color = MaterialTheme.colorScheme.error)
        }
        if (c.profiles.isEmpty()) {
            Text("还没有保存的站点。", style = MaterialTheme.typography.bodyMedium)
        }
        c.profiles.forEach { p ->
            val isActive = p.id == c.activeId
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            p.device.ifEmpty { "未命名设备" },
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (isActive) {
                            Text("当前", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(KeyFiles.hostOf(p.server), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) {
                            OutlinedButton(onClick = { c.activateSite(p.id) }) { Text("切换") }
                        }
                        OutlinedButton(onClick = { c.deleteSite(p.id) }) { Text("删除") }
                    }
                }
            }
        }
        Button(onClick = { c.addSite() }, modifier = Modifier.fillMaxWidth()) { Text("添加站点") }
    }
}

@Composable
private fun SettingsScreen(c: AppController) {
    val context = LocalContext.current
    BackHandler { c.backToWeb() }
    LaunchedEffect(Unit) { c.refreshSystemStatus() }
    val active = c.profiles.firstOrNull { it.id == c.activeId }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设置", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { c.backToWeb() }) { Text("返回") }
        }
        if (c.statusMessage.isNotEmpty()) {
            Text(c.statusMessage, color = MaterialTheme.colorScheme.error)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("当前站点", fontWeight = FontWeight.Medium)
                Text(active?.device?.ifEmpty { "未命名设备" } ?: "未登录", style = MaterialTheme.typography.bodyMedium)
                Text(active?.let { KeyFiles.hostOf(it.server) } ?: "—", style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("后台监听新提问", fontWeight = FontWeight.Medium)
                    Text(
                        "常驻通知以保持实时提醒；关闭后不发新提问通知，但可省电",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = c.backgroundListener, onCheckedChange = { c.updateBackgroundListener(it) })
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("锁屏隐藏通知内容", fontWeight = FontWeight.Medium)
                        Text(
                            "锁屏时只显示「收到新提问」，不显示提问正文与站点名",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = c.privacyLockScreen,
                        onCheckedChange = { c.updatePrivacyLockScreen(it) },
                    )
                }
                Text(
                    "每个站点使用独立通知渠道（「新提问 · 站点名」），可在系统通知设置里单独静音某个站点。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { c.openNotificationSettings() }) { Text("打开系统通知设置") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("应用锁", fontWeight = FontWeight.Medium)
                        Text(
                            "打开应用，或切到后台超过 30 秒后返回，需要指纹 / 人脸 / 锁屏密码验证",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = c.appLockEnabled,
                        enabled = c.biometricAvailable,
                        onCheckedChange = { c.updateAppLock(it) },
                    )
                }
                if (!c.biometricAvailable) {
                    Text(
                        "设备未设置锁屏，无法启用应用锁。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("禁止截屏与最近任务预览", fontWeight = FontWeight.Medium)
                        Text(
                            "开启后无法截屏 / 录屏，最近任务里显示空白卡片（立即生效）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = c.blockScreenshots,
                        onCheckedChange = { c.updateBlockScreenshots(it) },
                    )
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("后台保活", fontWeight = FontWeight.Medium)
                Text(
                    if (c.batteryOptimizationIgnored) {
                        "电池优化：已忽略，系统省电时不会限制后台连接。"
                    } else {
                        "电池优化：未忽略，系统省电时可能暂停后台连接。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (c.batteryOptimizationIgnored) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                if (!c.batteryOptimizationIgnored) {
                    Button(onClick = { c.requestIgnoreBatteryOptimization() }) { Text("关闭电池优化") }
                }
                Text(
                    if (c.notificationsAllowed) {
                        "通知权限：已开启。"
                    } else {
                        "通知权限：未开启，收不到新提问提醒。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (c.notificationsAllowed) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                if (!c.notificationsAllowed) {
                    OutlinedButton(onClick = { c.openNotificationSettings() }) { Text("通知设置") }
                }
                Text(
                    "若仍被系统杀后台，请到「应用信息 → 耗电管理 / 自启动」允许后台运行（各厂商名称不同）。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { c.openAppDetails() }) { Text("打开应用信息") }
                Text(
                    "兜底：系统每 15 分钟调度一次检查新提问（需联网，前台服务正常时不重复提醒）。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("客户端更新", fontWeight = FontWeight.Medium)
                if (c.updateMessage.isNotEmpty()) {
                    Text(c.updateMessage, style = MaterialTheme.typography.bodySmall)
                }
                val snap = c.updateSnapshot
                if (c.updateBusy && snap != null) {
                    if (snap.percent in 0..100) {
                        LinearProgressIndicator(
                            progress = { snap.percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { c.checkUpdate() }, enabled = !c.busy && !c.updateBusy) { Text("检查更新") }
                    val st = c.updateStatus
                    if (c.updateReady) {
                        Button(onClick = { c.installUpdate() }, enabled = !c.updateBusy) { Text("安装更新") }
                    } else if (st != null && st.updateAvailable && st.downloadUrl.isNotEmpty()) {
                        OutlinedButton(onClick = { c.downloadUpdate() }, enabled = !c.updateBusy) {
                            Text("下载更新 ${st.latest}")
                        }
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("关于", fontWeight = FontWeight.Medium)
                Text("客户端版本：${ClientInfo.versionName()}", style = MaterialTheme.typography.bodySmall)
                val wvVersion = webViewVersion(context)
                Text("WebView 内核：$wvVersion", style = MaterialTheme.typography.bodySmall)
                val wvMajor = wvVersion.substringBefore('.').toIntOrNull() ?: 0
                if (wvMajor in 1 until 111) {
                    Text(
                        "WebView 内核低于 111，站点使用的 color-mix() 等样式可能无法显示，请更新系统 WebView / Chrome。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(4.dp))
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { c.openActiveSite() }) { Text("重新登录当前站点") }
                OutlinedButton(onClick = { c.openProfiles() }) { Text("站点管理") }
                OutlinedButton(onClick = { c.addSite() }) { Text("添加站点") }
                OutlinedButton(onClick = { c.openQrScanner() }) { Text("扫码打开提问箱") }
            }
        }
    }
}

private fun webViewVersion(context: Context): String {
    val pkg = runCatching { WebViewCompat.getCurrentWebViewPackage(context) }.getOrNull()
    return pkg?.versionName ?: "未知"
}

@Composable
private fun ScanScreen(c: AppController, server: String) {
    val context = LocalContext.current
    BackHandler { c.cancelScan() }
    val st = c.scanState
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("扫码授权登录", style = MaterialTheme.typography.titleLarge)
        Text("站点：$server", style = MaterialTheme.typography.bodySmall)

        if (st == null || st.loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                Text("正在生成二维码…", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            val qr = remember(st.qrPngBase64) { decodeQr(st.qrPngBase64) }
            val terminal = st.terminal
            if (qr != null && terminal.isEmpty()) {
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(st.expiresAtMs) {
                    while (true) {
                        now = System.currentTimeMillis()
                        delay(500)
                    }
                }
                val remain = ((st.expiresAtMs - now) / 1000).coerceAtLeast(0)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = qr,
                        contentDescription = "扫码授权二维码",
                        modifier = Modifier
                            .size(260.dp)
                            .background(Color.White, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    )
                }
                Text(
                    "用已登录本站的另一台设备扫码，或在浏览器打开确认页并确认授权。剩余 $remain 秒",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (st.hint.isNotEmpty()) {
                    Text(st.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { openScanUrl(context, st.url) }, enabled = st.url.isNotEmpty()) {
                        Text("在浏览器打开确认页")
                    }
                    OutlinedButton(onClick = { copyScanUrl(context, st.url) }, enabled = st.url.isNotEmpty()) {
                        Text("复制链接")
                    }
                }
                Text(
                    "只有一台设备时：点「在浏览器打开确认页」，在浏览器里登录站点并确认授权，再切回本应用即可。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { c.restartScan() }) { Text("重新获取二维码") }
            } else {
                val approved = terminal == "approved"
                Text(
                    st.hint.ifEmpty { "扫码授权失败" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (approved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (approved) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("正在登录站点…", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (!st.loading) {
                    Button(onClick = { c.restartScan() }) { Text("重新获取二维码") }
                }
            }
        }
        OutlinedButton(onClick = { c.cancelScan() }) { Text("返回") }
    }
}

private fun decodeQr(base64: String): ImageBitmap? = runCatching {
    if (base64.isEmpty()) return null
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

private fun openScanUrl(context: Context, url: String) {
    if (url.isEmpty()) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
    }
}

private fun copyScanUrl(context: Context, url: String) {
    if (url.isEmpty()) return
    try {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("TamaBox 授权链接", url))
        Toast.makeText(context, "已复制确认页链接", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show()
    }
}
