package io.github.ctrl0477.habi.reminders

import androidx.test.core.app.ApplicationProvider
import io.github.ctrl0477.habi.data.HabiDatabase
import io.github.ctrl0477.habi.data.HabiStore
import io.github.ctrl0477.habi.data.ReportKind
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.Fix
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.ReminderState
import io.github.ctrl0477.habi.domain.Todo
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Runs the real engine and database against a pretend phone, with made-up places and to-dos. */
@RunWith(RobolectricTestRunner::class)
class ReminderEngineTest {
    private val database = HabiDatabase.open(ApplicationProvider.getApplicationContext(), name = null)
    private val phone = Phone(HabiStore(database))

    @After
    fun close() = database.close()

    private inner class Phone(val store: HabiStore) : AlarmSetter, Notifier, LocationWatcher, TimeSource {
        var clock: LocalDateTime = LocalDate.of(2027, 3, 10).atTime(8, 0)
        var zoneId: ZoneId = ZoneId.of("Europe/Paris")
        var alarm: Instant? = null
        var notificationsOn = true
        var distanceFromHome: Double? = 5_000.0
        var locationChecks = 0
        val reminders = mutableListOf<Pair<String, LocalDateTime>>()
        val cancelled = mutableListOf<String>()
        private var checkRunning = false
        private var engine = ReminderEngine(store, this, this, this, this)

        override fun now(): Instant = clock.atZone(zoneId).toInstant()
        override fun zone() = zoneId
        override fun text(moment: Instant) = moment.atZone(zoneId).toLocalTime().toString()
        override fun wakeAt(moment: Instant?) { alarm = moment }
        override fun cancel(todoId: String) { cancelled += todoId }
        override fun watch(places: List<Place>) = Unit
        override fun remind(todo: Todo) = notificationsOn.also { if (it) reminders += todo.title to clock }
        override fun startCheck(): String? {
            checkRunning = true
            return null
        }

        suspend fun act(action: suspend ReminderEngine.() -> Unit) {
            engine.action()
            answerLocation()
        }

        private suspend fun answerLocation() {
            while (checkRunning) {
                checkRunning = false
                locationChecks++
                val fix = distanceFromHome?.let { Fix(HOME.latitude + it / 111_195, HOME.longitude, 10f) }
                engine.onLocation(fix)
            }
        }

        /** Moves the clock forward, letting every alarm on the way go off at its time. */
        suspend fun goTo(time: LocalTime, date: LocalDate = clock.toLocalDate()) {
            val target = date.atTime(time)
            var alarms = 0
            while (true) {
                val next = alarm?.atZone(zoneId)?.toLocalDateTime()
                if (next == null || next > target) break
                check(++alarms < 500) { "Alarms are repeating without end" }
                clock = maxOf(clock, next)
                alarm = null
                act { sync(Trigger.ALARM, next.atZone(zoneId).toInstant()) }
            }
            clock = target
        }

        /** Android forgets alarms, and Habi's memory is empty again. */
        suspend fun restart(offUntil: LocalTime, date: LocalDate = clock.toLocalDate()) {
            alarm = null
            clock = date.atTime(offUntil)
            engine = ReminderEngine(store, this, this, this, this)
            act { sync(Trigger.RESTART) }
        }

        suspend fun arriveAt(time: LocalTime) {
            goTo(time)
            distanceFromHome = 20.0
        }
    }

    private suspend fun addBrushTeeth(cutoff: LocalTime? = null) {
        phone.act { savePlace(HOME) }
        phone.act { saveTodo(EAT) }
        phone.act { saveTodo(BRUSH.copy(customCutoff = cutoff)) }
    }

    private suspend fun reminderTimes(title: String = BRUSH.title) =
        phone.reminders.filter { it.first == title }.map { it.second.toLocalTime() }

    private suspend fun brushState() = phone.store.day(phone.clock.toLocalDate()).getValue(BRUSH.id).state

    private suspend fun reportText() = phone.store.report().joinToString("\n") { it.message }

    // The "Brush Teeth: Lunch" table in the specification.

    @Test
    fun `at home with lunch ticked off early, reminds on time`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = 20.0
        phone.goTo(LocalTime.of(12, 40))
        phone.act { setDone(EAT.id, true) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(listOf(LocalTime.of(13, 0)), reminderTimes())
    }

    @Test
    fun `gets home late, reminds soon after arriving`() = runBlocking {
        addBrushTeeth()
        phone.goTo(LocalTime.of(12, 40))
        phone.act { setDone(EAT.id, true) }
        // Driving home: 5 km away at 1:00, 2 km away at 1:04, home at 1:10.
        phone.goTo(LocalTime.of(13, 3))
        phone.distanceFromHome = 2_000.0
        phone.arriveAt(LocalTime.of(13, 10))
        phone.goTo(LocalTime.of(23, 59))
        val delay = Duration.between(LocalTime.of(13, 10), reminderTimes().single())
        assertTrue("Reminded $delay after arriving", delay <= Duration.ofMinutes(3))
    }

    @Test
    fun `gets home and Android notices, reminds at once`() = runBlocking {
        addBrushTeeth()
        phone.act { setDone(EAT.id, true) }
        phone.arriveAt(LocalTime.of(13, 10))
        phone.act { sync(Trigger.ARRIVAL) }
        assertEquals(listOf(LocalTime.of(13, 10)), reminderTimes())
    }

    @Test
    fun `at home with lunch ticked off late, reminds at that moment`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = 20.0
        phone.goTo(LocalTime.of(13, 30))
        assertEquals(ReminderState.WAITING, brushState())
        phone.act { setDone(EAT.id, true) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(listOf(LocalTime.of(13, 30)), reminderTimes())
    }

    @Test
    fun `gets home late at night, doesn't remind and says why`() = runBlocking {
        addBrushTeeth()
        phone.act { setDone(EAT.id, true) }
        phone.arriveAt(LocalTime.of(22, 30))
        phone.act { sync(Trigger.ARRIVAL) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(emptyList<LocalTime>(), reminderTimes())
        assertEquals(ReminderState.EXPIRED, brushState())
        assertTrue(reportText(), "Didn't remind you, because you weren't at home by 17:00." in reportText())
    }

    // Waiting

    @Test
    fun `location stays off until everything else is met`() = runBlocking {
        addBrushTeeth()
        phone.goTo(LocalTime.of(14, 0))
        assertEquals(0, phone.locationChecks)
        phone.act { setDone(EAT.id, true) }
        assertEquals(1, phone.locationChecks)
        phone.goTo(LocalTime.of(23, 59))
        assertTrue("${phone.locationChecks} checks", phone.locationChecks in 10..25)
    }

    @Test
    fun `an unknown position never counts as home`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = null
        phone.act { setDone(EAT.id, true) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(emptyList<LocalTime>(), reminderTimes())
        assertTrue(reportText(), "couldn't confirm you were at home by 17:00" in reportText())
    }

    @Test
    fun `a custom cutoff is respected`() = runBlocking {
        addBrushTeeth(cutoff = LocalTime.of(23, 0))
        phone.act { setDone(EAT.id, true) }
        phone.arriveAt(LocalTime.of(22, 30))
        phone.act { sync(Trigger.ARRIVAL) }
        assertEquals(listOf(LocalTime.of(22, 30)), reminderTimes())
    }

    @Test
    fun `unticking a condition makes the reminder wait again`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = 20.0
        phone.act { setDone(EAT.id, true) }
        phone.goTo(LocalTime.of(12, 50))
        phone.act { setDone(EAT.id, false) }
        phone.goTo(LocalTime.of(13, 20))
        assertEquals(emptyList<LocalTime>(), reminderTimes())
    }

    @Test
    fun `ticking off the to-do stops its reminder and clears its notification`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(8, 30))
        phone.act { setDone(PLAIN.id, true) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(emptyList<LocalTime>(), reminderTimes(PLAIN.title))
        assertTrue(PLAIN.id in phone.cancelled)
        assertTrue(reportText(), "already ticked off" in reportText())
    }

    // Interruptions

    @Test
    fun `reminds once a day however often it runs`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(9, 0))
        for (trigger in Trigger.entries) phone.act { sync(trigger) }
        phone.restart(LocalTime.of(9, 5))
        assertEquals(1, phone.reminders.size)
        phone.goTo(LocalTime.of(9, 0), LocalDate.of(2027, 3, 13))
        assertEquals((10..13).map { LocalDate.of(2027, 3, it).atTime(9, 0) }, phone.reminders.map { it.second })
    }

    @Test
    fun `survives a restart before, during and after the window`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.restart(LocalTime.of(8, 30))
        phone.goTo(LocalTime.of(9, 0))
        assertEquals(1, phone.reminders.size)

        // Off at the due time, back on before the cutoff: late is better than never.
        phone.restart(LocalTime.of(10, 0), LocalDate.of(2027, 3, 11))
        assertEquals(LocalDate.of(2027, 3, 11).atTime(10, 0), phone.reminders.last().second)

        phone.restart(LocalTime.of(20, 0), LocalDate.of(2027, 3, 12))
        assertEquals(2, phone.reminders.size)
        assertTrue(reportText(), "couldn't run before the cutoff" in reportText())
    }

    @Test
    fun `keeps waiting through a restart`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = 20.0
        phone.goTo(LocalTime.of(13, 5))
        phone.restart(LocalTime.of(13, 10))
        phone.act { setDone(EAT.id, true) }
        assertEquals(listOf(LocalTime.of(13, 10)), reminderTimes())
    }

    @Test
    fun `days when the phone was off stay in the history`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.restart(LocalTime.of(8, 0), LocalDate.of(2027, 3, 14))
        val states = (10..14).map { phone.store.day(LocalDate.of(2027, 3, it)).getValue(PLAIN.id).state }
        assertEquals(List(4) { ReminderState.EXPIRED } + ReminderState.PENDING, states)
    }

    @Test
    fun `reminders keep their clock time in a new time zone`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.zoneId = ZoneId.of("America/New_York")
        phone.clock = LocalDate.of(2027, 3, 10).atTime(3, 0)
        phone.act { sync(Trigger.CLOCK_CHANGE) }
        phone.goTo(LocalTime.of(12, 0))
        assertEquals(listOf(LocalTime.of(9, 0)), reminderTimes(PLAIN.title))
    }

    @Test
    fun `a clock set wrongly and then corrected loses nothing`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.clock = LocalDate.of(2027, 3, 12).atTime(20, 0)
        phone.act { sync(Trigger.CLOCK_CHANGE) }
        phone.clock = LocalDate.of(2027, 3, 10).atTime(8, 30)
        phone.act { sync(Trigger.CLOCK_CHANGE) }
        phone.goTo(LocalTime.of(12, 0), LocalDate.of(2027, 3, 11))
        assertEquals((10..11).map { LocalDate.of(2027, 3, it).atTime(9, 0) }, phone.reminders.map { it.second })
    }

    @Test
    fun `reminds once notifications are turned on`() = runBlocking {
        phone.notificationsOn = false
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(9, 30))
        phone.act { sync(Trigger.APP_OPENED) }
        assertEquals(1, phone.store.report().count { it.kind == ReportKind.PROBLEM })
        phone.notificationsOn = true
        phone.act { sync(Trigger.APP_OPENED) }
        assertEquals(listOf(LocalTime.of(9, 30)), reminderTimes(PLAIN.title))
    }

    // Editing

    @Test
    fun `a to-do saved after its time starts tomorrow`() = runBlocking {
        phone.goTo(LocalTime.of(10, 0))
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(9, 0), LocalDate.of(2027, 3, 11))
        assertEquals(listOf(LocalDate.of(2027, 3, 11).atTime(9, 0)), phone.reminders.map { it.second })
    }

    @Test
    fun `moving a reminder later the same day reminds again`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(9, 30))
        phone.act { saveTodo(PLAIN.copy(due = LocalTime.of(11, 0))) }
        phone.goTo(LocalTime.of(23, 59))
        assertEquals(listOf(LocalTime.of(9, 0), LocalTime.of(11, 0)), reminderTimes(PLAIN.title))
    }

    @Test
    fun `renaming a waiting to-do keeps it waiting`() = runBlocking {
        addBrushTeeth()
        phone.distanceFromHome = 20.0
        phone.goTo(LocalTime.of(13, 5))
        phone.act { saveTodo(BRUSH.copy(title = "Brush")) }
        phone.act { setDone(EAT.id, true) }
        assertEquals(listOf(LocalTime.of(13, 5)), reminderTimes("Brush"))
    }

    @Test
    fun `removing a required to-do frees the ones waiting for it, and keeps history`() = runBlocking {
        addBrushTeeth()
        phone.act { removeTodo(EAT.id) }
        assertEquals(listOf(BRUSH.id), phone.store.todos().map { it.id })
        assertEquals(listOf(Condition.AtPlace(HOME.id)), phone.store.todos().single().conditions)
        assertTrue(EAT.id in phone.store.day(phone.clock.toLocalDate()))
    }

    @Test
    fun `refuses two to-dos that wait for each other`() = runBlocking {
        addBrushTeeth()
        try {
            phone.act { saveTodo(EAT.copy(conditions = listOf(Condition.TodoDone(BRUSH.id)))) }
            fail("The loop was saved")
        } catch (_: IllegalArgumentException) {
            assertEquals(emptyList<Condition>(), phone.store.todos().first { it.id == EAT.id }.conditions)
        }
    }

    // Report

    @Test
    fun `the report clears on Monday and the history doesn't`() = runBlocking {
        phone.act { saveTodo(PLAIN) }
        phone.goTo(LocalTime.of(23, 0), LocalDate.of(2027, 3, 14))
        assertEquals(5, phone.store.report().count { it.kind == ReportKind.REMINDED })
        phone.goTo(LocalTime.of(9, 0), LocalDate.of(2027, 3, 15))
        assertEquals(1, phone.store.report().size)
        assertEquals(ReminderState.REMINDED, phone.store.day(LocalDate.of(2027, 3, 10)).getValue(PLAIN.id).state)
    }

    private companion object {
        val HOME = Place(Place.HOME_ID, "Home", 10.0, 20.0, 150)
        val EAT = Todo("eat", "Eat Lunch")
        val BRUSH = Todo(
            "brush",
            "Brush Teeth",
            due = LocalTime.of(13, 0),
            conditions = listOf(Condition.TodoDone("eat"), Condition.AtPlace(HOME.id)),
        )
        val PLAIN = Todo("plain", "Water the plants", due = LocalTime.of(9, 0))
    }
}
