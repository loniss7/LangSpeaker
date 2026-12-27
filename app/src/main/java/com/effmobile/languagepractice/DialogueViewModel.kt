package com.effmobile.languagepractice

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.effmobile.languagepractice.data.DialogueClient
import com.effmobile.languagepractice.data.DialogueRequestException
import com.effmobile.languagepractice.data.DialogueTurn
import com.effmobile.languagepractice.data.Session
import com.effmobile.languagepractice.data.SessionRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DialogueUiState(
    val turns: List<DialogueTurn> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val tokenConfigured: Boolean = false,
    val busy: Boolean = false,
    val canStop: Boolean = false,
    val partial: String = "",
    val status: Int? = null,
)

class DialogueViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SessionRepository(application)
    private val client = DialogueClient()
    private val tokenFile = File(application.noBackupFilesDir, "local-proxy-token")
    private val mutableState = MutableStateFlow(DialogueUiState())
    val state = mutableState.asStateFlow()
    private var token = ""
    private var loadedSessionId: Long? = null
    private var generation: Job? = null
    private var loading: Job? = null

    fun load(session: Session) {
        if (loadedSessionId == session.id || loading?.isActive == true) return
        mutableState.update { it.copy(loading = true, loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                val turns = repository.loadTurns(session.id)
                token = withContext(Dispatchers.IO) {
                    if (tokenFile.isFile) tokenFile.readText().trim() else ""
                }
                loadedSessionId = session.id
                mutableState.update { it.copy(loading = false, turns = turns, tokenConfigured = token.isNotEmpty()) }
            } catch (_: IOException) {
                mutableState.update { it.copy(loading = false, loadFailed = true) }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(loading = false, loadFailed = true) }
            }
        }
    }

    fun configure(value: String) {
        val candidate = value.trim()
        if (!candidate.matches(Regex("[A-Za-z0-9_-]{20,}"))) {
            mutableState.update { it.copy(status = R.string.dialogue_invalid_token) }
            return
        }
        if (mutableState.value.busy || mutableState.value.loading) return
        mutableState.update { it.copy(busy = true, status = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val temporary = File.createTempFile("proxy-token-", null, tokenFile.parentFile)
                    try {
                        temporary.writeText(candidate)
                        if (!temporary.renameTo(tokenFile)) throw IOException("Cannot save proxy settings")
                    } finally {
                        temporary.delete()
                    }
                }
                token = candidate
                mutableState.update { it.copy(tokenConfigured = true) }
            } catch (_: IOException) {
                mutableState.update { it.copy(status = R.string.dialogue_storage_error) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    fun send(session: Session, draft: String) {
        val message = draft.trim()
        if (message.isEmpty() || message.length > 2000) return
        generate(session, message)
    }

    fun retry(session: Session) {
        if (mutableState.value.turns.lastOrNull()?.answer == null && mutableState.value.turns.isNotEmpty()) {
            generate(session, message = null)
        }
    }

    fun stop() {
        if (mutableState.value.canStop) generation?.cancel()
    }

    private fun generate(session: Session, message: String?) {
        val current = mutableState.value
        if (current.busy || current.loading || current.loadFailed || !current.tokenConfigured) return
        mutableState.update { it.copy(busy = true, partial = "", status = null) }
        generation = viewModelScope.launch {
            try {
                val turns = if (message == null) current.turns else {
                    val turn = repository.addTurn(session.id, message)
                    (current.turns + turn).also { turns ->
                        mutableState.update { it.copy(turns = turns) }
                    }
                }
                mutableState.update { it.copy(canStop = true, status = R.string.dialogue_generating) }
                val answer = StringBuilder()
                client.stream(session.settings, turns, token).collect { delta ->
                    answer.append(delta)
                    mutableState.update { it.copy(partial = answer.toString()) }
                }
                if (answer.isBlank()) throw IOException("Empty model response")
                mutableState.update { it.copy(canStop = false) }
                val finished = turns.last().copy(answer = answer.toString())
                withContext(NonCancellable) {
                    repository.finishTurn(finished.id, checkNotNull(finished.answer))
                    mutableState.update {
                        it.copy(turns = turns.dropLast(1) + finished, partial = "", status = null)
                    }
                }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(status = R.string.dialogue_stopped) }
                throw cancelled
            } catch (error: DialogueRequestException) {
                val status = when (error.status) {
                    401 -> R.string.dialogue_unauthorized
                    409 -> R.string.dialogue_proxy_busy
                    429 -> R.string.dialogue_rate_limit
                    else -> R.string.dialogue_connection_error
                }
                mutableState.update { it.copy(status = status) }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(status = R.string.dialogue_storage_error) }
            } catch (_: Exception) {
                mutableState.update { it.copy(status = R.string.dialogue_connection_error) }
            } finally {
                mutableState.update { it.copy(busy = false, canStop = false, partial = "") }
            }
        }
    }
}
