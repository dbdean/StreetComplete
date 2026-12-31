package de.westnordost.streetcomplete.osm.opening_hours

import de.westnordost.osm_opening_hours.model.ClockTime
import de.westnordost.osm_opening_hours.model.ExtendedClockTime
import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.osm_opening_hours.model.OpeningHours
import de.westnordost.osm_opening_hours.model.Range
import de.westnordost.osm_opening_hours.model.Rule
import de.westnordost.osm_opening_hours.model.RuleOperator
import de.westnordost.osm_opening_hours.model.RuleType
import de.westnordost.osm_opening_hours.model.TimeSpan
import de.westnordost.osm_opening_hours.model.TimeSpansSelector
import de.westnordost.osm_opening_hours.model.TimesSelector
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.osm_opening_hours.model.WeekdayRange
import de.westnordost.osm_opening_hours.parser.toOpeningHoursOrNull

/** Convert to OSM opening hours, so that they mean what the hierarchical model displays:
 *
 *  - On a day that is off, it is closed, regardless of any other times given for that weekday.
 *  - Times that extend past midnight belong to the day on which they start. The next day being
 *    off or having other times doesn't cut them short.
 *  - If anything is specified for public holidays, only that applies on public holidays: from
 *    midnight to midnight, regardless of what is specified for the weekday the holiday falls on.
 *    Except if there are additional times for certain weekdays plus holidays, e.g. "Mo-Fr
 *    08:00-12:00, We,PH 14:00-16:00": Then, all times on holidays are in addition to the weekday's.
 *
 *  In OSM, on the other hand, a later rule replaces all earlier ones for each (calendar) day on
 *  which it applies, so the order of the rules and how they are connected matters. */
fun HierarchicOpeningHours.toOpeningHours(): OpeningHours = toOpeningHours(previousTaggedValue = null)

/** @param previousTaggedValue when editing an element, the opening hours already on OSM. Rule
 *  operators are preserved when the selector structure is unchanged and only times were edited. */
fun HierarchicOpeningHours.toOpeningHours(previousTaggedValue: String?): OpeningHours {
    val rules = toRules().groupedByIndependentMonths().arranged()
    val hours = OpeningHours(rules)
    if (previousTaggedValue == null) return hours
    return hours.preserveOperatorsFromPreviousTag(this, previousTaggedValue)
}

/** One rule for each of the displayed rows, in the same order */
internal fun HierarchicOpeningHours.toRules(): List<Rule> =
    monthsList.flatMap { months ->
        months.weekdaysList.map { weekdays ->
            Rule(
                selector = Range(
                    months = months.selectors.takeIf { it.isNotEmpty() },
                    weekdays = weekdays.weekdaysSelectors.takeIf { it.isNotEmpty() },
                    holidays = weekdays.holidaysSelectors.takeIf { it.isNotEmpty() },
                    times = (weekdays.times as? Times)?.selectors
                ),
                ruleType = if (weekdays.times is Off) RuleType.Off else null
            )
        }
    }

/** Rules grouped by consecutive same months, unless the months of any two groups overlap: The rules
 *  of those cannot be looked at independently, so then there is just one group. */
private fun List<Rule>.groupedByIndependentMonths(): List<List<Rule>> {
    val groups = mutableListOf<MutableList<Rule>>()
    for (rule in this) {
        val group = groups.lastOrNull()
        if (group != null && group.first().range.months == rule.range.months) {
            group.add(rule)
        } else {
            groups.add(mutableListOf(rule))
        }
    }
    val hasOverlap = groups.indices.any { i ->
        (i + 1 until groups.size).any { j -> groups[i].first().months overlaps groups[j].first().months }
    }
    return if (hasOverlap) listOf(this) else groups
}

private fun List<List<Rule>>.arranged(): List<Rule> {
    // days off at the very front, only necessary if the month before ends with a night into a day off
    val veryFront = mutableListOf<Rule>()
    val groups = mapIndexed { i, group ->
        val (offRules, openRules) = group.partition { it.isOff }
        val (weekdaysOffRules, holidaysOffRules) = offRules.splitOffHolidays()

        val isOffCutByPreviousGroup = subList(0, i).flatten().any { rule ->
            !rule.isOff && weekdaysOffRules.any { rule.extendsInto(it) }
        }
        val mustOffPrecede = isOffCutByPreviousGroup || openRules.any { rule ->
            weekdaysOffRules.any { offRule ->
                rule.extendsInto(offRule) ||
                rule.months overlaps offRule.months &&
                    (rule.hasHolidays || rule.endsNextDay() && rule.weekdays overlaps offRule.weekdays)
            }
        }

        if (mustOffPrecede) {
            /* These days must not be off after e.g. "PH 10:00-12:00" or "Fr 20:00-02:00", because
               that would close them on holidays or cut the night before short. So, they have to
               come first and consequently must not be mentioned again later */
            if (isOffCutByPreviousGroup) veryFront.addAll(weekdaysOffRules)
            Group(
                front = if (isOffCutByPreviousGroup) emptyList() else weekdaysOffRules,
                open = openRules.flatMap { it.minusWeekdaysOf(weekdaysOffRules) },
                back = holidaysOffRules
            )
        } else {
            // at the back, so that the other rules don't overwrite these
            Group(front = emptyList(), open = openRules, back = offRules)
        }
    }

    val anyWeekdaysCollide = groups.flatMap { it.open }.anyWeekdaysCollide()

    val rules = veryFront + groups.flatMap { it.front + it.open.connected(anyWeekdaysCollide) + it.back }
    val firstOpenIndex = rules.indexOfFirst { !it.isOff }
    return rules.mapIndexed { i, rule ->
        // there is nothing yet that it could be in addition to
        if (i == firstOpenIndex) rule.copy(ruleOperator = RuleOperator.Normal) else rule
    }
}

private class Group(val front: List<Rule>, val open: List<Rule>, val back: List<Rule>)

/** Sort rules with holidays to the back and connect the rules so that none overwrites another
 *  unintentionally.
 *
 *  If any weekdays collide, e.g. "Mo-Fr 10:00-12:00; We 14:00-16:00", this means using additive
 *  rules, e.g. "Mo-Fr 10:00-12:00, We 14:00-16:00" */
private fun List<Rule>.connected(anyWeekdaysCollide: Boolean): List<Rule> {
    val weekdaysRules = mutableListOf<Rule>()
    val holidaysRules = mutableListOf<Rule>()
    for (rule in this) {
        when {
            !rule.hasHolidays -> {
                weekdaysRules.add(rule)
            }
            // additional times for certain weekdays plus holidays, e.g. "Mo-Sa 07:00-20:00, Sa,PH 22:00-23:00"
            any { rule.isInAdditionTo(it) } -> {
                weekdaysRules.add(rule)
            }
            // must be split, e.g. "Mo-Sa 20:00-02:00; Su,PH 10:00-12:00", because times on holidays
            // should not be in addition to the times on that weekday
            rule.hasWeekdays && anyWeekdaysCollide -> {
                weekdaysRules.add(rule.copy(selector = rule.range.copy(holidays = null)))
                holidaysRules.add(rule.copy(selector = rule.range.copy(weekdays = null)))
            }
            else -> {
                holidaysRules.add(rule)
            }
        }
    }
    return weekdaysRules.mapIndexed { i, rule ->
            rule.copy(
                ruleOperator = if (anyWeekdaysCollide) RuleOperator.Additional else RuleOperator.Normal,
                // "Fr 09:00-12:00, 14:00-18:00" would be understood as further times on Friday and
                // "09:00-18:00; PH 10:00-12:00" as colliding
                selector =
                    if (anyWeekdaysCollide && i > 0 || holidaysRules.isNotEmpty()) rule.range.withExplicitWeekdays()
                    else rule.selector
            )
        } +
        holidaysRules.mapIndexed { i, rule ->
            // must not replace e.g. "Mo-Fr 08:00-12:00, We,PH 14:00-16:00"
            val additionalRules = weekdaysRules.filter { it.hasHolidays }
            val isAdditional = (additionalRules + holidaysRules.subList(0, i)).any { it.months overlaps rule.months }
            if (isAdditional) rule.copy(ruleOperator = RuleOperator.Additional) else rule
        }
}

private fun Rule.isInAdditionTo(other: Rule): Boolean =
    hasWeekdays &&
    months overlaps other.months &&
    weekdays.size < other.weekdays.size &&
    other.weekdays.containsAll(weekdays)

/** Whether a rule for certain weekdays would overwrite any rule before it: Because it mentions the
 *  same weekday or because the times of the other extend into it. */
private fun List<Rule>.anyWeekdaysCollide(): Boolean {
    val rules = filter { it.hasWeekdays || !it.hasHolidays }
    return rules.indices.any { i ->
        (i + 1 until rules.size).any { j ->
            val rule1 = rules[i]
            val rule2 = rules[j]
            if (rule1.months overlaps rule2.months) {
                // 00:00 of the next day counts too because it is considered colliding when parsing
                rule1.weekdays overlaps rule2.weekdays ||
                rule1.endsNextDay(orAtMidnight = true) && rule1.nextWeekdays overlaps rule2.weekdays ||
                rule2.endsNextDay(orAtMidnight = true) && rule2.nextWeekdays overlaps rule1.weekdays
            } else {
                // last night of the month
                rule1.endsNextDay() && rule1.nextWeekdays overlaps rule2.weekdays && rule1.nextMonths overlaps rule2.months
            }
        }
    }
}

/** Whether any times of this rule (may) extend past midnight into a day for which [other] applies */
private fun Rule.extendsInto(other: Rule): Boolean =
    (endsNextDay() || hasOpenEnd) &&
    // a holiday may be on any weekday
    (hasHolidays || nextWeekdays overlaps other.weekdays) &&
    (months + nextMonths) overlaps other.months

private fun Rule.minusWeekdaysOf(offRules: List<Rule>): List<Rule> {
    if (hasHolidays && !hasWeekdays) return listOf(this)

    var remaining = listOf(this)
    for (offRule in offRules) {
        remaining = remaining.flatMap { it.minusWeekdaysOf(offRule) }
    }
    return remaining
}

private fun Rule.minusWeekdaysOf(offRule: Rule): List<Rule> {
    val sameMonths = months intersect offRule.months
    if (sameMonths.isEmpty() || !(weekdays overlaps offRule.weekdays)) return listOf(this)

    val otherMonths = months - offRule.months
    val otherWeekdays = weekdays - offRule.weekdays
    val result = mutableListOf<Rule>()
    if (otherMonths.isNotEmpty()) {
        result.add(copy(selector = range.copy(months = otherMonths.toMonthsSelectors())))
    }
    if (otherWeekdays.isNotEmpty() || hasHolidays) {
        result.add(copy(selector = range.copy(
            months = if (otherMonths.isEmpty()) range.months else sameMonths.toMonthsSelectors(),
            weekdays = otherWeekdays.toWeekdaysSelectors().takeIf { it.isNotEmpty() }
        )))
    }
    return result
}

/** e.g. "Mo,PH off" to "Mo off" and "PH off" */
private fun List<Rule>.splitOffHolidays(): Pair<List<Rule>, List<Rule>> =
    filter { it.hasWeekdays || !it.hasHolidays }.map { it.copy(selector = it.range.copy(holidays = null)) } to
    filter { it.hasHolidays }.map { it.copy(selector = it.range.copy(weekdays = null)) }

private fun Range.withExplicitWeekdays(): Range =
    if (weekdays.isNullOrEmpty() && holidays.isNullOrEmpty()) {
        copy(weekdays = listOf(WeekdayRange(Weekday.Monday, Weekday.Sunday)))
    } else {
        this
    }

private val Rule.range: Range get() = selector as Range
private val Rule.isOff: Boolean get() = ruleType == RuleType.Off
private val Rule.hasHolidays: Boolean get() = !range.holidays.isNullOrEmpty()
private val Rule.hasWeekdays: Boolean get() = !range.weekdays.isNullOrEmpty()

private val Rule.months: Set<Month> get() =
    range.months?.takeIf { it.isNotEmpty() }?.getMonths() ?: Month.entries.toSet()

private val Rule.nextMonths: Set<Month> get() =
    months.mapTo(HashSet()) { Month.entries[(it.ordinal + 1) % Month.entries.size] }

private val Rule.weekdays: Set<Weekday> get() = when {
    hasWeekdays -> range.weekdays.orEmpty().getWeekdays()
    hasHolidays -> emptySet()
    else -> Weekday.entries.toSet()
}

private val Rule.nextWeekdays: Set<Weekday> get() =
    weekdays.mapTo(HashSet()) { Weekday.entries[(it.ordinal + 1) % Weekday.entries.size] }

private fun Rule.endsNextDay(orAtMidnight: Boolean = false): Boolean =
    range.times.orEmpty().any { it.endsNextDay(orAtMidnight) }

private fun TimesSelector.endsNextDay(orAtMidnight: Boolean): Boolean {
    val span = this as? TimeSpan ?: return false
    val start = (span.start as? ClockTime)?.let { it.hour * 60 + it.minutes } ?: return false
    val end = when (val end = span.end) {
        is ClockTime -> end.hour * 60 + end.minutes
        is ExtendedClockTime -> end.hour * 60 + end.minutes
        else -> return false
    }
    return end > 24 * 60 || end <= start && (end > 0 || orAtMidnight && start > 0)
}

private val Rule.hasOpenEnd: Boolean get() =
    range.times.orEmpty().any { it is TimeSpansSelector && it.openEnd }

private infix fun <T> Set<T>.overlaps(other: Set<T>): Boolean = any { it in other }

private fun OpeningHours.preserveOperatorsFromPreviousTag(
    model: HierarchicOpeningHours,
    previousTaggedValue: String,
): OpeningHours {
    val previousOh = previousTaggedValue.toOpeningHoursOrNull(lenient = true) ?: return this
    val previousModel = previousOh.toHierarchicOpeningHours() ?: return this
    if (!model.canPreserveOperatorsFrom(previousModel)) return this
    val updated = rules.map { rule ->
        val tagged = previousOh.rules.find { it.describesSameRow(rule) } ?: return@map rule
        rule.copy(ruleOperator = tagged.ruleOperator)
    }
    return OpeningHours(updated)
}

private fun HierarchicOpeningHours.canPreserveOperatorsFrom(previous: HierarchicOpeningHours): Boolean =
    hasSameSelectorsAs(previous)

private fun HierarchicOpeningHours.hasSameSelectorsAs(other: HierarchicOpeningHours): Boolean {
    if (monthsList.size != other.monthsList.size) return false
    return monthsList.zip(other.monthsList).all { (m1, m2) ->
        m1.selectors == m2.selectors && m1.weekdaysList.size == m2.weekdaysList.size &&
            m1.weekdaysList.zip(m2.weekdaysList).all { (w1, w2) ->
                w1.weekdaysSelectors == w2.weekdaysSelectors &&
                    w1.holidaysSelectors == w2.holidaysSelectors &&
                    (w1.times is Off) == (w2.times is Off)
            }
    }
}

private fun Rule.describesSameRow(other: Rule): Boolean {
    if (isOff != other.isOff) return false
    if (months != other.months) return false
    if (hasHolidays != other.hasHolidays || hasWeekdays != other.hasWeekdays) return false
    if (hasWeekdays && weekdays != other.weekdays) return false
    if (hasHolidays && range.holidays != other.range.holidays) return false
    return true
}
