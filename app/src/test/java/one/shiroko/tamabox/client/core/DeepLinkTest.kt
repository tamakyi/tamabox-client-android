package one.shiroko.tamabox.client.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkTest {
    private fun vote(id: Long, token: String) = VoteSummary(
        id = id, title = "v$id", description = "", type = "single", status = "published",
        visibility = "public", voterScope = "all", showResult = "always", allowCustom = false,
        maxChoices = 1, startAt = null, endAt = null, quotaLimit = 0, linkToken = token,
        shareUrl = "", submissionCount = 0, optionCount = 2, effectiveStatus = "published", remainingText = "",
    )

    private fun profile(id: String, server: String, token: String, target: String = "") =
        KeyFile(version = 1, id = id, server = server, token = token, device = id, target = target)

    @Test
    fun parsesQuestionAndVoteLinks() {
        val q = parseBoxLink("https://box.example.com/_/Alice/42?from=notify")
        assertEquals("alice", q.domain)
        assertEquals(42L, q.questionId)
        val vote = parseBoxLink("https://box.example.com/vote/tok_abc123")
        assertEquals("tok_abc123", vote.voteToken)
        assertEquals("dev", parseBoxLink("https://box.example.com/_/dev/questions/7").domain)
        assertEquals(7L, parseBoxLink("https://box.example.com/_/dev/questions/7").questionId)
    }

    @Test
    fun selectsProfileMatchingBoxDomain() {
        val a = profile("a", "https://box.example.com", "tbk_a", "/_/alice")
        val b = profile("b", "https://box.example.com", "tbk_b", "/_/bob")
        val selected = selectProfileForLink(listOf(a, b), "https://box.example.com/_/bob/42")
        assertEquals("b", selected?.id)
        // 同站点其他箱主的 domain 绝不能回落到同源第一个 profile。
        assertNull(selectProfileForLink(listOf(a, b), "https://box.example.com/_/carol/42"))
        // 不同协议/端口不算同源。
        assertNull(selectProfileForLink(listOf(a), "http://box.example.com/_/alice/42"))
        assertNull(selectProfileForLink(listOf(a), "https://box.example.com:8443/_/alice/42"))
    }

    @Test
    fun findsVoteBeyondFirstPageAndStopsOnBadCursor() = runBlocking {
        val pages = listOf(
            VoteListPage(items = listOf(vote(1, "one")), hasMore = true, nextCursor = "c2"),
            VoteListPage(items = listOf(vote(2, "two")), hasMore = true, nextCursor = "c3"),
            VoteListPage(items = listOf(vote(3, "three")), hasMore = false, nextCursor = ""),
        )
        val seen = mutableListOf<String>()
        val found = findVoteAcrossPages("three", startCursor = "c2") { cursor ->
            seen += cursor
            if (cursor == "c2") pages[1] else pages[2]
        }
        assertNotNull(found)
        assertEquals(3L, found?.id)
        assertEquals(listOf("c2", "c3"), seen)

        var calls = 0
        val stuck = findVoteAcrossPages("none", startCursor = "") {
            calls++
            VoteListPage(items = emptyList(), hasMore = true, nextCursor = "same")
        }
        assertNull(stuck)
        assertEquals(2, calls)
    }

    @Test
    fun visitorLinkKeepsServerDomainQuestionAndToken() {
        val q = visitorLinkFor("https://box.example.com/_/Alice/42?t=tok_secret&from=x")
        assertNotNull(q)
        assertEquals("https://box.example.com", q?.server)
        // 服务端 domain 区分大小写：访客目标必须保留原始大小写（匹配已登录站点时才忽略大小写）。
        assertEquals("Alice", q?.domain)
        assertEquals(42L, q?.questionId)
        assertEquals("tok_secret", q?.questionToken)

        val box = visitorLinkFor("https://box.example.com:8443/_/bob")
        assertEquals("https://box.example.com:8443", box?.server)
        assertEquals("bob", box?.domain)
        assertNull(box?.questionId)
        assertEquals("", box?.questionToken)

        val mixedCase = visitorLinkFor("https://box.shiroko.one/_/Lanius/12?t=tok")
        assertEquals("Lanius", mixedCase?.domain)
        assertEquals(12L, mixedCase?.questionId)
        assertEquals("tok", mixedCase?.questionToken)

        val vote = visitorLinkFor("https://box.example.com/vote/tok123")
        assertEquals("https://box.example.com", vote?.server)
        assertEquals("tok123", vote?.voteToken)
        assertEquals("", vote?.domain)
    }

    @Test
    fun visitorLinkRejectsNonBoxAndUnsafeUrls() {
        assertNull(visitorLinkFor("https://box.example.com/"))
        assertNull(visitorLinkFor("https://box.example.com/explore"))
        assertNull(visitorLinkFor("javascript:alert(1)"))
        assertNull(visitorLinkFor("file:///etc/passwd"))
        assertNull(visitorLinkFor("https://user:pass@box.example.com/_/alice/1"))
        assertNull(visitorLinkFor("not a url"))
    }
}
