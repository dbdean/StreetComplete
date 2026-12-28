package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.Statement.Effect

/** Either a [schedule] or at least one of the [issues] */
class ResolvedStatements(
    val schedule: Schedule?,
    val issues: List<SignIssue>,
    val isMerged: Boolean
)

/** Work out what applies on which day if everything that is written on the sign is true.
 *
 *  Never guesses: if two statements contradict each other or can be understood in different ways,
 *  there is no schedule.
 *
 *  The rule numbers mentioned below (S-…) refer to the specification shared with the
 *  OsmOpeningHours browser tool. */
fun List<Statement>.resolve(): ResolvedStatements {
    val resolver = StatementsResolver(this)
    val schedule = resolver.resolve()
    return ResolvedStatements(
        schedule = schedule.takeIf { resolver.issues.isEmpty() },
        issues = resolver.issues.toList(),
        isMerged = resolver.isMerged
    )
}

private class StatementsResolver(private val statements: List<Statement>) {
    val issues = LinkedHashSet<SignIssue>()
    var isMerged = false

    /** breaks that were found to be consistent with the opening hours of at least one day */
    private val usedBreaks = HashSet<Statement>()

    fun resolve(): Schedule {
        val months = Month.entries.associateWith { month ->
            val days = LinkedHashMap<SignDay, List<OpenSpan>>()
            for (day in SignDay.entries) {
                val plan = resolve(month, day)
                if (plan != null) days[day] = plan
            }
            days as Map<SignDay, List<OpenSpan>>
        }.filterValues { it.isNotEmpty() }

        for (statement in statements) {
            if (statement.effect == Effect.Break && statement !in usedBreaks) {
                addIssue(Code.RulesConflict, listOf(statement))
            }
        }
        // S-307
        if (issues.isEmpty() && months.values.none { days -> days.values.any { it.isNotEmpty() } }) {
            addIssue(Code.OnlyClosed, statements)
        }
        val schedule = Schedule(months)
        if (schedule.isHolidayNightAmbiguous()) {
            addIssue(Code.HolidayNightAmbiguous, statements.filter { SignDay.PublicHoliday in it.days })
        }
        return schedule
    }

    /** null if not mentioned */
    private fun resolve(month: Month, day: SignDay): List<OpenSpan>? {
        val always = statements.filter { it.months == null }
        val seasonal = statements.filter { it.months != null && month in it.months }

        val seasonalForDay = seasonal.filter { statement ->
            day in statement.days ||
            // closed for the whole period also applies to holidays if there are special hours for these
            day == SignDay.PublicHoliday && statement.isClosedAllWeek && always.any { day in it.days }
        }
        // S-412: a season replaces only what it mentions
        val base = seasonalForDay.filter { it.effect != Effect.Add && it.effect != Effect.ReplaceEnd && it.effect != Effect.Break }
        val relevant =
            if (base.isNotEmpty()) seasonalForDay
            else seasonalForDay + always.filter { day in it.days }

        if (base.map { it.months }.distinct().size > 1) {
            val plans = base.groupBy { it.months }.map { (_, statements) -> resolve(statements)?.normalized() }
            if (plans.distinct().size > 1) addIssue(Code.RulesConflict, base)
        }

        val plan = resolve(relevant) ?: return null
        val breaks = (always + seasonal).filter { it.effect == Effect.Break && (it.days.isEmpty() || day in it.days) }
        return if (plan.isEmpty()) plan else breaks.fold(plan) { result, statement -> result.minus(statement) }
    }

    private fun resolve(statements: List<Statement>): List<OpenSpan>? {
        val closed = statements.filter { it.effect == Effect.Closed }
        val open = statements.filter { it.effect == Effect.Open }
        val replace = statements.filter { it.effect == Effect.Replace }
        val replaceEnd = statements.filter { it.effect == Effect.ReplaceEnd }
        val add = statements.filter { it.effect == Effect.Add }

        if (closed.isNotEmpty()) {
            // S-418: only closed on some of the days is an exception, on all of the days a contradiction
            val isException = open.all { o -> closed.all { o.days.containsAll(it.days) && o.days.size > it.days.size } }
            if (!isException || replace.isNotEmpty() || replaceEnd.isNotEmpty() || add.isNotEmpty()) {
                addIssue(Code.RulesConflict, statements)
            }
            return emptyList()
        }

        var plan: List<OpenSpan>? = null
        if (replace.isNotEmpty()) {
            // S-405, S-417
            val isException = open.all { o -> replace.all { o.days.containsAll(it.days) && o.days.size > it.days.size } }
            if (!isException || replace.map { it.spans.normalized() }.distinct().size > 1) {
                addIssue(Code.RulesConflict, statements)
            }
            plan = replace.first().spans.normalized()
        } else {
            for (statement in open) {
                plan = if (plan == null) add(emptyList(), statement) else combine(plan, statement)
            }
        }
        for (statement in replaceEnd) {
            plan = shorten(plan, statement)
        }
        for (statement in add) {
            plan = add(plan.orEmpty(), statement)
        }
        return plan
    }

    /** S-406: The same times count only once, separate times add up, anything else is a contradiction */
    private fun combine(plan: List<OpenSpan>, statement: Statement): List<OpenSpan> {
        val newSpans = statement.spans.filter { it !in plan }
        if (newSpans.isEmpty()) {
            // the same day mentioned twice but one of the two times is missing on the second mention
            if (!statement.spans.containsAll(plan)) addIssue(Code.RulesConflict, listOf(statement))
            return plan
        }
        if (newSpans.size < statement.spans.size) addIssue(Code.RulesConflict, listOf(statement))
        // different columns are independent of each other, so it is not known if these times add up
        if (statements.any { it.column != statement.column && it.days.any { day -> day in statement.days } && it.effect == Effect.Open }) {
            addIssue(Code.RulesConflict, listOf(statement))
        }
        isMerged = true
        return add(plan, statement)
    }

    private fun add(plan: List<OpenSpan>, statement: Statement): List<OpenSpan> {
        var result = plan
        for (span in statement.spans) {
            if (result.any { it overlaps span }) addIssue(Code.RulesConflict, listOf(statement))
            result = result + span
        }
        return result.normalized()
    }

    private fun shorten(plan: List<OpenSpan>?, statement: Statement): List<OpenSpan>? {
        val end = statement.spans.single().lastMinute
        // must be within one of the times, otherwise it is not known how it is meant
        val index = plan?.indexOfFirst { it.start < end && end <= it.lastMinute } ?: -1
        if (plan == null || index == -1) {
            addIssue(if (plan == null) Code.TimeIncomplete else Code.RulesConflict, listOf(statement))
            return plan
        }
        return plan.take(index) + plan[index].copy(end = end)
    }

    /** S-407: breaks are subtracted */
    private fun List<OpenSpan>.minus(statement: Statement): List<OpenSpan> =
        statement.spans.fold(this) { plan, pause ->
            val pauseEnd = pause.lastMinute
            plan.flatMap { span ->
                when {
                    pauseEnd < span.start || pause.start > span.lastMinute -> {
                        listOf(span)
                    }
                    pauseEnd == span.start || pause.start == span.lastMinute -> {
                        usedBreaks.add(statement)
                        listOf(span)
                    }
                    pause.start > span.start && pauseEnd < span.lastMinute -> {
                        usedBreaks.add(statement)
                        listOf(OpenSpan(span.start, pause.start), OpenSpan(pauseEnd, span.end))
                    }
                    else -> {
                        addIssue(Code.RulesConflict, listOf(statement))
                        listOf(span)
                    }
                }
            }
        }

    private fun addIssue(code: Code, statements: List<Statement>) {
        issues.add(SignIssue(code, statements.flatMapTo(LinkedHashSet()) { it.rows }))
    }
}

private val Statement.isClosedAllWeek: Boolean get() =
    effect == Effect.Closed && days.containsAll(SignDay.weekdays)

private infix fun OpenSpan.overlaps(other: OpenSpan): Boolean =
    start < other.lastMinute && other.start < lastMinute

private fun List<OpenSpan>.normalized(): List<OpenSpan> {
    val result = mutableListOf<OpenSpan>()
    for (span in sortedBy { it.start }) {
        val last = result.lastOrNull()
        if (last != null && last.end == span.start) {
            result[result.lastIndex] = last.copy(end = span.end)
        } else {
            result.add(span)
        }
    }
    return result
}

/** S-605: If hours are given for holidays and there are hours past midnight, it is not clear whether
 *  the night before a holiday ends at midnight or is still open until the early morning. */
private fun Schedule.isHolidayNightAmbiguous(): Boolean {
    if (months.values.none { SignDay.PublicHoliday in it }) return false
    if (months.values.none { days -> days.values.flatten().any { it.endsNextDay } }) return false
    // it doesn't matter if it is the same every day anyway
    return months.values.flatMap { days -> SignDay.entries.map { days[it] } }.distinct().size > 1 ||
        months.size < Month.entries.size
}
