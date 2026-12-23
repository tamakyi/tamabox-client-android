package one.shiroko.tamabox.client.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class VoteResultsFormatterTest {
    @Test
    fun formatsOptionResultsWithTitleAndCounts() {
        val option = JSONObject().put("content", "选项 A")
        val results = JSONObject()
            .put("type", "single")
            .put(
                "options",
                JSONArray().put(
                    JSONObject()
                        .put("option", option)
                        .put("count", 3)
                        .put("percent", 75.0),
                ),
            )
        val response = JSONObject()
            .put("total", 4)
            .put(
                "vote",
                JSONObject().put("title", "周末去哪").put("type", "single")
                    .put("effective_status", "published").put("submission_count", 4),
            )
            .put("results", results)
        val text = VoteResultsFormatter.format(response)
        assertTrue(text.contains("周末去哪"))
        assertTrue(text.contains("选项 A"))
        assertTrue(text.contains("3 票"))
        assertTrue(text.contains("75.0%"))
    }

    @Test
    fun formatsEmptyResultsWithoutThrowing() {
        val text = VoteResultsFormatter.format(JSONObject().put("total", 0))
        assertTrue(text.contains("暂无统计结果"))
        assertTrue(VoteResultsFormatter.format(null).contains("暂无结果"))
    }

    @Test
    fun computesFormOptionPercentWhenServerOmitsIt() {
        val stat = JSONObject()
            .put("field", JSONObject().put("label", "今晚吃什么").put("field_type", "radio"))
            .put("total", 4)
            .put(
                "option_stats",
                JSONArray().put(
                    JSONObject()
                        .put("option", JSONObject().put("content", "水果"))
                        .put("count", 2),
                ),
            )
        val response = JSONObject().put(
            "results",
            JSONObject().put("type", "form").put("form_count", 4).put("form_field_stats", JSONArray().put(stat)),
        )
        val text = VoteResultsFormatter.format(response)
        assertTrue(text.contains("今晚吃什么（单选）"))
        assertTrue(text.contains("水果：2 票（50.0%）"))
    }
}
