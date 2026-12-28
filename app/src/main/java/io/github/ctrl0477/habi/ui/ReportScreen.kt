package io.github.ctrl0477.habi.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ctrl0477.habi.BuildConfig
import io.github.ctrl0477.habi.HabiApplication
import io.github.ctrl0477.habi.data.ReportEntry
import io.github.ctrl0477.habi.data.ReportKind
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ReportScreen(app: HabiApplication, onBack: () -> Unit) {
    val entries by app.store.report.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM")
    Scaffold(
        topBar = {
            BackBar("Report", onBack) {
                TextButton(onClick = { context.copy(entries.asText()) }, enabled = entries.isNotEmpty()) { Text("Copy") }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    "Why Habi did or didn't remind you. This clears every Monday.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entries.isEmpty()) item { Text("Nothing to report yet.") }
            for ((date, onDate) in entries.groupBy { it.at.atZone(zone).toLocalDate() }) {
                item(key = date.toString()) { Text(date.format(dayFormat), style = MaterialTheme.typography.titleMedium) }
                items(onDate, key = { it.id }) { EntryRow(it, app.time.text(it.at)) }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: ReportEntry, time: String) = Row {
    Text(time, Modifier.width(80.dp), style = MaterialTheme.typography.bodyMedium)
    Column {
        entry.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        Text(
            entry.message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (entry.kind == ReportKind.PROBLEM) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        entry.detail?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun List<ReportEntry>.asText(): String {
    val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    return joinToString("\n", prefix = "Habi ${BuildConfig.VERSION_NAME}\n") { entry ->
        listOfNotNull(format.format(entry.at), entry.title, entry.message, entry.detail).joinToString(" | ")
    }
}

private fun Context.copy(text: String) =
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Habi report", text))
