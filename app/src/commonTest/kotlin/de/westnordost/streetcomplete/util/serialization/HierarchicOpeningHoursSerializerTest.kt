package de.westnordost.streetcomplete.util.serialization

import de.westnordost.osm_opening_hours.model.ClockTime
import de.westnordost.osm_opening_hours.model.ExtendedClockTime
import de.westnordost.osm_opening_hours.model.Holiday
import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.osm_opening_hours.model.MonthRange
import de.westnordost.osm_opening_hours.model.SingleMonth
import de.westnordost.osm_opening_hours.model.StartingAtTime
import de.westnordost.osm_opening_hours.model.TimeSpan
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.osm_opening_hours.model.WeekdayRange
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.Months
import de.westnordost.streetcomplete.osm.opening_hours.Off
import de.westnordost.streetcomplete.osm.opening_hours.Times
import de.westnordost.streetcomplete.osm.opening_hours.Weekdays
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class HierarchicOpeningHoursSerializerTest {
    private val morning = Times(listOf(TimeSpan(ClockTime(8), ExtendedClockTime(12))))

    @Test fun `empty hours`() {
        verify(HierarchicOpeningHours())
    }

    @Test fun `keeps order of rows`() {
        verify(hours(
            Weekdays(listOf(Weekday.Monday), listOf(Holiday.PublicHoliday), Off),
            Weekdays(listOf(WeekdayRange(Weekday.Tuesday, Weekday.Friday), Weekday.Sunday), emptyList(), morning),
            Weekdays(emptyList(), listOf(Holiday.PublicHoliday), Times(listOf(StartingAtTime(ClockTime(18))))),
            Weekdays(emptyList(), emptyList(), Times(listOf(ClockTime(9), ClockTime(15, 30)))),
        ))
    }

    @Test fun `keeps rows that collide or are the same`() {
        verify(hours(
            Weekdays(listOf(Weekday.Monday), emptyList(), morning),
            Weekdays(listOf(Weekday.Monday), emptyList(), morning),
        ))
    }

    @Test fun `keeps incomplete rows`() {
        verify(hours(
            Weekdays(listOf(Weekday.Monday), emptyList(), morning),
            Weekdays(listOf(Weekday.Tuesday), emptyList(), Times(emptyList())),
        ))
        verify(HierarchicOpeningHours(listOf(
            Months(listOf(MonthRange(Month.April, Month.September), SingleMonth(Month.December)), emptyList()),
            Months(listOf(SingleMonth(Month.October)), listOf(Weekdays(listOf(Weekday.Monday), emptyList(), Off))),
        )))
    }

    private fun hours(vararg rows: Weekdays) =
        HierarchicOpeningHours(listOf(Months(emptyList(), rows.toList())))

    private fun verify(hours: HierarchicOpeningHours) {
        val serializer = HierarchicOpeningHours.serializer()
        assertEquals(hours, Json.decodeFromString(serializer, Json.encodeToString(serializer, hours)))
    }
}
