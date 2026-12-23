package one.shiroko.tamabox.client.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

// ───────────────────────── 图片加载（原生，不依赖 WebView） ─────────────────────────

private object ImageCache {
    private const val MAX_DIMENSION = 1400
    private const val MAX_CACHE_BYTES = 48 * 1024 * 1024

    // 按解码后的像素字节数计量，避免图片数量不多但分辨率很大时 OOM。
    private val memory = object : LruCache<String, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun cached(url: String): ImageBitmap? = memory.get(url)

    fun load(url: String): ImageBitmap? {
        memory.get(url)?.let { return it }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "TamaBoxClient-Android").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val stream = resp.body?.byteStream() ?: return null
                val bytes = stream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 12L * 1024 * 1024) return null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxSide / sample > MAX_DIMENSION) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
            }
        }.getOrNull()?.also { memory.put(url, it) }
    }
}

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
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
) {
    var bitmap by remember(url) { mutableStateOf(ImageCache.cached(url)) }
    LaunchedEffect(url) {
        if (bitmap == null) {
            val loaded = withContext(Dispatchers.IO) { ImageCache.load(url) }
            if (loaded != null) bitmap = loaded
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = contentDescription,
            modifier = modifier.clip(shape),
            contentScale = contentScale,
        )
    } else {
        Box(
            modifier = modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

// ───────────────────────── Markdown 轻量渲染 ─────────────────────────

private val INLINE_REGEX = Regex(
    "\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|`([^`]+)`|\\[([^\\]]+)]\\(([^)\\s]+)\\)|(https?://[^\\s)]+)|(?<!\\*)\\*(?!\\*)([^*\\n]+?)\\*(?!\\*)",
)

/** 把 Markdown 渲染成 AnnotatedString：标题/强调/删除线/代码/链接/列表/引用/代码块/表格文本。 */
fun buildMarkdown(source: String, baseUrl: String): AnnotatedString {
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
                    ) { appendInline(text, baseUrl) }
                }
                trimmed.startsWith("> ") || trimmed == ">" -> {
                    withStyleCompat(SpanStyle(color = Color(0xFF8A8F98), fontStyle = FontStyle.Italic)) {
                        append("│ ")
                        appendInline(trimmed.removePrefix(">").trim(), baseUrl)
                    }
                }
                Regex("^([-*_])\\1{2,}$").matches(trimmed.replace(" ", "")) -> append("────────────")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    append("• ")
                    appendInline(trimmed.drop(2).trim(), baseUrl)
                }
                Regex("^\\d+[.)]\\s+.*").matches(trimmed) -> appendInline(trimmed, baseUrl)
                trimmed.startsWith("|") -> {
                    withStyleCompat(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)) {
                        append(trimmed)
                    }
                }
                else -> appendInline(trimmed, baseUrl)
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

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInline(text: String, baseUrl: String) {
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
            g[5] != null -> withStyleCompat(link) { append(g[5]!!.value) }
            g[7] != null -> withStyleCompat(link) { append(g[7]!!.value) }
            g[8] != null -> withStyleCompat(italic) { append(g[8]!!.value) }
        }
        index = m.range.last + 1
    }
    if (index < text.length) append(text.substring(index))
}

@Composable
fun MarkdownText(
    text: String,
    baseUrl: String = "",
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val rendered = remember(text, baseUrl) { buildMarkdown(text, baseUrl) }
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

fun formatFullTime(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        OffsetDateTime.parse(raw).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrElse { raw.replace('T', ' ') }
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

/** 兼容旧页面的标题栏封装。 */
@Composable
fun ScreenHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    AppTopBar(title = title, onBack = onBack, actions = actions)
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
                    modifier = Modifier.clickable { onRetry() }.padding(vertical = 2.dp),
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
fun FilterRow(c: AppController, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    ChipScroll {
        for ((value, label) in options) {
            Pill(label, selected = value == selected) { if (value != selected) onSelect(value) }
        }
    }
}

@Composable
fun SmallTag(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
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
fun VSpace(height: Int = 8) {
    Spacer(Modifier.height(height.dp))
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
