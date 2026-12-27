package com.effmobile.languagepractice

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.effmobile.languagepractice.data.SessionSettings
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val viewModel = ViewModelProvider(this)[SessionViewModel::class.java]
        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                PracticeApp(viewModel)
            }
        }
    }
}

private const val SESSION_ID = "sessionId"

private val languages = mapOf(
    "en" to R.string.language_english,
    "de" to R.string.language_german,
    "es" to R.string.language_spanish,
    "fr" to R.string.language_french,
)

private val topics = mapOf(
    "introductions" to R.string.topic_introductions,
    "travel" to R.string.topic_travel,
    "dining" to R.string.topic_dining,
    "shopping" to R.string.topic_shopping,
    "work_study" to R.string.topic_work_study,
)

private val levels = listOf("A1", "A2", "B1", "B2", "C1", "C2")

@Composable
private fun PracticeApp(viewModel: SessionViewModel) {
    val navController = rememberNavController()
    val state by viewModel.state.collectAsState()
    val application = LocalContext.current.applicationContext as Application
    val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(application)

    Scaffold { contentPadding ->
        NavHost(
            navController = navController,
            startDestination = "practice",
            modifier = Modifier.padding(contentPadding),
        ) {
            composable("practice") {
                LaunchedEffect(state.newSessionId) {
                    val id = state.newSessionId ?: return@LaunchedEffect
                    navController.navigate("dialogue/$id") { launchSingleTop = true }
                    viewModel.sessionOpened()
                }
                StartScreen(
                    state, viewModel,
                    onHistory = { navController.navigate("history") },
                    onErrors = { navController.navigate("personalErrors") },
                )
            }
            composable("history") {
                HistoryScreen(state, viewModel::loadSessions) { id ->
                    navController.navigate("dialogue/$id") { launchSingleTop = true }
                }
            }
            composable(
                "dialogue/{$SESSION_ID}",
                arguments = listOf(navArgument(SESSION_ID) { type = NavType.LongType }),
            ) { entry ->
                val session = state.sessions.find { it.id == entry.arguments?.getLong(SESSION_ID) }
                if (session != null) {
                    val dialogue = ViewModelProvider(entry, factory)[DialogueViewModel::class.java]
                    DialogueScreen(session, dialogue, onReview = { navController.navigate("review/${session.id}") })
                } else {
                    PracticeScreen(R.string.dialogue) {
                        if (state.loading || state.loadFailed) {
                            LoadingStatus(state, viewModel::loadSessions)
                        } else {
                            Text(stringResource(R.string.session_missing))
                        }
                    }
                }
            }
            composable(
                "review/{$SESSION_ID}",
                arguments = listOf(navArgument(SESSION_ID) { type = NavType.LongType }),
            ) { entry ->
                val session = state.sessions.find { it.id == entry.arguments?.getLong(SESSION_ID) }
                if (session != null) {
                    val review = ViewModelProvider(entry, factory)[ReviewViewModel::class.java]
                    ReviewScreen(session, review) { navController.navigate("personalErrors") }
                } else {
                    PracticeScreen(R.string.review) {
                        if (state.loading || state.loadFailed) LoadingStatus(state, viewModel::loadSessions)
                        else Text(stringResource(R.string.session_missing))
                    }
                }
            }
            composable("personalErrors") { entry ->
                val errors = ViewModelProvider(entry, factory)[PersonalErrorsViewModel::class.java]
                PersonalErrorsScreen(errors)
            }
        }
    }
}

@Composable
private fun StartScreen(
    state: SessionUiState, viewModel: SessionViewModel, onHistory: () -> Unit, onErrors: () -> Unit,
) {
    val settings = state.settings
    PracticeScreen(R.string.practice) {
        SessionPicker(R.string.session_language, settings.language, languages.keys, { optionLabel(languages, it) }) {
            viewModel.updateSettings(settings.copy(language = it))
        }
        SessionPicker(R.string.session_level, settings.level, levels, { it }) {
            viewModel.updateSettings(settings.copy(level = it))
        }
        SessionPicker(R.string.session_topic, settings.topic, topics.keys, { optionLabel(topics, it) }) {
            viewModel.updateSettings(settings.copy(topic = it))
        }
        LoadingStatus(state, viewModel::loadSessions)
        if (state.saveFailed) Text(stringResource(R.string.session_save_error))
        Button(
            onClick = viewModel::startSession,
            enabled = !state.loading && !state.loadFailed && !state.saving && state.newSessionId == null,
        ) {
            Text(stringResource(if (state.saving) R.string.session_saving else R.string.session_start))
        }
        OutlinedButton(onClick = onHistory, enabled = !state.saving && state.newSessionId == null) {
            Text(stringResource(R.string.history))
        }
        OutlinedButton(onClick = onErrors, enabled = !state.saving && state.newSessionId == null) {
            Text(stringResource(R.string.personal_errors))
        }
    }
}

@Composable
private fun SessionPicker(
    title: Int,
    selected: String,
    options: Collection<String>,
    label: @Composable (String) -> String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(stringResource(R.string.session_field, stringResource(title), label(selected)))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun HistoryScreen(state: SessionUiState, retry: () -> Unit, open: (Long) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { Text(stringResource(R.string.history), style = MaterialTheme.typography.headlineMedium) }
        when {
            state.loading || state.loadFailed -> item { LoadingStatus(state, retry) }
            state.sessions.isEmpty() -> item { Text(stringResource(R.string.history_empty)) }
            else -> items(state.sessions, key = { it.id }) { session ->
                val date = remember(session.createdAt) {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(session.createdAt))
                }
                OutlinedButton(onClick = { open(session.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(date)
                        SessionDetails(session.settings)
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingStatus(state: SessionUiState, retry: () -> Unit) {
    if (state.loading) Text(stringResource(R.string.sessions_loading))
    if (state.loadFailed) {
        Column {
            Text(stringResource(R.string.sessions_load_error))
            OutlinedButton(onClick = retry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
internal fun SessionDetails(settings: SessionSettings) {
    Text(stringResource(R.string.session_field, stringResource(R.string.session_language), optionLabel(languages, settings.language)))
    Text(stringResource(R.string.session_field, stringResource(R.string.session_level), settings.level))
    Text(stringResource(R.string.session_field, stringResource(R.string.session_topic), optionLabel(topics, settings.topic)))
}

@Composable
private fun optionLabel(labels: Map<String, Int>, option: String): String {
    return labels[option]?.let { stringResource(it) } ?: option
}

@Composable
private fun PracticeScreen(title: Int, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
        content()
    }
}
