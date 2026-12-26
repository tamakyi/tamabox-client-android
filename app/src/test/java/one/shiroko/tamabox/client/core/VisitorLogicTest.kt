package one.shiroko.tamabox.client.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class VisitorLogicTest {
    @Test
    fun solvesMathQuestions() {
        assertEquals(15L, solveMathQuestion("12 + 3 ="))
        assertEquals(13L, solveMathQuestion("20 - 7 ="))
        assertEquals(42L, solveMathQuestion("6 × 7 ="))
        assertEquals(42L, solveMathQuestion("6 * 7 ="))
        assertEquals(42L, solveMathQuestion("6x7"))
        assertNull(solveMathQuestion("one plus one"))
        assertNull(solveMathQuestion(""))
    }

    @Test
    fun solvesAltchaChallengeAndBuildsPayload() {
        val salt = "localsalt?expires=9999999999"
        val number = 123L
        val digest = MessageDigest.getInstance("SHA-256").digest((salt + number).toString().toByteArray())
        val target = digest.joinToString("") { "%02x".format(it) }
        val token = solveAltchaChallenge(VisitorAltchaChallenge(
            algorithm = "SHA-256", challenge = target, maxNumber = 1000, salt = salt, signature = "sig",
        ))
        assertNotNull(token)
        val decoded = JSONObject(String(Base64.getDecoder().decode(token), Charsets.UTF_8))
        assertEquals(123L, decoded.getLong("number"))
        assertEquals(target, decoded.getString("challenge"))
        assertEquals(salt, decoded.getString("salt"))
        assertEquals("SHA-256", decoded.getString("algorithm"))
        assertEquals("sig", decoded.getString("signature"))

        assertNull(solveAltchaChallenge(VisitorAltchaChallenge(
            algorithm = "SHA-256", challenge = "00".repeat(32), maxNumber = 10, salt = salt, signature = "sig",
        )))
        assertNull(solveAltchaChallenge(VisitorAltchaChallenge(
            algorithm = "SHA-512", challenge = target, maxNumber = 1000, salt = salt, signature = "sig",
        )))
        assertNull(solveAltchaChallenge(VisitorAltchaChallenge(
            algorithm = "SHA-256", challenge = target, maxNumber = 1000, salt = salt, signature = "",
        )))
    }

    @Test
    fun parsesBoxDataIncludingPasswordGateAndFeatures() {
        val json = JSONObject("""
            {
              "box": {"domain":"alice","name":"Alice","avatar":"/avatar.png","intro":"hi",
                "tag_list":["测试","问答"],"answered_count":2,"page_password_required":false,
                "can_ask":true,"ask_enabled":true,"ask_requires_password":true,"ask_requires_login":false,
                "vote_enabled":true,"limits":{"question_content_len":1000,"follow_up_content_len":2000,"custom_answer_len":200,"max_follow_up_count":3},
                "captcha":{"type":"math","supported":true}},
              "questions":{"items":[{"id":3,"content":"置顶问题","created_at":"2026-01-01T00:00:00Z","is_pinned":true,"is_private":false}],
                "has_more":true,"next_cursor":"cursor-1"},
              "votes":[{"id":2,"title":"午餐吃什么","type":"single","status":"published","effective_status":"published","link_token":"tok","created_at":"2026-01-01T00:00:00Z"}]
            }
        """.trimIndent())
        val data = parseVisitorBoxData(json)
        assertEquals("alice", data.box.domain)
        assertEquals("Alice", data.box.name)
        assertEquals(listOf("测试", "问答"), data.box.tagList)
        assertEquals(2L, data.box.answeredCount)
        assertTrue(data.box.canAsk)
        assertTrue(data.box.askRequiresPassword)
        assertTrue(data.box.voteEnabled)
        assertEquals(1000, data.box.limits.questionContentLen)
        assertEquals("math", data.box.captcha.type)
        assertTrue(data.box.captcha.supported)
        assertEquals(1, data.questions.items.size)
        assertEquals(3L, data.questions.items[0].id)
        assertTrue(data.questions.items[0].isPinned)
        assertTrue(data.questions.hasMore)
        assertEquals("cursor-1", data.questions.nextCursor)
        assertEquals(1, data.votes.size)
        assertEquals("tok", data.votes[0].linkToken)
        assertEquals("published", data.votes[0].effectiveStatus)

        val locked = parseVisitorBoxData(JSONObject("""{"box":{"domain":"carol","page_password_required":true,"ask_enabled":false,"vote_enabled":false},"questions":{"items":[]},"votes":[]}"""))
        assertTrue(locked.box.pagePasswordRequired)
        assertFalse(locked.box.canAsk)
        assertTrue(locked.questions.items.isEmpty())
        assertTrue(locked.votes.isEmpty())
    }

    @Test
    fun parsesQuestionEnvelopeAndFollowUps() {
        val env = parseVisitorQuestionEnvelope(JSONObject("""
            {"owner":{"name":"Alice","domain":"alice","avatar":""},
             "question":{"id":9,"content":"问题","answer":"**回答**","is_answered":true,"is_private":false,
               "is_pinned":false,"is_questioner":true,"created_at":"2026-01-01T00:00:00Z",
               "answered_at":"2026-01-01T01:00:00Z","ask_images":[],"answer_images":["/a.png"],
               "follow_ups":[{"id":1,"content":"追问一","answer":"回复一","created_at":"2026-01-01T02:00:00Z"}],
               "follow_up_limit":3,"follow_up_remaining":2,"can_follow_up":true,"waiting_follow_up_reply":false}}
        """.trimIndent()))
        assertEquals("Alice", env.owner.name)
        val q = env.question
        assertEquals(9L, q.id)
        assertTrue(q.isAnswered && q.isQuestioner)
        assertEquals("**回答**", q.answer)
        assertEquals(listOf("/a.png"), q.answerImages)
        assertEquals(1, q.followUps.size)
        assertEquals("追问一", q.followUps[0].content)
        assertEquals("回复一", q.followUps[0].answer)
        assertEquals(2, q.followUpRemaining)
        assertTrue(q.canFollowUp)
        assertFalse(q.waitingFollowUpReply)
    }

    @Test
    fun parsesVoteDetailAndResultsVisibility() {
        val detail = parseVisitorVoteDetail(JSONObject("""
            {"vote":{"id":2,"title":"午餐吃什么","description":"desc","type":"single","status":"published",
               "visibility":"public","voter_scope":"anyone","show_result":"after_vote","allow_custom":false,
               "max_choices":1,"quota_limit":0,"link_token":"tok","share_url":"https://x/vote/tok",
               "submission_count":1,"option_count":2,"effective_status":"published","remaining_text":"剩余 1 天"},
             "options":[{"id":10,"content":"面条"},{"id":11,"content":"米饭"}],
             "form_fields":[{"id":20,"field_type":"radio","label":"颜色","required":true,"max_length":0,
               "options":["红","蓝"],"sort_order":0,"allow_custom":true}],
             "has_voted":true,"can_vote":false,"not_started":false,"ended":false,"show_results":true,
             "results":{"type":"single","total":1,"options":[]},
             "vote_enabled":true,"requires_login":false,"write_blocked_reason":"already_voted",
             "results_hidden_reason":"","captcha":{"type":"math","supported":true},
             "custom_field_marker":"__tb_custom_option__","max_custom_len":200,
             "owner":{"name":"Alice","domain":"alice","avatar":""}}
        """.trimIndent()))
        assertEquals(2L, detail.vote.id)
        assertEquals("single", detail.vote.type)
        assertEquals(2, detail.options.size)
        assertEquals("面条", detail.options[0].content)
        assertEquals(1, detail.formFields.size)
        assertEquals(listOf("红", "蓝"), detail.formFields[0].options)
        assertTrue(detail.formFields[0].allowCustom)
        assertTrue(detail.hasVoted)
        assertFalse(detail.canVote)
        assertTrue(detail.showResults)
        assertEquals(1L, detail.results?.optLong("total"))
        assertEquals("already_voted", detail.writeBlockedReason)
        assertEquals("", detail.resultsHiddenReason)
        assertEquals("math", detail.captcha.type)
        assertEquals("__tb_custom_option__", detail.customFieldMarker)
        assertEquals("Alice", detail.owner.name)

        val hidden = parseVisitorVoteDetail(JSONObject("""
            {"vote":{"id":3,"type":"single","effective_status":"published"},"options":[],
             "form_fields":[],"has_voted":false,"can_vote":true,"show_results":false,
             "vote_enabled":true,"write_blocked_reason":"","results_hidden_reason":"results_after_vote",
             "captcha":{"type":"altcha","supported":true}}
        """.trimIndent()))
        assertNull(hidden.results)
        assertFalse(hidden.showResults)
        assertEquals("results_after_vote", hidden.resultsHiddenReason)
        assertTrue(hidden.canVote)
        assertEquals("altcha", hidden.captcha.type)
    }

    @Test
    fun parsesAskResultAndCreatedToken() {
        val result = parseVisitorAskResult(JSONObject("""
            {"ok":true,"message":"ok","question":{"id":12,"token":"abc123","is_private":true,
             "created_at":"2026-01-01T00:00:00Z","public_url":"/_/alice/12","private_url":"/_/alice/12?t=abc123"}}
        """.trimIndent()))
        assertEquals(12L, result.question.id)
        assertEquals("abc123", result.question.token)
        assertTrue(result.question.isPrivate)
        assertEquals("/_/alice/12?t=abc123", result.question.privateUrl)
        assertEquals("ok", result.message)
    }
}
