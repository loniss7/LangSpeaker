package com.effmobile.languagepractice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.effmobile.languagepractice.data.LearnerError
import com.effmobile.languagepractice.data.Session
import com.effmobile.languagepractice.data.SessionSummary

@Composable
internal fun ReviewScreen(session: Session, viewModel: ReviewViewModel, openErrors: () -> Unit) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(session.id) { viewModel.load(session) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.summary?.let { summary ->
            item { SummaryCard(summary) }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.review), style = MaterialTheme.typography.headlineSmall)
                SessionDetails(session.settings)
                OutlinedButton(onClick = openErrors) { Text(stringResource(R.string.personal_errors)) }
            }
        }
        state.summary?.let { summary ->
            item { SummaryCard(summary) }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.loading) Text(stringResource(R.string.review_loading))
                state.failure?.let { Text(stringResource(it)) }
                if (state.loaded && !state.canGenerate) Text(stringResource(R.string.review_no_messages))
                if (!state.loading && state.failure != null) {
                    Button(onClick = { if (state.loaded) viewModel.generate(session) else viewModel.load(session) }) {
                        Text(stringResource(R.string.retry))
                    }
                } else if (!state.loading && state.canGenerate) {
                    Button(onClick = { viewModel.generate(session) }) {
                        Text(stringResource(if (state.review == null) R.string.review_request else R.string.review_refresh))
                    }
                }
            }
        }
        state.review?.let { review ->
            if (review.partial) item { Text(stringResource(R.string.review_partial)) }
            if (review.errors.isEmpty()) item { Text(stringResource(R.string.review_empty)) }
            items(review.errors) { ErrorCard(it) }
        }
    }
}

@Composable
internal fun PersonalErrorsScreen(viewModel: PersonalErrorsViewModel) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(viewModel) { viewModel.load() }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.personal_errors), style = MaterialTheme.typography.headlineSmall) }
        when {
            state.loading -> item { Text(stringResource(R.string.personal_errors_loading)) }
            state.failed -> item {
                Text(stringResource(R.string.review_storage_error))
                Button(onClick = viewModel::load) { Text(stringResource(R.string.retry)) }
            }
            state.errors.isEmpty() -> item { Text(stringResource(R.string.personal_errors_empty)) }
            else -> items(state.errors) { ErrorCard(it) }
        }
    }
}

@Composable
private fun SummaryCard(summary: SessionSummary) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.summary_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.summary_turns, summary.learnerTurns, summary.completedTurns))
            Text(stringResource(R.string.summary_words, summary.wordsWritten))
            Text(
                when (summary.errorCount) {
                    null -> stringResource(R.string.summary_not_reviewed)
                    0 -> stringResource(R.string.summary_no_errors)
                    else -> stringResource(R.string.summary_errors, summary.errorCount)
                },
            )
            Text(stringResource(R.string.summary_total_sessions, summary.totalSessions))
        }
    }
}

@Composable
private fun ErrorCard(error: LearnerError) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.review_original, error.original))
            Text(stringResource(R.string.review_correction, error.correction))
            Text(error.explanation)
        }
    }
}
