package one.shiroko.tamabox.client.ui

import one.shiroko.tamabox.client.core.QuestionListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionBatchPlannerTest {
    private fun item(
        id: Long,
        read: Boolean = false,
        answered: Boolean = false,
        pinned: Boolean = false,
        privateQuestion: Boolean = false,
    ) = QuestionListItem(
        id = id,
        content = "q$id",
        isAnswered = answered,
        isRead = read || answered,
        isPrivate = privateQuestion,
        isPinned = pinned,
        reportCount = 0,
        createdAt = "",
    )

    private val questions = listOf(
        item(1, read = false, answered = false),
        item(2, read = true, answered = false),
        item(3, read = true, answered = true, pinned = true, privateQuestion = true),
        item(4, read = false, answered = false, pinned = true),
    )
    private val all = setOf(1L, 2L, 3L, 4L)

    @Test
    fun markReadOnlyTargetsUnreadQuestions() {
        assertEquals(listOf(1L, 4L), questionBatchTargetIds(QuestionBatchOperation.MARK_READ, questions, all))
    }

    @Test
    fun markUnreadSkipsAnsweredAndAlreadyUnreadQuestions() {
        assertEquals(listOf(2L), questionBatchTargetIds(QuestionBatchOperation.MARK_UNREAD, questions, all))
    }

    @Test
    fun pinAndUnpinOnlyToggleMismatchedQuestions() {
        assertEquals(listOf(1L, 2L), questionBatchTargetIds(QuestionBatchOperation.PIN, questions, all))
        assertEquals(listOf(3L, 4L), questionBatchTargetIds(QuestionBatchOperation.UNPIN, questions, all))
    }

    @Test
    fun privacyOperationsOnlyTargetMismatchedQuestions() {
        assertEquals(listOf(1L, 2L, 4L), questionBatchTargetIds(QuestionBatchOperation.MAKE_PRIVATE, questions, all))
        assertEquals(listOf(3L), questionBatchTargetIds(QuestionBatchOperation.MAKE_PUBLIC, questions, all))
    }

    @Test
    fun deleteTargetsAllSelectedLoadedQuestionsInListOrder() {
        assertEquals(listOf(1L, 2L, 4L), questionBatchTargetIds(QuestionBatchOperation.DELETE, questions, setOf(4L, 1L, 2L)))
        assertTrue(questionBatchTargetIds(QuestionBatchOperation.DELETE, questions, setOf(99L)).isEmpty())
    }
}
