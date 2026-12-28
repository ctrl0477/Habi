package io.github.ctrl0477.habi.reminders

import io.github.ctrl0477.habi.data.HabiStore
import io.github.ctrl0477.habi.data.ReportEntry
import io.github.ctrl0477.habi.data.ReportKind
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.ConditionLoops
import io.github.ctrl0477.habi.domain.Decision
import io.github.ctrl0477.habi.domain.Facts
import io.github.ctrl0477.habi.domain.Fix
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.PlaceCheck
import io.github.ctrl0477.habi.domain.PlaceRules
import io.github.ctrl0477.habi.domain.PlaceState
import io.github.ctrl0477.habi.domain.ReminderRules
import io.github.ctrl0477.habi.domain.ReminderState
import io.github.ctrl0477.habi.domain.Todo
import io.github.ctrl0477.habi.domain.TodoDay
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the engine needs from the phone. Tests replace these with stand-ins. */
interface AlarmSetter {
    fun wakeAt(moment: Instant?)
}

interface Notifier {
    /** Returns false when Android would hide the notification. */
    fun remind(todo: Todo): Boolean
    fun cancel(todoId: String)
}

interface LocationWatcher {
    /** Starts one location check. The answer comes back through [ReminderEngine.onLocation]. Returns a problem, or null. */
    fun startCheck(): String?

    /** Asks Android to say when the phone reaches any of [places], replacing what was asked before. */
    fun watch(places: List<Place>)
}

interface TimeSource {
    fun now(): Instant
    fun zone(): ZoneId

    /** A clock time as the user would write it, such as "1:10 pm" or "13:10". */
    fun text(moment: Instant): String
}

enum class Trigger { ALARM, CHANGE, LOCATION, ARRIVAL, APP_OPENED, RESTART, UPDATE, CLOCK_CHANGE }

/**
 * Decides what every reminder needs right now, does it, and sets one alarm for the next moment that matters.
 *
 * Every event ends in [sync]. Running it again changes nothing, so a repeated or missed event
 * can't cause a repeated or missed reminder.
 */
class ReminderEngine(
    private val store: HabiStore,
    private val alarms: AlarmSetter,
    private val notifier: Notifier,
    private val location: LocationWatcher,
    private val time: TimeSource,
) {
    private val lock = Mutex()

    suspend fun sync(trigger: Trigger, alarmPlannedFor: Instant? = null) = lock.withLock {
        syncLocked(trigger, alarmPlannedFor)
    }

    suspend fun saveTodo(todo: Todo) = lock.withLock {
        val existing = store.todos()
        require(todo.title.isNotBlank()) { "A to-do needs a title" }
        require(
            todo.conditions.filterIsInstance<Condition.TodoDone>()
                .none { ConditionLoops.wouldLoop(todo.id, it.todoId, existing) },
        ) { "These to-dos would wait for each other" }

        val now = time.now()
        val before = existing.find { it.id == todo.id }
        store.saveTodo(todo.copy(createdAt = before?.createdAt ?: now))
        if (before == null || before.due != todo.due) {
            startReminderToday(todo, now)
        }
        syncLocked(Trigger.CHANGE)
    }

    suspend fun removeTodo(id: String) = lock.withLock {
        store.removeTodo(id, time.now())
        notifier.cancel(id)
        syncLocked(Trigger.CHANGE)
    }

    suspend fun setDone(todoId: String, done: Boolean, date: LocalDate = today()) = lock.withLock {
        val now = time.now()
        fillDays()
        store.setCompleted(todoId, date, now.takeIf { done })
        if (done) {
            notifier.cancel(todoId)
        } else if (store.day(date)[todoId]?.state == ReminderState.NOT_NEEDED) {
            store.setReminder(todoId, date, ReminderState.PENDING)
        }
        syncLocked(Trigger.CHANGE)
    }

    suspend fun savePlace(place: Place) = lock.withLock {
        store.savePlace(place)
        syncLocked(Trigger.CHANGE)
    }

    /** Receives the result of a location check. A null [fix] means no position was found, because of [problem]. */
    suspend fun onLocation(fix: Fix?, problem: String? = null) = lock.withLock {
        recordLocation(fix, problem)
        syncLocked(Trigger.LOCATION)
    }

    private suspend fun recordLocation(fix: Fix?, problem: String?) {
        val now = time.now()
        val previous = store.placeChecks()
        val used = store.todos().flatMap { it.conditions }.filterIsInstance<Condition.AtPlace>().map { it.placeId }.toSet()
        for (place in store.places().filter { it.id in used }) {
            val check = PlaceRules.check(place, fix, previous[place.id], now)
            store.savePlaceCheck(check)
            val message = when (check.state) {
                PlaceState.INSIDE -> "Location check: you're at ${place.nameInSentence}."
                PlaceState.OUTSIDE -> "Location check: you're away from ${place.nameInSentence}, about ${distanceText(check.distanceMeters!!)}."
                PlaceState.UNKNOWN -> "Location check: Habi couldn't tell whether you're at ${place.nameInSentence}. ${problem ?: "The position was too rough."}"
            }
            val accuracy = fix?.let { "Accurate to ${it.accuracyMeters.toInt()} m. " }.orEmpty()
            val next = if (check.state == PlaceState.INSIDE) "" else "Next check if still needed: ${time.text(check.nextCheckAt)}."
            log(ReportKind.LOCATION, null, message, (accuracy + next).trim().ifEmpty { null })
        }
    }

    private suspend fun syncLocked(trigger: Trigger, alarmPlannedFor: Instant? = null) {
        try {
            update(trigger, alarmPlannedFor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without another alarm, one failure would silence every later reminder.
            alarms.wakeAt(time.now() + RETRY_AFTER)
            log(ReportKind.PROBLEM, null, "Something went wrong while checking reminders. Habi will try again in 5 minutes.", e.toString())
        }
    }

    private suspend fun update(trigger: Trigger, alarmPlannedFor: Instant?) {
        val now = time.now()
        val zone = time.zone()
        val today = today()
        store.clearReportBefore(weekStart(today).atStartOfDay(zone).toInstant())
        logTrigger(trigger)
        fillDays()

        val todos = store.todos()
        val titles = todos.associate { it.id to it.title }
        val places = store.places().associateBy { it.id }
        val checks = store.placeChecks()
        val atPlaces = checks.values.filter { it.state == PlaceState.INSIDE && it.isFresh(now) }.map { it.placeId }.toSet()

        var wake: Instant? = null
        fun wakeBy(moment: Instant) {
            wake = wake?.let { minOf(it, moment) } ?: moment
        }

        val neededPlaces = mutableSetOf<String>()
        val urgentPlaces = mutableSetOf<String>()

        for (date in store.unfinishedDatesBefore(today) + today) {
            val days = store.day(date)
            val facts = Facts(days.values.filter { it.isDone }.map { it.todoId }.toSet(), atPlaces)
            for (todo in todos) {
                val day = days[todo.id] ?: continue
                when (val decision = ReminderRules.decide(todo, day, facts, now, zone)) {
                    Decision.Nothing -> Unit
                    is Decision.NotYet -> {
                        if (day.state != ReminderState.PENDING) store.setReminder(todo.id, date, ReminderState.PENDING)
                        wakeBy(decision.dueAt)
                    }
                    Decision.AlreadyDone -> {
                        store.setReminder(todo.id, date, ReminderState.NOT_NEEDED)
                        log(ReportKind.NOT_REMINDED, todo, "Didn't remind you, because it was already ticked off.")
                    }
                    is Decision.Expired -> {
                        store.setReminder(todo.id, date, ReminderState.EXPIRED, waitingFor = day.waitingFor)
                        logExpired(todo, day, decision.unmet, checks, titles, places)
                    }
                    Decision.Remind -> remind(todo, day, now, alarmPlannedFor, trigger, ::wakeBy)
                    is Decision.Wait -> {
                        wakeBy(decision.until)
                        val reason = waitingText(decision.unmet, titles, places)
                        val isNew = day.state != ReminderState.WAITING || day.waitingFor != reason
                        if (isNew) {
                            store.setReminder(todo.id, date, ReminderState.WAITING, waitingFor = reason)
                            log(ReportKind.WAITING, todo, "Waiting until $reason.", "Stops waiting at ${time.text(decision.until)}.")
                        }
                        // Location costs battery, so it's checked only when nothing else is missing.
                        if (decision.unmet.all { it is Condition.AtPlace }) {
                            val ids = decision.unmet.map { (it as Condition.AtPlace).placeId }
                            neededPlaces += ids
                            if (isNew) urgentPlaces += ids
                        }
                    }
                }
            }
        }

        // Tomorrow's reminders, for to-dos that are finished with today.
        for (todo in todos) {
            ReminderRules.window(todo, today.plusDays(1), zone)?.let { wakeBy(it.start) }
        }

        if (trigger == Trigger.APP_OPENED) urgentPlaces += neededPlaces
        updateLocation(neededPlaces, urgentPlaces, places, checks, now, arrived = trigger == Trigger.ARRIVAL)?.let(::wakeBy)
        alarms.wakeAt(wake)
    }

    private suspend fun remind(
        todo: Todo,
        day: TodoDay,
        now: Instant,
        alarmPlannedFor: Instant?,
        trigger: Trigger,
        wakeBy: (Instant) -> Unit,
    ) {
        val window = ReminderRules.window(todo, day.date, time.zone())!!
        if (notifier.remind(todo)) {
            store.setReminder(todo.id, day.date, ReminderState.REMINDED, remindedAt = now)
            val alarm = alarmPlannedFor?.takeIf { trigger == Trigger.ALARM }
                ?.let { " Alarm arrived ${Duration.between(it, now).seconds} seconds after its set time." }.orEmpty()
            val reason = when {
                todo.conditions.isEmpty() -> "Reminded you."
                day.state == ReminderState.WAITING -> "Reminded you, because the last condition was met."
                else -> "Reminded you. Its conditions were already met."
            }
            log(ReportKind.REMINDED, todo, reason, "Due ${time.text(window.start)}, shown ${time.text(now)}.$alarm")
        } else {
            wakeBy(window.end)
            if (day.waitingFor != NOTIFICATIONS_OFF) {
                store.setReminder(todo.id, day.date, ReminderState.WAITING, waitingFor = NOTIFICATIONS_OFF)
                log(ReportKind.PROBLEM, todo, "Couldn't remind you, because notifications are turned off for Habi.")
            }
        }
    }

    /** Starts a check if one is due. Returns when to look again. */
    private suspend fun updateLocation(
        needed: Set<String>,
        urgent: Set<String>,
        places: Map<String, Place>,
        checks: Map<String, PlaceCheck>,
        now: Instant,
        arrived: Boolean,
    ): Instant? {
        location.watch(needed.mapNotNull(places::get))
        if (needed.isEmpty()) return null

        // Even an answer from a minute ago is out of date once the phone has arrived.
        val isDue = arrived || needed.any { id ->
            val check = checks[id]
            check == null || check.nextCheckAt <= now || check.checkedAt > now || (id in urgent && !check.isFresh(now))
        }
        if (!isDue) return needed.minOf { checks.getValue(it).nextCheckAt }

        // If the check never reports back, this is when Habi tries again.
        val retryAt = now + CHECK_TIMEOUT
        for (id in needed) {
            val check = checks[id] ?: PlaceCheck(id, PlaceState.UNKNOWN, null, Instant.EPOCH, retryAt)
            store.savePlaceCheck(check.copy(nextCheckAt = retryAt))
        }
        val problem = location.startCheck() ?: return retryAt
        recordLocation(null, problem)
        return store.placeChecks().filterKeys { it in needed }.values.minOf { it.nextCheckAt }
    }

    private suspend fun startReminderToday(todo: Todo, now: Instant) {
        fillDays()
        val window = ReminderRules.window(todo, today(), time.zone())
        val late = window != null && window.start <= now
        store.setReminder(todo.id, today(), if (late) ReminderState.STARTS_TOMORROW else ReminderState.PENDING)
        if (late) {
            log(ReportKind.NOT_REMINDED, todo, "Saved after today's reminder time, so its reminders start tomorrow.")
        }
    }

    private suspend fun logExpired(
        todo: Todo,
        day: TodoDay,
        unmet: List<Condition>,
        checks: Map<String, PlaceCheck>,
        titles: Map<String, String>,
        places: Map<String, Place>,
    ) {
        val window = ReminderRules.window(todo, day.date, time.zone())!!
        val message = when {
            day.state == ReminderState.PENDING ->
                "Didn't remind you, because Habi couldn't run before the cutoff. The phone may have been off or not unlocked yet."
            day.waitingFor == NOTIFICATIONS_OFF ->
                "Didn't remind you, because notifications stayed off until the cutoff."
            unmet.isEmpty() -> "Didn't remind you, because the last condition was met only after the cutoff."
            else -> "Didn't remind you, because ${missedText(unmet, checks, titles, places)} by ${time.text(window.end)}."
        }
        val detail = "${day.date}: due ${time.text(window.start)}, cutoff ${time.text(window.end)}."
        log(ReportKind.NOT_REMINDED, todo, message, detail)
    }

    private suspend fun logTrigger(trigger: Trigger) {
        val message = when (trigger) {
            Trigger.RESTART -> "The phone restarted. Habi set its reminders again."
            Trigger.UPDATE -> "Habi was updated and set its reminders again."
            Trigger.CLOCK_CHANGE -> "The clock or time zone changed. Habi set its reminders again."
            Trigger.ARRIVAL -> "Android reported that you may have reached or left a place."
            else -> return
        }
        log(ReportKind.SYSTEM, null, message)
    }

    private fun waitingText(unmet: List<Condition>, titles: Map<String, String>, places: Map<String, Place>): String =
        unmet.sortedBy { it is Condition.AtPlace }.joinToString(" and ") {
            when (it) {
                is Condition.TodoDone -> "\u201c${titles[it.todoId]}\u201d is ticked off"
                is Condition.AtPlace -> "you're at ${places[it.placeId]?.nameInSentence}"
            }
        }

    private fun missedText(
        unmet: List<Condition>,
        checks: Map<String, PlaceCheck>,
        titles: Map<String, String>,
        places: Map<String, Place>,
    ): String = unmet.sortedBy { it is Condition.AtPlace }.joinToString(" and ") {
        when (it) {
            is Condition.TodoDone -> "\u201c${titles[it.todoId]}\u201d wasn't ticked off"
            is Condition.AtPlace -> {
                val name = places[it.placeId]?.nameInSentence
                if (checks[it.placeId]?.state == PlaceState.UNKNOWN) "Habi couldn't confirm you were at $name" else "you weren't at $name"
            }
        }
    }

    private suspend fun fillDays() {
        val zone = time.zone()
        store.fillDays(store.todos(), today()) { minOf(it.createdAt.atZone(zone).toLocalDate(), today()) }
    }

    private suspend fun log(kind: ReportKind, todo: Todo?, message: String, detail: String? = null) =
        store.addReport(ReportEntry(time.now(), todo?.title, kind, message, detail))

    private fun today(): LocalDate = time.now().atZone(time.zone()).toLocalDate()

    private fun weekStart(date: LocalDate) = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    private fun distanceText(meters: Double) =
        if (meters < 1000) "${(meters / 50).toInt().coerceAtLeast(1) * 50} m" else "${(meters / 1000).toInt()} km"

    private companion object {
        const val NOTIFICATIONS_OFF = "notifications are turned on"
        val RETRY_AFTER: Duration = Duration.ofMinutes(5)
        val CHECK_TIMEOUT: Duration = Duration.ofMinutes(3)
    }
}
