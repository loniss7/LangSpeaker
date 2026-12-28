package com.effmobile.languagepractice.data

object OfflineQueuePolicy {
    fun shouldQueueOnSend(isOnline: Boolean): Boolean = !isOnline

    fun nextQueuedTurn(turns: List<DialogueTurn>): DialogueTurn? =
        turns.firstOrNull { it.queued && it.answer == null }

    fun buildContextTurns(turns: List<DialogueTurn>, targetTurnId: Long): List<DialogueTurn> {
        val index = turns.indexOfFirst { it.id == targetTurnId }
        if (index == -1) return emptyList()
        val target = turns[index]
        val history = turns.subList(0, index).filter { it.answer != null }
        return history + target
    }

    fun hasRetryableTurn(turns: List<DialogueTurn>): Boolean {
        val last = turns.lastOrNull() ?: return false
        return last.answer == null && !last.queued
    }
}
