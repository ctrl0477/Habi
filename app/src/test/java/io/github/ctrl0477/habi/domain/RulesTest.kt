package io.github.ctrl0477.habi.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val date = LocalDate.of(2027, 3, 10)
    private val todo = Todo("t", "Test", due = LocalTime.of(13, 0))
    private val place = Place("p", "Place", 10.0, 20.0, 150)
    private val now = Instant.parse("2027-03-10T12:00:00Z")

    private fun windowEnd(todo: Todo, on: LocalDate = date) =
        ReminderRules.window(todo, on, zone)!!.end.atZone(zone).toLocalDateTime()

    @Test
    fun `waits four hours by default`() {
        assertEquals(date.atTime(17, 0), windowEnd(todo))
    }

    @Test
    fun `never waits past midnight`() {
        val midnight = date.plusDays(1).atStartOfDay()
        assertEquals(midnight, windowEnd(todo.copy(due = LocalTime.of(20, 0))))
        assertEquals(midnight, windowEnd(todo.copy(due = LocalTime.of(23, 59))))
        assertEquals(date.atTime(23, 59), windowEnd(todo.copy(due = LocalTime.of(19, 59))))
    }

    @Test
    fun `a chosen cutoff replaces the default, unless it is before the reminder`() {
        assertEquals(date.atTime(22, 0), windowEnd(todo.copy(customCutoff = LocalTime.of(22, 0))))
        assertEquals(date.atTime(17, 0), windowEnd(todo.copy(customCutoff = LocalTime.of(9, 0))))
    }

    @Test
    fun `clock times hold when daylight saving starts`() {
        val changeDay = LocalDate.of(2027, 3, 28)
        val window = ReminderRules.window(todo.copy(due = LocalTime.of(1, 0)), changeDay, zone)!!
        assertEquals(changeDay.atTime(5, 0), window.end.atZone(zone).toLocalDateTime())
        assertEquals(Duration.ofHours(3), Duration.between(window.start, window.end))
    }

    @Test
    fun `finds loops of any length`() {
        fun waits(id: String, vararg on: String) = Todo(id, id, conditions = on.map { Condition.TodoDone(it) })
        val todos = listOf(waits("a", "b"), waits("b", "c"), waits("c"), waits("d", "c"))
        assertTrue(ConditionLoops.wouldLoop("a", "a", todos))
        assertTrue(ConditionLoops.wouldLoop("b", "a", todos))
        assertTrue(ConditionLoops.wouldLoop("c", "a", todos))
        assertFalse(ConditionLoops.wouldLoop("a", "d", todos))
    }

    @Test
    fun `judges positions by distance and accuracy`() {
        fun state(metersAway: Double, accuracy: Float) =
            PlaceRules.check(place, Fix(10.0 + metersAway / 111_195, 20.0, accuracy), null, now).state
        assertEquals(PlaceState.INSIDE, state(100.0, 20f))
        assertEquals(PlaceState.OUTSIDE, state(400.0, 20f))
        assertEquals(PlaceState.UNKNOWN, state(400.0, 300f))
        assertEquals(PlaceState.UNKNOWN, state(100.0, 2000f))
        assertEquals(PlaceState.UNKNOWN, PlaceRules.check(place, null, null, now).state)
    }

    @Test
    fun `checks sooner when close and moving`() {
        fun check(metersAway: Double, previous: PlaceCheck? = null) =
            PlaceRules.check(place, Fix(10.0 + metersAway / 111_195, 20.0, 10f), previous, now)
        fun minutes(check: PlaceCheck) = Duration.between(now, check.nextCheckAt).toMinutes()
        assertEquals(3, minutes(check(1_000.0)))
        assertEquals(15, minutes(check(50_000.0)))
        val stopped = check(1_000.0, previous = check(1_050.0))
        assertEquals(5, minutes(stopped))
        assertEquals(10, minutes(check(1_000.0, previous = stopped)))
        assertEquals(3, minutes(check(1_000.0, previous = check(5_000.0))))
    }

    @Test
    fun `backs off when no position is found`() {
        val first = PlaceRules.check(place, null, null, now)
        val fourth = generateSequence(first) { PlaceRules.check(place, null, it, now) }.elementAt(3)
        assertNull(first.distanceMeters)
        assertEquals(now + Duration.ofMinutes(5), first.nextCheckAt)
        assertEquals(now + Duration.ofMinutes(15), fourth.nextCheckAt)
    }
}
