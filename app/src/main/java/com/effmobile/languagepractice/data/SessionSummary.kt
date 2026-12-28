package com.effmobile.languagepractice.data

data class SessionSummary(
    val learnerTurns: Int,
    val completedTurns: Int,
    val wordsWritten: Int,
    val errorCount: Int?,
    val totalSessions: Int,
)

object SessionSummaryCalculator {
    private val wordRegex = Regex("[\\p{L}\\p{N}]+")

    fun compute(
        turns: List<DialogueTurn>,
        review: SessionReview?,
        totalSessions: Int,
    ): SessionSummary {
        return SessionSummary(
            learnerTurns = turns.size,
            completedTurns = turns.count { it.answer != null },
            wordsWritten = turns.sumOf { wordRegex.findAll(it.message).count() },
            errorCount = review?.errors?.size,
            totalSessions = totalSessions,
        )
    }
}
