package io.github.ctrl0477.habi.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ctrl0477.habi.HabiApplication
import io.github.ctrl0477.habi.R
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.ReminderState
import io.github.ctrl0477.habi.domain.Todo
import io.github.ctrl0477.habi.domain.TodoDay
import io.github.ctrl0477.habi.reminders.AndroidTime
import io.github.ctrl0477.habi.reminders.Trigger
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyScreen(
    app: HabiApplication,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onReport: () -> Unit,
    onSettings: () -> Unit,
) {
    val today = rememberToday(app)
    val todos by app.store.todos.collectAsStateWithLifecycle(null)
    val days by remember(today) { app.store.watchDay(today) }.collectAsStateWithLifecycle(emptyMap())
    val (status, refreshStatus) = rememberPhoneStatus()

    fun setDone(id: String, done: Boolean) {
        app.scope.launch { app.engine.setDone(id, done, today) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Today")
                        Text(
                            today.format(DateTimeFormatter.ofPattern("EEEE d MMMM")),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onReport) { Icon(painterResource(R.drawable.ic_report), "Report") }
                    IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) { Icon(painterResource(R.drawable.ic_add), "Add a to-do") }
        },
    ) { padding ->
        val all = todos ?: return@Scaffold
        val byId = all.associateBy { it.id }
        val (done, open) = all.sortedBy { it.due ?: LocalTime.MAX }.partition { days[it.id]?.isDone == true }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            // The extra space at the bottom keeps the last to-do clear of the add button.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (all.any { it.due != null }) item { NotificationWarning(status, refreshStatus) }
            if (all.isEmpty()) {
                item { Text("Nothing here yet. Tap + to add your first to-do.", Modifier.padding(vertical = 24.dp)) }
            } else if (open.isEmpty()) {
                item { Text("Everything is done for today.", Modifier.padding(vertical = 24.dp)) }
            }
            items(open, key = { it.id }) { TodoCard(it, days, byId, app.time, ::setDone, onEdit) }
            if (done.isNotEmpty()) {
                item {
                    Text(
                        "Done",
                        modifier = Modifier.padding(top = 16.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(done, key = { it.id }) { TodoCard(it, days, byId, app.time, ::setDone, onEdit) }
            }
        }
    }
}

@Composable
private fun TodoCard(
    todo: Todo,
    days: Map<String, TodoDay>,
    todos: Map<String, Todo>,
    time: AndroidTime,
    onDone: (String, Boolean) -> Unit,
    onEdit: (String) -> Unit,
) {
    var expanded by rememberSaveable(todo.id) { mutableStateOf(false) }
    val day = days[todo.id]
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (expanded) "Hide details" else "Show details") { expanded = !expanded }
                .padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DoneBox(todo, day, onDone)
            Column(Modifier.weight(1f)) {
                TodoTitle(todo, day)
                statusText(todo, day, time)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(if (expanded) 180f else 0f))
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 8.dp)) {
                if (todo.note.isNotBlank()) Text(todo.note, Modifier.padding(start = 12.dp, bottom = 8.dp))
                for (condition in todo.conditions) {
                    when (condition) {
                        is Condition.TodoDone -> todos[condition.todoId]?.let { required ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DoneBox(required, days[required.id], onDone)
                                TodoTitle(required, days[required.id])
                            }
                        }
                        is Condition.AtPlace -> Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(R.drawable.ic_home), null)
                            Text("At home")
                        }
                    }
                }
                TextButton(onClick = { onEdit(todo.id) }, Modifier.align(Alignment.End)) { Text("Edit") }
            }
        }
    }
}

@Composable
private fun DoneBox(todo: Todo, day: TodoDay?, onDone: (String, Boolean) -> Unit) = Checkbox(
    checked = day?.isDone == true,
    onCheckedChange = { onDone(todo.id, it) },
    modifier = Modifier.semantics { contentDescription = todo.title },
)

@Composable
private fun TodoTitle(todo: Todo, day: TodoDay?) = Text(
    todo.title,
    style = MaterialTheme.typography.bodyLarge,
    textDecoration = if (day?.isDone == true) TextDecoration.LineThrough else null,
)

private fun statusText(todo: Todo, day: TodoDay?, time: AndroidTime): String? {
    val due = todo.due?.let(time::text) ?: return null
    if (day == null || day.isDone) return due
    return when (day.state) {
        ReminderState.PENDING -> due
        ReminderState.WAITING -> "$due, waiting until ${day.waitingFor}"
        ReminderState.REMINDED -> "$due, reminded at ${day.remindedAt?.let(time::text)}"
        ReminderState.EXPIRED -> "$due, stopped waiting"
        ReminderState.NOT_NEEDED -> due
        ReminderState.STARTS_TOMORROW -> "$due, reminders start tomorrow"
    }
}

/** Today's date, which moves on at midnight even if the screen stays open. */
@Composable
private fun rememberToday(app: HabiApplication): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { today = LocalDate.now() }
    LaunchedEffect(today) {
        delay(Duration.between(LocalDateTime.now(), today.plusDays(1).atStartOfDay()).toMillis().coerceAtLeast(0) + 500)
        today = LocalDate.now()
        app.engine.sync(Trigger.APP_OPENED)
    }
    return today
}
