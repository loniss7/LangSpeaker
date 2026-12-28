package com.effmobile.languagepractice

import com.effmobile.languagepractice.data.DialogueTurn
import com.effmobile.languagepractice.data.LearnerError
import com.effmobile.languagepractice.data.SessionReview
import com.effmobile.languagepractice.data.SessionSummaryCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSummaryTest {
    @Test
    fun compute_countsTurnsWordsAndNullErrorsBeforeReview() {
        val turns = listOf(
            DialogueTurn(id = 1, message = "Hello, I want a coffee!", answer = "Sure!"),
            DialogueTurn(id = 2, message = "Two cups please", answer = null, queued = true),
        )
        val summary = SessionSummaryCalculator.compute(turns, review = null, totalSessions = 3)
        assertEquals(2, summary.learnerTurns)
        assertEquals(1, summary.completedTurns)
        assertEquals(8, summary.wordsWritten)
        assertNull(summary.errorCount)
        assertEquals(3, summary.totalSessions)
    }

    @Test
    fun compute_includesErrorCountWhenReviewExists() {
        val turns = listOf(
            DialogueTurn(id = 1, message = "I have three childs.", answer = "Nice!"),
        )
        val review = SessionReview(
            errors = listOf(LearnerError(1, "childs", "children", "Исключение")),
            partial = false,
        )
        val summary = SessionSummaryCalculator.compute(turns, review = review, totalSessions = 1)
        assertEquals(1, summary.errorCount)
        assertEquals(4, summary.wordsWritten)
    }
}
