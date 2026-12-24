package one.shiroko.tamabox.client.ui

import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import one.shiroko.tamabox.client.core.ExploreUser
import one.shiroko.tamabox.client.core.ExploreVote
import one.shiroko.tamabox.client.core.InsightWindow
import one.shiroko.tamabox.client.core.Insights

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(c: AppController) {
    var query by rememberSaveable { mutableStateOf(c.exploreQuery) }
    // 点击热门标签或搜索后，把控制器的查询词同步回输入框。
    LaunchedEffect(c.exploreQuery) { query = c.exploreQuery }
    val server = c.profiles.firstOrNull { it.id == c.activeId }?.server.orEmpty()
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize()) {
        AppTopBar("探索") {
            IconButton(onClick = { c.loadExplore() }, enabled = !c.exploreLoading) {
                if (c.exploreLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val data = c.explore
        if (c.exploreLoading && data == null) {
            LoadingBox("正在加载探索页…")
            return@Column
        }
        PullToRefreshBox(
            isRefreshing = c.exploreLoading,
            onRefresh = { c.loadExplore() },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = c.exploreListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索箱主或标签", style = MaterialTheme.typography.bodyMedium) },
                        leadingIcon = {
                            Icon(AppIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = {
                                    query = ""
                                    // 若当前有生效中的搜索/标签筛选，清空输入框时同时恢复全部结果。
                                    if (c.exploreQuery.isNotBlank()) c.searchExplore("")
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
                            c.searchExplore(query)
                        }),
                        modifier = Modifier.weight(1f),
                    )
                    // 搜索始终可点：loadExplore() 会取消旧请求并立即发起新搜索，
                    // 不再因为热门标签刚触发的加载尚未结束而让搜索按钮看起来“没反应”。
                    Button(onClick = { focus.clearFocus(); c.searchExplore(query) }) { Text("搜索") }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("最新", selected = c.exploreSort == "latest") { c.applyExploreSort("latest") }
                    Pill("最早", selected = c.exploreSort == "oldest") { c.applyExploreSort("oldest") }
                    if (c.exploreQuery.isNotBlank()) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            "“${c.exploreQuery}”",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (c.exploreError.isNotEmpty()) {
                item { MessageCard(c.exploreError, isError = true, onRetry = { c.loadExplore() }) }
            }
            if (data == null) {
                item { EmptyHint("暂无探索数据") }
                return@LazyColumn
            }
            val searching = c.exploreQuery.isNotBlank()
            if (!searching && data.hotTags.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionTitle("热门标签")
                        ChipScroll {
                            data.hotTags.forEach { tag ->
                                Pill(tag) {
                                    // 先同步输入框内容，再发起标签搜索；避免请求返回前输入框仍是旧值，
                                    // 随即点击搜索又把刚选中的标签条件清掉。
                                    query = tag
                                    focus.clearFocus()
                                    c.exploreSearchTag(tag)
                                }
                            }
                        }
                    }
                }
            }
            if (!searching && data.recommendUsers.isNotEmpty()) {
                item {
                    SectionTitle("推荐箱主") {
                        TextButton(onClick = { c.exploreRandom() }, enabled = !c.exploreRandomLoading) {
                            Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(if (c.exploreRandomLoading) "换一批中…" else "换一批")
                        }
                    }
                }
                items(data.recommendUsers, key = { "rec-${it.id}" }) { user ->
                    ExploreUserCard(c, server, user)
                }
            }
            item {
                SectionTitle(if (searching) "搜索结果 · 共 ${data.total} 位箱主" else "箱主 · ${data.total}")
            }
            if (data.users.isEmpty()) {
                item {
                    EmptyHint(
                        if (searching) "没有找到匹配的箱主，试试完整标签、箱主名称或清除搜索"
                        else "没有找到匹配的箱主",
                    )
                }
            }
            items(data.users, key = { "user-${it.id}" }) { user ->
                ExploreUserCard(c, server, user)
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = { c.exploreToPage(data.page - 1) }, enabled = data.hasPrev && !c.exploreLoading) { Text("上一页") }
                    Text("${data.page} / ${data.totalPages.coerceAtLeast(1)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { c.exploreToPage(data.page + 1) }, enabled = data.hasNext && !c.exploreLoading) { Text("下一页") }
                }
            }
            if (!searching && data.hotVotes.isNotEmpty()) {
                item { SectionTitle("热门投票") }
                items(data.hotVotes, key = { "hot-vote-${it.id}" }) { vote -> ExploreVoteCard(c, server, vote) }
            }
            if (!searching && data.allVotes.isNotEmpty()) {
                item { SectionTitle("全部公开投票") }
                items(data.allVotes, key = { "all-vote-${it.id}" }) { vote -> ExploreVoteCard(c, server, vote) }
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
        }
    }
}

@Composable
private fun ExploreUserCard(c: AppController, server: String, user: ExploreUser) {
    TCard(
        onClick = {
            if (user.domain.isNotBlank()) {
                c.openExternal(Uri.parse(server.trimEnd('/') + "/_/" + Uri.encode(user.domain)))
            }
        },
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (user.avatar.isNotBlank()) {
                NetworkImage(
                    resolveUrl(server, user.avatar), "${user.name} 的头像", Modifier.size(46.dp),
                    shape = CircleShape, targetDp = 46,
                )
            } else {
                Box(
                    modifier = Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(user.name.take(1).ifEmpty { "?" }, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(user.name.ifBlank { user.domain }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(user.domain, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (user.intro.isNotBlank()) {
                    Text(
                        user.intro,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (user.tagList.isNotEmpty()) {
                    ChipScroll {
                        user.tagList.take(8).forEach { tag -> SmallTag(tag) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreVoteCard(c: AppController, server: String, vote: ExploreVote) {
    val path = when {
        vote.url.isNotBlank() -> vote.url
        vote.linkToken.isNotBlank() -> "/vote/" + vote.linkToken
        else -> ""
    }
    TCard(
        onClick = { if (path.isNotBlank()) c.openExternal(Uri.parse(resolveUrl(server, path))) },
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Poll, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(vote.title.ifBlank { "（未命名投票）" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallTag(voteTypeLabel(vote.type))
                    Text(formatTime(vote.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun InsightsScreen(c: AppController) {
    LaunchedEffect(Unit) { if (!c.insightsLoaded && !c.insightsLoading) c.loadInsights() }
    Column(Modifier.fillMaxSize()) {
        AppTopBar("数据洞察", onBack = { c.goBack() }) {
            IconButton(onClick = { c.loadInsights() }, enabled = !c.insightsLoading) {
                if (c.insightsLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(AppIcons.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val data = c.insights
        if (c.insightsLoading && data == null) {
            LoadingBox("正在加载数据洞察…")
            return@Column
        }
        if (data == null) {
            Column(Modifier.padding(16.dp)) {
                if (c.insightsError.isNotBlank()) {
                    MessageCard(c.insightsError, isError = true, onRetry = { c.loadInsights() })
                } else {
                    EmptyHint("暂无洞察数据")
                }
            }
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!data.hasViews) {
                MessageCard("尚未开启访问统计，以下提问与回答数据仍然可用。")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WindowMiniCard("今日", data.today, Modifier.weight(1f))
                WindowMiniCard("近 7 天", data.week, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WindowMiniCard("近 30 天", data.month, Modifier.weight(1f))
                WindowMiniCard("累计", data.all, Modifier.weight(1f))
            }

            TCard {
                SectionTitle("关键比率")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    RateStat("回答率", "${"%.1f".format(data.answerRate)}%")
                    RateStat("24h 回复率", "${"%.1f".format(data.fastReply)}%")
                    RateStat("访客转化率", "${"%.1f".format(data.conversion)}%")
                }
                if (data.answerRateText.isNotBlank() && data.answerRateText.trim().toDoubleOrNull() == null) {
                    Text(data.answerRateText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                data.bestDay?.let {
                    Text(
                        "最佳一天：${it.label} · PV ${it.pv} · UV ${it.uv} · 提问 ${it.questions}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "访问高峰：${data.peakHour}:00（${data.peakHourN} 次）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            TCard {
                SectionTitle("处理漏斗")
                val f = data.funnel
                FunnelLine("提问总数", f.total)
                FunnelLine("已回答", f.answered)
                FunnelLine("已读未答", f.readOnly)
                FunnelLine("未读", f.unread)
                FunnelLine("私密提问", f.private)
                FunnelLine("置顶提问", f.pinned)
                FunnelLine("24 小时内回复", f.repliedIn24h)
                Text("平均回复用时：${formatHours(f.avgReplyHour)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                f.lastQuestionAt?.let {
                    Text("最近提问：${formatTime(it)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                f.lastAnswerAt?.let {
                    Text("最近回答：${formatTime(it)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            TCard {
                SectionTitle("30 天趋势 · 浏览 PV")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    data.days.forEachIndexed { index, day ->
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.7f)
                                    .height((8 + (day.pvHeight.coerceIn(0.0, 100.0) / 100.0 * 70)).dp)
                                    .background(
                                        if (day.isToday) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                        RoundedCornerShape(3.dp),
                                    ),
                            )
                            if (index % 3 == 0 || index == data.days.lastIndex) {
                                Text(
                                    day.key.takeLast(2),
                                    modifier = Modifier.wrapContentWidth(unbounded = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            } else {
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                    }
                }
                Text("柱高表示相对峰值；每根柱子对应一天（标签为日期末两位）。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (data.hours.isNotEmpty()) {
                TCard {
                    SectionTitle("时段分布 · 24 小时")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        data.hours.forEach { hour ->
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.65f)
                                        .height((6 + (hour.height.coerceIn(0.0, 100.0) / 100.0 * 60)).dp)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(3.dp)),
                                )
                                if (hour.hour % 3 == 0) {
                                    Text(
                                        hour.hour.toString(),
                                        modifier = Modifier.wrapContentWidth(unbounded = true),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                } else {
                                    Spacer(Modifier.height(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (data.conclusions.isNotEmpty()) {
                TCard {
                    SectionTitle("数据结论")
                    data.conclusions.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier.padding(top = 8.dp).size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                            )
                            Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun WindowMiniCard(title: String, w: InsightWindow, modifier: Modifier = Modifier) {
    TCard(modifier = modifier, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (w.hasDelta) {
                Text(
                    (if (w.delta >= 0) "+" else "") + "%.1f%%".format(w.delta),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (w.delta >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            MiniStat("浏览", w.pv, Modifier.weight(1f))
            MiniStat("访客", w.uv, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            MiniStat("提问", w.questions, Modifier.weight(1f))
            MiniStat("回答", w.answers, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MiniStat(label: String, value: Long, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RateStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FunnelLine(label: String, value: Long) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

private fun formatHours(hours: Double): String {
    if (hours <= 0) return "—"
    if (hours < 1) return "%.0f 分钟".format(hours * 60)
    return "%.1f 小时".format(hours)
}
