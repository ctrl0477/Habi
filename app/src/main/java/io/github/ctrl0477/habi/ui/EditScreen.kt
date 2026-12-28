package io.github.ctrl0477.habi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ctrl0477.habi.HabiApplication
import io.github.ctrl0477.habi.R
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.ConditionLoops
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.ReminderRules
import io.github.ctrl0477.habi.domain.Todo
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.launch

@Composable
fun EditScreen(app: HabiApplication, todoId: String?, onBack: () -> Unit, onSetHome: () -> Unit) {
    val todos by app.store.todos.collectAsStateWithLifecycle(null)
    val places by app.store.places.collectAsStateWithLifecycle(emptyList())
    val loaded = todos ?: return
    val original = loaded.find { it.id == todoId }
    // The to-do was just removed, and this screen is on its way out.
    if (todoId != null && original == null) return
    EditForm(app, original, loaded, places.find { it.id == Place.HOME_ID }, onBack, onSetHome)
}

@Composable
private fun EditForm(
    app: HabiApplication,
    original: Todo?,
    todos: List<Todo>,
    home: Place?,
    onBack: () -> Unit,
    onSetHome: () -> Unit,
) {
    val id = rememberSaveable { original?.id ?: UUID.randomUUID().toString() }
    var title by rememberSaveable { mutableStateOf(original?.title.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var due by rememberSaveable { mutableStateOf(original?.due) }
    var cutoff by rememberSaveable { mutableStateOf(original?.customCutoff) }
    var required by rememberSaveable {
        mutableStateOf(ArrayList(original?.conditions.orEmpty().filterIsInstance<Condition.TodoDone>().map { it.todoId }))
    }
    var atHome by rememberSaveable { mutableStateOf(original?.conditions.orEmpty().any { it is Condition.AtPlace }) }
    var dialog by rememberSaveable { mutableStateOf<EditDialog?>(null) }
    val (status, refreshStatus) = rememberPhoneStatus()

    // Conditions whose to-do was removed meanwhile are dropped.
    val requiredTodos = required.mapNotNull { requiredId -> todos.find { it.id == requiredId } }
    val canSave = title.isNotBlank() && (!atHome || home != null)

    fun save() {
        val todo = Todo(
            id = id,
            title = title.trim(),
            note = note.trim(),
            due = due,
            customCutoff = cutoff.takeIf { due != null },
            conditions = requiredTodos.map { Condition.TodoDone(it.id) } +
                listOfNotNull(home?.takeIf { atHome }?.let { Condition.AtPlace(it.id) }),
        )
        app.scope.launch { app.engine.saveTodo(todo) }
        onBack()
    }

    Scaffold(
        topBar = {
            BackBar(if (original == null) "New to-do" else "Edit to-do", onBack) {
                TextButton(onClick = ::save, enabled = canSave) { Text("Save") }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("To-do") }, singleLine = true)
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") })

            SwitchRow("Remind me", "Every day at the time you choose", due != null) { on ->
                if (on) dialog = EditDialog.DUE else due = null
            }
            due?.let { time ->
                ValueRow("Time", app.time.text(time)) { dialog = EditDialog.DUE }
                val automatic = cutoff?.takeIf { it > time } == null
                val end = cutoff?.takeIf { it > time } ?: ReminderRules.defaultCutoff(time)
                ValueRow(
                    "Stop waiting at",
                    (end?.let(app.time::text) ?: "midnight") + if (automatic) " (automatic)" else "",
                ) { dialog = EditDialog.CUTOFF }
                if (!automatic) TextButton(onClick = { cutoff = null }) { Text("Use the automatic cutoff") }
                NotificationWarning(status, refreshStatus)
            }

            HorizontalDivider()
            Text("Conditions", style = MaterialTheme.typography.titleMedium)
            Text(
                if (due == null) "Conditions hold back a reminder, so turn on \u201cRemind me\u201d to use them."
                else "Habi waits until all of these are met.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (todo in requiredTodos) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("\u201c${todo.title}\u201d is ticked off", Modifier.weight(1f))
                    IconButton(onClick = { required = ArrayList(required - todo.id) }) {
                        Icon(painterResource(R.drawable.ic_close), "Remove this condition")
                    }
                }
            }
            TextButton(onClick = { dialog = EditDialog.REQUIRE }) { Text("Wait for another to-do") }
            SwitchRow("At home", "Wait until you're home", atHome) { atHome = it }
            if (atHome) {
                if (home == null) {
                    WarningCard("Habi doesn't know where home is yet. Save it in Settings, then come back here.", "Set home", onSetHome)
                } else {
                    LocationWarnings(status, refreshStatus)
                    Text(
                        "While this reminder is waiting only for you to get home, Habi checks your location every 3 to 15 minutes, which uses some battery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (original != null) {
                HorizontalDivider()
                TextButton(onClick = { dialog = EditDialog.REMOVE }) {
                    Text("Remove this to-do", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    val close = { dialog = null }
    when (dialog) {
        null -> Unit
        EditDialog.DUE -> TimeDialog("Remind me at", due ?: LocalTime.now().plusMinutes(5), close, { due = it })
        EditDialog.CUTOFF -> TimeDialog(
            title = "Stop waiting at",
            initial = cutoff ?: ReminderRules.defaultCutoff(due!!) ?: LocalTime.of(23, 59),
            onClose = close,
            onPick = { cutoff = it },
            problem = { "Choose a time later than ${app.time.text(due!!)}.".takeIf { _ -> it <= due!! } },
        )
        EditDialog.REQUIRE -> RequireDialog(
            options = todos.filter { it.id != id && it.id !in required && !ConditionLoops.wouldLoop(id, it.id, todos) },
            onClose = close,
            onPick = { required = ArrayList(required + it) },
            onCreate = { newTitle ->
                val new = Todo(id = UUID.randomUUID().toString(), title = newTitle)
                app.scope.launch { app.engine.saveTodo(new) }
                required = ArrayList(required + new.id)
            },
        )
        EditDialog.REMOVE -> {
            val dependents = todos.filter { todo -> Condition.TodoDone(id) in todo.conditions }
            AlertDialog(
                onDismissRequest = close,
                title = { Text("Remove \u201c${original?.title}\u201d?") },
                text = {
                    val others = dependents.joinToString { "\u201c${it.title}\u201d" }
                    Text(
                        "Past days stay in your history." +
                            if (dependents.isEmpty()) "" else " $others will no longer wait for it.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        app.scope.launch { app.engine.removeTodo(id) }
                        onBack()
                    }) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
            )
        }
    }
}

private enum class EditDialog { DUE, CUTOFF, REQUIRE, REMOVE }

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked, onChange, Modifier.semantics { contentDescription = title })
}

@Composable
private fun ValueRow(title: String, value: String, onClick: () -> Unit) = Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(
    title: String,
    initial: LocalTime,
    onClose: () -> Unit,
    onPick: (LocalTime) -> Unit,
    problem: (LocalTime) -> String? = { null },
) {
    val is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour)
    val picked = LocalTime.of(state.hour, state.minute)
    val message = problem(picked)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TimePicker(state)
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(picked); onClose() }, enabled = message == null) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun RequireDialog(
    options: List<Todo>,
    onClose: () -> Unit,
    onPick: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    var newTitle by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Wait for which to-do?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (todo in options) {
                    Text(
                        todo.title,
                        Modifier.fillMaxWidth().clickable { onPick(todo.id); onClose() }.padding(vertical = 12.dp),
                    )
                }
                OutlinedTextField(newTitle, { newTitle = it }, label = { Text("Or add a new one") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(newTitle.trim()); onClose() },
                enabled = newTitle.isNotBlank(),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
