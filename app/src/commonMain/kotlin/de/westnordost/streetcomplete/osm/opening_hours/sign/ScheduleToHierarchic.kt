package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.ClockTime
import de.westnordost.osm_opening_hours.model.ExtendedClockTime
import de.westnordost.osm_opening_hours.model.Holiday
import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.osm_opening_hours.model.StartingAtTime
import de.westnordost.osm_opening_hours.model.TimeSpan
import de.westnordost.osm_opening_hours.model.TimesSelector
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.Months
import de.westnordost.streetcomplete.osm.opening_hours.Off
import de.westnordost.streetcomplete.osm.opening_hours.Times
import de.westnordost.streetcomplete.osm.opening_hours.Weekdays
import de.westnordost.streetcomplete.osm.opening_hours.toMonthsSelectors
import de.westnordost.streetcomplete.osm.opening_hours.toWeekdaysSelectors

/** Whether open around the clock, every day of the year */
fun Schedule.isAlwaysOpen(): Boolean =
    months.size == Month.entries.size && months.values.all { days ->
        days.keys.containsAll(SignDay.weekdays) &&
        days.values.all { it == listOf(OpenSpan(0, MINUTES_OF_DAY)) }
    }

/** Convert to what is displayed in the editor or null if it is not possible to display it there */
fun Schedule.toHierarchicOpeningHours(): HierarchicOpeningHours? {
    if (months.isEmpty()) return null
    val isValid = months.values.flatMap { it.values }.flatten().all { it.isExpressible() }
    if (!isValid) return null

    val monthsByDays = months.entries.groupBy({ it.value }, { it.key })
    val isAllYearRound = months.size == Month.entries.size && monthsByDays.size == 1

    return HierarchicOpeningHours(
        monthsByDays.map { (days, months) ->
            Months(
                selectors = if (isAllYearRound) emptyList() else months.toSet().toMonthsSelectors(),
                weekdaysList = days.toWeekdaysList()
            )
        }
    )
}

private fun OpenSpan.isExpressible(): Boolean =
    start in 0..<MINUTES_OF_DAY &&
    (end == null || end > start && (end - start < MINUTES_OF_DAY || start == 0 && end == MINUTES_OF_DAY))

private fun Map<SignDay, List<OpenSpan>>.toWeekdaysList(): List<Weekdays> =
    entries.groupBy({ it.value }, { it.key })
        .map { (spans, days) ->
            Weekdays(
                weekdaysSelectors = days
                    .filter { it != SignDay.PublicHoliday }
                    .mapTo(LinkedHashSet()) { Weekday.entries[it.ordinal] }
                    .toWeekdaysSelectors(),
                holidaysSelectors =
                    if (SignDay.PublicHoliday in days) listOf(Holiday.PublicHoliday) else emptyList(),
                times = if (spans.isEmpty()) Off else Times(spans.map { it.toTimesSelector() })
            )
        }

private fun OpenSpan.toTimesSelector(): TimesSelector {
    val startTime = ClockTime(start / 60, start % 60)
    if (end == null) return StartingAtTime(startTime)
    val endInDay = if (end > MINUTES_OF_DAY) end - MINUTES_OF_DAY else end
    return TimeSpan(startTime, ExtendedClockTime(endInDay / 60, endInDay % 60))
}
