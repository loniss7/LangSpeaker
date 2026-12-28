package com.effmobile.languagepractice

import android.app.Application
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.effmobile.languagepractice.data.DialogueRequestException
import com.effmobile.languagepractice.data.InvalidReviewException
import com.effmobile.languagepractice.data.LearnerError
import com.effmobile.languagepractice.data.ProxyAccess
import com.effmobile.languagepractice.data.ReviewClient
import com.effmobile.languagepractice.data.Session
import com.effmobile.languagepractice.data.SessionRepository
import com.effmobile.languagepractice.data.SessionReview
import com.effmobile.languagepractice.data.SessionSummary
import com.effmobile.languagepractice.data.SessionSummaryCalculator
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReviewUiState(
    val loading: Boolean = true,
    val loaded: Boolean = false,
    val canGenerate: Boolean = false,
    val review: SessionReview? = null,
    val summary: SessionSummary? = null,
    val failure: Int? = null,
)

class ReviewViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SessionRepository(application)
    private val access = ProxyAccess(application)
    private val client = ReviewClient()
    private val mutableState = MutableStateFlow(ReviewUiState())
    val state = mutableState.asStateFlow()

    fun load(session: Session) {
        if (mutableState.value.loaded) return
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, failure = null) }
            try {
                val saved = repository.loadReview(session.id)
                val turns = repository.loadTurns(session.id)
                val sessions = repository.load()
                mutableState.value = ReviewUiState(
                    loading = false,
                    loaded = true,
                    canGenerate = turns.isNotEmpty(),
                    review = saved,
                    summary = SessionSummaryCalculator.compute(turns, saved, sessions.size),
                )
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(loading = false, failure = R.string.review_storage_error) }
            }
        }
    }

    fun generate(session: Session) {
        val current = mutableState.value
        if (!current.canGenerate || current.loading) return
        mutableState.update { it.copy(loading = true, failure = null) }
        viewModelScope.launch {
            try {
                val token = access.loadToken()
                if (token.isEmpty()) throw DialogueRequestException(401)
                val turns = repository.loadTurns(session.id)
                val result = client.review(session.settings, turns, token)
                val saved = repository.saveReview(session.id, result)
                val sessions = repository.load()
                mutableState.update {
                    it.copy(
                        review = saved,
                        summary = SessionSummaryCalculator.compute(turns, saved, sessions.size),
                    )
                }
            } catch (e: InvalidReviewException) {
                Log.e("ReviewViewModel", "InvalidReviewException: ${e.message}")
                fail(R.string.review_invalid)
            } catch (error: DialogueRequestException) {
                Log.e("ReviewViewModel", "DialogueRequestException: status=${error.status}")
                val status = when (error.status) {
                    401 -> R.string.review_proxy_token_required
                    409 -> R.string.dialogue_proxy_busy
                    429 -> R.string.dialogue_rate_limit
                    else -> R.string.review_connection_error
                }
                fail(status)
            } catch (e: IOException) {
                Log.e("ReviewViewModel", "IOException: ${e.javaClass.simpleName}: ${e.message}")
                fail(R.string.review_connection_error)
            } catch (e: SQLiteException) {
                Log.e("ReviewViewModel", "SQLiteException: ${e.message}")
                fail(R.string.review_storage_error)
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    private fun fail(message: Int) = mutableState.update { it.copy(failure = message) }
}

data class PersonalErrorsUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val errors: List<LearnerError> = emptyList(),
)

class PersonalErrorsViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SessionRepository(application)
    private val mutableState = MutableStateFlow(PersonalErrorsUiState())
    val state = mutableState.asStateFlow()

    fun load() {
        mutableState.update { it.copy(loading = true, failed = false) }
        viewModelScope.launch {
            try {
                mutableState.value = PersonalErrorsUiState(loading = false, errors = repository.loadPersonalErrors())
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(loading = false, failed = true) }
            }
        }
    }
}
