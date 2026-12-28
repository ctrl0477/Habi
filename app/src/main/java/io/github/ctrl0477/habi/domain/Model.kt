package io.github.ctrl0477.habi.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Something that must be true before Habi reminds the user. Conditions stack: all must be met. */
sealed interface Condition {
    data class TodoDone(val todoId: String) : Condition
    data class AtPlace(val placeId: String) : Condition
}

data class Todo(
    val id: String,
    val title: String,
    val note: String = "",
    /** The reminder time, or null for a to-do without a reminder. */
    val due: LocalTime? = null,
    /** When to stop waiting, or null to use the built-in rule. */
    val customCutoff: LocalTime? = null,
    val conditions: List<Condition> = emptyList(),
    val createdAt: Instant = Instant.EPOCH,
)

data class Place(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
) {
    val nameInSentence get() = if (id == HOME_ID) "home" else name

    companion object {
        const val HOME_ID = "home"
    }
}

enum class ReminderState {
    /** Nothing has happened yet today. */
    PENDING,

    /** Due, but held back by a condition. */
    WAITING,
    REMINDED,

    /** The cutoff passed first. */
    EXPIRED,

    /** Already ticked off when the reminder came due. */
    NOT_NEEDED,

    /** Saved after today's reminder time, so reminders start tomorrow. */
    STARTS_TOMORROW,
}

/** One to-do on one day. */
data class TodoDay(
    val todoId: String,
    val date: LocalDate,
    val completedAt: Instant? = null,
    val state: ReminderState = ReminderState.PENDING,
    val remindedAt: Instant? = null,
    /** Identifies what the reminder was last waiting for, so the same reason is logged only once. */
    val waitingFor: String? = null,
) {
    val isDone get() = completedAt != null
}
