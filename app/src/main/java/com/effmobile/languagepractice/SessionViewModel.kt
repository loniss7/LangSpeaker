package com.effmobile.languagepractice

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.effmobile.languagepractice.data.Session
import com.effmobile.languagepractice.data.SessionRepository
import com.effmobile.languagepractice.data.SessionSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SessionUiState(
    val settings: SessionSettings = SessionSettings("en", "A1", "introductions"),
    val sessions: List<Session> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val newSessionId: Long? = null,
)

class SessionViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SessionRepository(application)
    private val mutableState = MutableStateFlow(SessionUiState())
    val state = mutableState.asStateFlow()

    init {
        loadSessions()
    }

    fun loadSessions() {
        mutableState.update { it.copy(loading = true, loadFailed = false) }
        viewModelScope.launch {
            try {
                val sessions = repository.load()
                mutableState.update { it.copy(sessions = sessions, loading = false) }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(loading = false, loadFailed = true) }
            }
        }
    }

    fun updateSettings(settings: SessionSettings) {
        mutableState.update { it.copy(settings = settings, saveFailed = false) }
    }

    fun startSession() {
        val current = mutableState.value
        if (current.loading || current.loadFailed || current.saving || current.newSessionId != null) return

        mutableState.update { it.copy(saving = true, saveFailed = false) }
        viewModelScope.launch {
            try {
                val session = repository.create(current.settings)
                mutableState.update {
                    it.copy(sessions = listOf(session) + it.sessions, saving = false, newSessionId = session.id)
                }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }

    fun sessionOpened() {
        mutableState.update { it.copy(newSessionId = null) }
    }
}
