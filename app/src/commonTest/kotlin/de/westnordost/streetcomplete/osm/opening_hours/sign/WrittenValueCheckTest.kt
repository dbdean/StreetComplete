package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignDay.*
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WrittenValueCheckTest {

    @Test fun `detects different values`() {
        val schedule = schedule(Monday to listOf(span(9, 18)), Friday to listOf(span(18, 26)), Sunday to emptyList())

        assertTrue("Mo 09:00-18:00; Fr 18:00-02:00; Su off".meansTheSameAs(schedule))
        // different notations for the same
        assertTrue("Mo 09:00-18:00; Fr 18:00-02:00; Su closed".meansTheSameAs(schedule))
        assertTrue("Fr 18:00-26:00; Mo 09:00-18:00; Su off".meansTheSameAs(schedule))

        // other time, day
        assertFalse("Mo 09:00-17:00; Fr 18:00-02:00; Su off".meansTheSameAs(schedule))
        assertFalse("Tu 09:00-18:00; Fr 18:00-02:00; Su off".meansTheSameAs(schedule))
        // missing day, additional day
        assertFalse("Fr 18:00-02:00; Su off".meansTheSameAs(schedule))
        assertFalse("Mo,Tu 09:00-18:00; Fr 18:00-02:00; Su off".meansTheSameAs(schedule))
        // night ends at midnight
        assertFalse("Mo 09:00-18:00; Fr 18:00-24:00; Su off".meansTheSameAs(schedule))
        // closed day not mentioned
        assertFalse("Mo 09:00-18:00; Fr 18:00-02:00".meansTheSameAs(schedule))
        // holidays are something else
        assertFalse("Mo 09:00-18:00; Fr 18:00-02:00; Su off; PH off".meansTheSameAs(schedule))
        // only part of the year
        assertFalse("Jan-Nov: Mo 09:00-18:00; Jan-Nov: Fr 18:00-02:00; Jan-Nov: Su off".meansTheSameAs(schedule))
        assertFalse("not opening hours".meansTheSameAs(schedule))
    }

    @Test fun `later rule for the same day overwrites the night before`() {
        val schedule = schedule(Friday to listOf(span(18, 26)), Saturday to listOf(span(10, 14)))
        assertTrue("Fr 18:00-02:00, Sa 10:00-14:00".meansTheSameAs(schedule))
        // the night from Friday to Saturday would be cut off at midnight
        assertFalse("Fr 18:00-02:00; Sa 10:00-14:00".meansTheSameAs(schedule))
        assertTrue("Sa 10:00-14:00; Fr 18:00-02:00".meansTheSameAs(schedule))
    }

    @Test fun `later rule for the same day overwrites the former`() {
        val schedule = schedule(Monday to listOf(span(9, 12), span(14, 18)))
        assertTrue("Mo 09:00-12:00,14:00-18:00".meansTheSameAs(schedule))
        assertTrue("Mo 09:00-12:00, Mo 14:00-18:00".meansTheSameAs(schedule))
        assertFalse("Mo 09:00-12:00; Mo 14:00-18:00".meansTheSameAs(schedule))
    }

    @Test fun `every schedule is either written correctly or rejected`() {
        val random = Random(20261201)
        var written = 0
        repeat(5000) {
            val schedule = random.nextSchedule()
            // is asked in this case, see ResolveStatementsTest
            if (schedule.hasHolidays() && schedule.hasNights()) return@repeat
            val hours = schedule.toHierarchicOpeningHours() ?: return@repeat
            val value = hours.toOpeningHours().toString()
            assertTrue(value.meansTheSameAs(schedule), "$value for $schedule")
            written++
        }
        // most of them can be displayed
        assertTrue(written > 3000, "only $written")
    }

    @Test fun `always open`() {
        val allDay = listOf(OpenSpan(0, MINUTES_OF_DAY))
        assertTrue(schedule(*SignDay.weekdays.map { it to allDay }.toTypedArray()).isAlwaysOpen())
        assertFalse(schedule(*SignDay.weekdays.drop(1).map { it to allDay }.toTypedArray()).isAlwaysOpen())
        assertNotNull(schedule(Monday to allDay).toHierarchicOpeningHours())
    }

    private fun Schedule.hasHolidays() = months.values.any { PublicHoliday in it }
    private fun Schedule.hasNights() = months.values.any { days -> days.values.flatten().any { it.endsNextDay } }

    private fun span(start: Int, end: Int) = OpenSpan(start * 60, end * 60)

    private fun schedule(vararg days: Pair<SignDay, List<OpenSpan>>) =
        Schedule(Month.entries.associateWith { days.toMap() })

    private fun Random.nextSchedule(): Schedule {
        val plans = List(1 + nextInt(3)) { nextPlan() }
        fun nextDays() = SignDay.entries
            .filter { nextInt(5) > 0 }
            .associateWith { plans.random(this) }
            .ifEmpty { mapOf(Monday to plans.first()) }
        return when (nextInt(3)) {
            0 -> {
                val start = nextInt(12)
                val length = 1 + nextInt(11)
                val summer = nextDays()
                val winter = nextDays()
                Schedule(Month.entries.associateWith { if ((it.ordinal - start + 12) % 12 < length) summer else winter })
            }
            else -> nextDays().let { days -> Schedule(Month.entries.associateWith { days }) }
        }
    }

    private fun Random.nextPlan(): List<OpenSpan> = when (nextInt(8)) {
        0 -> emptyList()
        1 -> listOf(span(8, 12), span(14, 18))
        2 -> listOf(span(11, 14), span(18, 25))
        3 -> listOf(span(20, 28))
        4 -> listOf(span(10, 24))
        5 -> listOf(OpenSpan(15 * 60, null))
        6 -> listOf(OpenSpan(8 * 60 + 15 * nextInt(8), 17 * 60 + 15 * nextInt(8)))
        else -> listOf(span(9, 18))
    }
}
