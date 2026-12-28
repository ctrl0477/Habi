package io.github.ctrl0477.habi.data

import androidx.room3.withWriteTransaction
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.PlaceCheck
import io.github.ctrl0477.habi.domain.PlaceState
import io.github.ctrl0477.habi.domain.ReminderState
import io.github.ctrl0477.habi.domain.Todo
import io.github.ctrl0477.habi.domain.TodoDay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

enum class ReportKind { REMINDED, WAITING, NOT_REMINDED, LOCATION, SYSTEM, PROBLEM }

data class ReportEntry(
    val at: Instant,
    val title: String?,
    val kind: ReportKind,
    val message: String,
    val detail: String? = null,
    val id: Long = 0,
)

/** Translates between the database and the app's own types. */
class HabiStore(private val database: HabiDatabase) {
    private val dao = database.dao()

    val todos: Flow<List<Todo>> = combine(dao.watchTodos(), dao.watchConditions(), ::toTodos)
    val places: Flow<List<Place>> = dao.watchPlaces().map { rows -> rows.map { it.toPlace() } }
    val report: Flow<List<ReportEntry>> = dao.watchReport().map { rows -> rows.map { it.toEntry() } }

    fun watchDay(date: LocalDate): Flow<Map<String, TodoDay>> =
        dao.watchDay(date.toString()).map { rows -> rows.map { it.toDay() }.associateBy { it.todoId } }

    suspend fun todos(): List<Todo> = toTodos(dao.todos(), dao.conditions())
    suspend fun places(): List<Place> = dao.places().map { it.toPlace() }
    suspend fun report(): List<ReportEntry> = dao.report().map { it.toEntry() }
    suspend fun day(date: LocalDate): Map<String, TodoDay> =
        dao.day(date.toString()).map { it.toDay() }.associateBy { it.todoId }

    suspend fun saveTodo(todo: Todo) = database.withWriteTransaction {
        dao.saveTodo(
            TodoRow(
                id = todo.id,
                title = todo.title,
                note = todo.note,
                dueMinute = todo.due?.minuteOfDay(),
                cutoffMinute = todo.customCutoff?.minuteOfDay(),
                createdAt = todo.createdAt.toEpochMilli(),
            ),
        )
        dao.clearConditionsOf(todo.id)
        dao.addConditions(todo.conditions.map { it.toRow(todo.id) })
    }

    suspend fun removeTodo(id: String, at: Instant) = database.withWriteTransaction {
        dao.clearConditionsOf(id)
        dao.clearConditionsOn(id)
        dao.markRemoved(id, at.toEpochMilli())
    }

    suspend fun savePlace(place: Place) = database.withWriteTransaction {
        dao.savePlace(PlaceRow(place.id, place.name, place.latitude, place.longitude, place.radiusMeters))
        dao.clearPlaceCheck(place.id)
    }

    suspend fun placeChecks(): Map<String, PlaceCheck> = dao.placeChecks().associate {
        it.placeId to PlaceCheck(
            it.placeId, PlaceState.valueOf(it.state), it.distanceMeters,
            Instant.ofEpochMilli(it.checkedAt), Instant.ofEpochMilli(it.nextCheckAt), it.repeats,
        )
    }

    suspend fun savePlaceCheck(check: PlaceCheck) = dao.savePlaceCheck(
        PlaceCheckRow(
            check.placeId, check.state.name, check.distanceMeters,
            check.checkedAt.toEpochMilli(), check.nextCheckAt.toEpochMilli(), check.repeats,
        ),
    )

    /** Gives every to-do a row for each day up to [today], including days when Habi never ran. */
    suspend fun fillDays(todos: List<Todo>, today: LocalDate, createdOn: (Todo) -> LocalDate) =
        database.withWriteTransaction {
            dao.clearUntouchedDaysAfter(today.toString())
            val last = dao.lastDays().associate { it.todoId to LocalDate.parse(it.lastDate) }
            dao.addDays(
                todos.flatMap { todo ->
                    val first = last[todo.id]?.plusDays(1) ?: createdOn(todo)
                    generateSequence(first) { it.plusDays(1) }
                        .takeWhile { it <= today }
                        .map { TodoDayRow(todo.id, it.toString(), state = ReminderState.PENDING.name) }
                        .toList()
                },
            )
        }

    suspend fun unfinishedDatesBefore(today: LocalDate): List<LocalDate> =
        dao.unfinishedDatesBefore(today.toString()).map(LocalDate::parse)

    suspend fun setCompleted(todoId: String, date: LocalDate, at: Instant?) =
        dao.setCompleted(todoId, date.toString(), at?.toEpochMilli())

    suspend fun setReminder(
        todoId: String,
        date: LocalDate,
        state: ReminderState,
        remindedAt: Instant? = null,
        waitingFor: String? = null,
    ) = dao.setReminder(todoId, date.toString(), state.name, remindedAt?.toEpochMilli(), waitingFor)

    suspend fun addReport(entry: ReportEntry) = dao.addReport(
        ReportRow(
            at = entry.at.toEpochMilli(),
            title = entry.title,
            kind = entry.kind.name,
            message = entry.message,
            detail = entry.detail,
        ),
    )

    suspend fun clearReportBefore(moment: Instant) = dao.clearReportBefore(moment.toEpochMilli())

    private fun toTodos(rows: List<TodoRow>, conditions: List<ConditionRow>): List<Todo> {
        val byTodo = conditions.groupBy { it.todoId }
        return rows.map { row ->
            Todo(
                id = row.id,
                title = row.title,
                note = row.note,
                due = row.dueMinute?.toLocalTime(),
                customCutoff = row.cutoffMinute?.toLocalTime(),
                conditions = byTodo[row.id].orEmpty().map { it.toCondition() },
                createdAt = Instant.ofEpochMilli(row.createdAt),
            )
        }
    }
}

private const val TODO_DONE = "TODO_DONE"
private const val AT_PLACE = "AT_PLACE"

private fun LocalTime.minuteOfDay() = hour * 60 + minute
private fun Int.toLocalTime() = LocalTime.of(this / 60, this % 60)

private fun Condition.toRow(todoId: String): ConditionRow {
    val id = UUID.randomUUID().toString()
    return when (this) {
        is Condition.TodoDone -> ConditionRow(id, todoId, TODO_DONE, requiredTodoId = this.todoId)
        is Condition.AtPlace -> ConditionRow(id, todoId, AT_PLACE, placeId = placeId)
    }
}

private fun ConditionRow.toCondition(): Condition = when (type) {
    TODO_DONE -> Condition.TodoDone(requireNotNull(requiredTodoId))
    AT_PLACE -> Condition.AtPlace(requireNotNull(placeId))
    else -> error("Unknown condition type: $type")
}

private fun PlaceRow.toPlace() = Place(id, name, latitude, longitude, radiusMeters)

private fun TodoDayRow.toDay() = TodoDay(
    todoId = todoId,
    date = LocalDate.parse(date),
    completedAt = completedAt?.let(Instant::ofEpochMilli),
    state = ReminderState.valueOf(state),
    remindedAt = remindedAt?.let(Instant::ofEpochMilli),
    waitingFor = waitingFor,
)

private fun ReportRow.toEntry() =
    ReportEntry(Instant.ofEpochMilli(at), title, ReportKind.valueOf(kind), message, detail, id)
