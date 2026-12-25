package one.shiroko.tamabox.client.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftOwnershipTest {
    @Test
    fun draftKeysBelongOnlyToExactProfileId() {
        assertTrue(draftKeyBelongsToProfile("draft_answer_ab12_9", "ab12"))
        assertTrue(draftKeyBelongsToProfile("draft_followup_ab12_9_3", "ab12"))
        assertTrue(draftKeyBelongsToProfile("draft_chat_ab12_tok", "ab12"))
        assertFalse(draftKeyBelongsToProfile("draft_answer_ab123_9", "ab12"))
        assertFalse(draftKeyBelongsToProfile("draft_answer_cd34_9", "ab12"))
        assertFalse(draftKeyBelongsToProfile("draft_answer_ab12_9", ""))
    }
}
