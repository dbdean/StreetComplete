package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.ClockTime
import de.westnordost.osm_opening_hours.model.ExtendedClockTime
import de.westnordost.osm_opening_hours.model.Holiday
import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.osm_opening_hours.model.MonthRange
import de.westnordost.osm_opening_hours.model.MonthsOrDateSelector
import de.westnordost.osm_opening_hours.model.OpeningHours
import de.westnordost.osm_opening_hours.model.Range
import de.westnordost.osm_opening_hours.model.Rule
import de.westnordost.osm_opening_hours.model.RuleOperator
import de.westnordost.osm_opening_hours.model.RuleType
import de.westnordost.osm_opening_hours.model.SingleMonth
import de.westnordost.osm_opening_hours.model.StartingAtTime
import de.westnordost.osm_opening_hours.model.TimeSpan
import de.westnordost.osm_opening_hours.model.TimesSelector
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.osm_opening_hours.model.WeekdayRange
import de.westnordost.osm_opening_hours.model.WeekdaysSelector
import de.westnordost.osm_opening_hours.parser.toOpeningHoursOrNull

/** Whether these opening hours as written to OSM mean exactly the same as the given [schedule].
 *
 *  This is the safety net between the interpretation of a sign and the tag: It evaluates the
 *  written value like any data consumer would. So, on purpose, it doesn't share any code with how the
 *  value was created. Compared is every combination of month, weekday and holiday, including what is
 *  left of the night before. */
fun String.meansTheSameAs(schedule: Schedule): Boolean {
    val openingHours = toOpeningHoursOrNull(lenient = false) ?: return false
    if (!openingHours.isEvaluable()) return false
    return allSituations().all { (today, yesterday) ->
        openingHours.openTimesOn(today, yesterday) == schedule.openTimesOn(today, yesterday) &&
        openingHours.mentions(today) == schedule.mentions(today)
    }
}

/** Whether two values as written to OSM mean the same. False if it can't be evaluated. */
fun String.meansTheSameAs(other: String): Boolean {
    if (this == other) return true
    val a = toOpeningHoursOrNull(lenient = false)?.takeIf { it.isEvaluable() } ?: return false
    val b = other.toOpeningHoursOrNull(lenient = false)?.takeIf { it.isEvaluable() } ?: return false
    return allSituations().all { (today, yesterday) ->
        a.openTimesOn(today, yesterday) == b.openTimesOn(today, yesterday)
    }
}

private data class CalendarDay(val month: Month, val weekday: Weekday, val isHoliday: Boolean)

private fun allSituations(): Sequence<Pair<CalendarDay, CalendarDay>> = sequence {
    for (month in Month.entries) for (weekday in Weekday.entries) for (isHoliday in listOf(false, true)) {
        val today = CalendarDay(month, weekday, isHoliday)
        for (isFirstOfMonth in listOf(false, true)) for (wasHoliday in listOf(false, true)) {
            val yesterday = CalendarDay(
                month = if (isFirstOfMonth) Month.entries[(month.ordinal + 11) % 12] else month,
                weekday = Weekday.entries[(weekday.ordinal + 6) % 7],
                isHoliday = wasHoliday
            )
            yield(today to yesterday)
        }
    }
}

/** From [start] to [end] on the same day. The end is null if it is unknown. */
private data class OpenTime(val start: Int, val end: Int?)

private const val DAY = 24 * 60

private fun List<OpenTime>.merged(): List<OpenTime> {
    val result = ArrayList<OpenTime>()
    for (time in distinct().sortedWith(compareBy({ it.start }, { it.end ?: Int.MAX_VALUE }))) {
        val last = result.lastOrNull()
        if (last?.end != null && time.end != null && time.start <= last.end) {
            result[result.lastIndex] = OpenTime(last.start, maxOf(last.end, time.end))
        } else {
            result.add(time)
        }
    }
    return result
}

//region evaluate the schedule

private fun Schedule.planOn(day: CalendarDay): List<OpenSpan> {
    val days = months[day.month].orEmpty()
    val holiday = if (day.isHoliday) days[SignDay.PublicHoliday] else null
    return holiday ?: days[SignDay.entries[day.weekday.ordinal]].orEmpty()
}

private fun Schedule.openTimesOn(today: CalendarDay, yesterday: CalendarDay): List<OpenTime> =
    (
        planOn(today).map { OpenTime(it.start, it.end?.coerceAtMost(DAY)) } +
        planOn(yesterday).filter { it.end != null && it.end > DAY }.map { OpenTime(0, it.end!! - DAY) }
    ).merged()

private fun Schedule.mentions(day: CalendarDay): Boolean {
    val days = months[day.month].orEmpty()
    return SignDay.entries[day.weekday.ordinal] in days || day.isHoliday && SignDay.PublicHoliday in days
}

//endregion

//region evaluate the opening hours

private fun OpeningHours.isEvaluable(): Boolean = rules.all { rule ->
    val range = rule.selector as? Range
    range != null &&
    rule.comment == null &&
    rule.ruleOperator != RuleOperator.Fallback &&
    (rule.ruleType == null || rule.ruleType == RuleType.Open || rule.isClosed && range.times.isNullOrEmpty()) &&
    (rule.isClosed || !range.times.isNullOrEmpty()) &&
    range.text == null && range.years.isNullOrEmpty() && range.weeks.isNullOrEmpty() &&
    !range.isRestrictedByHolidays &&
    range.months.orEmpty().all { it is SingleMonth && it.year == null || it is MonthRange && it.year == null } &&
    range.weekdays.orEmpty().all { it is Weekday || it is WeekdayRange } &&
    range.holidays.orEmpty().all { it == Holiday.PublicHoliday } &&
    range.times.orEmpty().all { it.toStartAndEnd() != null }
}

/** A later rule replaces everything before it for each calendar day on which it applies - this
 *  includes what is left of the night before -, unless it is an additional rule. */
private fun OpeningHours.openTimesOn(today: CalendarDay, yesterday: CalendarDay): List<OpenTime> {
    var times = emptyList<OpenTime>()
    for (rule in rules) {
        val appliesToday = rule.appliesOn(today)
        if (appliesToday && rule.ruleOperator != RuleOperator.Additional) times = emptyList()
        if (rule.isClosed) continue

        val startsAndEnds = (rule.selector as Range).times.orEmpty().map { it.toStartAndEnd()!! }
        if (appliesToday) {
            times = times + startsAndEnds.map { (start, end) -> OpenTime(start, end?.coerceAtMost(DAY)) }
        }
        if (rule.appliesOn(yesterday)) {
            times = times + startsAndEnds
                .filter { (_, end) -> end != null && end > DAY }
                .map { (_, end) -> OpenTime(0, end!! - DAY) }
        }
    }
    return times.merged()
}

private fun OpeningHours.mentions(day: CalendarDay): Boolean =
    rules.any { it.appliesOn(day) }

private val Rule.isClosed: Boolean get() =
    ruleType == RuleType.Off || ruleType == RuleType.Closed

private fun Rule.appliesOn(day: CalendarDay): Boolean {
    val range = selector as Range
    val months = range.months.orEmpty()
    if (months.isNotEmpty() && months.none { day.month in it }) return false

    val weekdays = range.weekdays.orEmpty()
    val holidays = range.holidays.orEmpty()
    return weekdays.isEmpty() && holidays.isEmpty() ||
        weekdays.any { day.weekday in it } ||
        holidays.isNotEmpty() && day.isHoliday
}

private operator fun MonthsOrDateSelector.contains(month: Month): Boolean = when (this) {
    is SingleMonth -> this.month == month
    is MonthRange -> isBetween(month.ordinal, start.ordinal, end.ordinal)
    else -> false
}

private operator fun WeekdaysSelector.contains(weekday: Weekday): Boolean = when (this) {
    is Weekday -> this == weekday
    is WeekdayRange -> isBetween(weekday.ordinal, start.ordinal, end.ordinal)
    else -> false
}

private fun isBetween(value: Int, start: Int, end: Int): Boolean =
    if (start <= end) value in start..end else value >= start || value <= end

private fun TimesSelector.toStartAndEnd(): Pair<Int, Int?>? = when (this) {
    is StartingAtTime -> (start as? ClockTime)?.let { it.hour * 60 + it.minutes to null }
    is TimeSpan -> {
        val start = (start as? ClockTime)?.let { it.hour * 60 + it.minutes }
        val end = when (val end = end) {
            is ClockTime -> end.hour * 60 + end.minutes
            is ExtendedClockTime -> end.hour * 60 + end.minutes
            else -> null
        }
        when {
            start == null || end == null || openEnd -> null
            end <= start -> start to end + DAY
            else -> start to end
        }
    }
    else -> null
}

//endregion
