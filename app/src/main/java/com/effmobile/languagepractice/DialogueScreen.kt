package com.effmobile.languagepractice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.effmobile.languagepractice.data.OfflineQueuePolicy
import com.effmobile.languagepractice.data.Session

@OptIn(ExperimentalLayoutApi::class)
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
                    TextButton(onClick = onReview, enabled = !state.busy) {
                        Text(stringResource(R.string.dialogue_finish_review))
                    }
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
                    turn.answer?.let { answer ->
                        TranslatableModelMessage(
                            text = answer,
                            onTranslateWord = { word -> viewModel.translate(session.settings.language, word, answer) },
                            onTranslateAll = { viewModel.translate(session.settings.language, answer, "") },
                        )
                    }
                }
            }
            if (state.partial.isNotEmpty()) {
                item { Message(R.string.dialogue_model, state.partial) }
            }
        }
        state.translation?.let { translation ->
            TranslationCard(translation, onDismiss = viewModel::dismissTranslation)
        }
        state.hint?.let { hint ->
            HintCard(
                hint = hint,
                onUse = {
                    draft = it
                    viewModel.dismissHint()
                },
                onDismiss = viewModel::dismissHint,
            )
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                            OutlinedButton(
                                enabled = state.hint?.loading != true,
                                onClick = { viewModel.requestHint(session) },
                            ) { Text(stringResource(R.string.dialogue_hint)) }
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

private val wordRegex = Regex("[\\p{L}\\p{M}''-]+")

@Composable
private fun TranslatableModelMessage(
    text: String,
    onTranslateWord: (String) -> Unit,
    onTranslateAll: () -> Unit,
) {
    val linkStyle = TextLinkStyles(
        style = SpanStyle(textDecoration = TextDecoration.Underline),
    )
    val annotated = remember(text) {
        buildAnnotatedString {
            var last = 0
            for (match in wordRegex.findAll(text)) {
                if (match.range.first > last) {
                    append(text.substring(last, match.range.first))
                }
                val word = match.value
                withLink(LinkAnnotation.Clickable(tag = word, styles = linkStyle) { onTranslateWord(word) }) {
                    append(word)
                }
                last = match.range.last + 1
            }
            if (last < text.length) append(text.substring(last))
        }
    }
    Column {
        Text(stringResource(R.string.dialogue_model), style = MaterialTheme.typography.labelLarge)
        Text(annotated)
        TextButton(onClick = onTranslateAll) {
            Text(stringResource(R.string.dialogue_translate_all))
        }
    }
}

@Composable
private fun TranslationCard(state: TranslationUiState, onDismiss: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.dialogue_translation_title, state.source),
                style = MaterialTheme.typography.labelLarge,
            )
            when {
                state.loading -> Text(stringResource(R.string.dialogue_translating))
                state.error != null -> Text(stringResource(state.error))
                state.translated != null -> Text(state.translated)
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HintCard(hint: HintUiState, onUse: (String) -> Unit, onDismiss: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.dialogue_hint_title), style = MaterialTheme.typography.labelLarge)
            when {
                hint.loading -> Text(stringResource(R.string.dialogue_hint_loading))
                hint.error != null -> Text(stringResource(hint.error))
                hint.suggestion != null -> {
                    Text(hint.suggestion.text)
                    Text(hint.suggestion.translation, style = MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                hint.suggestion?.let { suggestion ->
                    Button(onClick = { onUse(suggestion.text) }) {
                        Text(stringResource(R.string.dialogue_hint_use))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        }
    }
}
