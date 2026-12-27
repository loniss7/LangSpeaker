package com.effmobile.languagepractice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                PracticeApp()
            }
        }
    }
}

private enum class Screen {
    Practice,
    Dialogue,
    Review,
}

@Composable
private fun PracticeApp() {
    val navController = rememberNavController()

    Scaffold { contentPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Practice.name,
            modifier = Modifier.padding(contentPadding),
        ) {
            composable(Screen.Practice.name) {
                PracticeScreen(R.string.practice) {
                    Button(onClick = { navController.navigate(Screen.Dialogue.name) }) {
                        Text(stringResource(R.string.dialogue))
                    }
                }
            }
            composable(Screen.Dialogue.name) {
                PracticeScreen(R.string.dialogue) {
                    Text(stringResource(R.string.dialogue_placeholder))
                    Button(onClick = { navController.navigate(Screen.Review.name) }) {
                        Text(stringResource(R.string.review))
                    }
                }
            }
            composable(Screen.Review.name) {
                PracticeScreen(R.string.review) {
                    Text(stringResource(R.string.review_placeholder))
                }
            }
        }
    }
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
