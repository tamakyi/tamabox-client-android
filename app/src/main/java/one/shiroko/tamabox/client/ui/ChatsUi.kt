package one.shiroko.tamabox.client.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import one.shiroko.tamabox.client.core.ChatMessage
import one.shiroko.tamabox.client.core.ConversationListItem
import one.shiroko.tamabox.client.core.Prefs

@Composable
fun ChatsScreen(c: AppController) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            "私聊",
            subtitle = if (c.chatsLoaded) "共 ${c.chatsTotal} 个会话" else null,
        ) {
            IconButton(onClick = { c.loadChats(true) }, enabled = !c.chatsLoading) {
                if (c.chatsLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (c.workspaceLoading && c.chats.isEmpty()) {
            LoadingBox("正在加载站点数据…")
            return@Column
        }
        PullToRefreshBox(
            isRefreshing = c.chatsLoading,
            onRefresh = { c.loadChats(true) },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = c.chatsListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (c.chatsError.isNotEmpty()) {
                item { MessageCard(c.chatsError, isError = true, onRetry = { c.loadChats(true) }) }
            }
            if (c.chats.isEmpty() && !c.chatsLoading) {
                item { EmptyHint("还没有私聊会话") }
            }
            items(c.chats, key = { it.token }) { item -> ChatCard(c, item) }
            item {
                if (c.chatsLoading) LoadingBox("正在加载私聊…")
                else if (c.chatsHasMore) {
                    LaunchedEffect(c.chats.size, c.chatsHasMore) { c.loadChats(false) }
                    TextButton(onClick = { c.loadChats(false) }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                }
            }
        }
        }
    }
}

@Composable
private fun ChatCard(c: AppController, item: ConversationListItem) {
    TCard(
        onClick = { c.openChat(item.token) },
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    item.firstMessage.trim().take(1).ifEmpty { "聊" },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.firstMessage.ifBlank { "（空会话）" },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.isBlocked) SmallTag("已拉黑")
                    if (item.isClosed) SmallTag("已关闭")
                    Text(
                        "${item.messageCount}${if (item.maxMessages > 0) " / ${item.maxMessages}" else ""} 条",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
fun ChatDetailScreen(c: AppController) {
    val token = (c.screen as? Screen.ChatDetail)?.token ?: c.chatToken
    val context = LocalContext.current
    val draftKey = "chat_${c.activeId}_$token"
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    var confirmDelete by remember { mutableStateOf(false) }
    var text by rememberSaveable(token) { mutableStateOf(Prefs.draft(context, draftKey)) }
    var imageUri by remember(token) { mutableStateOf<Uri?>(null) }
    var pendingSend by remember { mutableStateOf(false) }
    var beforeCount by remember { mutableStateOf(0) }
    var lastAutoScrolledToken by remember { mutableStateOf("") }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> imageUri = uri }
    val chat = c.chat
    DraftAutosave(draftKey, text)

    LaunchedEffect(token) {
        if (c.chat?.token != token && !c.chatLoading) c.loadChat(token)
    }
    LaunchedEffect(chat?.token, chat?.messages?.size, pendingSend) {
        val current = chat ?: return@LaunchedEffect
        if (current.token != token || current.messages.isEmpty()) return@LaunchedEffect
        val itemCount = current.messages.size + if (current.hasMore) 1 else 0
        val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        val atBottom = lastVisibleIndex == null || lastVisibleIndex >= itemCount - 3
        val firstForConversation = lastAutoScrolledToken != current.token
        // 只有首次进入会话、用户本来就在底部、或自己刚发消息时才滚到底；
        // 刷新/从服务端加载更早消息不再把正在上翻的用户强行拉回底部。
        if (firstForConversation || atBottom || pendingSend) {
            listState.animateScrollToItem((itemCount - 1).coerceAtLeast(0))
            lastAutoScrolledToken = current.token
        }
    }
    LaunchedEffect(c.sendingChat) {
        if (pendingSend && !c.sendingChat) {
            pendingSend = false
            if ((c.chat?.messages?.size ?: 0) > beforeCount) {
                text = ""
                imageUri = null
                Prefs.clearDraft(context, draftKey)
            }
        }
    }

    fun send() {
        val ch = c.chat ?: return
        if (!ch.canSend || c.sendingChat) return
        if (text.isBlank() && imageUri == null) return
        focus.clearFocus()
        beforeCount = ch.messages.size
        pendingSend = true
        c.sendChatMessage(text, imageUri)
    }

    Column(Modifier.fillMaxSize()) {
        AppTopBar("私聊", onBack = { c.goBack() }) {
            if (chat != null) {
                OverflowMenu(
                    listOf(
                        (if (chat.isBlocked) "取消拉黑" else "拉黑会话") to { c.toggleChatBlock() },
                        "删除会话" to { confirmDelete = true },
                    ),
                )
            }
        }
        if (c.chatLoading && chat == null) {
            LoadingBox("正在加载会话…")
            return@Column
        }
        if (chat == null) {
            Column(Modifier.padding(16.dp)) {
                MessageCard(c.chatError.ifBlank { "无法加载该会话" }, isError = true, onRetry = { c.loadChat(token) })
            }
            return@Column
        }
        val server = c.profiles.firstOrNull { it.id == c.activeId }?.server.orEmpty()
        if (!chat.chatEnabled || chat.isClosed || chat.isBlocked) {
            val notice = when {
                !chat.chatEnabled -> "站点当前未开启私聊功能"
                chat.isClosed -> "该会话已关闭，无法继续发送消息"
                else -> "已拉黑该会话；取消拉黑后才能继续正常交流"
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    notice,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (chat.hasMore) {
                item(key = "load-older-$token") {
                    TextButton(
                        onClick = { c.loadChatOlder() },
                        enabled = !c.chatLoadingOlder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (c.chatLoadingOlder) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                            Text("正在加载更早的消息…")
                        } else {
                            Text("加载更早的消息（已显示 ${chat.messages.size} / ${chat.messageCount} 条）")
                        }
                    }
                }
            }
            items(chat.messages, key = { it.id }) { msg -> ChatBubble(server, msg) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
                if (imageUri != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AccentTag("图片：${imageUri?.lastPathSegment ?: "已选择"}")
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { imageUri = null }, enabled = !c.sendingChat) {
                            Icon(AppIcons.Close, contentDescription = "移除图片", modifier = Modifier.size(18.dp))
                        }
                    }
                }
                val limit = chat.chatMessageLimit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { pickImage.launch("image/*") },
                        enabled = !c.sendingChat && chat.canSend,
                    ) {
                        Icon(
                            AppIcons.Image,
                            contentDescription = "添加图片",
                            tint = if (chat.canSend) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        )
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            if (limit <= 0 || it.length <= limit) {
                                text = it
                            }
                        },
                        placeholder = { Text("发消息…", style = MaterialTheme.typography.bodyMedium) },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                        shape = RoundedCornerShape(22.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    IconButton(
                        onClick = { send() },
                        enabled = !c.sendingChat && chat.canSend && (text.isNotBlank() || imageUri != null),
                    ) {
                        if (c.sendingChat) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                AppIcons.Send,
                                contentDescription = "发送",
                                tint = if (chat.canSend && (text.isNotBlank() || imageUri != null)) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
                if (limit > 0 && text.length > limit - 80) {
                    Text(
                        "${text.length} / $limit",
                        modifier = Modifier.padding(start = 56.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (text.length >= limit - 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除会话") },
            text = { Text("确定删除这个私聊会话及其全部消息吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; c.deleteChat() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ChatBubble(server: String, msg: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            horizontalAlignment = if (msg.mine) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = if (msg.mine) 18.dp else 4.dp,
                    bottomEnd = if (msg.mine) 4.dp else 18.dp,
                ),
                color = if (msg.mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (msg.content.isNotBlank()) {
                        MarkdownText(msg.content, baseUrl = server, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (msg.images.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val gallery = msg.images.map { resolveUrl(server, it) }
                            msg.images.forEachIndexed { index, img ->
                                val resolved = resolveUrl(server, img)
                                NetworkImage(
                                    resolved, "私聊图片", Modifier.size(150.dp),
                                    targetDp = 150, gallery = gallery, galleryIndex = index,
                                )
                            }
                        }
                    }
                    if (msg.blocked) SmallTag("已拦截")
                }
            }
            Text(
                (if (msg.mine) "我 · " else "") + formatTime(msg.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}
