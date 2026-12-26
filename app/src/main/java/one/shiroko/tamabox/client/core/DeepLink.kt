package one.shiroko.tamabox.client.core

import java.net.URI

/** 已解析的客户端深链目标。domain 为空表示链接没有指定提问箱域名（例如 /vote/{token}）。 */
data class BoxLinkTarget(
    val domain: String = "",
    val questionId: Long? = null,
    val voteToken: String = "",
)

/**
 * 解析 https://host/_/{domain}/{questionId}（也兼容 /_/{domain}/questions/{questionId}）与 /vote/{token}。
 * 纯函数，不依赖 Android，便于单测。
 */
internal fun parseBoxLink(rawUrl: String): BoxLinkTarget {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return BoxLinkTarget()
    return parseBoxLinkPath(uri.path.orEmpty())
}

internal fun parseBoxLinkPath(path: String): BoxLinkTarget =
    parseBoxLinkSegments(path.split('/').filter { it.isNotEmpty() })

internal fun parseBoxLinkSegments(rawSegments: List<String>): BoxLinkTarget {
    val segments = rawSegments.map { it.trim() }.filter { it.isNotEmpty() }
    if (segments.size >= 2 && segments[0] == "_") {
        val questionId = segments.lastOrNull()?.toLongOrNull()?.takeIf { it > 0 }
        return BoxLinkTarget(domain = segments[1].lowercase(), questionId = questionId)
    }
    if (segments.size >= 2 && segments[0] == "vote") {
        return BoxLinkTarget(voteToken = segments[1])
    }
    return BoxLinkTarget()
}

/** 访客模式深链目标：仅 http/https 的提问箱/投票链接；其他链接返回 null（交给浏览器）。 */
data class VisitorLinkTarget(
    val server: String,
    val domain: String = "",
    val questionId: Long? = null,
    val questionToken: String = "",
    val voteToken: String = "",
)

/**
 * 把任意外部提问箱链接转换为「访客模式」目标。
 *
 * - `/_/{domain}[/{questionId}]?t=token` → 访客提问箱/单题（token 用于私密或未回答的自己的提问）
 * - `/vote/{token}` → 访客投票
 * - 其他路径或非 http(s) 链接 → null
 *
 * 这里不做「是否已登录该箱主」的判断：调用方先尝试箱主模式，未命中同一箱主的设备密钥时再用它。
 */
internal fun visitorLinkFor(rawUrl: String): VisitorLinkTarget? {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrBlank() || uri.userInfo != null) return null
    val link = parseBoxLink(trimmed)
    if (link.domain.isNotBlank()) {
        // 箱主 domain 在服务端是按原样、区分大小写存储和查询的（例如 Lanius），
        // 这里必须保留链接中的大小写；parseBoxLink 的 lowercased domain 只用于登录站点匹配。
        val rawDomain = uri.path.orEmpty()
            .split('/')
            .filter { it.isNotEmpty() }
            .let { segments -> if (segments.size >= 2 && segments[0] == "_") segments[1].trim() else "" }
        val token = uri.rawQuery.orEmpty()
            .split('&')
            .firstOrNull { it.startsWith("t=") }
            ?.substring(2)
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            .orEmpty()
        return VisitorLinkTarget(
            server = "$scheme://${uri.rawAuthority}",
            domain = rawDomain.ifBlank { link.domain },
            questionId = link.questionId,
            questionToken = token,
        )
    }
    if (link.voteToken.isNotBlank()) {
        return VisitorLinkTarget(server = "$scheme://${uri.rawAuthority}", voteToken = link.voteToken)
    }
    return null
}

/** KeyFile.target 若为 /_/{domain}（旧版/手工导入的密钥文件）则返回 domain，否则返回 null。 */
internal fun boxDomainOfProfile(key: KeyFile): String? {
    val target = key.target.trim()
    if (target.isEmpty()) return null
    val path = runCatching { URI(target).path }.getOrNull() ?: return null
    return parseBoxLinkPath(path).domain.takeIf { it.isNotEmpty() }
}

private fun effectivePort(uri: URI): Int = when {
    uri.port != -1 -> uri.port
    uri.scheme.equals("https", ignoreCase = true) -> 443
    uri.scheme.equals("http", ignoreCase = true) -> 80
    else -> -1
}

/** 协议、主机、有效端口完全一致才算同源（避免 http/https、默认端口被绕过）。 */
internal fun sameServerOrigin(a: String, b: String): Boolean {
    val ua = runCatching { URI(a.trim()) }.getOrNull() ?: return false
    val ub = runCatching { URI(b.trim()) }.getOrNull() ?: return false
    val schemeA = ua.scheme?.lowercase().orEmpty()
    val schemeB = ub.scheme?.lowercase().orEmpty()
    if (schemeA.isEmpty() || schemeA != schemeB) return false
    val hostA = ua.host?.lowercase().orEmpty()
    val hostB = ub.host?.lowercase().orEmpty()
    if (hostA.isEmpty() || hostA != hostB) return false
    if (ua.userInfo != null || ub.userInfo != null) return false
    return effectivePort(ua) == effectivePort(ub)
}

/**
 * 在已登录的站点中选择深链目标站点：
 * - /_/{domain}/... 必须匹配同源且属于该 domain 的 profile，绝不回退到同源第一个站点
 *   （同一台服务器上可能有多个箱主，同号题目属于不同账号）；
 * - 没有 domain 的链接（/vote/{token} 等）保持旧行为：选同源第一个 profile。
 */
internal fun selectProfileForLink(
    profiles: List<KeyFile>,
    rawUrl: String,
    domainOf: (KeyFile) -> String? = { boxDomainOfProfile(it) },
): KeyFile? {
    val sameOrigin = profiles.filter { sameServerOrigin(it.server, rawUrl) }
    if (sameOrigin.isEmpty()) return null
    val link = parseBoxLink(rawUrl)
    if (link.domain.isNotEmpty()) {
        return sameOrigin.firstOrNull { profile ->
            val domain = domainOf(profile)?.trim()?.removePrefix("@")?.lowercase().orEmpty()
            domain.isNotEmpty() && domain == link.domain
        }
    }
    return sameOrigin.firstOrNull()
}

/**
 * 按 link_token 搜索投票：从第一页开始沿 next_cursor 一直向后翻页，直到找到或没有更多。
 * 返回 null 表示到达末尾（或服务端游标异常）仍未找到。
 */
internal suspend fun findVoteAcrossPages(
    token: String,
    startCursor: String = "",
    maxPages: Int = 100,
    fetchPage: suspend (cursor: String) -> VoteListPage,
): VoteSummary? {
    val wanted = token.trim()
    if (wanted.isEmpty()) return null
    var cursor = startCursor.trim()
    val seenCursors = mutableSetOf<String>()
    if (cursor.isNotEmpty()) seenCursors.add(cursor)
    var pages = 0
    while (pages < maxPages) {
        val page = fetchPage(cursor)
        page.items.firstOrNull { it.linkToken == wanted }?.let { return it }
        pages++
        if (!page.hasMore) return null
        val next = page.nextCursor.trim()
        // 空游标或重复游标会让服务端异常时陷入死循环，直接按未找到处理。
        if (next.isEmpty() || !seenCursors.add(next)) return null
        cursor = next
    }
    return null
}
