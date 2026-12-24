package one.shiroko.tamabox.client.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import one.shiroko.tamabox.client.R
import one.shiroko.tamabox.client.core.Prefs
import androidx.compose.ui.platform.LocalContext
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ───────────────────────── 图片加载（原生，不依赖 WebView） ─────────────────────────

fun resolveUrl(server: String, raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return ""
    return when {
        s.startsWith("http://", true) || s.startsWith("https://", true) -> s
        s.startsWith("//") -> "https:$s"
        s.startsWith("/") -> server.trimEnd('/') + s
        else -> server.trimEnd('/') + "/" + s
    }
}

@Composable
fun NetworkImage(
    url: String,
    imageDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    /** 列表/头像只需按实际显示尺寸采样解码，避免 46dp 头像也按 1400px 解码。 */
    targetDp: Int = 180,
    gallery: List<String> = listOf(url),
    galleryIndex: Int = 0,
) {
    val density = LocalDensity.current
    val targetPx = with(density) { targetDp.dp.roundToPx() }.coerceAtLeast(64)
    var bitmap by remember(url, targetPx) { mutableStateOf(ImageStore.cached(url, targetPx)) }
    var loading by remember(url, targetPx) { mutableStateOf(bitmap == null) }
    var failed by remember(url, targetPx) { mutableStateOf(false) }
    var reloadTick by remember(url, targetPx) { mutableStateOf(0) }
    LaunchedEffect(url, targetPx, reloadTick) {
        if (bitmap == null) {
            loading = true
            failed = false
            val loaded = withContext(Dispatchers.IO) { ImageStore.load(url, targetPx) }
            bitmap = loaded
            loading = false
            failed = loaded == null
        }
    }
    val bmp = bitmap
    val open = {
        if (failed) reloadTick += 1
        else ImageViewer.open(gallery.filter { it.isNotBlank() }.ifEmpty { listOf(url) }, galleryIndex)
    }
    Box(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = open)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics {
                if (bmp == null) contentDescription = if (failed) "图片加载失败，点击重试" else "图片加载中"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = imageDescription,
                modifier = Modifier.matchParentSize(),
                contentScale = contentScale,
            )
        } else if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
        } else {
            Icon(
                AppIcons.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

// ───────────────────────── 全屏图片查看（双指缩放 / 拖动 / 翻页） ─────────────────────────

data class ImageViewerState(val urls: List<String>, val index: Int)

object ImageViewer {
    var state by mutableStateOf<ImageViewerState?>(null)
        private set

    fun open(urls: List<String>, index: Int = 0) {
        if (urls.isEmpty()) return
        state = ImageViewerState(urls, index.coerceIn(0, urls.lastIndex))
    }

    fun open(url: String) = open(listOf(url), 0)

    fun close() {
        state = null
    }
}

@Composable
private fun ZoomableRemoteImage(url: String, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val targetPx = with(density) {
        maxOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx()
    }.coerceIn(1024, 4096)
    var bitmap by remember(url, targetPx) { mutableStateOf(ImageStore.cached(url, targetPx)) }
    var loading by remember(url, targetPx) { mutableStateOf(bitmap == null) }
    var failed by remember(url, targetPx) { mutableStateOf(false) }
    var reloadTick by remember(url, targetPx) { mutableStateOf(0) }
    LaunchedEffect(url, targetPx, reloadTick) {
        if (bitmap == null) {
            loading = true
            failed = false
            val loaded = withContext(Dispatchers.IO) { ImageStore.load(url, targetPx) }
            bitmap = loaded
            loading = false
            failed = loaded == null
        }
    }
    var scale by remember(url) { mutableStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoomChange, panChange, _ ->
        val next = (scale * zoomChange).coerceIn(1f, 5f)
        scale = next
        offset = if (next <= 1.001f) Offset.Zero else Offset(
            (offset.x + panChange.x).coerceIn(-next * 900f, next * 900f),
            (offset.y + panChange.y).coerceIn(-next * 1200f, next * 1200f),
        )
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "查看图片，双指缩放",
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    .transformable(transform),
                contentScale = ContentScale.Fit,
            )
        } else if (loading) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
        } else if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("图片加载失败", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedButton(onClick = { reloadTick += 1 }) { Text("重试") }
            }
        }
    }
}

@Composable
fun ImageViewerHost() {
    val state = ImageViewer.state ?: return
    Dialog(
        onDismissRequest = { ImageViewer.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val urls = state.urls
        val pagerState = rememberPagerState(
            initialPage = state.index.coerceIn(0, urls.lastIndex),
            pageCount = { urls.size },
        )
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                ZoomableRemoteImage(urls[page], Modifier.fillMaxSize())
            }
            IconButton(
                onClick = { ImageViewer.close() },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp),
            ) {
                Icon(AppIcons.Close, contentDescription = "关闭图片查看", tint = Color.White)
            }
            if (urls.size > 1) {
                Text(
                    "${pagerState.currentPage + 1} / ${urls.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 20.dp),
                )
            }
            Text(
                "双指缩放 · 拖动平移" + if (urls.size > 1) " · 左右滑动切换" else "",
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 20.dp),
            )
        }
    }
}

// ───────────────────────── 草稿自动保存（350ms 防抖 + 离开页面立即落盘） ─────────────────────────

/**
 * 长文本输入不再每个按键都写 SharedPreferences：停止输入 350ms 后写一次，
 * 离开页面时立即 flush 最新文本。草稿已迁移到独立的 tamabox_drafts 文件。
 */
@Composable
fun DraftAutosave(key: String, text: String) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(text)
    LaunchedEffect(key, text) {
        delay(350)
        withContext(Dispatchers.IO) { Prefs.setDraft(context, key, text) }
    }
    DisposableEffect(key) {
        onDispose {
            Prefs.setDraft(context, key, latest)
        }
    }
}

// ───────────────────────── 应用 logo ─────────────────────────

/**
 * 应用 logo（Q 版 momoko 插画）。
 *
 * 直接复用自适应启动图标的前景图（`scripts/gen_launcher_icon.py` 从同一张源图生成各密度），
 * 保证桌面图标与应用内的品牌标识是同一份素材，不额外打包重复图片。
 * 前景图按 108dp 自适应画布出图、角色只占中间约 63dp，所以同样尺寸下视觉上会比普通图标小一圈。
 */
@Composable
fun AppLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        // 品牌标识旁边始终有应用名文字，避免读屏重复播报。
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}

// ───────────────────────── Markdown 轻量渲染 ─────────────────────────

private val INLINE_REGEX = Regex(
    "\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|`([^`]+)`|\\[([^\\]]+)]\\(([^)\\s]+)\\)|(https?://[^\\s)]+)|(?<!\\*)\\*(?!\\*)([^*\\n]+?)\\*(?!\\*)",
)

/** 由应用根节点注入的外部链接处理（统一走 AppController.openExternal 白名单）。 */
val LocalExternalLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

private fun resolveMarkdownLink(raw: String, baseUrl: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
    val direct = one.shiroko.tamabox.client.core.KeyFiles.allowedExternalUrl(trimmed)
    if (direct != null) return direct
    // 相对链接基于当前站点解析后再过同一份外链白名单。
    val resolved = resolveUrl(baseUrl, trimmed)
    return one.shiroko.tamabox.client.core.KeyFiles.allowedExternalUrl(resolved)
}

/** 把 Markdown 渲染成 AnnotatedString：标题/强调/删除线/代码/链接/列表/引用/代码块/表格文本。 */
fun buildMarkdown(
    source: String,
    baseUrl: String,
    onLink: ((String) -> Unit)? = null,
): AnnotatedString {
    val out = buildAnnotatedString {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var inCode = false
        var firstBlock = true
        fun newline() {
            if (!firstBlock) append("\n")
            firstBlock = false
        }
        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) {
                inCode = !inCode
                continue
            }
            if (inCode) {
                newline()
                withStyleCompat(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)) {
                    append(line)
                }
                continue
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            newline()
            when {
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceAtMost(6)
                    val text = trimmed.drop(level).trim()
                    withStyleCompat(
                        SpanStyle(fontWeight = FontWeight.Bold, fontSize = (1.35 - level * 0.08).em),
                    ) { appendInline(text, baseUrl, onLink) }
                }
                trimmed.startsWith("> ") || trimmed == ">" -> {
                    withStyleCompat(SpanStyle(color = Color(0xFF8A8F98), fontStyle = FontStyle.Italic)) {
                        append("│ ")
                        appendInline(trimmed.removePrefix(">").trim(), baseUrl, onLink)
                    }
                }
                Regex("^([-*_])\\1{2,}$").matches(trimmed.replace(" ", "")) -> append("────────────")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    append("• ")
                    appendInline(trimmed.drop(2).trim(), baseUrl, onLink)
                }
                Regex("^\\d+[.)]\\s+.*").matches(trimmed) -> appendInline(trimmed, baseUrl, onLink)
                trimmed.startsWith("|") -> {
                    withStyleCompat(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)) {
                        append(trimmed)
                    }
                }
                else -> appendInline(trimmed, baseUrl, onLink)
            }
        }
    }
    return out
}

private inline fun androidx.compose.ui.text.AnnotatedString.Builder.withStyleCompat(
    style: SpanStyle,
    crossinline content: androidx.compose.ui.text.AnnotatedString.Builder.() -> Unit,
) {
    pushStyle(style)
    content()
    pop()
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInline(
    text: String,
    baseUrl: String,
    onLink: ((String) -> Unit)?,
) {
    var index = 0
    val bold = SpanStyle(fontWeight = FontWeight.Bold)
    val italic = SpanStyle(fontStyle = FontStyle.Italic)
    val strike = SpanStyle(textDecoration = TextDecoration.LineThrough)
    val code = SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x1A888888), fontSize = 13.sp)
    val link = SpanStyle(color = Color(0xFF3B82F6), textDecoration = TextDecoration.Underline)
    for (m in INLINE_REGEX.findAll(text)) {
        if (m.range.first > index) append(text.substring(index, m.range.first))
        val g = m.groups
        when {
            g[1] != null -> withStyleCompat(bold) { append(g[1]!!.value) }
            g[2] != null -> withStyleCompat(bold) { append(g[2]!!.value) }
            g[3] != null -> withStyleCompat(strike) { append(g[3]!!.value) }
            g[4] != null -> withStyleCompat(code) { append(g[4]!!.value) }
            g[5] != null -> appendLink(g[5]!!.value, g[6]!!.value, baseUrl, link, onLink)
            g[7] != null -> appendLink(g[7]!!.value, g[7]!!.value, baseUrl, link, onLink)
            g[8] != null -> withStyleCompat(italic) { append(g[8]!!.value) }
        }
        index = m.range.last + 1
    }
    if (index < text.length) append(text.substring(index))
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendLink(
    label: String,
    target: String,
    baseUrl: String,
    style: SpanStyle,
    onLink: ((String) -> Unit)?,
) {
    val resolved = resolveMarkdownLink(target, baseUrl)
    if (resolved == null) {
        append(label)
        return
    }
    val listener = onLink?.let { handler ->
        object : LinkInteractionListener {
            override fun onClick(link: LinkAnnotation) {
                handler(resolved)
            }
        }
    }
    pushLink(LinkAnnotation.Url(url = resolved, styles = TextLinkStyles(style = style), linkInteractionListener = listener))
    append(label)
    pop()
}

@Composable
fun MarkdownText(
    text: String,
    baseUrl: String = "",
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val handler = LocalExternalLinkHandler.current
    val rendered = remember(text, baseUrl, handler) { buildMarkdown(text, baseUrl, handler) }
    Text(rendered, modifier = modifier, style = style)
}

// ───────────────────────── 时间 / 基础组件 ─────────────────────────

fun formatTime(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        OffsetDateTime.parse(raw).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrElse { raw.take(16).replace('T', ' ') }
}

/** 统一的顶部栏：可选返回按钮、标题/副标题、右侧操作区。 */
@Composable
fun AppTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(
            start = if (onBack != null) 2.dp else 18.dp,
            end = 6.dp,
            top = 6.dp,
            bottom = 6.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(AppIcons.Back, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = if (onBack != null) 0.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/** 统一的卡片：细描边 + 圆角，替代厚重的填色卡片。 */
@Composable
fun TCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = border,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = border,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    TCard {
        SectionTitle(title)
        content()
    }
}

@Composable
fun LoadingBox(text: String = "正在加载…", modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun MessageCard(
    text: String,
    isError: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val container = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = container,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = contentColor)
            if (onRetry != null) {
                Text(
                    "重试",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { onRetry() }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/** 紧凑的可选中胶囊，替代 Material 默认偏大的 FilterChip。 */
@Composable
fun Pill(
    text: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val label: @Composable () -> Unit = {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
        )
    }
    // 使用 Surface(onClick=...) 的可点击重载，避免依赖外层 Modifier.clickable 与
    // Surface 内部 pointerInput 的处理顺序，确保真机点击/无障碍操作稳定触发。
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(50),
            color = bg,
            content = label,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(50),
            color = bg,
            content = label,
        )
    }
}

/** 分段选择器：用于主筛选（如 全部 / 待回答 / 已回答），更省纵向空间。 */
@Composable
fun SegmentedPills(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEach { (value, label) ->
                val sel = value == selected
                Surface(
                    onClick = { if (!sel) onSelect(value) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(9.dp),
                    color = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent,
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChipScroll(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun SmallTag(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

@Composable
fun AccentTag(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        maxLines = 1,
    )
}

/** 详情页右上角的“更多”菜单。 */
@Composable
fun OverflowMenu(items: List<Pair<String, () -> Unit>>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(AppIcons.More, contentDescription = "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        expanded = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
fun EmptyHint(text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            AppIcons.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(30.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
