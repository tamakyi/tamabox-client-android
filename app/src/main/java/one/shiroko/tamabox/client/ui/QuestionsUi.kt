package one.shiroko.tamabox.client.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import one.shiroko.tamabox.client.core.Prefs
import one.shiroko.tamabox.client.core.QuestionListItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestionsScreen(c: AppController) {
    var showFilters by remember { mutableStateOf(false) }
    val hasExtraFilters = c.questionType.isNotBlank() || c.questionRead.isNotBlank() ||
        c.questionReported || c.questionSort != "latest"
    val focus = LocalFocusManager.current
    val listState = c.questionsListState
    val selectionMode = c.questionSelectionMode

    Column(Modifier.fillMaxSize()) {
        val total = c.questionStats?.total
        val unread = c.questionStats?.unread
        val statusFiltered = c.questionStatus.isNotBlank()
        AppTopBar(
            if (selectionMode) "已选 ${c.selectedQuestionIds.size} 项" else "提问箱",
            subtitle = if (selectionMode) {
                "勾选提问后可批量处理"
            } else when {
                total == null -> null
                hasExtraFilters || statusFiltered || c.questionQuery.isNotBlank() ->
                    "筛选中 · 当前 ${c.questions.size}${if (c.questionsHasMore) "+" else ""} 条 · 全部 $total 条"
                else -> "共 $total 条 · 未读 ${unread ?: 0}"
            },
        ) {
            if (selectionMode) {
                TextButton(onClick = { c.exitQuestionSelection() }, enabled = !c.questionBatchBusy) {
                    Text(if (c.questionBatchBusy) "处理中…" else "取消")
                }
            } else {
                TextButton(
                    onClick = { c.enterQuestionSelection() },
                    enabled = c.questions.isNotEmpty() && !c.questionsLoading,
                ) { Text("多选") }
                IconButton(onClick = { c.loadQuestions(true) }, enabled = !c.questionsLoading) {
                    if (c.questionsLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (c.workspaceLoading && c.questions.isEmpty()) {
            LoadingBox("正在加载站点数据…")
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = c.questionQuery,
                    onValueChange = { c.updateQuestionQuery(it) },
                    placeholder = { Text("搜索提问或回答", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = {
                        Icon(AppIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    },
                    trailingIcon = if (c.questionQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                c.updateQuestionQuery("")
                                if (c.questionsLoaded) c.searchQuestionsFromTop()
                            }) {
                                Icon(AppIcons.Close, contentDescription = "清空搜索", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        focus.clearFocus()
                        c.searchQuestionsFromTop()
                    }),
                    modifier = Modifier.weight(1f),
                )
                SurfaceFilterButton(active = hasExtraFilters) { showFilters = true }
            }
            SegmentedPills(
                options = listOf("" to "全部", "unanswered" to "待回答", "answered" to "已回答"),
                selected = c.questionStatus,
                onSelect = { c.applyQuestionStatus(it) },
            )
            if (hasExtraFilters) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val labels = buildList {
                        if (c.questionType == "public") add("公开") else if (c.questionType == "private_question") add("私密")
                        if (c.questionRead == "unread") add("未读") else if (c.questionRead == "read") add("已读")
                        if (c.questionReported) add("被举报")
                        if (c.questionSort == "oldest") add("最早优先")
                    }
                    Text(
                        "筛选：" + labels.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "清除",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { c.applyQuestionFilters("", "", false, "latest") }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
            }
        }
        if (selectionMode) {
            QuestionBatchBar(c, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
        }
        PullToRefreshBox(
            isRefreshing = c.questionsLoading,
            onRefresh = { c.loadQuestions(true) },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (c.workspaceError.isNotEmpty()) {
                item {
                    MessageCard(
                        c.workspaceError,
                        isError = true,
                        onRetry = { c.openActiveSite() },
                    )
                }
            }
            if (c.questionsError.isNotEmpty()) {
                item { MessageCard(c.questionsError, isError = true, onRetry = { c.loadQuestions(true) }) }
            }
            if (c.questions.isEmpty() && !c.questionsLoading && c.workspaceError.isEmpty()) {
                val filtering = c.questionQuery.isNotBlank() || c.questionStatus.isNotBlank() || hasExtraFilters
                item {
                    EmptyHint(
                        if (filtering) "没有符合当前搜索或筛选条件的提问" else "还没有收到提问",
                    )
                }
            }
            items(c.questions, key = { it.id }) { item -> QuestionCard(c, item) }
            item {
                if (c.questionsLoading && c.questions.isNotEmpty()) {
                    LoadingBox("正在加载提问…")
                } else if (c.questionsHasMore && !c.questionsLoading) {
                    LaunchedEffect(c.questions.size, c.questionsHasMore) { c.loadMoreQuestions() }
                    TextButton(onClick = { c.loadMoreQuestions() }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                }
            }
        }
        }
    }

    if (showFilters) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showFilters = false }, sheetState = sheetState) {
            QuestionFilterSheet(
                c = c,
                onDismiss = { showFilters = false },
                onApply = { type, read, reported, sort ->
                    showFilters = false
                    c.applyQuestionFilters(type, read, reported, sort)
                },
            )
        }
    }
}

@Composable
private fun QuestionBatchBar(c: AppController, modifier: Modifier = Modifier) {
    var confirmDelete by remember { mutableStateOf(false) }
    val allSelected = c.questions.isNotEmpty() && c.questions.all { it.id in c.selectedQuestionIds }
    androidx.compose.material3.Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "已选 ${c.selectedQuestionIds.size} / ${c.questions.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (c.questionBatchBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(6.dp))
                    Text("正在处理…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    TextButton(onClick = { if (allSelected) c.clearQuestionSelection() else c.selectAllQuestions() }) {
                        Text(if (allSelected) "取消全选" else "全选")
                    }
                }
            }
            if (!c.questionBatchBusy) {
                ChipScroll {
                    Pill("标为已读") { c.applyQuestionBatch(QuestionBatchOperation.MARK_READ) }
                    Pill("标为未读") { c.applyQuestionBatch(QuestionBatchOperation.MARK_UNREAD) }
                    Pill("置顶") { c.applyQuestionBatch(QuestionBatchOperation.PIN) }
                    Pill("取消置顶") { c.applyQuestionBatch(QuestionBatchOperation.UNPIN) }
                    Pill("设为私密") { c.applyQuestionBatch(QuestionBatchOperation.MAKE_PRIVATE) }
                    Pill("设为公开") { c.applyQuestionBatch(QuestionBatchOperation.MAKE_PUBLIC) }
                    Pill("删除") { confirmDelete = true }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("批量删除提问") },
            text = { Text("确定删除选中的 ${c.selectedQuestionIds.size} 条提问及其回答与追问吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    c.applyQuestionBatch(QuestionBatchOperation.DELETE)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

/** 小型筛选入口按钮。 */
@Composable
private fun SurfaceFilterButton(active: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                AppIcons.Filter,
                contentDescription = null,
                tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Text(
                "筛选",
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuestionFilterSheet(
    c: AppController,
    onDismiss: () -> Unit,
    onApply: (String, String, Boolean, String) -> Unit,
) {
    var type by remember { mutableStateOf(c.questionType) }
    var read by remember { mutableStateOf(c.questionRead) }
    var reported by remember { mutableStateOf(c.questionReported) }
    var sort by remember { mutableStateOf(c.questionSort) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("筛选提问", style = MaterialTheme.typography.titleLarge)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("提问类型", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("全部", selected = type.isEmpty()) { type = "" }
                Pill("公开", selected = type == "public") { type = "public" }
                Pill("私密", selected = type == "private_question") { type = "private_question" }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("阅读状态", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("全部", selected = read.isEmpty()) { read = "" }
                Pill("未读", selected = read == "unread") { read = "unread" }
                Pill("已读", selected = read == "read") { read = "read" }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("排序方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("最新优先", selected = sort == "latest") { sort = "latest" }
                Pill("最早优先", selected = sort == "oldest") { sort = "oldest" }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("只看被举报", style = MaterialTheme.typography.bodyMedium)
                Text("仅显示被用户举报过的提问", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = reported, onCheckedChange = { reported = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    type = ""
                    read = ""
                    reported = false
                    sort = "latest"
                },
                modifier = Modifier.weight(1f),
            ) { Text("重置") }
            Button(
                onClick = { onApply(type, read, reported, sort) },
                modifier = Modifier.weight(1f),
            ) { Text("应用筛选") }
        }
    }
}

@Composable
private fun QuestionCard(c: AppController, item: QuestionListItem) {
    val selectionMode = c.questionSelectionMode
    val selected = item.id in c.selectedQuestionIds
    TCard(
        onClick = {
            if (selectionMode) c.toggleQuestionSelection(item.id) else c.openQuestion(item.id)
        },
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.padding(top = 2.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (!item.isRead) MaterialTheme.colorScheme.primary else Color.Transparent),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.content,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!item.isRead) AccentTag("未读")
                    if (item.isAnswered) SmallTag("已回答") else SmallTag("待回答")
                    if (item.isPrivate) SmallTag("私密")
                    if (item.isPinned) SmallTag("置顶")
                    if (item.reportCount > 0) SmallTag("举报 ${item.reportCount}")
                    Spacer(Modifier.weight(1f))
                    Text(
                        formatTime(item.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun QuestionDetailScreen(c: AppController, id: Long) {
    val context = LocalContext.current
    val draftKey = "answer_${c.activeId}_$id"
    var confirmDelete by remember { mutableStateOf(false) }
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    var answerText by rememberSaveable(id) { mutableStateOf(Prefs.draft(context, draftKey)) }
    var answerImage by remember(id) { mutableStateOf<Uri?>(null) }
    var pendingMainSubmit by remember(id) { mutableStateOf(false) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> answerImage = uri }
    DraftAutosave(draftKey, answerText)

    LaunchedEffect(id) {
        if (c.question?.id != id && !c.questionLoading) c.loadQuestion(id)
    }
    LaunchedEffect(c.answerSuccessTick) {
        if (c.answerSuccessTick > 0 && pendingMainSubmit) {
            pendingMainSubmit = false
            editing = false
            answerText = ""
            answerImage = null
            Prefs.clearDraft(context, draftKey)
        }
    }
    Column(Modifier.fillMaxSize()) {
        val q = c.question
        val menu = remember(q, id) {
            val list = mutableListOf<Pair<String, () -> Unit>>()
            if (q != null) {
                // 服务端不允许把已回答的问题标为未读，已回答时只在确实未读时提供“标为已读”。
                if (!q.isAnswered) {
                    list += (if (q.isRead) "标为未读" else "标为已读") to { c.toggleQuestionRead() }
                } else if (!q.isRead) {
                    list += "标为已读" to { c.toggleQuestionRead() }
                }
                list += (if (q.isPinned) "取消置顶" else "置顶") to { c.toggleQuestionPin() }
                list += (if (q.isPrivate) "设为公开" else "设为私密") to { c.toggleQuestionPrivate() }
                list += "下一个未读" to { c.openNextUnread() }
                list += "删除提问" to { confirmDelete = true }
            }
            list
        }
        AppTopBar("提问 #$id", onBack = { c.goBack() }) {
            IconButton(onClick = { c.loadQuestion(id) }, enabled = !c.questionLoading) {
                Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OverflowMenu(menu)
        }
        if (c.questionLoading && q == null) {
            LoadingBox("正在加载提问…")
            return@Column
        }
        if (q == null) {
            Column(Modifier.padding(16.dp)) {
                MessageCard(c.questionError.ifBlank { "无法加载该提问" }, isError = true, onRetry = { c.loadQuestion(id) })
            }
            return@Column
        }
        val server = c.profiles.firstOrNull { it.id == c.activeId }?.server.orEmpty()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("#${q.id}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!q.isRead) AccentTag("未读")
                    if (q.isAnswered) SmallTag("已回答") else SmallTag("待回答")
                    if (q.isPrivate) SmallTag("私密")
                    if (q.isPinned) SmallTag("置顶")
                    if (q.reportCount > 0) SmallTag("举报 ${q.reportCount}")
                }
                MarkdownText(q.content, baseUrl = server, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "提问于 ${formatTime(q.createdAt)}" + (q.answeredAt?.let { " · 回答于 ${formatTime(it)}" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (q.askImages.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val gallery = q.askImages.map { resolveUrl(server, it) }
                        q.askImages.forEachIndexed { index, img ->
                            NetworkImage(
                                resolveUrl(server, img), "提问图片", Modifier.size(180.dp),
                                contentScale = ContentScale.Fit,
                                targetDp = 180, gallery = gallery, galleryIndex = index,
                            )
                        }
                    }
                }
            }

            if (q.isAnswered && q.answer.isNotBlank()) {
                TCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("回答", Modifier.weight(1f))
                        TextButton(onClick = {
                            answerText = Prefs.draft(context, draftKey).ifBlank { q.answer }
                            answerImage = null
                            editing = true
                        }) { Text(if (editing) "编辑中" else "编辑回答") }
                    }
                    MarkdownText(q.answer, baseUrl = server, style = MaterialTheme.typography.bodyMedium)
                    if (q.answerImages.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val gallery = q.answerImages.map { resolveUrl(server, it) }
                            q.answerImages.forEachIndexed { index, img ->
                                NetworkImage(
                                    resolveUrl(server, img), "回答图片", Modifier.size(180.dp),
                                    contentScale = ContentScale.Fit,
                                    targetDp = 180, gallery = gallery, galleryIndex = index,
                                )
                            }
                        }
                    }
                }
            } else if (!editing) {
                TCard {
                    SectionTitle("回答")
                    Text("还没有回答这条提问。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = {
                            answerText = Prefs.draft(context, draftKey)
                            answerImage = null
                            editing = true
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("写回答") }
                }
            }

            if (editing) {
                TCard {
                    SectionTitle(if (q.isAnswered) "修改回答" else "写回答")
                    OutlinedTextField(
                        value = answerText,
                        onValueChange = {
                            answerText = it
                        },
                        placeholder = { Text("输入回答内容，支持 Markdown…", style = MaterialTheme.typography.bodyMedium) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 5,
                        maxLines = 12,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { pickImage.launch("image/*") }, enabled = !c.answering) {
                            Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (answerImage == null) "添加图片" else "更换图片")
                        }
                        if (answerImage != null) {
                            IconButton(onClick = { answerImage = null }, enabled = !c.answering) {
                                Icon(AppIcons.Close, contentDescription = "移除图片", modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        val limit = c.profile?.limits?.answerContentLen ?: 0
                        if (limit > 0) {
                            Text(
                                "${answerText.length} / $limit",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (answerImage != null) {
                        Text(
                            "已选择图片：${answerImage?.lastPathSegment ?: "图片"}（提交时上传）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = {
                                editing = false
                                answerImage = null
                            },
                            enabled = !c.answering,
                        ) { Text("取消") }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                pendingMainSubmit = true
                                c.submitAnswer(q.id, answerText, answerImage)
                            },
                            enabled = !c.answering && (answerText.isNotBlank() || answerImage != null),
                        ) { Text(if (c.answering) "提交中…" else "提交回答") }
                    }
                }
            }

            if (q.followUps.isNotEmpty()) {
                SectionTitle("追问（${q.followUps.size}${if (q.followUpLimit > 0) " / ${q.followUpLimit}" else ""}）")
                q.followUps.forEach { f ->
                    key(f.id) {
                        val fuDraftKey = "followup_${c.activeId}_${q.id}_${f.id}"
                        var fuOpen by rememberSaveable(q.id, f.id) { mutableStateOf(false) }
                        var fuAnswer by rememberSaveable(q.id, f.id) { mutableStateOf(Prefs.draft(context, fuDraftKey)) }
                        var pendingFollowUp by remember(q.id, f.id) { mutableStateOf(false) }
                        DraftAutosave(fuDraftKey, fuAnswer)
                        LaunchedEffect(c.answerSuccessTick) {
                            if (c.answerSuccessTick > 0 && pendingFollowUp) {
                                pendingFollowUp = false
                                fuOpen = false
                                fuAnswer = ""
                                Prefs.clearDraft(context, fuDraftKey)
                            }
                        }
                        TCard {
                            MarkdownText(f.content, baseUrl = server, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                formatTime(f.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (f.answer.isNotBlank()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Text("追问回答", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                MarkdownText(f.answer, baseUrl = server, style = MaterialTheme.typography.bodyMedium)
                            } else if (!fuOpen) {
                                OutlinedButton(
                                    onClick = { fuOpen = true },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text("回答追问") }
                            } else {
                                OutlinedTextField(
                                    value = fuAnswer,
                                    onValueChange = {
                                        fuAnswer = it
                                    },
                                    placeholder = { Text("输入追问回答…", style = MaterialTheme.typography.bodyMedium) },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 3,
                                    maxLines = 8,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        onClick = {
                                            fuOpen = false
                                        },
                                        enabled = !c.answering,
                                    ) { Text("取消") }
                                    Spacer(Modifier.weight(1f))
                                    Button(
                                        onClick = {
                                            pendingFollowUp = true
                                            c.submitFollowUpAnswer(q.id, f.id, fuAnswer)
                                        },
                                        enabled = !c.answering && fuAnswer.isNotBlank(),
                                    ) { Text(if (c.answering) "提交中…" else "提交追问回答") }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除提问") },
            text = { Text("确定删除这条提问及其回答与追问吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; c.deleteQuestion() }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}
