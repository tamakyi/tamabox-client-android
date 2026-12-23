package one.shiroko.tamabox.client.core

import org.json.JSONArray
import org.json.JSONObject

/** 把 /api/v1/client/votes/{id}/results 的结果整理成便于阅读的纯文本（移植自桌面端 formatVoteResultsText）。 */
object VoteResultsFormatter {
    private fun obj(o: JSONObject?, key: String): JSONObject? =
        if (o == null || o.isNull(key)) null else o.optJSONObject(key)

    private fun arr(o: JSONObject?, key: String): JSONArray = o?.optJSONArray(key) ?: JSONArray()

    private fun str(o: JSONObject?, key: String): String =
        if (o == null || o.isNull(key)) "" else o.optString(key, "")

    private fun num(o: JSONObject?, key: String): Double =
        if (o == null || o.isNull(key)) 0.0 else o.optDouble(key, 0.0)

    private fun typeText(v: String): String = when (v) {
        "single" -> "单选"
        "multiple" -> "多选"
        "rating" -> "评分"
        "rank" -> "排序"
        "form" -> "表单"
        else -> v
    }

    private fun statusText(v: String): String = when (v) {
        "draft" -> "草稿"
        "published" -> "进行中"
        "ended" -> "已结束"
        "archived" -> "已归档"
        else -> v
    }

    private fun formFieldTypeText(v: String): String = when (v) {
        "text" -> "单行文本"
        "textarea" -> "多行文本"
        "single" -> "单选"
        "multiple" -> "多选"
        "rating" -> "评分"
        "select" -> "下拉选择"
        "radio" -> "单选"
        "checkbox" -> "多选"
        "number" -> "数字"
        "rank" -> "排序"
        else -> v
    }

    fun format(res: JSONObject?): String {
        if (res == null) return "（暂无结果）"
        val results = obj(res, "results")
        val vote = obj(res, "vote")
        val b = StringBuilder()
        val title = str(vote, "title")
        if (title.isNotEmpty()) b.append(title).append('\n')
        if (vote != null) {
            b.append("类型：").append(typeText(str(vote, "type")))
                .append("　状态：").append(statusText(str(vote, "effective_status")))
                .append("　参与：").append(num(vote, "submission_count").toLong())
                .append("　收集上限：").append(num(vote, "quota_limit").toLong()).append('\n')
        }
        if (results == null) {
            b.append("\n（暂无统计结果）\n")
            return b.toString()
        }
        b.append("总参与：").append(num(res, "total").toLong()).append('\n')
        val rt = str(results, "type")
        if (rt.isNotEmpty()) b.append("统计类型：").append(typeText(rt)).append('\n')

        val options = arr(results, "options")
        if (options.length() > 0) {
            b.append("\n【选项统计】\n")
            for (i in 0 until options.length()) {
                val m = options.optJSONObject(i) ?: continue
                val name = str(obj(m, "option"), "content")
                val count = num(m, "count").toLong()
                val pct = num(m, "percent")
                val avgRank = num(m, "avg_rank")
                b.append("• ").append(name).append("　").append(count).append(" 票（")
                    .append("%.1f".format(pct)).append("%）")
                if (avgRank > 0) b.append("　平均排名 ").append("%.2f".format(avgRank))
                b.append('\n')
            }
        }

        val ratings = arr(results, "ratings")
        if (ratings.length() > 0) {
            b.append("\n【评分统计】平均分 ").append("%.2f".format(num(results, "avg_rating"))).append('\n')
            for (i in 0 until ratings.length()) {
                val m = ratings.optJSONObject(i) ?: continue
                val cnt = num(m, "count").toLong()
                if (cnt == 0L) continue
                b.append("• ").append(num(m, "score").toLong()).append(" 分：").append(cnt).append(" 人\n")
            }
        }

        val rankings = arr(results, "rankings")
        if (rankings.length() > 0) {
            b.append("\n【排名统计】平均排名 ").append("%.2f".format(num(results, "avg_rank"))).append('\n')
            for (i in 0 until rankings.length()) {
                val m = rankings.optJSONObject(i) ?: continue
                b.append("• ").append(str(obj(m, "option"), "content"))
                    .append("　平均排名 ").append("%.2f".format(num(m, "avg_rank"))).append('\n')
            }
        }

        val customs = arr(results, "custom_stats")
        if (customs.length() > 0) {
            b.append("\n【自定义补充】\n")
            for (i in 0 until customs.length()) {
                val m = customs.optJSONObject(i) ?: continue
                b.append("• ").append(str(m, "text")).append("　").append(num(m, "count").toLong()).append(" 次\n")
            }
        }

        val stats = arr(results, "form_field_stats")
        if (stats.length() > 0) {
            b.append("\n【表单字段统计】共 ").append(num(results, "form_count").toLong()).append(" 份回复\n")
            for (i in 0 until stats.length()) {
                val m = stats.optJSONObject(i) ?: continue
                val field = obj(m, "field")
                b.append(i + 1).append(". ").append(str(field, "label"))
                    .append("（").append(formFieldTypeText(str(field, "field_type"))).append("）\n")
                val total = num(m, "total").toLong()
                if (total > 0) b.append("   有效回答：").append(total).append(" 份\n")
                val opts = arr(m, "option_stats")
                for (j in 0 until opts.length()) {
                    val om = opts.optJSONObject(j) ?: continue
                    val oo = obj(om, "option")
                    val cnt = num(om, "count").toLong()
                    val avg = num(om, "avg_rank")
                    b.append("   • ").append(str(oo, "content")).append("：").append(cnt)
                    if (avg > 0) {
                        b.append(" 次，平均排名 ").append("%.2f".format(avg))
                    } else {
                        // 表单字段的 option_stats 服务端没有下发 percent（恒为 0），
                        // 有票数时按该字段的有效回答数补算，避免全部显示 0.0%。
                        var pct = num(om, "percent")
                        if (pct <= 0.0 && cnt > 0 && total > 0) pct = cnt * 100.0 / total
                        b.append(" 票（").append("%.1f".format(pct)).append("%）")
                    }
                    b.append('\n')
                }
                val fmCustoms = arr(m, "custom_stats")
                for (j in 0 until fmCustoms.length()) {
                    val cm = fmCustoms.optJSONObject(j) ?: continue
                    b.append("   • 自定义「").append(str(cm, "text")).append("」：")
                        .append(num(cm, "count").toLong()).append(" 次\n")
                }
                val avgRating = num(m, "avg_rating")
                if (avgRating > 0) b.append("   平均评分：").append("%.2f".format(avgRating)).append('\n')
                val avgNumber = num(m, "avg_number")
                if (avgNumber != 0.0) b.append("   平均值：").append("%.2f".format(avgNumber)).append('\n')
                val avgRank = num(m, "avg_rank")
                if (avgRank > 0) b.append("   平均排名：").append("%.2f".format(avgRank)).append('\n')
                val tc = num(m, "text_count").toLong()
                if (tc > 0) b.append("   文本回答：").append(tc).append(" 条\n")
            }
        }

        val replies = obj(res, "text_replies")
        if (replies != null && replies.length() > 0) {
            b.append("\n【文本回答】\n")
            val keys = replies.keys()
            while (keys.hasNext()) {
                val label = keys.next()
                b.append("【").append(label).append("】\n")
                val list = replies.optJSONArray(label) ?: continue
                for (i in 0 until list.length()) {
                    val r = list.optJSONObject(i) ?: continue
                    b.append("• ").append(str(r, "value").ifBlank { str(r, "text") }).append('\n')
                }
            }
        }
        return b.toString().trimEnd()
    }
}
