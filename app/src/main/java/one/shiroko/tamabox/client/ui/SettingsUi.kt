package one.shiroko.tamabox.client.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import one.shiroko.tamabox.client.ClientInfo
import one.shiroko.tamabox.client.core.ClientKeyItem
import one.shiroko.tamabox.client.core.ClientSettings
import one.shiroko.tamabox.client.core.FeatureSettings
import one.shiroko.tamabox.client.core.KeyFiles
import org.json.JSONObject

@Composable
fun MeScreen(c: AppController, hubScrollState: ScrollState) {
    var section by rememberSaveable { mutableStateOf("") }
    // 滚动状态由 MainScaffold 持有：切换子页面或 Tab 后都能保留“我的”列表位置。
    BackHandler(enabled = section.isNotEmpty()) { section = "" }
    val sectionTitle = when (section) {
        "profile" -> "账号与资料"
        "chat" -> "私聊设置"
        "features" -> "功能管理"
        "security" -> "安全与防护"
        "device" -> "设备与两步验证"
        "account" -> "账号与安全"
        "client" -> "客户端与通知"
        "about" -> "关于与更新"
        else -> ""
    }
    if (section.isNotEmpty()) {
        Column(Modifier.fillMaxSize()) {
            AppTopBar(sectionTitle, onBack = { section = "" })
            val s = c.settings
            if (s == null) {
                LoadingBox("正在加载…")
                return@Column
            }
            when (section) {
                "profile" -> ProfileSettingsSection(c, s)
                "chat" -> ChatSettingsSection(c, s)
                "features" -> FeatureSettingsSection(c, s)
                "security" -> SecuritySettingsSection(c, s)
                "device" -> DeviceSettingsSection(c, s)
                "account" -> AccountSettingsSection(c)
                "client" -> ClientAppSettingsSection(c)
                "about" -> AboutSection(c)
            }
        }
        return
    }

    LaunchedEffect(Unit) {
        c.refreshSystemStatus()
        // 首次切到「我的」时 selectTab 已经发起加载，避免重复请求；仅在尚未加载且非加载中时补发。
        if (!c.settingsLoaded && !c.settingsLoading) c.loadSettings()
    }
    Column(Modifier.fillMaxSize()) {
        AppTopBar("我的") {
            IconButton(onClick = { c.loadSettings(); c.loadClientKeys() }, enabled = !c.settingsLoading) {
                if (c.settingsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (c.settingsLoading && c.settings == null) {
            LoadingBox("正在加载账号设置…")
            return@Column
        }
        val s = c.settings
        if (s == null) {
            Column(Modifier.padding(16.dp)) {
                MessageCard(c.settingsError.ifBlank { "无法加载账号设置" }, isError = true, onRetry = { c.loadSettings() })
            }
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(hubScrollState).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (s.user.avatar.isNotBlank()) {
                        NetworkImage(
                            resolveUrl(c.profiles.firstOrNull { it.id == c.activeId }?.server.orEmpty(), s.user.avatar),
                            "头像",
                            Modifier.size(56.dp),
                            shape = CircleShape,
                            targetDp = 56,
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(s.user.name.take(1).ifEmpty { "我" }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(s.user.name.ifBlank { "未命名箱主" }, style = MaterialTheme.typography.titleLarge)
                        Text(s.user.domain.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (s.user.email.isNotBlank()) {
                            Text(s.user.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { c.openInsights() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(AppIcons.Poll, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("数据洞察")
                    }
                    OutlinedButton(onClick = { section = "profile" }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(AppIcons.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("编辑资料")
                    }
                }
            }

            SectionTitle("账号与站点")
            SettingsGroupCard {
                SettingRow(AppIcons.Person, "账号与资料", "名称、介绍、语言、通知邮箱、站点主题") { section = "profile" }
                SettingDivider()
                SettingRow(AppIcons.Chat, "私聊设置", "单会话最大消息数、每日消息上限") { section = "chat" }
                SettingDivider()
                SettingRow(AppIcons.Settings, "功能管理", "提问 / 私聊 / 投票开放状态与收集上限") { section = "features" }
                SettingDivider()
                SettingRow(AppIcons.Lock, "安全与防护", "审核严格度、防骚扰、页面/提问密码、屏蔽词、标签") { section = "security" }
                SettingDivider()
                SettingRow(AppIcons.Star, "设备与两步验证", "已登录设备、导出新密钥、TOTP 两步验证") { section = "device" }
                SettingDivider()
                SettingRow(AppIcons.Info, "账号与安全", "修改站点密码、注销账号") { section = "account" }
            }

            SectionTitle("客户端")
            SettingsGroupCard {
                SettingRow(AppIcons.Bell, "通知与隐私", "后台监听、锁屏隐藏、应用锁、禁止截屏、后台保活") { section = "client" }
                SettingDivider()
                SettingRow(AppIcons.Question, "站点管理", "切换 / 删除站点、添加或重新登录") { c.openProfiles() }
                SettingDivider()
                SettingRow(
                    AppIcons.Info,
                    "关于与更新",
                    "版本更新、站点地址、扫码打开提问箱",
                    badge = if (c.updateStatus?.updateAvailable == true) "发现新版本" else null,
                ) { section = "about" }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        tonalElevation = 0.dp,
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!badge.isNullOrBlank()) AccentTag(badge)
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SettingDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 62.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun subsectionModifier() = Modifier.fillMaxSize().verticalScroll(rememberScrollState())

@Composable
private fun ProfileSettingsSection(c: AppController, s: ClientSettings) {
    // 以站点为 key 而不是 settings 对象：保存任意字段后 patch settings 不会清空其他未保存输入。
    var name by remember(c.activeId) { mutableStateOf(s.user.name) }
    var intro by remember(c.activeId) { mutableStateOf(s.profile.intro) }
    var language by remember(c.activeId) { mutableStateOf(s.user.language.ifBlank { "zh-CN" }) }
    var notifyEmail by remember(c.activeId) { mutableStateOf(s.user.notifyEmail) }
    var telegram by remember(c.activeId) { mutableStateOf(s.user.telegramChatId) }
    var theme by remember(c.activeId) { mutableStateOf(s.profile.theme) }
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("基本资料")
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("显示名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp))
            OutlinedTextField(value = intro, onValueChange = { intro = it }, label = { Text("个人介绍") }, modifier = Modifier.fillMaxWidth(), minLines = 3, shape = RoundedCornerShape(12.dp))
            Text("界面语言", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipScroll {
                listOf("zh-CN" to "简体中文", "zh-TW" to "繁體中文", "en" to "English", "ja" to "日本語").forEach { (code, label) ->
                    Pill(label, selected = language == code) { language = code }
                }
            }
        }
        TCard {
            SectionTitle("通知")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("邮件通知", style = MaterialTheme.typography.bodyMedium)
                    Text("有新提问时发送邮件提醒", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = notifyEmail, onCheckedChange = { notifyEmail = it })
            }
            OutlinedTextField(value = telegram, onValueChange = { telegram = it }, label = { Text("Telegram Chat ID（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp))
        }
        TCard {
            SectionTitle("站点主题")
            ChipScroll {
                Pill("跟随站点默认", selected = theme.isBlank()) { theme = "" }
                s.themes.forEach { t -> Pill(t.name.ifBlank { t.slug }, selected = theme == t.slug) { theme = t.slug } }
            }
        }
        Button(
            onClick = { c.saveProfileDetails(name, intro, language, notifyEmail, telegram, theme) },
            enabled = !c.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (c.busy) "保存中…" else "保存资料与主题") }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ChatSettingsSection(c: AppController, s: ClientSettings) {
    var maxMessages by remember(c.activeId) { mutableStateOf(s.user.chatMaxMessages.toString()) }
    var dailyLimit by remember(c.activeId) { mutableStateOf(s.user.dailyMessageLimit.toString()) }
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("私聊限制")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = maxMessages, onValueChange = { maxMessages = it },
                    label = { Text("单会话最大消息数") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = dailyLimit, onValueChange = { dailyLimit = it },
                    label = { Text("每日消息上限") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                )
            }
            Text(
                "站点允许上限：单会话 ${s.limits.chatMaxMessages}，每日 ${s.limits.dailyMessageLimitMax}。",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(
            onClick = { c.saveChatSettings(maxMessages.toIntOrNull() ?: 0, dailyLimit.toIntOrNull() ?: 0) },
            enabled = !c.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("保存私聊设置") }
        Spacer(Modifier.height(16.dp))
    }
}

private fun featureName(key: String): String = when (key) {
    "question" -> "提问"
    "chat" -> "私聊"
    "vote" -> "投票"
    else -> key
}

private fun featureModeLabel(mode: String): String = when (mode) {
    "window" -> "定时开放"
    "recurring" -> "每周循环"
    else -> "始终开放"
}

private fun featureEnabledPayload(f: FeatureSettings, enabled: Boolean, quota: Long): JSONObject {
    val mode = f.mode.ifBlank { "always" }
    return JSONObject().apply {
        put("feature", f.key)
        put("enabled", enabled)
        put("mode", mode)
        put("quota_limit", quota)
        if (mode == "window") {
            put("open_at", f.openAt.orEmpty())
            put("close_at", f.closeAt.orEmpty())
            put("schedule_days", "")
            put("schedule_start", "")
            put("schedule_end", "")
        } else if (mode == "recurring") {
            put("schedule_days", f.scheduleDays)
            put("schedule_start", f.scheduleStart)
            put("schedule_end", f.scheduleEnd)
            put("open_at", "")
            put("close_at", "")
        } else {
            put("open_at", "")
            put("close_at", "")
            put("schedule_days", "")
            put("schedule_start", "")
            put("schedule_end", "")
        }
    }
}

@Composable
private fun FeatureSettingsSection(c: AppController, s: ClientSettings) {
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "控制提问 / 私聊 / 投票是否开放与收集上限；达到上限或时间结束后功能会自动关闭。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.features.values.sortedBy { it.key }.forEach { f ->
            var quota by remember(c.activeId, f.key) { mutableStateOf(f.quotaLimit.toString()) }
            TCard(contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(featureName(f.key), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${if (f.open) "开放中" else "当前关闭"} · ${featureModeLabel(f.mode)}" +
                                (if (f.reason.isNotBlank()) " · ${f.reason}" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (f.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AccentTag("已收集 ${f.quotaCount}" + if (f.quotaLimit > 0) " / ${f.quotaLimit}" else " / 不限")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quota, onValueChange = { quota = it },
                        label = { Text("收集上限（0=不限）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedButton(onClick = {
                        val q = quota.trim().toLongOrNull()?.coerceAtLeast(0) ?: 0
                        c.saveFeature(featureEnabledPayload(f, f.enabled, q))
                    }, enabled = !c.busy) { Text("保存上限") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val q = quota.trim().toLongOrNull()?.coerceAtLeast(0) ?: f.quotaLimit
                        c.saveFeature(featureEnabledPayload(f, !f.enabled, q))
                    }, enabled = !c.busy, modifier = Modifier.weight(1f)) { Text(if (f.enabled) "停用" else "启用") }
                    OutlinedButton(onClick = { c.resetFeatureQuota(f.key) }, enabled = !c.busy, modifier = Modifier.weight(1f)) { Text("重置计数") }
                }
                if (f.quotaLimit > 0 && f.quotaLimit > s.limits.quotaLimitMax) {
                    Text("上限超过站点的最大允许值 ${s.limits.quotaLimitMax}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SecuritySettingsSection(c: AppController, s: ClientSettings) {
    var strictness by remember(c.activeId) { mutableStateOf(s.security.moderationStrictness.ifBlank { "standard" }) }
    var harassment by remember(c.activeId) { mutableStateOf(s.security.harassmentRegisterOnly) }
    var blockWords by remember(c.activeId) { mutableStateOf(s.security.blockWords) }
    var pagePassword by remember { mutableStateOf("") }
    var askPassword by remember { mutableStateOf("") }
    var tags by remember(c.activeId) { mutableStateOf(s.user.tags) }
    var showInHome by remember(c.activeId) { mutableStateOf(s.user.showInHome) }
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("内容审核与防骚扰")
            Text(
                "限制等级：${s.security.restrictionLevel.ifBlank { "正常" }}；" +
                    "页面密码：${if (s.security.hasPagePassword) "已设置" else "未设置"}；" +
                    "提问密码：${if (s.security.hasAskPassword) "已设置" else "未设置"}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("审核严格度", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipScroll {
                listOf("lax" to "宽松", "standard" to "标准", "strict" to "严格").forEach { (v, label) ->
                    Pill(label, selected = strictness == v, onClick = if (s.security.strictnessLocked) null else {
                        { strictness = v; c.saveStrictness(v) }
                    })
                }
            }
            if (s.security.strictnessLocked) {
                Text("当前账号限制了审核严格度修改。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            SettingSwitch(
                title = "仅允许注册用户提问",
                subtitle = "开启后未注册访客无法提交提问（防骚扰）",
                checked = harassment,
                onChange = { harassment = it; c.saveHarassment(it) },
            )
            OutlinedTextField(
                value = blockWords, onValueChange = { blockWords = it },
                label = { Text("屏蔽词（每行一个）") },
                modifier = Modifier.fillMaxWidth(), minLines = 3, shape = RoundedCornerShape(12.dp),
            )
            OutlinedButton(onClick = { c.saveBlockWords(blockWords) }, enabled = !c.busy) { Text("保存屏蔽词") }
        }
        TCard {
            SectionTitle("访问密码")
            OutlinedTextField(
                value = pagePassword, onValueChange = { pagePassword = it },
                label = { Text("页面访问密码") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            Button(onClick = { c.savePagePassword(pagePassword) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("更新页面访问密码") }
            OutlinedTextField(
                value = askPassword, onValueChange = { askPassword = it },
                label = { Text("提问密码") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            OutlinedButton(onClick = { c.saveAskPassword(askPassword) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("更新提问密码") }
        }
        TCard {
            SectionTitle("个人标签")
            OutlinedTextField(
                value = tags, onValueChange = { tags = it },
                label = { Text("标签（逗号分隔）") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            SettingSwitch(
                title = "在首页公开展示",
                subtitle = "公开展示标签与资料",
                checked = showInHome,
                onChange = { showInHome = it },
            )
            OutlinedButton(onClick = { c.saveTags(tags, showInHome) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("保存标签") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DeviceSettingsSection(c: AppController, s: ClientSettings) {
    var stepPassword by remember { mutableStateOf("") }
    var stepCode by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf(ClientInfo.defaultDeviceName()) }
    var enableCode by remember { mutableStateOf("") }
    var manageCode by remember { mutableStateOf("") }
    var confirmRevokeAll by remember { mutableStateOf(false) }
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("敏感操作验证")
            Text(
                "以下敏感操作需填写站点密码；已开启两步验证时还需填写动态码或恢复码。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = stepPassword, onValueChange = { stepPassword = it },
                    label = { Text("站点密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = stepCode, onValueChange = { stepCode = it },
                    label = { Text("动态码 / 恢复码") },
                    modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                )
            }
        }
        TCard {
            SectionTitle("设备密钥")
            Text(
                "密钥有效期 ${s.clientKeyPolicy.lifetimeDays} 天，最多 ${s.clientKeyPolicy.maxActive} 个活跃设备。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { c.loadClientKeys() }, enabled = !c.keysLoading, modifier = Modifier.fillMaxWidth()) {
                if (c.keysLoading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("加载已登录设备")
            }
            if (c.clientKeys.isNotEmpty()) {
                c.clientKeys.forEach { key: ClientKeyItem ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(key.deviceName.ifBlank { "未命名设备" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                TextButton(onClick = { c.revokeClientKey(key.id) }, enabled = !c.busy) {
                                    Text("撤销", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            Text("创建 ${formatTime(key.createdAt)} · 到期 ${formatTime(key.expiresAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "最近使用 ${formatTime(key.lastUsedAt).ifBlank { "从未" }}" + if (key.lastUsedIp.isNotBlank()) " · IP ${key.lastUsedIp}" else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else if (!c.keysLoading) {
                Text("尚未加载或没有其他设备密钥。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = deviceName, onValueChange = { deviceName = it },
                label = { Text("新密钥的设备名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { c.createClientKey(deviceName, stepPassword, stepCode) }, enabled = !c.busy, modifier = Modifier.weight(1f)) { Text("导出新密钥") }
                OutlinedButton(onClick = { confirmRevokeAll = true }, enabled = !c.busy, modifier = Modifier.weight(1f)) { Text("撤销其他设备") }
            }
            Text("导出的 .tbkey 会保存到系统下载目录，请妥善保管并删除多余副本。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TCard {
            SectionTitle("两步验证")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentTag(
                    when {
                        s.security.totpEnabled -> "已开启"
                        s.security.totpPending -> "待确认"
                        else -> "未开启"
                    },
                )
                Text("TOTP 动态码", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!s.security.totpEnabled) {
                Button(onClick = { c.setupTotp(stepPassword, stepCode) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("生成绑定密钥") }
                if (c.totpSecret.isNotBlank()) {
                    Text("手动密钥：${c.totpSecret}", style = MaterialTheme.typography.bodyMedium)
                    Text("绑定链接：${c.totpUri}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TotpQr(c.totpUri)
                    OutlinedTextField(
                        value = enableCode, onValueChange = { enableCode = it },
                        label = { Text("输入验证器当前的 6 位动态码") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                    )
                    Button(onClick = { c.enableTotp(enableCode) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("确认开启两步验证") }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = manageCode, onValueChange = { manageCode = it },
                        label = { Text("动态码 / 恢复码") }, modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
                    )
                    OutlinedButton(onClick = { c.disableTotp(manageCode) }, enabled = !c.busy) { Text("关闭") }
                }
                OutlinedButton(onClick = { c.regenerateRecoveryCodes(manageCode) }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("重新生成恢复码") }
            }
            if (c.recoveryCodes.isNotEmpty()) {
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("恢复码（请立即离线保存，只显示一次）", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        c.recoveryCodes.chunked(2).forEach { pair -> Text(pair.joinToString("    "), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    if (confirmRevokeAll) {
        AlertDialog(
            onDismissRequest = { confirmRevokeAll = false },
            title = { Text("撤销全部其他设备") },
            text = { Text("将撤销除当前设备外的所有客户端密钥，其他设备需要重新登录。确定继续吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRevokeAll = false
                    c.revokeAllClientKeys(stepPassword, stepCode)
                }) { Text("撤销") }
            },
            dismissButton = { TextButton(onClick = { confirmRevokeAll = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun TotpQr(uri: String) {
    val bitmap: ImageBitmap? = remember(uri) {
        runCatching {
            if (uri.isBlank()) return@runCatching null
            val size = 480
            val matrix = QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, size, size)
            val pixels = IntArray(matrix.width * matrix.height)
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    pixels[y * matrix.width + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
                }
            }
            Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "两步验证二维码",
            modifier = Modifier.size(210.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp),
        )
    } else {
        Text("二维码生成失败，请手动输入上方密钥。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun AccountSettingsSection(c: AppController) {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var pwdCode by remember { mutableStateOf("") }
    var deactivatePassword by remember { mutableStateOf("") }
    var deactivateCode by remember { mutableStateOf("") }
    var confirmDeactivate by remember { mutableStateOf(false) }
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("修改站点密码")
            Text("修改密码后当前设备密钥会立即失效，需要重新登录。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = oldPassword, onValueChange = { oldPassword = it },
                label = { Text("当前密码") }, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = newPassword, onValueChange = { newPassword = it },
                label = { Text("新密码（至少 8 位）") }, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = pwdCode, onValueChange = { pwdCode = it },
                label = { Text("动态码（如已开启两步验证）") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            Button(
                onClick = { c.changePassword(oldPassword, newPassword, pwdCode) },
                enabled = !c.busy && oldPassword.isNotEmpty() && newPassword.length >= 8,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("修改密码") }
        }
        TCard {
            SectionTitle("注销账号")
            Text("注销后站点账号与数据可能无法恢复，且所有设备会退出登录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedTextField(
                value = deactivatePassword, onValueChange = { deactivatePassword = it },
                label = { Text("站点密码") }, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = deactivateCode, onValueChange = { deactivateCode = it },
                label = { Text("动态码（如已开启两步验证）") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
            )
            OutlinedButton(onClick = { confirmDeactivate = true }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) {
                Text("注销账号", color = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    if (confirmDeactivate) {
        AlertDialog(
            onDismissRequest = { confirmDeactivate = false },
            title = { Text("注销账号") },
            text = { Text("注销后站点账号与数据可能无法恢复，且所有设备会退出登录。确定继续吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeactivate = false
                    c.deactivateAccount(deactivatePassword, deactivateCode)
                }) { Text("注销") }
            },
            dismissButton = { TextButton(onClick = { confirmDeactivate = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ClientAppSettingsSection(c: AppController) {
    Column(
        modifier = subsectionModifier().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            SectionTitle("通知与隐私")
            SettingSwitch("后台监听新提问", "常驻通知以保持 SSE 实时提醒；关闭后不发新提问通知，可省电", c.backgroundListener) {
                c.updateBackgroundListener(it)
            }
            SettingSwitch("锁屏隐藏通知内容", "锁屏时只显示「收到新提问」，不显示正文与站点名", c.privacyLockScreen) {
                c.updatePrivacyLockScreen(it)
            }
            SettingSwitch("应用锁", "打开应用或切到后台超过 30 秒后返回需验证指纹/人脸/锁屏密码", c.appLockEnabled, enabled = c.biometricAvailable) {
                c.updateAppLock(it)
            }
            if (!c.biometricAvailable) {
                Text("设备未设置锁屏，无法启用应用锁。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            SettingSwitch("禁止截屏与最近任务预览", "立即生效，最近任务卡片显示空白", c.blockScreenshots) {
                c.updateBlockScreenshots(it)
            }
        }
        TCard {
            SectionTitle("后台保活")
            Text(
                if (c.batteryOptimizationIgnored) "电池优化：已忽略，系统省电时不会限制后台连接。"
                else "电池优化：未忽略，系统省电时可能暂停后台连接。",
                style = MaterialTheme.typography.bodySmall,
                color = if (c.batteryOptimizationIgnored) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (!c.batteryOptimizationIgnored) {
                Button(onClick = { c.requestIgnoreBatteryOptimization() }, modifier = Modifier.fillMaxWidth()) { Text("关闭电池优化") }
            }
            Text(
                if (c.notificationsAllowed) "通知权限：已开启。" else "通知权限：未开启，收不到新提问提醒。",
                style = MaterialTheme.typography.bodySmall,
                color = if (c.notificationsAllowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (!c.notificationsAllowed) {
                OutlinedButton(onClick = { c.openNotificationSettings() }, modifier = Modifier.fillMaxWidth()) { Text("打开通知设置") }
            }
            Text("若仍被系统杀后台，请到「应用信息 → 耗电管理 / 自启动」允许后台运行（各厂商名称不同）。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { c.openNotificationSettings() }, modifier = Modifier.weight(1f)) { Text("系统通知设置") }
                OutlinedButton(onClick = { c.openAppDetails() }, modifier = Modifier.weight(1f)) { Text("应用信息") }
            }
            Text("兜底：系统每 15 分钟调度一次检查新提问（需联网，前台服务正常时不重复提醒）。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TCard {
            SectionTitle("站点管理")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { c.openProfiles() }, modifier = Modifier.weight(1f)) { Text("管理站点") }
                OutlinedButton(onClick = { c.openOnboardingFromSettings() }, modifier = Modifier.weight(1f)) { Text("添加站点") }
            }
            OutlinedButton(onClick = { c.openQrScanner() }, modifier = Modifier.fillMaxWidth()) { Text("扫码打开提问箱") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun AboutSection(c: AppController) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppLogo(Modifier.size(52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("狼的提问箱 · Android 客户端", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("版本：${ClientInfo.versionName()}", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("数据通道：原生 JSON API 直连（/api/v1/client/），不加载 WebView 或静态网页资源。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TCard {
            SectionTitle("客户端更新")
            if (c.updateMessage.isNotEmpty()) Text(c.updateMessage, style = MaterialTheme.typography.bodySmall)
            val snap = c.updateSnapshot
            if (c.updateBusy && snap != null) {
                if (snap.percent in 0..100) {
                    LinearProgressIndicator(progress = { snap.percent / 100f }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { c.checkUpdate() }, enabled = !c.busy && !c.updateBusy, modifier = Modifier.weight(1f)) { Text("检查更新") }
                val st = c.updateStatus
                if (c.updateReady) {
                    Button(onClick = { c.installUpdate() }, enabled = !c.updateBusy, modifier = Modifier.weight(1f)) { Text("安装更新") }
                } else if (st != null && st.updateAvailable && st.downloadUrl.isNotEmpty()) {
                    OutlinedButton(onClick = { c.downloadUpdate() }, enabled = !c.updateBusy, modifier = Modifier.weight(1f)) { Text("下载 ${st.latest}") }
                }
            }
        }
        TCard {
            SectionTitle("快捷入口")
            OutlinedButton(onClick = { c.openQrScanner() }, modifier = Modifier.fillMaxWidth()) { Text("扫码打开提问箱") }
            OutlinedButton(onClick = { c.openOnboardingFromSettings() }, modifier = Modifier.fillMaxWidth()) { Text("添加 / 重新登录站点") }
            OutlinedButton(onClick = { c.openActiveSite() }, modifier = Modifier.fillMaxWidth()) { Text("重新加载当前站点") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun SettingsScreen(c: AppController) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar("站点管理", onBack = { c.goBack() }) {
            TextButton(onClick = { c.openOnboardingFromSettings() }) {
                Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(4.dp))
                Text("添加")
            }
        }
        if (c.statusMessage.isNotEmpty()) {
            Text(c.statusMessage, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (c.profiles.isEmpty()) {
                EmptyHint("还没有保存的站点")
            }
            c.profiles.forEach { p ->
                val isActive = p.id == c.activeId
                TCard(contentPadding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(p.device.ifBlank { "未命名设备" }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(KeyFiles.hostOf(p.server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isActive) AccentTag("当前站点")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) Button(onClick = { c.activateSite(p.id) }, modifier = Modifier.weight(1f)) { Text("切换到此站点") }
                        OutlinedButton(onClick = { c.deleteSite(p.id) }, modifier = Modifier.weight(1f)) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            Button(onClick = { c.openOnboardingFromSettings() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("添加站点 / 重新登录") }
            OutlinedButton(onClick = { c.openActiveSite() }, modifier = Modifier.fillMaxWidth()) { Text("重新加载当前站点") }
            Spacer(Modifier.height(16.dp))
        }
    }
}
