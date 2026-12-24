package one.shiroko.tamabox.client.ui

import one.shiroko.tamabox.client.core.QuestionListItem

/**
 * 计算批量操作真正需要提交的提问 ID，跳过已是目标状态的条目，
 * 避免对已置顶/已私密的条目执行反向 toggle，也避免把已回答的问题提交为“未读”。
 * 结果保持当前列表顺序。
 */
internal fun questionBatchTargetIds(
    operation: QuestionBatchOperation,
    questions: List<QuestionListItem>,
    selected: Set<Long>,
): List<Long> = questions.asSequence()
    .filter { it.id in selected }
    .filter { q ->
        when (operation) {
            QuestionBatchOperation.MARK_READ -> !q.isRead
            QuestionBatchOperation.MARK_UNREAD -> !q.isAnswered && q.isRead
            QuestionBatchOperation.PIN -> !q.isPinned
            QuestionBatchOperation.UNPIN -> q.isPinned
            QuestionBatchOperation.MAKE_PRIVATE -> !q.isPrivate
            QuestionBatchOperation.MAKE_PUBLIC -> q.isPrivate
            QuestionBatchOperation.DELETE -> true
        }
    }
    .map { it.id }
    .toList()
