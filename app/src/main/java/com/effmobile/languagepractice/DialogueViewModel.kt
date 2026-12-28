package com.effmobile.languagepractice

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.effmobile.languagepractice.data.AssistClient
import com.effmobile.languagepractice.data.DialogueClient
import com.effmobile.languagepractice.data.DialogueRequestException
import com.effmobile.languagepractice.data.DialogueTurn
import com.effmobile.languagepractice.data.NetworkMonitor
import com.effmobile.languagepractice.data.OfflineQueuePolicy
import com.effmobile.languagepractice.data.ProxyAccess
import com.effmobile.languagepractice.data.ReplyHint
import com.effmobile.languagepractice.data.Session
import com.effmobile.languagepractice.data.SessionRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TranslationUiState(
    val source: String,
    val translated: String? = null,
    val loading: Boolean = false,
    val error: Int? = null,
)

data class HintUiState(
    val suggestion: ReplyHint? = null,
    val loading: Boolean = false,
    val error: Int? = null,
)

data class DialogueUiState(
    val turns: List<DialogueTurn> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val tokenConfigured: Boolean = false,
    val isOnline: Boolean = true,
    val busy: Boolean = false,
    val canStop: Boolean = false,
    val partial: String = "",
    val status: Int? = null,
    val translation: TranslationUiState? = null,
    val hint: HintUiState? = null,
)

class DialogueViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SessionRepository(application)
    private val client = DialogueClient()
    private val assistClient = AssistClient()
    private val proxyAccess = ProxyAccess(application)
    private val networkMonitor = NetworkMonitor(application)
    private val mutableState = MutableStateFlow(DialogueUiState(isOnline = networkMonitor.isOnline.value))
    val state = mutableState.asStateFlow()
    private var token = ""
    private var loadedSession: Session? = null
    private var generation: Job? = null
    private var loading: Job? = null
    private var translationJob: Job? = null
    private var hintJob: Job? = null

    init {
        viewModelScope.launch {
            networkMonitor.isOnline.collect { online ->
                mutableState.update { it.copy(isOnline = online) }
                if (online) {
                    loadedSession?.let { drainQueue(it) }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        networkMonitor.close()
    }

    fun load(session: Session) {
        if (loadedSession?.id == session.id || loading?.isActive == true) return
        mutableState.update { it.copy(loading = true, loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                val turns = repository.loadTurns(session.id)
                token = proxyAccess.loadToken()
                loadedSession = session
                val hasQueued = OfflineQueuePolicy.nextQueuedTurn(turns) != null
                mutableState.update {
                    it.copy(
                        loading = false,
                        turns = turns,
                        tokenConfigured = token.isNotEmpty(),
                        status = if (hasQueued && !it.isOnline) R.string.dialogue_queued else null,
                    )
                }
                if (networkMonitor.isOnline.value && token.isNotEmpty() && hasQueued) {
                    drainQueue(session)
                }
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
                proxyAccess.saveToken(candidate)
                token = candidate
                mutableState.update { it.copy(tokenConfigured = true) }
                if (networkMonitor.isOnline.value) {
                    loadedSession?.let { drainQueue(it) }
                }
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
        val current = mutableState.value
        if (current.busy || current.loading || current.loadFailed || !current.tokenConfigured) return
        if (OfflineQueuePolicy.shouldQueueOnSend(current.isOnline)) {
            enqueueOffline(session, message)
        } else {
            generate(session, message = message, targetTurnId = null)
        }
    }

    fun retry(session: Session) {
        val last = mutableState.value.turns.lastOrNull() ?: return
        if (last.answer == null) {
            if (OfflineQueuePolicy.shouldQueueOnSend(mutableState.value.isOnline)) {
                markTurnQueued(last.id)
            } else {
                generate(session, message = null, targetTurnId = last.id)
            }
        }
    }

    fun stop() {
        if (mutableState.value.canStop) generation?.cancel()
    }

    fun translate(language: String, text: String, context: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val current = mutableState.value
        if (!current.tokenConfigured) {
            mutableState.update {
                it.copy(translation = TranslationUiState(clean, error = R.string.review_proxy_token_required))
            }
            return
        }
        if (!current.isOnline) {
            mutableState.update {
                it.copy(translation = TranslationUiState(clean, error = R.string.dialogue_translate_offline))
            }
            return
        }
        translationJob?.cancel()
        mutableState.update { it.copy(translation = TranslationUiState(clean, loading = true)) }
        translationJob = viewModelScope.launch {
            try {
                val translated = assistClient.translate(language, clean, context, token)
                mutableState.update {
                    it.copy(translation = TranslationUiState(clean, translated = translated))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: DialogueRequestException) {
                val msg = when (error.status) {
                    401 -> R.string.dialogue_unauthorized
                    409 -> R.string.dialogue_proxy_busy
                    429 -> R.string.dialogue_rate_limit
                    else -> R.string.dialogue_translate_error
                }
                mutableState.update { it.copy(translation = TranslationUiState(clean, error = msg)) }
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(translation = TranslationUiState(clean, error = R.string.dialogue_translate_error))
                }
            }
        }
    }

    fun dismissTranslation() {
        translationJob?.cancel()
        mutableState.update { it.copy(translation = null) }
    }

    fun requestHint(session: Session) {
        val current = mutableState.value
        if (!current.tokenConfigured) {
            mutableState.update { it.copy(hint = HintUiState(error = R.string.review_proxy_token_required)) }
            return
        }
        if (!current.isOnline) {
            mutableState.update { it.copy(hint = HintUiState(error = R.string.dialogue_hint_offline)) }
            return
        }
        hintJob?.cancel()
        mutableState.update { it.copy(hint = HintUiState(loading = true)) }
        hintJob = viewModelScope.launch {
            try {
                val suggestion = assistClient.hint(session.settings, current.turns, token)
                mutableState.update { it.copy(hint = HintUiState(suggestion = suggestion)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: DialogueRequestException) {
                val msg = when (error.status) {
                    401 -> R.string.dialogue_unauthorized
                    409 -> R.string.dialogue_proxy_busy
                    429 -> R.string.dialogue_rate_limit
                    else -> R.string.dialogue_hint_error
                }
                mutableState.update { it.copy(hint = HintUiState(error = msg)) }
            } catch (_: Exception) {
                mutableState.update { it.copy(hint = HintUiState(error = R.string.dialogue_hint_error)) }
            }
        }
    }

    fun dismissHint() {
        hintJob?.cancel()
        mutableState.update { it.copy(hint = null) }
    }

    private fun enqueueOffline(session: Session, message: String) {
        mutableState.update { it.copy(busy = true, status = null) }
        viewModelScope.launch {
            try {
                val turn = repository.addTurn(session.id, message, queued = true)
                mutableState.update {
                    it.copy(turns = it.turns + turn, status = R.string.dialogue_queued)
                }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(status = R.string.dialogue_storage_error) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun markTurnQueued(turnId: Long) {
        viewModelScope.launch {
            try {
                repository.markQueued(turnId, true)
                mutableState.update { state ->
                    state.copy(
                        turns = state.turns.map { if (it.id == turnId) it.copy(queued = true) else it },
                        status = R.string.dialogue_queued,
                    )
                }
            } catch (_: SQLiteException) {
                mutableState.update { it.copy(status = R.string.dialogue_storage_error) }
            }
        }
    }

    private fun drainQueue(session: Session) {
        val current = mutableState.value
        if (current.busy || current.loading || current.loadFailed || !current.tokenConfigured || !current.isOnline) return
        val next = OfflineQueuePolicy.nextQueuedTurn(current.turns) ?: return
        generate(session, message = null, targetTurnId = next.id)
    }

    private fun generate(session: Session, message: String?, targetTurnId: Long?) {
        val current = mutableState.value
        if (current.busy || current.loading || current.loadFailed || !current.tokenConfigured) return
        mutableState.update { it.copy(busy = true, partial = "", status = null) }
        generation = viewModelScope.launch {
            var activeTurnId = targetTurnId
            var completed = false
            try {
                val turns = if (message == null) current.turns else {
                    val turn = repository.addTurn(session.id, message, queued = false)
                    activeTurnId = turn.id
                    (current.turns + turn).also { updated ->
                        mutableState.update { it.copy(turns = updated) }
                    }
                }
                val resolvedTurnId = activeTurnId ?: turns.last().id
                val contextTurns = OfflineQueuePolicy.buildContextTurns(turns, resolvedTurnId)
                if (contextTurns.isEmpty()) return@launch

                mutableState.update { it.copy(canStop = true, status = R.string.dialogue_generating) }
                val answer = StringBuilder()
                client.stream(session.settings, contextTurns, token).collect { delta ->
                    answer.append(delta)
                    mutableState.update { it.copy(partial = answer.toString()) }
                }
                if (answer.isBlank()) throw IOException("Empty model response")
                mutableState.update { it.copy(canStop = false) }
                val finishedAnswer = answer.toString()
                withContext(NonCancellable) {
                    repository.finishTurn(resolvedTurnId, finishedAnswer)
                    mutableState.update { state ->
                        state.copy(
                            turns = state.turns.map {
                                if (it.id == resolvedTurnId) it.copy(answer = finishedAnswer, queued = false) else it
                            },
                            partial = "",
                            status = null,
                        )
                    }
                }
                completed = true
            } catch (cancelled: CancellationException) {
                val id = activeTurnId
                if (id != null) {
                    withContext(NonCancellable) {
                        runCatching { repository.markQueued(id, false) }
                        mutableState.update { state ->
                            state.copy(
                                turns = state.turns.map { if (it.id == id) it.copy(queued = false) else it },
                                status = R.string.dialogue_stopped,
                            )
                        }
                    }
                } else {
                    mutableState.update { it.copy(status = R.string.dialogue_stopped) }
                }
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
                val id = activeTurnId
                if (!networkMonitor.isOnline.value && id != null) {
                    withContext(NonCancellable) {
                        runCatching { repository.markQueued(id, true) }
                        mutableState.update { state ->
                            state.copy(
                                turns = state.turns.map { if (it.id == id) it.copy(queued = true) else it },
                                status = R.string.dialogue_queued,
                            )
                        }
                    }
                } else {
                    mutableState.update { it.copy(status = R.string.dialogue_connection_error) }
                }
            } finally {
                mutableState.update { it.copy(busy = false, canStop = false, partial = "") }
            }
            if (completed && networkMonitor.isOnline.value) {
                drainQueue(session)
            }
        }
    }
}
