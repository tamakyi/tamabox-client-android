package one.shiroko.tamabox.client.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 可选的真实站点冒烟测试：设置环境变量 TAMABOX_LIVE_SERVER 与 TAMABOX_LIVE_TOKEN 后才运行。
 * 未设置时直接跳过，不会把任何测试密钥写进仓库。
 *
 * 覆盖 ClientApi 的读接口、可逆写接口（读/未读、置顶/取消、设置原值回写）、
 * 投票结果与流式 CSV 导出、SSE/轮询依赖的通知接口。
 */
class LiveClientApiTest {
    private fun env(): Pair<String, String>? {
        val server = System.getenv("TAMABOX_LIVE_SERVER")?.trim().orEmpty()
        val token = System.getenv("TAMABOX_LIVE_TOKEN")?.trim().orEmpty()
        return if (server.isNotEmpty() && token.isNotEmpty()) server to token else null
    }

    @Test
    fun readsAndReversibleWritesAgainstLiveServer() = runBlocking {
        val (server, token) = env() ?: run {
            assumeTrue("未配置 TAMABOX_LIVE_SERVER / TAMABOX_LIVE_TOKEN，跳过真实站点冒烟测试", false)
            return@runBlocking
        }
        val cacheDir = Files.createTempDirectory("tamabox-http-cache").toFile()
        val networkCodes = mutableListOf<Int>()
        val cachedHttp = OkHttpClient.Builder()
            .cache(Cache(cacheDir, 4L * 1024 * 1024))
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                synchronized(networkCodes) { networkCodes.add(response.code) }
                response
            }
            .build()
        val api = ClientApi("TamaBoxLiveSmokeTest", cachedHttp)
        try {
            runLiveChecks(server, token, api, networkCodes)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private suspend fun runLiveChecks(
        server: String,
        token: String,
        api: ClientApi,
        networkCodes: MutableList<Int>,
    ) {

        val profile = api.profile(server, token)
        assertTrue("profile.user.id 应大于 0", profile.user.id > 0)
        // 同一客户端第二次带 If-None-Match 请求：服务端应返回 304，由 OkHttp 用缓存体透明还原。
        val profileAgain = api.profile(server, token)
        assertEquals(profile.user.id, profileAgain.user.id)
        assertTrue("profile 应触发 304 条件请求，实际网络状态码=$networkCodes", synchronized(networkCodes) { networkCodes.contains(304) })

        val settings = api.getSettings(server, token)
        assertTrue(settings.user.id > 0)
        assertNotNull(settings.limits)

        val firstPage = api.listQuestions(server, token, QuestionListFilter(limit = 5))
        assertNotNull(firstPage.stats)
        assertTrue("列表 content 应按 excerpt_len=120 截断", firstPage.items.all { it.content.length <= 121 })
        assertTrue("测试账号应有超过 3 条提问以验证翻页", firstPage.items.size > 3)
        val smallFirst = api.listQuestions(server, token, QuestionListFilter(limit = 3))
        assertTrue(smallFirst.hasMore)
        val smallSecond = api.listQuestions(server, token, QuestionListFilter(limit = 3, cursor = smallFirst.nextCursor))
        assertNull("翻页 with_stats=0 时服务端不应再返回 stats", smallSecond.stats)
        assertTrue(smallSecond.items.isNotEmpty())
        val target = firstPage.items.firstOrNull { it.id == 521L }
            ?: firstPage.items.firstOrNull { !it.isPinned }
            ?: firstPage.items.firstOrNull()
        assumeTrue("真实站点没有可测试的提问，跳过写接口验证", target != null)
        val id = target!!.id

        // 置顶 → 取消置顶：验证 ActionResult 字段并恢复原状态。
        val pinOriginal = api.getQuestion(server, token, id).isPinned
        val pin1 = api.questionTogglePin(server, token, id)
        assertEquals(!pinOriginal, pin1.isPinned ?: !pinOriginal)
        val pin2 = api.questionTogglePin(server, token, id)
        assertEquals(pinOriginal, pin2.isPinned ?: pinOriginal)
        assertEquals(pinOriginal, api.getQuestion(server, token, id).isPinned)

        // 已读/未读 → 恢复原状态。服务端不允许把「已回答」的问题标为未读，故选未回答的问题。
        val readTarget = firstPage.items.firstOrNull { !it.isAnswered }
        if (readTarget != null) {
            val readId = readTarget.id
            val readOriginal = api.getQuestion(server, token, readId).isRead
            if (readOriginal) {
                val unread = api.questionSetUnread(server, token, readId)
                assertEquals(false, unread.isRead)
                assertFalse(api.getQuestion(server, token, readId).isRead)
                val read = api.questionSetRead(server, token, readId)
                assertEquals(true, read.isRead)
                assertTrue(api.getQuestion(server, token, readId).isRead)
            } else {
                val read = api.questionSetRead(server, token, readId)
                assertEquals(true, read.isRead)
                assertTrue(api.getQuestion(server, token, readId).isRead)
                val unread = api.questionSetUnread(server, token, readId)
                assertEquals(false, unread.isRead)
                assertFalse(api.getQuestion(server, token, readId).isRead)
            }
        }

        // 设置接口原值回写：验证 suspend 网络层与服务端返回字段，不改动实际值。
        val themeResp = api.updateTheme(server, token, settings.profile.theme)
        assertTrue(themeResp.optBoolean("ok", false))
        val chatResp = api.updateChatSettings(
            server, token, settings.user.chatMaxMessages, settings.user.dailyMessageLimit,
        )
        assertTrue(chatResp.optBoolean("ok", false))
        val harassmentResp = api.updateHarassment(server, token, settings.security.harassmentRegisterOnly)
        assertTrue(harassmentResp.optBoolean("ok", false))
        val profileResp = api.updateProfile(server, token, org.json.JSONObject().apply {
            put("name", settings.user.name)
            put("intro", settings.profile.intro)
            put("language", settings.user.language)
            put("notify_email", settings.user.notifyEmail)
            put("telegram_chat_id", settings.user.telegramChatId)
        })
        assertTrue(profileResp.optBoolean("ok", false))

        val chats = api.listChats(server, token, limit = 30)
        assertTrue(chats.total >= chats.items.size)
        chats.items.firstOrNull()?.let { convo ->
            val detail = api.getChat(server, token, convo.token)
            assertEquals(convo.token, detail.token)
            assertTrue(detail.messages.isNotEmpty())
            val full = api.getChat(server, token, convo.token, limit = 100)
            if (full.messages.size > 2) {
                val page1 = api.getChat(server, token, convo.token, limit = 2)
                assertTrue("limit=2 应返回 has_more", page1.hasMore)
                assertTrue(page1.nextCursor.isNotBlank())
                assertEquals(2, page1.messages.size)
                assertEquals(full.messages.last().id, page1.messages.last().id)
                val page2 = api.getChat(server, token, convo.token, limit = 2, beforeId = page1.nextCursor.toLong())
                assertTrue(page2.messages.isNotEmpty())
                assertTrue("下一页应更早", page2.messages.maxOf { it.id } < page1.messages.minOf { it.id })
                assertEquals(full.messages.size, (page1.messages + page2.messages).map { it.id }.distinct().size)
            }
        }

        val votes = api.listVotes(server, token, limit = 30)
        votes.items.firstOrNull()?.let { vote ->
            val detail = api.getVote(server, token, vote.id)
            assertEquals(vote.id, detail.vote.id)
            if (detail.vote.effectiveStatus != "draft") {
                val results = api.voteResults(server, token, vote.id)
                assertTrue(results.has("results"))
                val paged = api.voteResults(server, token, vote.id, textLimit = 20, textOffset = 0)
                assertTrue(paged.has("results"))
                val out = ByteArrayOutputStream()
                api.exportVoteCsvTo(server, token, vote.id, out)
                val csv = out.toString(Charsets.UTF_8.name())
                assertTrue("CSV 导出不应为空", csv.isNotBlank())
            }
        }

        val keys = api.listClientKeys(server, token)
        assertNotNull(keys.policy)
        val insights = api.insights(server, token)
        assertNotNull(insights.funnel)
        val explore = api.explore(server, "测试", "latest", 1)
        assertTrue(explore.page >= 1)
        val fullExplore = api.explore(server, "", "latest", 1)
        val usersOnly = api.explore(server, "", "latest", 1, include = "users")
        assertEquals(fullExplore.total, usersOnly.total)
        assertEquals(fullExplore.users.size, usersOnly.users.size)
        assertTrue(usersOnly.hotTags.isEmpty())
        assertTrue(usersOnly.recommendUsers.isEmpty())
        assertTrue(usersOnly.hotVotes.isEmpty())
        assertTrue(usersOnly.allVotes.isEmpty())
        assertTrue(fullExplore.hotTags.isNotEmpty() || fullExplore.recommendUsers.isNotEmpty() || fullExplore.allVotes.isNotEmpty())

        val poll = ApiClient("TamaBoxLiveSmokeTest", "1.0.0")
        val summary = poll.pollNotifications(server, token, null)
        assertTrue(summary.latestId >= 0)
        // 当前服务端支持仅 Authorization 头（不带表单 token）。
        val bearerOnly = OkHttpClient().newCall(
            Request.Builder()
                .url(server.trimEnd('/') + "/api/v1/client/notifications")
                .header("Authorization", "Bearer $token")
                .post(okhttp3.FormBody.Builder().add("after", "0").build())
                .build(),
        ).execute()
        bearerOnly.use { assertEquals(200, it.code) }
    }
}
