package com.effmobile.languagepractice

import com.effmobile.languagepractice.data.DialogueTurn
import com.effmobile.languagepractice.data.OfflineQueuePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineQueueTest {
    @Test
    fun shouldQueueOnSend_returnsTrueOnlyWhenOffline() {
        assertTrue(OfflineQueuePolicy.shouldQueueOnSend(isOnline = false))
        assertFalse(OfflineQueuePolicy.shouldQueueOnSend(isOnline = true))
    }

    @Test
    fun nextQueuedTurn_returnsOldestUnansweredQueuedTurn() {
        val turns = listOf(
            DialogueTurn(id = 1, message = "Hello", answer = "Hi!", queued = false),
            DialogueTurn(id = 2, message = "Failed turn", answer = null, queued = false),
            DialogueTurn(id = 3, message = "First offline", answer = null, queued = true),
            DialogueTurn(id = 4, message = "Second offline", answer = null, queued = true),
        )
        val next = OfflineQueuePolicy.nextQueuedTurn(turns)
        assertEquals(3L, next?.id)
    }

    @Test
    fun nextQueuedTurn_ignoresAnsweredTurnsEvenIfFlagged() {
        val turns = listOf(
            DialogueTurn(id = 1, message = "Done", answer = "OK", queued = true),
        )
        assertNull(OfflineQueuePolicy.nextQueuedTurn(turns))
    }

    @Test
    fun buildContextTurns_includesOnlyCompletedHistoryBeforeTarget() {
        val turns = listOf(
            DialogueTurn(id = 1, message = "Hi", answer = "Hello!", queued = false),
            DialogueTurn(id = 2, message = "Dropped", answer = null, queued = false),
            DialogueTurn(id = 3, message = "Queued 1", answer = null, queued = true),
            DialogueTurn(id = 4, message = "Queued 2", answer = null, queued = true),
        )
        val context = OfflineQueuePolicy.buildContextTurns(turns, targetTurnId = 3)
        assertEquals(listOf(1L, 3L), context.map { it.id })
    }

    @Test
    fun hasRetryableTurn_isFalseForQueuedTurnAndTrueForFailedTurn() {
        val queuedTurns = listOf(
            DialogueTurn(id = 1, message = "Offline", answer = null, queued = true),
        )
        val failedTurns = listOf(
            DialogueTurn(id = 1, message = "Failed", answer = null, queued = false),
        )
        assertFalse(OfflineQueuePolicy.hasRetryableTurn(queuedTurns))
        assertTrue(OfflineQueuePolicy.hasRetryableTurn(failedTurns))
    }
}
