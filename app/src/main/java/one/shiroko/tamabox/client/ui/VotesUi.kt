package one.shiroko.tamabox.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import one.shiroko.tamabox.client.core.VoteDetail
import one.shiroko.tamabox.client.core.VoteSummary
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun voteTypeLabel(v: String): String = when (v) {
    "single" -> "单选"
    "multiple" -> "多选"
    "rating" -> "评分"
    "rank" -> "排序"
    "form" -> "表单"
    else -> v
}

fun voteStatusLabel(v: String): String = when (v) {
    "draft" -> "草稿"
    "published" -> "已发布"
    "ended" -> "已结束"
    "archived" -> "已归档"
    "ongoing" -> "进行中"
    else -> v.ifBlank { "未知" }
}

fun voteVisibilityLabel(v: String): String = when (v) {
    "public" -> "公开"
    "link_only" -> "仅链接可见"
    else -> v
}

fun voteScopeLabel(v: String): String = when (v) {
    "anyone" -> "任何人"
    "registered_only" -> "仅注册用户"
    else -> v
}

fun voteShowResultLabel(v: String): String = when (v) {
    "after_vote" -> "投票后可见"
    "after_end" -> "结束后可见"
    "owner_only" -> "仅箱主可见"
    else -> v
}

fun voteFieldTypeLabel(v: String): String = when (v) {
    "text" -> "单行文本"
    "textarea" -> "多行文本"
    "single" -> "单选"
    "multiple" -> "多选"
    "rating" -> "评分"
    "select" -> "下拉选择"
    "radio" -> "单选"
    "checkbox" -> "多选"
    "number" -> "数字"
    "rank" -> "排序"
    else -> v
}

/** 站点投票编辑接口使用本地时间 `yyyy-MM-ddTHH:mm`。 */
private fun voteInputTime(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        OffsetDateTime.parse(raw).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
    }.getOrElse { raw.replace(' ', 'T').take(16) }
}

private fun copyText(context: Context, label: String, text: String) {
    runCatching {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VotesScreen(c: AppController) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar("投票", subtitle = if (c.votesLoaded) "共 ${c.votes.size} 个${if (c.votesHasMore) "+" else ""}投票" else null) {
            TextButton(onClick = { c.openVoteEditor(0) }) {
                Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(4.dp))
                Text("新建")
            }
            IconButton(onClick = { c.loadVotes(true) }, enabled = !c.votesLoading) {
                if (c.votesLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (c.workspaceLoading && c.votes.isEmpty()) {
            LoadingBox("正在加载站点数据…")
            return@Column
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ChipScroll {
                listOf(
                    "" to "全部", "draft" to "草稿", "published" to "已发布",
                    "ended" to "已结束", "archived" to "已归档",
                ).forEach { (value, label) ->
                    Pill(label, selected = c.voteFilter == value) { c.applyVoteFilter(value) }
                }
            }
        }
        PullToRefreshBox(
            isRefreshing = c.votesLoading,
            onRefresh = { c.loadVotes(true) },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = c.votesListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (c.votesError.isNotEmpty()) {
                item { MessageCard(c.votesError, isError = true, onRetry = { c.loadVotes(true) }) }
            }
            if (c.votes.isEmpty() && !c.votesLoading) {
                item { EmptyHint("还没有投票，点击右上角「新建」创建一个") }
            }
            items(c.votes, key = { it.id }) { item -> VoteCard(c, item) }
            item {
                if (c.votesLoading) LoadingBox("正在加载投票…")
                else if (c.votesHasMore) {
                    LaunchedEffect(c.votes.size, c.votesHasMore) { c.loadVotes(false) }
                    TextButton(onClick = { c.loadVotes(false) }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                }
            }
        }
        }
    }
}

@Composable
private fun VoteCard(c: AppController, item: VoteSummary) {
    TCard(onClick = { c.openVote(item.id) }, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                item.title.ifBlank { "（未命名投票）" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.description.isNotBlank()) {
            Text(
                item.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AccentTag(voteTypeLabel(item.type))
            SmallTag(voteStatusLabel(item.effectiveStatus.ifBlank { item.status }))
            if (item.remainingText.isNotBlank()) SmallTag(item.remainingText)
            Spacer(Modifier.weight(1f))
            Text(
                "参与 ${item.submissionCount}" + if (item.optionCount > 0) " · ${item.optionCount} 项" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun VoteDetailScreen(c: AppController) {
    val initialId = (c.screen as? Screen.VoteDetail)?.id ?: c.voteId
    var confirmPublish by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(initialId) {
        if (c.vote?.vote?.id != initialId && !c.voteLoading) c.loadVote(initialId)
    }
    val d = c.vote
    val server = c.profiles.firstOrNull { it.id == c.activeId }?.server.orEmpty()
    Column(Modifier.fillMaxSize()) {
        AppTopBar("投票详情", onBack = { c.goBack() }) {
            IconButton(onClick = { c.loadVote(initialId) }, enabled = !c.voteLoading) {
                Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d != null) {
                val shareUrl = when {
                    d.vote.shareUrl.isNotBlank() -> d.vote.shareUrl
                    d.vote.linkToken.isNotBlank() -> server.trimEnd('/') + "/vote/" + d.vote.linkToken
                    else -> ""
                }
                val menu = buildList {
                    if (d.canEdit) add("编辑投票" to { c.openVoteEditor(d.vote.id) })
                    if (d.canPublish) add("发布投票" to { confirmPublish = true })
                    if (d.canClose) add("结束投票" to { confirmClose = true })
                    if (shareUrl.isNotBlank()) add("复制投票链接" to { copyText(context, "投票链接", shareUrl) })
                    if (shareUrl.isNotBlank()) add("在浏览器打开投票页" to { c.openExternal(android.net.Uri.parse(shareUrl)) })
                    add("导出 CSV" to { c.exportVoteCsv() })
                    if (d.canDelete) add("删除投票" to { confirmDelete = true })
                }
                OverflowMenu(menu)
            }
        }
        if (c.voteLoading && d == null) {
            LoadingBox("正在加载投票…")
            return@Column
        }
        if (d == null) {
            Column(Modifier.padding(16.dp)) {
                MessageCard(c.voteError.ifBlank { "无法加载该投票" }, isError = true, onRetry = { c.loadVote(initialId) })
            }
            return@Column
        }
        VoteDetailBody(
            c = c,
            d = d,
            server = server,
            context = context,
            shareUrl = when {
                d.vote.shareUrl.isNotBlank() -> d.vote.shareUrl
                d.vote.linkToken.isNotBlank() -> server.trimEnd('/') + "/vote/" + d.vote.linkToken
                else -> ""
            },
        )
    }
    if (confirmPublish) {
        AlertDialog(
            onDismissRequest = { confirmPublish = false },
            title = { Text("发布投票") },
            text = { Text("发布后投票将按当前设置对外开放并开始收集，确定发布吗？") },
            confirmButton = { TextButton(onClick = { confirmPublish = false; c.publishVote() }) { Text("发布") } },
            dismissButton = { TextButton(onClick = { confirmPublish = false }) { Text("取消") } },
        )
    }
    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("结束投票") },
            text = { Text("结束后将不再接受新的提交，确定结束吗？") },
            confirmButton = { TextButton(onClick = { confirmClose = false; c.closeVote() }) { Text("结束") } },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("取消") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除投票") },
            text = { Text("确定删除这个投票及其全部结果吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; c.deleteVote() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun VoteDetailBody(
    c: AppController,
    d: VoteDetail,
    server: String,
    context: Context,
    shareUrl: String,
) {
    val v = d.vote
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            Text(v.title.ifBlank { "（未命名投票）" }, style = MaterialTheme.typography.titleLarge)
            if (v.description.isNotBlank()) {
                Text(v.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ChipScroll {
                AccentTag(voteTypeLabel(v.type))
                SmallTag(voteStatusLabel(v.effectiveStatus.ifBlank { v.status }))
                SmallTag(voteVisibilityLabel(v.visibility))
                SmallTag(voteScopeLabel(v.voterScope))
                SmallTag(voteShowResultLabel(v.showResult))
                if (v.allowCustom) SmallTag("允许自定义补充")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                VoteStat("参与", v.submissionCount.toString())
                VoteStat("上限", if (v.quotaLimit > 0) v.quotaLimit.toString() else "不限")
                VoteStat("选项", v.optionCount.toString())
                VoteStat("状态", v.remainingText.ifBlank { voteStatusLabel(v.effectiveStatus.ifBlank { v.status }) })
            }
            val timeText = buildString {
                append("开始：").append(formatTime(v.startAt).ifBlank { "未设置" })
                append("　结束：").append(formatTime(v.endAt).ifBlank { "未设置" })
            }
            Text(timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (shareUrl.isNotBlank()) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        shareUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { copyText(context, "投票链接", shareUrl) }) { Text("复制") }
                    TextButton(onClick = { c.openExternal(android.net.Uri.parse(shareUrl)) }) { Text("打开") }
                }
            }
        }

        if (d.lockedContent) {
            Text(
                "投票已开始收集或已结束，类型与选项已锁定，只能修改标题、描述等元信息。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (d.options.isNotEmpty()) {
            TCard {
                SectionTitle("选项 · ${d.options.size}")
                d.options.forEachIndexed { i, opt ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(opt.content, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (d.formFields.isNotEmpty()) {
            TCard {
                SectionTitle("表单字段 · ${d.formFields.size}")
                d.formFields.forEachIndexed { i, f ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${i + 1}. ${f.label}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            SmallTag(voteFieldTypeLabel(f.fieldType))
                            if (f.required) AccentTag("必填")
                        }
                        if (f.options.isNotEmpty()) {
                            ChipScroll {
                                f.options.forEach { opt -> SmallTag(opt) }
                            }
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { c.loadVoteResults() },
                enabled = !c.voteResultsLoading,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                if (c.voteResultsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(if (c.voteResultsJson != null) "刷新结果" else "查看结果")
            }
            OutlinedButton(
                onClick = { c.exportVoteCsv() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("导出 CSV") }
        }

        if (c.voteResultsLoading && c.voteResultsJson == null) {
            LoadingBox("正在统计数据…")
        }
        c.voteResultsJson?.let { res ->
            SectionTitle("投票结果")
                VoteResultsView(c, res)
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun VoteStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun VoteEditScreen(c: AppController, initialId: Long) {
    var initialized by remember(initialId) { mutableStateOf(initialId == 0L) }
    var title by rememberSaveable(initialId) { mutableStateOf("") }
    var description by rememberSaveable(initialId) { mutableStateOf("") }
    var type by rememberSaveable(initialId) { mutableStateOf("single") }
    var visibility by rememberSaveable(initialId) { mutableStateOf("public") }
    var voterScope by rememberSaveable(initialId) { mutableStateOf("anyone") }
    var showResult by rememberSaveable(initialId) { mutableStateOf("after_vote") }
    var allowCustom by rememberSaveable(initialId) { mutableStateOf(false) }
    var locked by remember(initialId) { mutableStateOf(false) }
    var maxChoicesText by rememberSaveable(initialId) { mutableStateOf("1") }
    var quotaText by rememberSaveable(initialId) { mutableStateOf("0") }
    var startText by rememberSaveable(initialId) { mutableStateOf("") }
    var endText by rememberSaveable(initialId) { mutableStateOf("") }
    var optionsText by rememberSaveable(initialId) { mutableStateOf("") }
    var fieldsText by rememberSaveable(initialId) { mutableStateOf("") }

    LaunchedEffect(c.vote?.vote?.id) {
        val d = c.vote
        if (initialId > 0 && d != null && d.vote.id == initialId && !initialized) {
            val v = d.vote
            title = v.title
            description = v.description
            type = v.type.ifBlank { "single" }
            visibility = v.visibility.ifBlank { "public" }
            voterScope = v.voterScope.ifBlank { "anyone" }
            showResult = v.showResult.ifBlank { "after_vote" }
            allowCustom = v.allowCustom
            locked = d.lockedContent
            maxChoicesText = v.maxChoices.toString()
            quotaText = v.quotaLimit.toString()
            startText = voteInputTime(v.startAt)
            endText = voteInputTime(v.endAt)
            optionsText = d.options.joinToString("\n") { it.content }
            fieldsText = d.formFields.joinToString("\n") { f ->
                "${f.label}|${f.fieldType}|${if (f.required) 1 else 0}|${f.maxLength}|${f.options.joinToString(",")}|${if (f.allowCustom) 1 else 0}"
            }
            initialized = true
        }
    }

    fun buildPayload(): JSONObject {
        val obj = JSONObject()
        obj.put("title", title.trim())
        obj.put("description", description.trim())
        obj.put("visibility", visibility)
        obj.put("voter_scope", voterScope)
        obj.put("show_result", showResult)
        obj.put("allow_custom", allowCustom)
        if (!locked) {
            obj.put("type", type)
            if (type == "multiple") {
                maxChoicesText.trim().toIntOrNull()?.takeIf { it > 0 }?.let { obj.put("max_choices", it) }
            }
            if (type == "form") {
                val arr = JSONArray()
                for (raw in fieldsText.lines()) {
                    val line = raw.trim()
                    if (line.isEmpty()) continue
                    val parts = line.split("|")
                    val label = parts.getOrElse(0) { "" }.trim()
                    if (label.isEmpty()) continue
                    val ft = parts.getOrElse(1) { "text" }.trim().ifBlank { "text" }
                    val required = parts.getOrElse(2) { "0" }.trim().let { it == "1" || it.equals("true", true) }
                    val maxLen = parts.getOrElse(3) { "" }.trim().toIntOrNull() ?: 0
                    val opts = parts.getOrElse(4) { "" }.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
                    val allow = parts.getOrElse(5) { "0" }.trim().let { it == "1" || it.equals("true", true) }
                    arr.put(JSONObject().apply {
                        put("field_type", ft)
                        put("label", label)
                        put("required", required)
                        put("max_length", maxLen)
                        put("options", JSONArray(opts))
                        put("allow_custom", allow)
                    })
                }
                obj.put("form_fields", arr)
            } else {
                val arr = JSONArray()
                optionsText.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
                obj.put("options", arr)
            }
        }
        obj.put("quota_limit", quotaText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0)
        obj.put("start_at", startText.trim())
        obj.put("end_at", endText.trim())
        return obj
    }

    Column(Modifier.fillMaxSize()) {
        AppTopBar(if (initialId > 0) "编辑投票" else "新建投票", onBack = { c.goBack() }) {
            if (initialId > 0) {
                IconButton(onClick = { c.loadVote(initialId) }, enabled = !c.voteLoading) {
                    Icon(AppIcons.Refresh, contentDescription = "重新加载", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (initialId > 0 && c.voteLoading && c.vote?.vote?.id != initialId) {
            LoadingBox("正在加载投票…")
            return@Column
        }
        if (initialId > 0 && !initialized && c.voteError.isNotEmpty()) {
            Column(Modifier.padding(16.dp)) {
                MessageCard(c.voteError, isError = true, onRetry = { c.loadVote(initialId) })
            }
            return@Column
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (locked) {
                MessageCard("投票内容已锁定，只能修改标题、描述、可见性、结果公开范围等设置。")
            }
            TCard {
                SectionTitle("基本信息")
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    label = { Text("投票标题") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = description, onValueChange = { description = it },
                    label = { Text("描述说明") }, modifier = Modifier.fillMaxWidth(), minLines = 2,
                    shape = RoundedCornerShape(12.dp),
                )
            }
            TCard {
                SectionTitle("题目设计")
                if (locked) {
                    Text("已开始收集的投票不能修改类型、选项或表单字段。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("类型", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ChipScroll {
                        listOf("single" to "单选", "multiple" to "多选", "rating" to "评分", "rank" to "排序", "form" to "表单").forEach { (v, label) ->
                            Pill(label, selected = type == v) { type = v }
                        }
                    }
                    if (type == "form") {
                        OutlinedTextField(
                            value = fieldsText, onValueChange = { fieldsText = it },
                            label = { Text("表单字段（每行一个）") },
                            placeholder = { Text("标签|类型|必填1/0|最大长度|选项1,选项2|允许自定义1/0\n例如：你的昵称|text|1|50||0") },
                            modifier = Modifier.fillMaxWidth(), minLines = 5,
                            shape = RoundedCornerShape(12.dp),
                        )
                        Text(
                            "类型可用 text / textarea / single / multiple / rating / select / radio / checkbox / number；选项用英文逗号分隔。",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        OutlinedTextField(
                            value = optionsText, onValueChange = { optionsText = it },
                            label = { Text("选项（每行一个）") },
                            modifier = Modifier.fillMaxWidth(), minLines = 4,
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                    if (type == "multiple") {
                        OutlinedTextField(
                            value = maxChoicesText, onValueChange = { maxChoicesText = it },
                            label = { Text("最多可选数量") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }
            TCard {
                SectionTitle("范围与可见性")
                Text("可见范围", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipScroll {
                    Pill("公开", selected = visibility == "public") { visibility = "public" }
                    Pill("仅链接可见", selected = visibility == "link_only") { visibility = "link_only" }
                }
                Text("投票人范围", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipScroll {
                    Pill("任何人", selected = voterScope == "anyone") { voterScope = "anyone" }
                    Pill("仅注册用户", selected = voterScope == "registered_only") { voterScope = "registered_only" }
                }
                Text("结果公开时机", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipScroll {
                    Pill("投票后可见", selected = showResult == "after_vote") { showResult = "after_vote" }
                    Pill("结束后可见", selected = showResult == "after_end") { showResult = "after_end" }
                    Pill("仅箱主可见", selected = showResult == "owner_only") { showResult = "owner_only" }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("允许自定义补充", style = MaterialTheme.typography.bodyMedium)
                        Text("允许投票人在选项外填写自己的答案", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = allowCustom, onCheckedChange = { allowCustom = it })
                }
            }
            TCard {
                SectionTitle("收集规则")
                OutlinedTextField(
                    value = quotaText, onValueChange = { quotaText = it },
                    label = { Text("收集上限（0 表示不限）") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = startText, onValueChange = { startText = it },
                    label = { Text("开始时间（可选）") },
                    placeholder = { Text("2026-01-01T12:00") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = endText, onValueChange = { endText = it },
                    label = { Text("结束时间（可选）") },
                    placeholder = { Text("2026-01-31T23:59") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
            Column {
                androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { c.saveVote(initialId, buildPayload(), false) },
                        enabled = !c.busy && title.isNotBlank(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("保存草稿") }
                    Button(
                        onClick = { c.saveVote(initialId, buildPayload(), true) },
                        enabled = !c.busy && title.isNotBlank(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(if (c.busy) "保存中…" else "保存并发布") }
                }
            }
        }
    }
}
