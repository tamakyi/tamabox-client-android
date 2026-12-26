package one.shiroko.tamabox.client.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import one.shiroko.tamabox.client.core.VoteFormField
import one.shiroko.tamabox.client.core.VisitorVoteDetail
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun VisitorVoteScreen(c: AppController, s: Screen.VisitorVote) {
    val v = c.visitor
    val context = LocalContext.current
    LaunchedEffect(s.server, s.token) { v.loadVote(s.server, s.token) }
    val detail = v.voteDetail
    val voteUrl = s.server.trimEnd('/') + "/vote/" + Uri.encode(s.token)
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            title = detail?.vote?.title?.takeIf { it.isNotBlank() } ?: "投票",
            subtitle = "访客模式 · 公开投票",
            onBack = { c.goBack() },
            actions = {
                IconButton(onClick = {
                    if (!openInExternalBrowser(context, voteUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(AppIcons.External, contentDescription = "在浏览器打开投票", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
        when {
            detail == null && v.voteLoading -> LoadingBox("正在加载投票…")
            detail == null && v.voteError.isNotBlank() -> Column(Modifier.padding(16.dp)) {
                MessageCard(v.voteError, isError = true, onRetry = { v.retryVote() })
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = {
                    if (!openInExternalBrowser(context, voteUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("在浏览器打开") }
            }
            detail == null -> LoadingBox("正在加载投票…")
            else -> VisitorVoteBody(c, v, s, detail)
        }
    }
}

@Composable
private fun VisitorVoteBody(c: AppController, v: VisitorController, s: Screen.VisitorVote, detail: VisitorVoteDetail) {
    val context = LocalContext.current
    val voteUrl = s.server.trimEnd('/') + "/vote/" + Uri.encode(s.token)
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TCard {
            Text(detail.vote.title.ifBlank { "（未命名投票）" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (detail.vote.description.isNotBlank()) {
                Text(detail.vote.description, style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallTag(voteTypeLabel(detail.vote.type))
                SmallTag(voteStatusLabel(detail.vote.effectiveStatus.ifBlank { detail.vote.status }))
                if (detail.vote.allowCustom) SmallTag("可补充")
                Spacer(Modifier.weight(1f))
                Text("来自 @${detail.owner.domain}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val meta = buildList {
                add("已参与 ${detail.vote.submissionCount} 人")
                if (detail.vote.remainingText.isNotBlank()) add(detail.vote.remainingText)
                if (detail.vote.voterScope == "registered_only") add("仅注册用户可投")
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!detail.voteEnabled && detail.closedMessage.isNotBlank()) {
                MessageCard(detail.closedMessage)
            }
        }

        if (v.voteMessage.isNotBlank()) {
            MessageCard("✓ ${v.voteMessage}")
        }

        if (detail.showResults && detail.results != null) {
            val resultsForView = JSONObject()
                .put("results", detail.results)
                .put("total", detail.results.optLong("total"))
                .put("vote", JSONObject()
                    .put("type", detail.vote.type)
                    .put("effective_status", detail.vote.effectiveStatus.ifBlank { detail.vote.status }))
            VoteResultsView(c, resultsForView)
        } else {
            val hidden = when (detail.resultsHiddenReason) {
                "results_after_vote" -> "结果将在参与投票后显示。"
                "results_after_end" -> "结果将在投票结束后显示。"
                "results_owner_only" -> "此投票的结果仅箱主可见。"
                else -> ""
            }
            if (hidden.isNotBlank()) MessageCard(hidden)
        }

        if (detail.canVote) {
            VisitorVoteForm(v, s.server, detail)
        } else {
            val blocked = when (detail.writeBlockedReason) {
                "feature_closed" -> detail.closedMessage.ifBlank { "箱主暂时关闭了投票" }
                "not_started" -> "投票尚未开始。"
                "ended" -> "投票已结束。"
                "already_voted" -> "你已参与过此投票，不能重复提交。"
                "login_required" -> "该投票仅限注册用户参与，请在浏览器登录后投票。"
                "captcha_unsupported" -> "该站点启用了仅支持网页的验证码，请在浏览器中完成投票。"
                else -> ""
            }
            if (blocked.isNotBlank()) {
                MessageCard(blocked)
                if (detail.writeBlockedReason == "login_required" || detail.writeBlockedReason == "captcha_unsupported") {
                    OutlinedButton(onClick = {
                        if (!openInExternalBrowser(context, voteUrl)) Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.fillMaxWidth()) { Text("在浏览器中参与投票") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun VisitorVoteForm(v: VisitorController, server: String, detail: VisitorVoteDetail) {
    val type = detail.vote.type
    val voteId = detail.vote.id
    val key = v.captchaKeyForVote()
    var captchaAnswer by remember { mutableStateOf("") }

    // 单选
    var singleId by remember(voteId) { mutableStateOf(0L) }
    // 多选
    var multiIds by remember(voteId) { mutableStateOf(setOf<Long>()) }
    // 评分
    var rating by remember(voteId) { mutableStateOf(0) }
    // 排序（选项 ID -> 名次文本）
    val rankInputs = remember(voteId) { mutableStateMapOf<Long, String>() }
    // 补充文本
    var customText by remember(voteId) { mutableStateOf("") }
    // 表单字段：文本/数值/评分/排序用 fieldValues，单选/多选勾选用 fieldSelections，自定义输入用 fieldCustom
    val fieldValues = remember(voteId) { mutableStateMapOf<String, String>() }
    val fieldSelections = remember(voteId) { mutableStateMapOf<String, Set<String>>() }
    val fieldCustom = remember(voteId) { mutableStateMapOf<String, String>() }
    var localError by remember(voteId) { mutableStateOf("") }

    LaunchedEffect(key, voteId, detail.canVote) { v.prepareCaptcha(server, key, detail.captcha) }
    LaunchedEffect(v.captcha?.mathId) { captchaAnswer = "" }

    TCard {
        SectionTitle("参与投票")
        when (type) {
            "single" -> {
                detail.options.forEach { opt ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { singleId = opt.id }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = singleId == opt.id, onClick = { singleId = opt.id })
                        Text(opt.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            "multiple" -> {
                val max = detail.vote.maxChoices.coerceAtLeast(1)
                Text("可多选，最多 $max 项 · 已选 ${multiIds.size} 项", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                detail.options.forEach { opt ->
                    val checked = opt.id in multiIds
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { want ->
                                multiIds = if (want) {
                                    if (checked || multiIds.size < max) multiIds + opt.id else multiIds
                                } else multiIds - opt.id
                            },
                        )
                        Text(opt.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            "rating" -> {
                Text("请选择 1-10 分", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipScroll {
                    for (score in 1..10) {
                        Pill(text = score.toString(), selected = rating == score, onClick = { rating = score })
                    }
                }
            }
            "rank" -> {
                Text("请为每个选项填写 1-${detail.options.size} 的名次（不重复）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                detail.options.forEach { opt ->
                    val text = rankInputs[opt.id].orEmpty()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(opt.content, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = text,
                            onValueChange = { rankInputs[opt.id] = it.filter { ch -> ch.isDigit() }.take(3) },
                            label = { Text("名次") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 56.dp).weight(0.55f),
                        )
                    }
                }
            }
            "form" -> {
                detail.formFields.forEach { field -> VisitorFormFieldInput(field, detail, fieldValues, fieldSelections, fieldCustom) }
            }
        }
        if (detail.vote.allowCustom && (type == "single" || type == "multiple" || type == "rank")) {
            OutlinedTextField(
                value = customText,
                onValueChange = { customText = it.take(detail.maxCustomLen) },
                label = { Text("其他补充（可选）") },
                singleLine = false,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        VisitorCaptchaInput(v, key, server, detail.captcha, captchaAnswer) { captchaAnswer = it }
        val error = localError.ifBlank { v.voteSubmitError }
        if (error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                localError = ""
                val payload = try {
                    buildVisitorVotePayload(
                        detail, singleId, multiIds, rating, rankInputs, customText, fieldValues, fieldSelections, fieldCustom,
                    )
                } catch (e: Exception) {
                    localError = e.message ?: "请检查填写内容"
                    null
                }
                if (payload != null) v.submitVote(payload, captchaAnswer)
            },
            enabled = !v.voteSubmitBusy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        ) { Text(if (v.voteSubmitBusy) "正在提交…" else "提交投票") }
        Text("匿名提交，每个设备（匿名指纹）只能参与一次；提交后不可修改。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VisitorFormFieldInput(
    field: VoteFormField,
    detail: VisitorVoteDetail,
    values: MutableMap<String, String>,
    selections: MutableMap<String, Set<String>>,
    customs: MutableMap<String, String>,
) {
    val id = field.id.toString()
    val marker = detail.customFieldMarker.ifBlank { "__tb_custom_option__" }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            field.label + if (field.required) " *" else "",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        when (field.fieldType) {
            "radio", "select" -> {
                val current = values[id].orEmpty()
                field.options.forEach { opt ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { values[id] = opt }.padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == opt, onClick = { values[id] = opt })
                        Text(opt, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (field.allowCustom) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { values[id] = marker }.padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == marker, onClick = { values[id] = marker })
                        Text("其他（请填写）", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (current == marker) {
                        OutlinedTextField(
                            value = customs[id].orEmpty(),
                            onValueChange = { customs[id] = it.take(detail.maxCustomLen) },
                            label = { Text("请填写「${field.label}」") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            "checkbox" -> {
                val current = selections[id] ?: emptySet()
                field.options.forEach { opt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = opt in current,
                            onCheckedChange = { want -> selections[id] = if (want) current + opt else current - opt },
                        )
                        Text(opt, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (field.allowCustom) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = marker in current,
                            onCheckedChange = { want ->
                                val next = if (want) current + marker else current - marker
                                // 保留已选的自定义文本，仅切换标记。
                                selections[id] = next
                            },
                        )
                        Text("其他（请填写）", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (marker in current) {
                        OutlinedTextField(
                            value = customs[id].orEmpty(),
                            onValueChange = { customs[id] = it.take(detail.maxCustomLen) },
                            label = { Text("请填写「${field.label}」") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            "rank" -> {
                field.options.forEachIndexed { index, opt ->
                    val k = "$id:$index"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(opt, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = values[k].orEmpty(),
                            onValueChange = { values[k] = it.filter { ch -> ch.isDigit() }.take(3) },
                            label = { Text("名次") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 56.dp).weight(0.55f),
                        )
                    }
                }
            }
            "rating", "number", "text", "textarea" -> {
                OutlinedTextField(
                    value = values[id].orEmpty(),
                    onValueChange = { raw ->
                        values[id] = when (field.fieldType) {
                            "text", "textarea" -> raw.take(if (field.maxLength > 0) field.maxLength else 2000)
                            "rating" -> raw.filter { ch -> ch.isDigit() }.take(2)
                            else -> raw.filter { ch -> ch.isDigit() || ch == '-' || ch == '.' }.take(20)
                        }
                    },
                    label = {
                        Text(when (field.fieldType) {
                            "rating" -> "1-10 分"
                            "number" -> "数字"
                            else -> if (field.maxLength > 0) "最多 ${field.maxLength} 字" else "请输入"
                        })
                    },
                    singleLine = field.fieldType != "textarea",
                    minLines = if (field.fieldType == "textarea") 3 else 1,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when (field.fieldType) {
                            "number" -> KeyboardType.Decimal
                            "rating" -> KeyboardType.Number
                            else -> KeyboardType.Text
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 把界面输入组装为访客投票提交 JSON（不含 captcha；由 VisitorController 统一附加）。
 * 抛异常表示本地表单不完整，消息可直接展示给用户。
 */
internal fun buildVisitorVotePayload(
    detail: VisitorVoteDetail,
    singleId: Long,
    multiIds: Set<Long>,
    rating: Int,
    rankInputs: Map<Long, String>,
    customText: String,
    fieldValues: Map<String, String>,
    fieldSelections: Map<String, Set<String>>,
    fieldCustom: Map<String, String>,
): JSONObject {
    val payload = JSONObject()
    if (customText.isNotBlank() && detail.vote.allowCustom &&
        (detail.vote.type == "single" || detail.vote.type == "multiple" || detail.vote.type == "rank")
    ) payload.put("custom", customText.trim())

    when (detail.vote.type) {
        "single" -> {
            if (singleId <= 0) throw IllegalArgumentException("请选择一个选项")
            payload.put("option_id", singleId)
        }
        "multiple" -> {
            if (multiIds.isEmpty()) throw IllegalArgumentException("请至少选择一个选项")
            payload.put("option_ids", JSONArray(multiIds.toList()))
        }
        "rating" -> {
            if (rating !in 1..10) throw IllegalArgumentException("请选择 1-10 分")
            payload.put("rating_value", rating)
        }
        "rank" -> {
            val ranking = JSONObject()
            for (opt in detail.options) {
                val raw = rankInputs[opt.id].orEmpty().trim()
                val v = raw.toDoubleOrNull() ?: throw IllegalArgumentException("请为「${opt.content}」填写有效名次")
                ranking.put(opt.id.toString(), v)
            }
            payload.put("ranking", ranking)
        }
        "form" -> {
            val fields = JSONObject()
            val customs = JSONObject()
            for (f in detail.formFields) {
                val id = f.id.toString()
                val marker = detail.customFieldMarker.ifBlank { "__tb_custom_option__" }
                when (f.fieldType) {
                    "radio", "select" -> {
                        val value = fieldValues[id].orEmpty()
                        if (value.isBlank()) {
                            if (f.required) throw IllegalArgumentException("请填写「${f.label}」")
                            continue
                        }
                        fields.put(id, value)
                        if (value == marker) {
                            val custom = fieldCustom[id].orEmpty().trim()
                            if (custom.isEmpty()) throw IllegalArgumentException("请填写「${f.label}」的自定义内容")
                            customs.put(id, custom)
                        }
                    }
                    "checkbox" -> {
                        val selected = fieldSelections[id] ?: emptySet()
                        if (selected.isEmpty()) {
                            if (f.required) throw IllegalArgumentException("请填写「${f.label}」")
                            continue
                        }
                        fields.put(id, JSONArray(selected.toList()))
                        if (marker in selected) {
                            val custom = fieldCustom[id].orEmpty().trim()
                            if (custom.isEmpty()) throw IllegalArgumentException("请填写「${f.label}」的自定义内容")
                            customs.put(id, custom)
                        }
                    }
                    "rank" -> {
                        val obj = JSONObject()
                        f.options.forEachIndexed { index, _ ->
                            val raw = fieldValues["$id:$index"].orEmpty().trim()
                            if (raw.isNotBlank()) obj.put(index.toString(), raw.toDoubleOrNull() ?: raw)
                        }
                        if (obj.length() == 0) {
                            if (f.required) throw IllegalArgumentException("请填写「${f.label}」")
                            continue
                        }
                        fields.put(id, obj)
                    }
                    "rating", "number" -> {
                        val raw = fieldValues[id].orEmpty().trim()
                        if (raw.isBlank()) {
                            if (f.required) throw IllegalArgumentException("请填写「${f.label}」")
                            continue
                        }
                        val number = raw.toDoubleOrNull() ?: throw IllegalArgumentException("「${f.label}」需要填写数字")
                        fields.put(id, if (f.fieldType == "rating") number.toInt() else number)
                    }
                    else -> {
                        val raw = fieldValues[id].orEmpty().trim()
                        if (raw.isBlank()) {
                            if (f.required) throw IllegalArgumentException("请填写「${f.label}」")
                        } else {
                            fields.put(id, raw)
                        }
                    }
                }
            }
            payload.put("fields", fields)
            if (customs.length() > 0) payload.put("field_custom", customs)
        }
    }
    return payload
}
