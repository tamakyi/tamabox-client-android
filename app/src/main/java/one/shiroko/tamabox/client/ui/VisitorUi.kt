package one.shiroko.tamabox.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import one.shiroko.tamabox.client.core.UploadImage
import one.shiroko.tamabox.client.core.VisitorBoxInfo
import one.shiroko.tamabox.client.core.VisitorCaptchaInfo
import one.shiroko.tamabox.client.core.VisitorQuestionDetail
import one.shiroko.tamabox.client.core.VisitorQuestionEnvelope
import one.shiroko.tamabox.client.core.VisitorQuestionItem
import one.shiroko.tamabox.client.core.VisitorVoteCard as VisitorVoteCardModel

/** 访客模式通用：页面访问密码输入卡片。 */
@Composable
fun VisitorUnlockCard(v: VisitorController, server: String, domain: String, onSuccess: () -> Unit) {
    var password by remember { mutableStateOf("") }
    TCard {
        SectionTitle("此提问箱已设置访问密码")
        Text(
            "输入箱主设置的页面访问密码后即可查看公开问答与投票。密码只用于当前设备，不会保存到服务端。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it.take(128) },
            label = { Text("页面访问密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        if (v.unlockError.isNotBlank()) {
            Text(v.unlockError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = { v.unlockBox(server, domain, password, onSuccess) },
            enabled = !v.unlockBusy && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            if (v.unlockBusy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
            }
            Text(if (v.unlockBusy) "正在验证…" else "解锁查看")
        }
    }
}

/**
 * 验证码输入区：按站点配置显示 math（本地算式输入）或 altcha（原生求解，自动完成）。
 * 不支持的类型只展示说明（调用方同时隐藏提交入口并提供浏览器入口）。
 */
@Composable
fun VisitorCaptchaInput(
    v: VisitorController,
    key: String,
    server: String,
    info: VisitorCaptchaInfo,
    answer: String,
    onAnswerChange: (String) -> Unit,
) {
    if (!info.supported) return
    if (info.type.isBlank() || info.type == "none") return
    val st = v.captcha?.takeIf { it.key == key }
    val loading = st == null || st.loading || (st.type == "altcha" && st.token.isBlank() && st.error.isBlank())
    when {
        loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                if (info.type == "altcha") "正在完成人机验证…" else "正在获取验证码…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        st != null && st.error.isNotBlank() -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(st.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { v.prepareCaptcha(server, key, info) }) { Text("刷新验证码") }
        }
        st != null && st.type == "math" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "人机验证：${st.mathQuestion}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = answer,
                    onValueChange = { onAnswerChange(it.filter { ch -> ch.isDigit() || ch == '-' }.take(6)) },
                    label = { Text("答案") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onAnswerChange(""); v.prepareCaptcha(server, key, info) }) { Text("换一题") }
            }
        }
        st != null && st.type == "altcha" -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(AppIcons.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text("人机验证已完成", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

fun copyVisitorText(context: Context, label: String, text: String) {
    runCatching {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }.onFailure { Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show() }
}

@Composable
fun VisitorBoxScreen(c: AppController, s: Screen.VisitorBox) {
    val v = c.visitor
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(s.server, s.domain) {
        if (!v.isBoxLoadedFor(s.server, s.domain)) v.openBox(s.server, s.domain)
    }
    val data = v.box
    var askOpen by remember { mutableStateOf(false) }
    val boxUrl = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain)
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            title = data?.box?.name?.takeIf { it.isNotBlank() } ?: s.domain,
            subtitle = "访客模式 · @${s.domain}",
            onBack = { c.goBack() },
            actions = {
                IconButton(onClick = { if (!openInExternalBrowser(context, boxUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }) {
                    Icon(AppIcons.External, contentDescription = "在浏览器打开提问箱", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
        when {
            data == null && v.boxLoading -> LoadingBox("正在打开提问箱…")
            data == null && v.boxError.isNotBlank() -> Column(Modifier.padding(16.dp)) {
                MessageCard(v.boxError, isError = true, onRetry = { v.retryBox() })
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { if (!openInExternalBrowser(context, boxUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) {
                    Text("在浏览器打开")
                }
            }
            data == null -> LoadingBox("正在打开提问箱…")
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header") {
                    TCard {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (resolveUrl(s.server, data.box.avatar).isNotBlank()) {
                                NetworkImage(resolveUrl(s.server, data.box.avatar), "${data.box.name} 的头像", Modifier.size(52.dp), shape = RoundedCornerShape(14.dp), targetDp = 52)
                            } else {
                                Box(
                                    modifier = Modifier.size(52.dp).clip(CircleShape).then(Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(data.box.name.take(1).ifBlank { "?" }, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(data.box.name.ifBlank { s.domain }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("@${s.domain} · 已公开回答 ${data.box.answeredCount} 条", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                SmallTag("访客浏览 · 无需登录")
                            }
                        }
                        if (data.box.intro.isNotBlank()) {
                            Text(data.box.intro, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (data.box.tagList.isNotEmpty()) {
                            ChipScroll { data.box.tagList.forEach { SmallTag(it) } }
                        }
                    }
                }
                if (data.box.pagePasswordRequired) {
                    item(key = "locked") {
                        VisitorUnlockCard(v, s.server, s.domain) { v.retryBox() }
                    }
                } else {
                    item(key = "ask") {
                        VisitorAskSection(c, v, s, data.box, askOpen, { askOpen = it })
                    }
                    item(key = "tabs") {
                        SegmentedPills(
                            options = listOf("0" to "问答 ${data.questions.items.size}", "1" to "投票 ${data.votes.size}"),
                            selected = v.boxTab.toString(),
                            onSelect = { v.selectBoxTab(it.toInt()) },
                        )
                    }
                    if (v.boxTab == 0) {
                        if (data.questions.items.isEmpty()) {
                            item(key = "empty-q") { EmptyHint("还没有公开回答的问题") }
                        }
                        items(data.questions.items, key = { "vq-${it.id}" }) { item ->
                            VisitorQuestionItemCard(c, s, item)
                        }
                        if (data.questions.hasMore) {
                            item(key = "more-q") {
                                TextButton(
                                    onClick = { v.loadMoreBox() },
                                    enabled = !v.boxLoadingMore,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(if (v.boxLoadingMore) "正在加载…" else "加载更多") }
                            }
                        }
                    } else {
                        if (data.votes.isEmpty()) {
                            item(key = "empty-v") {
                                if (!data.box.voteEnabled) {
                                    MessageCard(data.box.voteClosedMessage.ifBlank { "箱主暂时关闭了投票" })
                                } else {
                                    EmptyHint("暂无公开投票")
                                }
                            }
                        }
                        items(data.votes, key = { "vv-${it.id}" }) { vote ->
                            VisitorVoteCard(c, s.server, vote)
                        }
                        if (!data.box.voteEnabled) {
                            item(key = "vote-closed") {
                                MessageCard(data.box.voteClosedMessage.ifBlank { "箱主暂时关闭了投票" })
                            }
                        }
                    }
                }
                item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun VisitorAskSection(
    c: AppController,
    v: VisitorController,
    s: Screen.VisitorBox,
    box: VisitorBoxInfo,
    askOpen: Boolean,
    setAskOpen: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val boxUrl = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain)
    val result = v.askResult
    if (result != null) {
        TCard {
            SectionTitle("提问已提交")
            Text(
                if (result.question.isPrivate) "这是一条私密提问，回答后也不会公开显示；请保存下方链接作为唯一查看凭证。"
                else "提问已送达箱主。回答前只有你能通过本机或私密链接查看；回答后才会出现在公开列表。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { c.openVisitorQuestion(s.server, s.domain, result.question.id, result.question.token) },
                    modifier = Modifier.weight(1f),
                ) { Text("查看我的提问") }
                OutlinedButton(
                    onClick = {
                        val url = s.server.trimEnd('/') + result.question.privateUrl
                        copyVisitorText(context, "TamaBox 提问链接", url)
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("复制链接") }
            }
            TextButton(onClick = {
                v.clearAskResult(); v.clearAskError(); setAskOpen(true)
            }, modifier = Modifier.fillMaxWidth()) { Text("继续提问") }
        }
        return
    }
    if (!box.askEnabled) {
        MessageCard(box.askClosedMessage.ifBlank { "箱主暂时关闭了提问" })
        return
    }
    if (box.askRequiresLogin) {
        MessageCard("该箱主仅允许注册用户提问，请在浏览器登录后提问。")
        OutlinedButton(onClick = { if (!openInExternalBrowser(context, boxUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) {
            Text("在浏览器中登录并提问")
        }
        return
    }
    if (!box.captcha.supported) {
        MessageCard("该站点启用了仅支持网页的验证码，请在浏览器中完成提问。")
        OutlinedButton(onClick = { if (!openInExternalBrowser(context, boxUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) {
            Text("在浏览器中提问")
        }
        return
    }
    if (!askOpen) {
        Button(
            onClick = { setAskOpen(true); v.clearAskError() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        ) { Text("向 ${box.name.ifBlank { s.domain }} 提问") }
        return
    }
    VisitorAskForm(c, v, s, box) { setAskOpen(false) }
}

@Composable
private fun VisitorAskForm(
    c: AppController,
    v: VisitorController,
    s: Screen.VisitorBox,
    box: VisitorBoxInfo,
    onCancel: () -> Unit,
) {
    var content by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }
    var askPassword by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var captchaAnswer by remember { mutableStateOf("") }
    var pickedImage by remember { mutableStateOf<Uri?>(null) }
    var uploadImage by remember { mutableStateOf<UploadImage?>(null) }
    var imageBusy by remember { mutableStateOf(false) }
    var imageError by remember { mutableStateOf("") }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> pickedImage = uri }
    val key = v.captchaKeyForBox()
    LaunchedEffect(key, s.server, s.domain) { v.prepareCaptcha(s.server, key, box.captcha) }
    LaunchedEffect(v.captcha?.mathId) { captchaAnswer = "" }
    LaunchedEffect(pickedImage) {
        val uri = pickedImage ?: return@LaunchedEffect
        imageBusy = true; imageError = ""
        val got = withContext(Dispatchers.IO) { runCatching { c.readUploadImage(uri) }.getOrNull() }
        if (got != null) uploadImage = got else imageError = "无法读取图片（格式或大小不支持）"
        imageBusy = false
        pickedImage = null
    }
    TCard {
        SectionTitle("向 ${box.name.ifBlank { s.domain }} 提问")
        OutlinedTextField(
            value = content,
            onValueChange = { content = it.take(box.limits.questionContentLen) },
            placeholder = { Text("写下你想问的问题…") },
            supportingText = { Text("${content.length} / ${box.limits.questionContentLen}") },
            minLines = 4,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        if (box.askRequiresPassword) {
            OutlinedTextField(
                value = askPassword,
                onValueChange = { askPassword = it.take(128) },
                label = { Text("提问密码（箱主设置）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
            Text("回答后也不公开（私密提问）", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.take(254) },
            label = { Text("接收回复通知的邮箱（可选）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { imagePicker.launch("image/*") },
                enabled = !v.askBusy && !imageBusy,
            ) { Text(if (uploadImage == null) "添加图片（可选）" else "更换图片") }
            if (uploadImage != null) {
                TextButton(onClick = { uploadImage = null; imageError = "" }) { Text("移除") }
            }
        }
        if (imageBusy) {
            Text("正在压缩图片…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (uploadImage != null) {
            Text("已附加图片：${uploadImage?.fileName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (imageError.isNotBlank()) {
            Text(imageError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        VisitorCaptchaInput(v, key, s.server, box.captcha, captchaAnswer) { captchaAnswer = it }
        if (v.askError.isNotBlank()) {
            Text(v.askError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    v.ask(content, isPrivate, askPassword, email, uploadImage, captchaAnswer)
                },
                enabled = !v.askBusy && !imageBusy && content.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(if (v.askBusy) "正在发送…" else "发送提问") }
            OutlinedButton(onClick = onCancel, enabled = !v.askBusy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("收起")
            }
        }
        Text(
            "提问为匿名提交；若填写邮箱，需先到邮箱确认后才能接收回答通知。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun VisitorQuestionItemCard(c: AppController, s: Screen.VisitorBox, item: VisitorQuestionItem) {
    TCard(onClick = { c.openVisitorQuestion(s.server, s.domain, item.id, "") }) {
        if (item.isPinned) SmallTag("置顶")
        Text(item.content.trim(), style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(item.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.isPrivate) SmallTag("私密")
            Spacer(Modifier.weight(1f))
            Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun VisitorVoteCard(c: AppController, server: String, vote: VisitorVoteCardModel) {
    TCard(onClick = { c.openVisitorVote(server, vote.linkToken) }) {
        Text(vote.title.ifBlank { "（未命名投票）" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallTag(voteTypeLabel(vote.type))
            SmallTag(voteStatusLabel(vote.effectiveStatus.ifBlank { vote.status }))
            Spacer(Modifier.weight(1f))
            Icon(AppIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

// ───────────────────────── 访客单题详情 ─────────────────────────

@Composable
fun VisitorQuestionScreen(c: AppController, s: Screen.VisitorQuestion) {
    val v = c.visitor
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(s.server, s.domain, s.id, s.token) { v.loadQuestion(s.server, s.domain, s.id, s.token) }
    val env = v.questionEnvelope
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            title = "提问详情",
            subtitle = "@${s.domain} · 访客模式",
            onBack = { c.goBack() },
            actions = {
                val token = s.token.ifBlank {
                    one.shiroko.tamabox.client.core.VisitorQuestionTokens.get(context, s.server, s.domain, s.id)
                }
                val url = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain) + "/" + s.id + if (token.isNotBlank()) "?t=" + Uri.encode(token) else ""
                IconButton(onClick = {
                    if (!openInExternalBrowser(context, url)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(AppIcons.External, contentDescription = "在浏览器打开", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
        when {
            v.questionLoading && env == null -> LoadingBox("正在加载提问…")
            env == null && v.questionErrorCode == "page_password_required" -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VisitorUnlockCard(v, s.server, s.domain) { v.retryQuestion() }
            }
            env == null && v.questionError.isNotBlank() -> Column(Modifier.padding(16.dp)) {
                MessageCard(v.questionError, isError = true, onRetry = { v.retryQuestion() })
                Spacer(Modifier.height(12.dp))
                val url = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain) + "/" + s.id
                OutlinedButton(onClick = { if (!openInExternalBrowser(context, url)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) {
                    Text("在浏览器打开")
                }
            }
            env == null -> LoadingBox("正在加载提问…")
            else -> VisitorQuestionBody(c, v, s, env)
        }
    }
}

@Composable
private fun VisitorQuestionBody(
    c: AppController,
    v: VisitorController,
    s: Screen.VisitorQuestion,
    env: VisitorQuestionEnvelope,
) {
    val q = env.question
    val context = androidx.compose.ui.platform.LocalContext.current
    var followText by remember { mutableStateOf("") }
    LaunchedEffect(q.followUps.size) { followText = "" }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val avatarUrl = resolveUrl(s.server, env.owner.avatar)
            if (avatarUrl.isNotBlank()) {
                NetworkImage(avatarUrl, "${env.owner.name} 的头像", Modifier.size(30.dp), shape = CircleShape, targetDp = 30)
            }
            Text("来自 @${env.owner.domain.ifBlank { s.domain }} 的公开提问箱", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (q.isPrivate) SmallTag("私密")
            if (q.isPinned) SmallTag("置顶")
        }
        // 提问
        TCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("提问", modifier = Modifier.weight(1f))
                Text(formatTime(q.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(q.content, style = MaterialTheme.typography.bodyLarge)
            val askImages = q.askImages.map { resolveUrl(s.server, it) }.filter { it.isNotBlank() }
            askImages.forEachIndexed { index, url ->
                NetworkImage(
                    url = url, imageDescription = "提问附图 ${index + 1}",
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp),
                    contentScale = ContentScale.Fit, targetDp = 360,
                    gallery = askImages, galleryIndex = index,
                )
            }
        }
        // 回答
        if (q.isAnswered) {
            TCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("回答", modifier = Modifier.weight(1f))
                    Text(formatTime(q.answeredAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MarkdownText(q.answer, baseUrl = s.server)
                val answerImages = q.answerImages.map { resolveUrl(s.server, it) }.filter { it.isNotBlank() }
                answerImages.forEachIndexed { index, url ->
                    NetworkImage(
                        url = url, imageDescription = "回答附图 ${index + 1}",
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp),
                        contentScale = ContentScale.Fit, targetDp = 360,
                        gallery = answerImages, galleryIndex = index,
                    )
                }
            }
        } else {
            MessageCard(if (q.isPrivate) "这是一条私密提问，正在等待箱主回答；只有你（凭本机记录或 token 链接）和箱主能看到。" else "提问已送达，正在等待箱主回答。回答前只有你能看到。")
        }
        // 追问记录
        q.followUps.forEachIndexed { index, fu ->
            TCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("我的追问 ${index + 1}", modifier = Modifier.weight(1f))
                    Text(formatTime(fu.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(fu.content, style = MaterialTheme.typography.bodyMedium)
                if (fu.answer.isNotBlank()) {
                    Text("箱主回复", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    MarkdownText(fu.answer, baseUrl = s.server)
                } else {
                    Text("等待箱主回复…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // 追问输入 / 状态
        if (q.isAnswered && q.isQuestioner) {
            if (q.canFollowUp) {
                TCard {
                    SectionTitle("继续追问（剩余 ${q.followUpRemaining} 次）")
                    OutlinedTextField(
                        value = followText,
                        onValueChange = { followText = it.take(2000) },
                        placeholder = { Text("针对这条回答继续追问…") },
                        minLines = 2,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (v.followUpError.isNotBlank()) {
                        Text(v.followUpError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { v.followUp(followText) },
                        enabled = !v.followUpBusy && followText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(if (v.followUpBusy) "正在发送…" else "发送追问") }
                }
            } else if (q.waitingFollowUpReply) {
                MessageCard("已发送追问，等待箱主回复后可以继续追问（还剩 ${q.followUpRemaining} 次）。")
            } else if (q.followUpRemaining <= 0) {
                MessageCard("追问次数已用完。")
            }
        }
        if (q.isQuestioner) {
            val token = s.token.ifBlank {
                one.shiroko.tamabox.client.core.VisitorQuestionTokens.get(context, s.server, s.domain, s.id)
            }
            if (token.isNotBlank()) {
                val url = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain) + "/" + s.id + "?t=" + Uri.encode(token)
                OutlinedButton(
                    onClick = { copyVisitorText(context, "TamaBox 我的提问链接", url) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("复制我的提问链接（含查看凭证）") }
                Text(
                    "链接中的 token 是查看这条提问的唯一凭证，请不要发给不信任的人。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(
            onClick = {
                val token = s.token.ifBlank {
                    one.shiroko.tamabox.client.core.VisitorQuestionTokens.get(context, s.server, s.domain, s.id)
                }
                val url = s.server.trimEnd('/') + "/_/" + Uri.encode(s.domain) + "/" + s.id + if (token.isNotBlank()) "?t=" + Uri.encode(token) else ""
                if (!openInExternalBrowser(context, url)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("在浏览器打开此页") }
        Spacer(Modifier.height(12.dp))
    }
}
