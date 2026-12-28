package com.effmobile.languagepractice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.effmobile.languagepractice.data.OfflineQueuePolicy
import com.effmobile.languagepractice.data.Session

@Composable
internal fun DialogueScreen(session: Session, viewModel: DialogueViewModel, onReview: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var draft by rememberSaveable { mutableStateOf("") }
    var editingToken by rememberSaveable { mutableStateOf(false) }
    val transcript = rememberLazyListState()
    LaunchedEffect(session.id) { viewModel.load(session) }
    LaunchedEffect(state.turns.size, state.partial.isNotEmpty()) {
        if (state.turns.isNotEmpty()) {
            transcript.scrollToItem(state.turns.size + if (state.partial.isNotEmpty()) 1 else 0)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.dialogue), style = MaterialTheme.typography.headlineSmall)
        LazyColumn(
            state = transcript,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    SessionDetails(session.settings)
                    TextButton(onClick = onReview, enabled = !state.busy) { Text(stringResource(R.string.review)) }
                }
            }
            items(state.turns, key = { it.id }) { turn ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Message(R.string.dialogue_user, turn.message)
                    if (turn.queued && turn.answer == null) {
                        Text(
                            stringResource(R.string.dialogue_turn_queued),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    turn.answer?.let { Message(R.string.dialogue_model, it) }
                }
            }
            if (state.partial.isNotEmpty()) {
                item { Message(R.string.dialogue_model, state.partial) }
            }
        }
        if (!state.isOnline) {
            Text(
                stringResource(R.string.dialogue_offline_banner),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        state.status?.let { Text(stringResource(it)) }
        when {
            state.loading -> Text(stringResource(R.string.dialogue_loading))
            state.loadFailed -> {
                Text(stringResource(R.string.dialogue_storage_error))
                OutlinedButton(onClick = { viewModel.load(session) }) { Text(stringResource(R.string.retry)) }
            }
            !state.tokenConfigured || editingToken -> ProxyAccessForm(
                enabled = !state.busy,
                onSave = {
                    viewModel.configure(it)
                    editingToken = false
                },
            )
            else -> {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 2000) draft = it },
                    label = { Text(stringResource(R.string.dialogue_message)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    maxLines = 3,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.canStop -> Button(onClick = viewModel::stop) {
                            Text(stringResource(R.string.dialogue_stop))
                        }
                        !state.busy -> {
                            Button(
                                enabled = draft.isNotBlank(),
                                onClick = {
                                    viewModel.send(session, draft)
                                    draft = ""
                                },
                            ) { Text(stringResource(R.string.dialogue_send)) }
                            if (OfflineQueuePolicy.hasRetryableTurn(state.turns)) {
                                OutlinedButton(onClick = { viewModel.retry(session) }) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }
                    }
                }
                if (!state.busy) {
                    TextButton(onClick = { editingToken = true }) { Text(stringResource(R.string.dialogue_proxy_settings)) }
                }
            }
        }
    }
}

@Composable
private fun ProxyAccessForm(enabled: Boolean, onSave: (String) -> Unit) {
    var token by remember { mutableStateOf("") }
    Text(stringResource(R.string.dialogue_proxy_hint))
    OutlinedTextField(
        value = token,
        onValueChange = { token = it },
        label = { Text(stringResource(R.string.dialogue_proxy_token)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        enabled = enabled,
    )
    Button(enabled = enabled && token.isNotBlank(), onClick = { onSave(token) }) {
        Text(stringResource(R.string.dialogue_proxy_save))
    }
}

@Composable
private fun Message(author: Int, text: String) {
    Column {
        Text(stringResource(author), style = MaterialTheme.typography.labelLarge)
        Text(text)
    }
}
