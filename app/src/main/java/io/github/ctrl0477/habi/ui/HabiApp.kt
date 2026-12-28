package io.github.ctrl0477.habi.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import io.github.ctrl0477.habi.HabiApplication
import kotlinx.serialization.Serializable

@Serializable
data object Daily : NavKey

/** A null [todoId] means a new to-do. */
@Serializable
data class Edit(val todoId: String?) : NavKey

@Serializable
data object Report : NavKey

@Serializable
data object Settings : NavKey

@Composable
fun HabiTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        content = content,
    )
}

@Composable
fun HabiApp(app: HabiApplication) = HabiTheme {
    val backStack = rememberNavBackStack(Daily)
    fun back() {
        if (backStack.size > 1) backStack.removeLastOrNull()
    }
    NavDisplay(
        backStack = backStack,
        onBack = ::back,
        entryProvider = entryProvider {
            entry<Daily> {
                DailyScreen(
                    app = app,
                    onAdd = { backStack.add(Edit(null)) },
                    onEdit = { backStack.add(Edit(it)) },
                    onReport = { backStack.add(Report) },
                    onSettings = { backStack.add(Settings) },
                )
            }
            entry<Edit> { key -> EditScreen(app, key.todoId, onBack = ::back, onSetHome = { backStack.add(Settings) }) }
            entry<Report> { ReportScreen(app, onBack = ::back) }
            entry<Settings> { SettingsScreen(app, onBack = ::back) }
        },
    )
}
