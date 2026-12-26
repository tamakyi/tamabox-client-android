package one.shiroko.tamabox.client.ui

import android.Manifest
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
    val s = controller.screen
    val forceUpdate = controller.forceUpdateRequired
    val canGoBack = when (s) {
        is Screen.Onboarding -> false
        is Screen.Scan -> true
        is Screen.ShareAsk -> true
        is Screen.QrScanner -> true
        // 提问列表处于多选模式时，返回键应先退出多选而不是直接退出 App。
        is Screen.Main -> controller.tab != TAB_QUESTIONS || controller.questionSelectionMode
        else -> true
    }
    BackHandler(enabled = canGoBack && !controller.locked && !forceUpdate) {
        if (s is Screen.Scan) controller.cancelScan()
        else if (s is Screen.ShareAsk) controller.cancelShareAsk()
        else if (s is Screen.QrScanner) controller.closeQrScanner()
        else controller.goBack()
    }
    // 强制更新时返回键同样无效：只能更新，或使用页面上的「退出应用」。
    BackHandler(enabled = forceUpdate) { }
    CompositionLocalProvider(
        LocalExternalLinkHandler provides { url -> controller.openExternal(Uri.parse(url)) },
    ) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // 统一避让系统栏与挖孔（Android 15+ 强制 edge-to-edge）；键盘由 adjustResize 处理。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            when (s) {
                is Screen.Onboarding -> OnboardingScreen(controller)
                is Screen.Main -> MainScaffold(controller)
                is Screen.QuestionDetail -> QuestionDetailScreen(controller, s.id)
                is Screen.ChatDetail -> ChatDetailScreen(controller)
                is Screen.VoteDetail -> VoteDetailScreen(controller)
                is Screen.VoteEdit -> VoteEditScreen(controller, s.id)
                is Screen.Insights -> InsightsScreen(controller)
                is Screen.Settings -> SettingsScreen(controller)
                is Screen.VisitorBox -> VisitorBoxScreen(controller, s)
                is Screen.VisitorQuestion -> VisitorQuestionScreen(controller, s)
                is Screen.VisitorVote -> VisitorVoteScreen(controller, s)
                is Screen.Scan -> ScanScreen(controller, s.server)
                is Screen.ShareAsk -> ShareAskScreen(controller, s)
                is Screen.QrScanner -> QrScannerScreen(
                    onScanned = { controller.onQrScanned(it) },
                    onClose = { controller.closeQrScanner() },
                )
            }
            if (controller.locked) {
                LockScreen(controller)
            }
            if (forceUpdate) {
                ForceUpdateScreen(controller)
            } else {
                if (!controller.locked) ImageViewerHost()
                controller.editConflictPrompt?.let { prompt ->
                    AlertDialog(
                        onDismissRequest = { controller.dismissEditConflict() },
                        title = { Text(prompt.title) },
                        text = { Text(prompt.message) },
                        confirmButton = {
                            TextButton(onClick = { controller.resolveConflictOverwrite() }) {
                                Text("用我的修改覆盖")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { controller.resolveConflictLoadLatest() }) {
                                Text("放弃并加载最新")
                            }
                        },
                    )
                }
            }
        }
    }
    }
}

/**
 * 强制更新页：检测到新版本（或站点宣告当前版本不再受支持）时覆盖整个应用，
 * 只能下载/安装更新或退出；返回键与底层界面触摸均被拦截。
 */
@Composable
private fun ForceUpdateScreen(c: AppController) {
    val st = c.updateStatus ?: return
    val target = st.latest.ifBlank { st.min }
    val snap = c.updateSnapshot
    val title = when {
        st.unsupported && st.updateAvailable -> "当前版本已不再受支持"
        st.unsupported -> "当前版本已不再受支持"
        else -> "发现新版本"
    }
    val message = when {
        st.unsupported && st.updateAvailable ->
            "当前版本 ${st.current} 已不再受支持。请更新到 $target 后继续使用。"
        st.unsupported ->
            "当前版本 ${st.current} 已不再受支持。请更新到 ${target.ifBlank { "最新版本" }} 后继续使用。"
        else ->
            "当前版本 ${st.current} 存在已知问题，请更新到 $target 后继续使用。"
    }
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
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                )
            }
            Text("需要更新", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            TCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("当前版本", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.current.ifBlank { ClientInfo.versionName() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("需要更新到", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(target.ifBlank { "最新版本" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (c.updateBusy && snap != null) {
                    if (snap.percent in 0..100) {
                        LinearProgressIndicator(progress = { snap.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                if (c.updateMessage.isNotBlank()) {
                    Text(c.updateMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (c.updateReady) {
                Button(
                    onClick = { c.installUpdate() },
                    enabled = !c.updateBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text("安装更新") }
            } else if (st.downloadUrl.isNotBlank()) {
                Button(
                    onClick = { c.downloadUpdate() },
                    enabled = !c.updateBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(if (c.updateBusy) "正在准备更新…" else "立即更新到 $target")
                }
            }
            OutlinedButton(
                onClick = { c.exitApp() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) { Text("退出应用") }
            TextButton(
                onClick = { c.checkUpdate() },
                enabled = !c.busy && !c.updateBusy,
            ) { Text("重新检查更新") }
            Text(
                "必须先更新到最新版本才能继续使用。如已下载但尚未安装，请点击「安装更新」；如已安装，请重新打开应用。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MainScaffold(c: AppController) {
    // “我的”滚动位置保存在控制器里：进入站点管理（独立 Screen）再返回也保留位置。
    val meScrollState = c.meScrollState
    val items = listOf(
        Triple(TAB_QUESTIONS, AppIcons.Question, "提问"),
        Triple(TAB_CHATS, AppIcons.Chat, "私聊"),
        Triple(TAB_VOTES, AppIcons.Poll, "投票"),
        Triple(TAB_EXPLORE, AppIcons.Compass, "探索"),
        Triple(TAB_ME, AppIcons.Person, "我的"),
    )
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    for ((index, icon, label) in items) {
                        val badgeCount = if (index == TAB_QUESTIONS) c.questionStats?.unread ?: 0L else 0L
                        val showUpdateBadge = index == TAB_ME && c.updateStatus?.updateAvailable == true
                        NavigationBarItem(
                            selected = c.tab == index,
                            onClick = { c.selectTab(index) },
                            icon = {
                                BadgedBox(badge = {
                                    when {
                                        badgeCount > 0 -> Badge {
                                            Text(if (badgeCount > 99) "99+" else badgeCount.toString(), style = MaterialTheme.typography.labelSmall)
                                        }
                                        showUpdateBadge -> Badge { Text("新", style = MaterialTheme.typography.labelSmall) }
                                    }
                                }) {
                                    Icon(icon, contentDescription = label, modifier = Modifier.size(23.dp))
                                }
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            when (c.tab) {
                TAB_QUESTIONS -> QuestionsScreen(c)
                TAB_CHATS -> ChatsScreen(c)
                TAB_VOTES -> VotesScreen(c)
                TAB_EXPLORE -> ExploreScreen(c)
                TAB_ME -> MeScreen(c, meScrollState)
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
            Box(
                modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            }
            Text("狼的提问箱", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("应用已锁定", style = MaterialTheme.typography.titleMedium)
            Text(
                "需要验证指纹、人脸或锁屏密码后才能查看内容。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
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
    Column(Modifier.fillMaxSize()) {
        AppTopBar("分享到提问箱", onBack = { c.cancelShareAsk() })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (c.statusMessage.isNotEmpty()) {
                Text(c.statusMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            TCard {
                if (s.text.isNotBlank()) {
                    SectionTitle("提问内容")
                    Text(s.text, style = MaterialTheme.typography.bodyMedium, maxLines = 8)
                }
                if (s.imageUri != null) {
                    Text("附带图片：${s.imageName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "确认后会复制提问文字（图片会压缩保存到下载目录），并用系统浏览器打开该站点的提问页；客户端内不加载网页。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SectionTitle("选择要提问的站点")
            c.profiles.forEach { p ->
                val selected = p.id == c.shareTargetId
                TCard(
                    onClick = { c.selectShareTarget(p.id) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = { c.selectShareTarget(p.id) })
                        Column(Modifier.weight(1f)) {
                            Text(p.device.ifEmpty { "未命名设备" }, fontWeight = FontWeight.Medium)
                            Text(KeyFiles.hostOf(p.server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Button(
                onClick = { c.confirmShareAsk() },
                enabled = !c.busy && c.shareTargetId.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) { Text(if (c.busy) "正在准备…" else "复制内容并打开发问页") }
            OutlinedButton(onClick = { c.cancelShareAsk() }, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun OnboardingScreen(c: AppController) {
    var server by rememberSaveable { mutableStateOf("https://box.shiroko.one") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                modifier = Modifier.size(58.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                AppLogo(Modifier.size(58.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("狼的提问箱", style = MaterialTheme.typography.headlineMedium)
                Text("Android 原生客户端 · API 直连", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            "提问、回答、私聊、投票、探索与洞察全部通过服务端原生 API 完成，不再加载网页资源。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (c.statusMessage.isNotEmpty()) {
            MessageCard(c.statusMessage, isError = true)
        }
        TCard {
            SectionTitle("登录站点")
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text("站点地址（https）") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { c.openScan(server) },
                enabled = !c.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) { Text("扫码授权登录") }
            OutlinedButton(
                onClick = { c.pickKeyFile() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("导入 .tbkey 密钥文件") }
            TextButton(onClick = { c.openQrScanner() }, modifier = Modifier.fillMaxWidth()) {
                Text("扫码打开提问箱")
            }
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                "首次登录：在系统浏览器打开站点并登录 →「设置 → 防护设置 → 客户端登录」导出 .tbkey 密钥文件后回到这里导入；" +
                    "也可以点「扫码授权登录」，用已登录站点的设备扫描二维码确认。",
                modifier = Modifier.padding(14.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (c.profiles.isNotEmpty() && c.activeId.isNotEmpty()) {
            TextButton(onClick = { c.openActiveSite() }, modifier = Modifier.fillMaxWidth()) { Text("返回当前站点") }
        }
    }
}

@Composable
private fun ScanScreen(c: AppController, server: String) {
    val context = LocalContext.current
    val st = c.scanState
    LaunchedEffect(server) {
        // 进程/页面恢复后 scanState 可能为空，重新申请一次性授权码。
        if (c.scanState == null) c.restartScan()
    }
    Column(Modifier.fillMaxSize()) {
        AppTopBar("扫码授权登录", onBack = { c.cancelScan() })
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("站点：$server", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp)) {
                if (st == null || st.loading) {
                    LoadingBox("正在生成二维码…")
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
                                    .size(240.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(10.dp),
                            )
                        }
                        Text(
                            "用已登录本站的另一台设备扫码，或在浏览器打开确认页并确认授权。剩余 $remain 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (st.hint.isNotEmpty()) {
                            Text(st.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { openScanUrl(context, st.url) }, enabled = st.url.isNotEmpty(), modifier = Modifier.weight(1f)) {
                                Text("打开确认页")
                            }
                            OutlinedButton(onClick = { copyScanUrl(context, st.url) }, enabled = st.url.isNotEmpty(), modifier = Modifier.weight(1f)) {
                                Text("复制链接")
                            }
                        }
                        TextButton(onClick = { c.restartScan() }, modifier = Modifier.fillMaxWidth()) { Text("重新获取二维码") }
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
                            Button(onClick = { c.restartScan() }, modifier = Modifier.fillMaxWidth()) { Text("重新获取二维码") }
                        }
                    }
                }
            }
            Text(
                "只有一台设备时：点「打开确认页」，在浏览器登录站点并确认授权，再切回本应用即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun decodeQr(base64: String): ImageBitmap? = runCatching {
    if (base64.isEmpty()) return null
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

private fun openScanUrl(context: android.content.Context, url: String) {
    if (url.isEmpty()) return
    val safe = KeyFiles.allowedExternalUrl(url) ?: return
    try {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(safe)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
    }
}

private fun copyScanUrl(context: android.content.Context, url: String) {
    if (url.isEmpty()) return
    try {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("TamaBox 授权链接", url))
        Toast.makeText(context, "已复制确认页链接", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show()
    }
}
