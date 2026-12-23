package one.shiroko.tamabox.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * 原生渲染 /votes/{id}/results：用进度条和分组卡片替代整块纯文本，
 * 并对服务端未下发 percent 的表单选项按有效回答数补算百分比。
 */
@Composable
fun VoteResultsView(res: JSONObject) {
    val results = res.optJSONObject("results")
    val total = res.optLong("total", 0)
    val vote = res.optJSONObject("vote")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ResultStat("总参与", total.toString())
                if (vote != null) {
                    ResultStat("投票类型", voteTypeLabel(vote.optString("type")))
                    ResultStat("状态", voteStatusLabel(vote.optString("effective_status")))
                }
            }
        }
        if (results == null) {
            EmptyHint("暂无统计结果")
            return@Column
        }

        val options = results.optJSONArray("options") ?: JSONArray()
        if (options.length() > 0) {
            ResultSection("选项统计") {
                for (i in 0 until options.length()) {
                    val m = options.optJSONObject(i) ?: continue
                    val opt = m.optJSONObject("option") ?: JSONObject()
                    val count = m.optLong("count", 0)
                    val avgRank = m.optDouble("avg_rank", 0.0)
                    if (avgRank > 0) {
                        ResultLine(opt.optString("content"), "$count 次 · 平均排名 ${"%.2f".format(avgRank)}")
                    } else {
                        val pct = effectivePercent(m, count, total)
                        ResultBar(opt.optString("content"), "$count 票 · ${"%.1f".format(pct)}%", pct)
                    }
                }
            }
        }

        val ratings = results.optJSONArray("ratings") ?: JSONArray()
        if (ratings.length() > 0) {
            ResultSection("评分统计 · 平均分 ${"%.2f".format(results.optDouble("avg_rating", 0.0))}") {
                for (i in 0 until ratings.length()) {
                    val m = ratings.optJSONObject(i) ?: continue
                    val cnt = m.optLong("count", 0)
                    if (cnt == 0L) continue
                    val pct = effectivePercent(m, cnt, total)
                    ResultBar("${m.optLong("score", 0)} 分", "$cnt 人 · ${"%.1f".format(pct)}%", pct)
                }
            }
        }

        val rankings = results.optJSONArray("rankings") ?: JSONArray()
        if (rankings.length() > 0) {
            ResultSection("排名统计 · 平均排名 ${"%.2f".format(results.optDouble("avg_rank", 0.0))}") {
                for (i in 0 until rankings.length()) {
                    val m = rankings.optJSONObject(i) ?: continue
                    val opt = m.optJSONObject("option") ?: JSONObject()
                    ResultLine(opt.optString("content"), "平均排名 ${"%.2f".format(m.optDouble("avg_rank", 0.0))}")
                }
            }
        }

        val customs = results.optJSONArray("custom_stats") ?: JSONArray()
        if (customs.length() > 0) {
            ResultSection("自定义补充") {
                for (i in 0 until customs.length()) {
                    val m = customs.optJSONObject(i) ?: continue
                    ResultLine(m.optString("text"), "${m.optLong("count", 0)} 次")
                }
            }
        }

        val fieldStats = results.optJSONArray("form_field_stats") ?: JSONArray()
        if (fieldStats.length() > 0) {
            ResultSection("表单字段统计 · 共 ${results.optLong("form_count", 0)} 份回复") {
                for (i in 0 until fieldStats.length()) {
                    val stat = fieldStats.optJSONObject(i) ?: continue
                    val field = stat.optJSONObject("field") ?: JSONObject()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${i + 1}. ${field.optString("label")}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            SmallTag(voteFieldTypeLabel(field.optString("field_type")))
                        }
                        val fieldTotal = stat.optLong("total", 0)
                        val meta = buildList {
                            if (fieldTotal > 0) add("有效回答 $fieldTotal 份")
                            if (field.optBoolean("required")) add("必填")
                        }.joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val optionStats = stat.optJSONArray("option_stats") ?: JSONArray()
                        for (j in 0 until optionStats.length()) {
                            val om = optionStats.optJSONObject(j) ?: continue
                            val opt = om.optJSONObject("option") ?: JSONObject()
                            val cnt = om.optLong("count", 0)
                            val avgRank = om.optDouble("avg_rank", 0.0)
                            if (avgRank > 0) {
                                ResultLine(opt.optString("content"), "$cnt 次 · 平均排名 ${"%.2f".format(avgRank)}")
                            } else {
                                val pct = effectivePercent(om, cnt, fieldTotal)
                                if (cnt > 0 || j < 12) {
                                    ResultBar(opt.optString("content"), "$cnt 票 · ${"%.1f".format(pct)}%", pct, compact = true)
                                }
                            }
                        }
                        val customStats = stat.optJSONArray("custom_stats") ?: JSONArray()
                        for (j in 0 until customStats.length()) {
                            val cm = customStats.optJSONObject(j) ?: continue
                            ResultLine("自定义「${cm.optString("text")}」", "${cm.optLong("count", 0)} 次", compact = true)
                        }
                        val avgRating = stat.optDouble("avg_rating", 0.0)
                        if (avgRating > 0) ResultText("平均评分 ${"%.2f".format(avgRating)}")
                        val avgNumber = stat.optDouble("avg_number", 0.0)
                        if (avgNumber != 0.0) ResultText("平均值 ${"%.2f".format(avgNumber)}")
                        val avgRank = stat.optDouble("avg_rank", 0.0)
                        if (avgRank > 0) ResultText("平均排名 ${"%.2f".format(avgRank)}")
                        val textCount = stat.optLong("text_count", 0)
                        if (textCount > 0) ResultText("文本回答 $textCount 条（见下方原文）")
                    }
                }
            }
        }

        val replies = res.optJSONObject("text_replies")
        if (replies != null && replies.length() > 0) {
            ResultSection("文本回答") {
                val keys = replies.keys()
                while (keys.hasNext()) {
                    val label = keys.next()
                    val list = replies.optJSONArray(label) ?: continue
                    if (list.length() == 0) continue
                    Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    for (i in 0 until list.length()) {
                        val r = list.optJSONObject(i) ?: continue
                        Text(
                            "• " + r.optString("text"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

private fun effectivePercent(obj: JSONObject, count: Long, total: Long): Double {
    val raw = obj.optDouble("percent", 0.0)
    if (raw > 0.0) return raw
    if (count > 0 && total > 0) return (count * 100.0 / total).coerceAtMost(100.0)
    return 0.0
}

@Composable
private fun ResultSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    TCard {
        SectionTitle(title)
        content()
    }
}

@Composable
private fun ResultStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ResultBar(label: String, value: String, percent: Double, compact: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                value,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { (percent / 100.0).coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier.fillMaxWidth().height(if (compact) 5.dp else 7.dp).clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
    }
}

@Composable
private fun ResultLine(label: String, value: String, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResultText(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
