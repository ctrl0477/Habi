package io.github.ctrl0477.habi.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The part of a day in which a reminder may appear: from [start] up to, but not including, [end]. */
data class ReminderWindow(val start: Instant, val end: Instant)

/** What is known about the conditions at the moment of deciding. */
data class Facts(
    val doneTodoIds: Set<String> = emptySet(),
    val atPlaceIds: Set<String> = emptySet(),
)

sealed interface Decision {
    /** This to-do has no reminder, or its reminder is finished for the day. */
    data object Nothing : Decision
    data class NotYet(val dueAt: Instant) : Decision
    data object AlreadyDone : Decision
    data object Remind : Decision
    data class Wait(val unmet: List<Condition>, val until: Instant) : Decision
    data class Expired(val unmet: List<Condition>) : Decision
}

object ReminderRules {
    /** How long a reminder waits for its conditions unless the user chose a cutoff. */
    const val DEFAULT_WAIT_HOURS = 4L

    /** The built-in cutoff, or null when waiting would run into midnight, where the day ends. */
    fun defaultCutoff(due: LocalTime): LocalTime? =
        due.plusHours(DEFAULT_WAIT_HOURS).takeIf { it > due }

    fun window(todo: Todo, date: LocalDate, zone: ZoneId): ReminderWindow? {
        val due = todo.due ?: return null
        val cutoff = todo.customCutoff?.takeIf { it > due } ?: defaultCutoff(due)
        val end = cutoff?.let(date::atTime) ?: date.plusDays(1).atStartOfDay()
        return ReminderWindow(
            start = date.atTime(due).atZone(zone).toInstant(),
            end = end.atZone(zone).toInstant(),
        )
    }

    fun unmet(conditions: List<Condition>, facts: Facts): List<Condition> = conditions.filterNot {
        when (it) {
            is Condition.TodoDone -> it.todoId in facts.doneTodoIds
            is Condition.AtPlace -> it.placeId in facts.atPlaceIds
        }
    }

    /** The same inputs always give the same answer. */
    fun decide(todo: Todo, day: TodoDay, facts: Facts, now: Instant, zone: ZoneId): Decision {
        val window = window(todo, day.date, zone) ?: return Decision.Nothing
        when (day.state) {
            ReminderState.REMINDED, ReminderState.NOT_NEEDED, ReminderState.STARTS_TOMORROW ->
                return Decision.Nothing
            // The window can reopen if the user picks a later cutoff or the clock is corrected.
            ReminderState.EXPIRED -> if (now >= window.end) return Decision.Nothing
            ReminderState.PENDING, ReminderState.WAITING -> Unit
        }
        if (now < window.start) return Decision.NotYet(window.start)
        if (day.isDone) return Decision.AlreadyDone
        val unmet = unmet(todo.conditions, facts)
        return when {
            now >= window.end -> Decision.Expired(unmet)
            unmet.isEmpty() -> Decision.Remind
            else -> Decision.Wait(unmet, window.end)
        }
    }
}
