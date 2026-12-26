package one.shiroko.tamabox.client.ui

import one.shiroko.tamabox.client.core.VoteFormField
import one.shiroko.tamabox.client.core.VoteOption
import one.shiroko.tamabox.client.core.VoteSummary
import one.shiroko.tamabox.client.core.VisitorVoteDetail
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VisitorVotePayloadTest {
    private fun summary(type: String) = VoteSummary(
        id = 1, title = "t", description = "", type = type, status = "published", visibility = "public",
        voterScope = "anyone", showResult = "after_vote", allowCustom = type == "rank", maxChoices = 2,
        startAt = null, endAt = null, quotaLimit = 0, linkToken = "tok", shareUrl = "",
        submissionCount = 0, optionCount = 3, effectiveStatus = "published", remainingText = "",
    )

    private fun detail(type: String, options: List<VoteOption> = emptyList(), fields: List<VoteFormField> = emptyList()) =
        VisitorVoteDetail(vote = summary(type), options = options, formFields = fields)

    @Test
    fun buildsSingleMultipleAndRatingPayloads() {
        val d = detail("single", listOf(VoteOption(10, "A"), VoteOption(11, "B")))
        val single = buildVisitorVotePayload(d, 11, emptySet(), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        assertEquals(11L, single.getLong("option_id"))
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(d, 0, emptySet(), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        }

        val m = detail("multiple", listOf(VoteOption(1, "A"), VoteOption(2, "B"), VoteOption(3, "C")))
        val multiple = buildVisitorVotePayload(m, 0, linkedSetOf(1L, 3L), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf(1L, 3L), multiple.getJSONArray("option_ids").let { arr -> (0 until arr.length()).map { arr.getLong(it) } })
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(m, 0, emptySet(), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        }

        val r = detail("rating")
        val rating = buildVisitorVotePayload(r, 0, emptySet(), 8, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        assertEquals(8, rating.getInt("rating_value"))
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(r, 0, emptySet(), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        }
    }

    @Test
    fun buildsRankWithCustomText() {
        val d = detail("rank", listOf(VoteOption(7, "工作"), VoteOption(8, "生活"), VoteOption(9, "学习")))
        val payload = buildVisitorVotePayload(
            d, 0, emptySet(), 0,
            mapOf(7L to "1", 8L to "2", 9L to "3"),
            " 健康 ", emptyMap(), emptyMap(), emptyMap(),
        )
        assertEquals("健康", payload.getString("custom"))
        val ranking = payload.getJSONObject("ranking")
        assertEquals(1.0, ranking.getDouble("7"), 0.0)
        assertEquals(2.0, ranking.getDouble("8"), 0.0)
        assertEquals(3.0, ranking.getDouble("9"), 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(d, 0, emptySet(), 0, mapOf(7L to "1", 8L to "2"), "", emptyMap(), emptyMap(), emptyMap())
        }
    }

    @Test
    fun buildsStructuredFormPayloadIncludingCustomOptionAndFieldTypes() {
        val fields = listOf(
            VoteFormField(101, "radio", "颜色", true, 0, listOf("红", "蓝"), 0, allowCustom = true),
            VoteFormField(102, "checkbox", "环节", false, 0, listOf("A", "B"), 1, allowCustom = false),
            VoteFormField(103, "rating", "满意度", false, 0, emptyList(), 2, false),
            VoteFormField(104, "rank", "排序", false, 0, listOf("开场", "分享", "总结"), 3, false),
            VoteFormField(105, "text", "建议", false, 30, emptyList(), 4, false),
            VoteFormField(106, "number", "人数", false, 0, emptyList(), 5, false),
        )
        val d = detail("form", fields = fields)
        val payload = buildVisitorVotePayload(
            d, 0, emptySet(), 0, emptyMap(), "",
            mapOf(
                "101" to "__tb_custom_option__",
                "103" to "9",
                "104:0" to "1", "104:1" to "2", "104:2" to "3",
                "105" to "很好",
                "106" to "12",
            ),
            mapOf("102" to setOf("A", "B")),
            mapOf("101" to "绿色"),
        )
        val f = payload.getJSONObject("fields")
        assertEquals("__tb_custom_option__", f.getString("101"))
        assertEquals("绿色", payload.getJSONObject("field_custom").getString("101"))
        assertEquals(listOf("A", "B"), f.getJSONArray("102").let { arr -> (0 until arr.length()).map { arr.getString(it) } })
        assertEquals(9, f.getInt("103"))
        assertEquals(1.0, f.getJSONObject("104").getDouble("0"), 0.0)
        assertEquals(3.0, f.getJSONObject("104").getDouble("2"), 0.0)
        assertEquals("很好", f.getString("105"))
        assertEquals(12.0, f.getDouble("106"), 0.0)

        // 必填的 radio 没选：本地直接报错，不发无效请求。
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(d, 0, emptySet(), 0, emptyMap(), "", emptyMap(), emptyMap(), emptyMap())
        }
        // 选了「其他」却没填自定义文本，同样本地拦截。
        assertThrows(IllegalArgumentException::class.java) {
            buildVisitorVotePayload(
                d, 0, emptySet(), 0, emptyMap(), "",
                mapOf("101" to "__tb_custom_option__"), emptyMap(), emptyMap(),
            )
        }
    }

    @Test
    fun formCheckboxMapsToJsonArray() {
        val fields = listOf(VoteFormField(102, "checkbox", "环节", false, 0, listOf("A", "B"), 0, false))
        val d = detail("form", fields = fields)
        val payload = buildVisitorVotePayload(
            d, 0, emptySet(), 0, emptyMap(), "",
            emptyMap(), mapOf("102" to setOf("A")), emptyMap(),
        )
        val arr: JSONArray = payload.getJSONObject("fields").getJSONArray("102")
        assertEquals(1, arr.length())
        assertEquals("A", arr.getString(0))
        assertNull(payload.optJSONObject("field_custom"))
        assertNotNull(payload.getJSONObject("fields"))
    }
}
