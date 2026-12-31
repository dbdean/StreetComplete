package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.Statement.Effect
import kotlinx.datetime.LocalDate

/** What is written on a sign about the opening hours */
class SignReading(
    val statements: List<Statement>,
    val issues: List<SignIssue>,
    val notes: List<SignNote>,
    /** whether there is anything on the sign that has to do with opening hours */
    val isAboutHours: Boolean
)

/** Find out what is written on the sign, row by row.
 *
 *  Everything that looks like a day or a time on the sign must have an explanation, otherwise it is
 *  reported as an issue. Nothing is made up or corrected. Rules that are mentioned as S-… refer to
 *  the specification shared with the OsmOpeningHours browser tool.
 *
 *  @param today to find out whether hours that apply since a certain date are already in effect */
fun List<SignRow>.interpret(vocabulary: Vocabulary, today: LocalDate?): SignReading {
    val tokenizer = Tokenizer(vocabulary)
    val tokens = tokenizer.tokenize(this)
    val phrases = PhraseParser(tokens).parse()
    return SignInterpreter(this, phrases, tokenizer, vocabulary, today).interpret()
}

/** What the times are for */
private sealed interface Area {
    data object Main : Area
    /** may be what the hours of the whole place are, e.g. "Restaurant", "Doctor's office" */
    data class Department(val name: Int) : Area
    /** certainly not the opening hours of the place, e.g. "Kitchen", "Parking fee" */
    data object Side : Area
    /** the place is probably open during that time, but it doesn't explicitly say so */
    data object Lunch : Area
}

private class SignInterpreter(
    private val rows: List<SignRow>,
    allPhrases: List<Phrase>,
    private val tokenizer: Tokenizer,
    private val vocabulary: Vocabulary,
    private val today: LocalDate?
) {
    /** @param isLabelAfterDays whether only the times but not the days have been declared to be for
     *      something else than the place itself */
    private class AreaStatement(
        val statement: Statement,
        val area: Area,
        val tokens: List<TimeToken>,
        val isLabelAfterDays: Boolean = false
    )

    private val phrasesByRow: List<List<Phrase>> =
        rows.indices.map { row -> allPhrases.filter { it.lastRow == row } }

    private val statements = ArrayList<AreaStatement>()
    private val issues = LinkedHashSet<SignIssue>()
    private val notes = LinkedHashSet<SignNote>()

    /** issues that only matter if there are hours, otherwise it is just some text */
    private val restrictions = LinkedHashSet<SignIssue>()

    // state while going through the rows from top to bottom

    private var headingArea: Area = Area.Main
    private var headingMonths: Set<Month>? = null
    /** days for which no times were found yet */
    private var pendingDays: PendingDays? = null
    /** days for which the last times were */
    private var lastDays: PendingDays? = null
    private var lastDaysRow = -1
    private var pendingClosedRow = -1
    private var pendingBreakRow = -1
    /** times above the days for which they are */
    private var pendingTimes: PendingTimes? = null
    private var modifier: Effect = Effect.Open
    private var isAfterLabelledRow = false
    private var isAfterRowWithMonths = false
    private var hasUnboundWeakTimes = false
    /** rows with times that would also make sense with a further digit in front */
    private val rowsWithPossiblyLostDigit = HashSet<Int>()
    private val daysWithOnlyOtherTimes = ArrayList<PendingDays>()
    private var column = 0

    private class PendingDays(val phrase: DaysPhrase, val area: Area, val months: Set<Month>?)
    private class PendingTimes(val phrase: TimesPhrase, val area: Area)

    private val isTimesFirst = isTimesAboveDays()

    /** whether there is a header "from | to" for the columns of a table */
    private val hasFromToHeader = phrasesByRow.any { phrases ->
        phrases.size <= 4 &&
        phrases.any { it is TermPhrase && it.kind == TermKind.From } &&
        phrases.any { it is TermPhrase && it.kind == TermKind.Until }
        && phrases.none { it is TimesPhrase }
    }

    fun interpret(): SignReading {
        for (row in rows.indices) {
            if (rows[row].column != column) startNewColumn(row)
            interpretRow(row)
        }
        finishPending()

        val main = selectMainStatements()
        checkPlausibility(main)

        val hasHours = main.any { it.statement.effect != Effect.Closed && it.statement.effect != Effect.Break }
        if (hasHours) {
            issues.addAll(restrictions)
        } else {
            for (restriction in restrictions) {
                if (restriction.code == Code.CommentNotExpressible) issues.add(SignIssue(Code.AppointmentOnly, restriction.rows))
                else issues.add(restriction)
            }
            // only something about dates, e.g. company holidays, but no regular opening hours
            if (restrictions.isNotEmpty() && main.isEmpty()) issues.add(SignIssue(Code.TimesMissing))
        }
        if (main.isEmpty() && issues.isEmpty() && hasUnboundWeakTimes) issues.add(SignIssue(Code.DaysMissing))
        if (main.isNotEmpty() && main.all { it.statement.effect == Effect.Break }) {
            issues.add(SignIssue(Code.TimesMissing, main.flatMapTo(LinkedHashSet()) { it.statement.rows }))
        }

        return SignReading(
            statements = main.map { it.statement },
            issues = issues.toList(),
            notes = notes.toList(),
            isAboutHours = statements.isNotEmpty() || issues.isNotEmpty()
        )
    }

    private fun startNewColumn(row: Int) {
        finishPending()
        column = rows[row].column
        headingArea = Area.Main
        headingMonths = null
        lastDays = null
        lastDaysRow = -1
        isAfterLabelledRow = false
        isAfterRowWithMonths = false
    }

    //region rows

    private fun List<Phrase>.hasKind(kind: TermKind) = any { it is TermPhrase && it.kind == kind }

    private val Phrase.isClosed get() = this is TermPhrase && kind == TermKind.Closed && isReallyClosed(this)

    /** "zu" may mean a lot of things in German, so only if it is the last word of a sentence about days or times */
    private fun isReallyClosed(phrase: TermPhrase): Boolean {
        val row = phrasesByRow[phrase.firstRow]
        val isSingleLoose = rows[phrase.firstRow].text.trimEnd(' ', '.', '!').lowercase()
            .let { it.endsWith(" zu") || it.contains(" zu ") } && row.count { it is TermPhrase && it.kind == TermKind.Closed } == 1 &&
            Tokenizer.normalize(rows[phrase.firstRow].text).lowercase().let { text -> closedWords.none { it in text } }
        if (!isSingleLoose) return true
        return row.last() === phrase && row.any { it is DaysPhrase || it is TimesPhrase }
    }

    private val Phrase.isAlways get() = this is AlwaysPhrase || this is TermPhrase && kind == TermKind.AlwaysOpen
    /** "Winterpause Januar bis Februar" */
    private val Phrase.isClosedPeriod get() =
        this is TermPhrase && kind == TermKind.ClosedPeriod && phrasesByRow[firstRow].any { it is MonthsPhrase }
    private val Phrase.isContent get() = this is DaysPhrase || this is TimesPhrase || isClosed || isAlways || isClosedPeriod

    private fun isTimesAboveDays(): Boolean {
        val sequence = phrasesByRow.mapNotNull { phrases ->
            val hasDays = phrases.any { it is DaysPhrase }
            val hasTimes = phrases.any { it is TimesPhrase || it.isClosed || it.isAlways }
            when {
                hasDays && hasTimes -> 'X'
                hasDays -> 'D'
                hasTimes -> 'T'
                else -> null
            }
        }.joinToString("")
        return Regex("(TD)+").matches(sequence)
    }

    private fun interpretRow(row: Int) {
        val phrases = phrasesByRow[row]
        if (phrases.isEmpty()) return

        val hasContent = phrases.any { it.isContent }
        val areas = areasOf(phrases, hasContent)

        checkRestrictions(row, phrases, areas)

        if (!hasContent) {
            interpretHeading(row, phrases)
            return
        }

        val isLabelled = phrases.indexOfFirst { it.labelArea != null }
            .let { it != -1 && it < phrases.indexOfFirst { p -> p.isContent } } && areas.any { it != Area.Main }
        interpretContent(row, phrases, areas)
        if (isLabelled) isAfterLabelledRow = true
        modifier = if (pendingDays?.phrase?.lastRow == row) modifier else Effect.Open
    }

    //endregion

    //region areas (S-408)

    private val Phrase.labelArea: Area? get() = when ((this as? TermPhrase)?.kind) {
        TermKind.Main -> Area.Main
        TermKind.Department -> Area.Department(0)
        TermKind.Side, TermKind.OtherPurpose, TermKind.Phone -> Area.Side
        TermKind.Lunch -> Area.Lunch
        else -> null
    }

    private fun Phrase.isPhone() = this is TermPhrase && kind == TermKind.Phone

    private fun List<Phrase>.combinedArea(row: Int): Area? {
        val labels = mapNotNull { it.labelArea }
        return when {
            labels.isEmpty() -> null
            Area.Side in labels -> Area.Side
            Area.Lunch in labels -> Area.Lunch
            Area.Main in labels -> Area.Main
            else -> Area.Department(row)
        }
    }

    /** For each phrase in the row, what area it belongs to */
    private fun areasOf(phrases: List<Phrase>, hasContent: Boolean): List<Area> {
        val row = phrases.first().lastRow
        val isContinued = phrases.none { it is DaysPhrase } && lastDays != null && isDirectlyAfter(row)
        val default = if (isContinued) lastDays!!.area else headingArea
        val result = MutableList(phrases.size) { default }
        if (!hasContent) return result

        val firstContent = phrases.indexOfFirst { it.isContent }
        val before = phrases.subList(0, firstContent).combinedArea(row)
        if (before != null) {
            result.fill(before)
            if (before == Area.Main) headingArea = Area.Main
        }
        for (i in firstContent + 1 until phrases.size) {
            val label = phrases[i].labelArea ?: continue
            val area = if (label is Area.Department) Area.Department(row) else label
            val contentAfter = phrases.subList(i + 1, phrases.size).filter { it.isContent }
            if (contentAfter.any { it !is DaysPhrase }) {
                for (j in i until phrases.size) result[j] = area
                // "Mo-Fr 9-18 (Küche bis 17), Sa 10-12" - is Saturday for the kitchen, too?
                val hasTimesBefore = phrases.subList(0, i).any { it is TimesPhrase || it.isClosed }
                if (hasTimesBefore && area != Area.Main && contentAfter.first() !is DaysPhrase && contentAfter.any { it is DaysPhrase }) {
                    issues.add(SignIssue(Code.AreaUnclear, setOf(row)))
                }
            } else if (contentAfter.isEmpty() && !phrases[i].isPhone() && area != Area.Main && before == null) {
                // label after the times
                result.fill(area)
            }
        }
        return result
    }

    private fun interpretHeading(row: Int, phrases: List<Phrase>) {
        val months = phrases.filterIsInstance<MonthsPhrase>()
        if (months.isNotEmpty()) {
            finishPending()
            lastDays = null
            headingMonths = months.flatMapTo(LinkedHashSet()) { it.months }
            isAfterRowWithMonths = false
            months.forEach { addProblem(it.problem, row, headingArea) }
            if (months.size > 1) addProblem(Code.SeasonAmbiguous, row, headingArea)
        }
        // telephone number in a letterhead
        val labels = phrases.filter { !(it.isPhone() && phrases.any { p -> p is OtherPhrase && p.token is OtherNumberToken }) }
        val area = labels.combinedArea(row)
        if (area != null) {
            headingArea = area
            isAfterLabelledRow = false
            if (area == Area.Main || area is Area.Department) lastDays = null
        }
        if (phrases.hasKind(TermKind.Break)) pendingBreakRow = row
    }

    //endregion

    //region everything that can't be displayed in the editor or is ambiguous

    private fun checkRestrictions(row: Int, phrases: List<Phrase>, areas: List<Area>) {
        val hasContent = phrases.any { it.isContent }
        val hasHoursNearby = hasContent || rowKind(row + 1) == 'T' || rowKind(row - 1) == 'T'
        // whether this is not just some word in a longer text
        val isShort = rows[row].cells.any { cell ->
            cell.text.count { it == ' ' } <= 4 && cell.isAboutSeason()
        }

        for ((i, phrase) in phrases.withIndex()) {
            if (areas[i] == Area.Side) continue
            val content = phrases.subList(i + 1, phrases.size).firstOrNull { it.isContent }
            if (phrase is DatePhrase) {
                checkDate(row, phrase, phrases)
                continue
            }
            if (phrase is OtherPhrase) {
                val isOrdinal = (phrase.token as? NumberToken)?.isOrdinal == true
                if (isOrdinal && phrases.getOrNull(i + 1) is DaysPhrase) addNthDay(row, phrases)
                continue
            }
            if (phrase !is TermPhrase) continue
            when (phrase.kind) {
                TermKind.Ordinal -> if (phrases.getOrNull(i + 1) is DaysPhrase) addNthDay(row, phrases)
                TermKind.InMonth -> restrict(Code.DaysNotExpressible, row)
                TermKind.EveryOther -> restrict(Code.DaysAmbiguous, row)
                TermKind.Week -> restrict(
                    if (phrases.any { it is MonthsPhrase } || headingMonths != null) Code.SelectorUnsupported else Code.DaysNotExpressible, row
                )
                TermKind.SchoolHoliday -> if (hasHoursNearby || isShort) {
                    restrict(if (content is DaysPhrase && content.days != setOf(SignDay.PublicHoliday)) Code.SelectorUnsupported else Code.DaysNotExpressible, row)
                }
                TermKind.Unsupported -> if (hasHoursNearby) restrict(Code.SelectorUnsupported, row)
                TermKind.FixedDay -> if (hasHoursNearby) restrict(Code.DateNotExpressible, row)
                TermKind.Today -> if (hasHoursNearby) restrict(Code.DateNotExpressible, row)
                TermKind.ClosedPeriod -> if (phrases.none { it is MonthsPhrase }) restrict(Code.DateNotExpressible, row)
                TermKind.Season -> if (hasHoursNearby || isShort) restrict(Code.SeasonAmbiguous, row)
                TermKind.PartialMonth, TermKind.MonthEnd -> Unit // handled for months
                TermKind.Appointment -> restrict(Code.CommentNotExpressible, row)
                TermKind.Condition -> if (hasHoursNearby) restrict(Code.CommentNotExpressible, row)
                TermKind.Temporary -> restrict(Code.CommentNotExpressible, row)
                TermKind.Approximately -> if (hasContent) restrict(Code.TimeApproximate, row)
                TermKind.ForeignTerm -> if (!hasContent && statements.isEmpty()) hasForeignWords = true
                else -> Unit
            }
        }
    }

    private fun SignCell.isAboutSeason(): Boolean =
        tokenizer.tokenize(listOf(SignRow(listOf(this)))).any {
            it is TermToken && (it.kind == TermKind.Season || it.kind == TermKind.SchoolHoliday)
        }

    private var hasForeignWords = false

    private fun rowKind(row: Int): Char? {
        val phrases = phrasesByRow.getOrNull(row) ?: return null
        val hasDays = phrases.any { it is DaysPhrase }
        val hasTimes = phrases.any { it is TimesPhrase || it.isClosed }
        return if (hasTimes && !hasDays) 'T' else if (hasDays) 'D' else null
    }

    private fun addNthDay(row: Int, phrases: List<Phrase>) {
        val isInMonth = phrases.hasKind(TermKind.InMonth) || phrasesByRow.getOrNull(row + 1)?.hasKind(TermKind.InMonth) == true
        restrict(if (isInMonth) Code.DaysNotExpressible else Code.DaysAmbiguous, row)
    }

    private fun checkDate(row: Int, phrase: DatePhrase, phrases: List<Phrase>) {
        val (_, year, month, day) = phrase.token
        if (phrase.isSince && year != null && month != null && phrases.count { it is DatePhrase } == 1) {
            // "New opening hours since 1 July 2026"
            val date = LocalDate(year, month, day ?: 1)
            if (today != null && date <= today) {
                notes.add(SignNote.ValidSince(setOf(row)))
                return
            }
        }
        val hasRelation = phrases.any { it.isContent } ||
            phrases.any { it is TermPhrase && it.kind in setOf(TermKind.From, TermKind.Since, TermKind.Until, TermKind.ClosedPeriod) } ||
            phrases.count { it is DatePhrase } > 1 ||
            rowKind(row + 1) == 'T' || phrasesByRow.getOrNull(row - 1)?.any { it.isClosed || it is TermPhrase && it.kind == TermKind.ClosedPeriod } == true
        // otherwise it is just the date on which the sign was made
        if (hasRelation) restrict(Code.DateNotExpressible, row)
    }

    private fun restrict(code: Code, row: Int) {
        restrictions.add(SignIssue(code, setOf(row)))
    }

    private fun addProblem(code: Code?, row: Int, area: Area) {
        if (code != null && area != Area.Side) issues.add(SignIssue(code, setOf(row)))
    }

    //endregion

    //region days and times

    private fun isDirectlyAfter(row: Int): Boolean =
        lastDaysRow != -1 && (lastDaysRow + 1 until row).all { phrasesByRow[it].isEmpty() } && row >= lastDaysRow

    private fun interpretContent(row: Int, phrases: List<Phrase>, areas: List<Area>) {
        val kinds = phrases.map { phrase ->
            when {
                phrase is DaysPhrase -> 'D'
                phrase is TimesPhrase -> 'T'
                phrase.isAlways -> 'A'
                phrase.isClosed -> 'C'
                phrase is MonthsPhrase -> 'M'
                else -> ' '
            }
        }
        val sequence = kinds.filter { it != ' ' }.joinToString("")
        val hasDays = 'D' in kinds
        val hasMonths = 'M' in kinds

        /* "Mo-Fr 9-18 Uhr" is the norm but it might also be "9-18 Uhr Mo-Fr" */
        val isTimesFirstInRow = Regex("([TC]D)+").matches(sequence) && pendingDays == null
        val breakTimes = findBreakTimes(phrases, kinds)

        var months: Set<Month>? = headingMonths
        if (hasMonths && headingMonths != null) addProblem(Code.SeasonAmbiguous, row, areas[0])
        val statementsBefore = statements.size

        fun nextContent(index: Int): Int = (index + 1 until phrases.size).firstOrNull { kinds[it] in "DTCAM" } ?: -1
        fun kindAt(index: Int): Char = kinds.getOrElse(index) { ' ' }

        var i = 0
        while (i < phrases.size) {
            val phrase = phrases[i]
            val area = areas[i]
            when (kinds[i]) {
                'M' -> {
                    phrase as MonthsPhrase
                    addProblem(phrase.problem, row, area)
                    val next = nextContent(i)
                    val previous = (0 until i).lastOrNull { kinds[it] in "DTCA" }
                    val isClosedPeriod = phrases.hasKind(TermKind.ClosedPeriod)
                    if (kindAt(next) == 'C' && pendingDays == null) {
                        // "November bis März geschlossen"
                        addStatement(Effect.Closed, SignDay.weekdays, emptyList(), phrase.months, setOf(row), area)
                        i = next
                    } else if (next == -1 && previous != null && kinds[previous] == 'C' && !hasDays) {
                        // "geschlossen von November bis März", already added
                    } else if (next == -1 && isClosedPeriod) {
                        addStatement(Effect.Closed, SignDay.weekdays, emptyList(), phrase.months, setOf(row), area)
                    } else if (next == -1) {
                        // "Mo-Fr 9-18 Uhr (April bis Oktober)"
                        val added = statements.subList(statementsBefore, statements.size)
                        if (added.size == 1 && added[0].statement.months == null) {
                            val last = added[0]
                            added[0] = AreaStatement(last.statement.copy(months = phrase.months), last.area, last.tokens)
                        } else {
                            addProblem(Code.SeasonAmbiguous, row, area)
                        }
                    } else {
                        months = phrase.months
                    }
                }
                'D' -> {
                    phrase as DaysPhrase
                    addProblem(phrase.problem, row, area)
                    val previousRowTimes = pendingTimes
                    when {
                        phrase.isExcept -> interpretExcept(row, phrase, area, kindAt(nextContent(i)), months)
                        isTimesFirstInRow || (isTimesFirst && previousRowTimes != null) -> {
                            val days = PendingDays(phrase, area, months)
                            if (previousRowTimes != null) {
                                bind(days, previousRowTimes.phrase, previousRowTimes.area, row)
                                pendingTimes = null
                            } else if (pendingClosedRow == row) {
                                addClosed(days, row)
                                pendingClosedRow = -1
                            }
                        }
                        isSameHoursOnHolidays(phrase, kindAt(nextContent(i)), phrases) -> addSameHoursOnHolidays(row)
                        else -> setPendingDays(PendingDays(phrase, area, months), row)
                    }
                }
                'T', 'A' -> {
                    val times = phrase.toTimes(phrases, area, row)
                    if (times != null) {
                        val days = pendingDays
                        when {
                            i in breakTimes -> addBreak(row, times, days, area, months)
                            isTimesFirstInRow || isTimesFirst && !hasDays -> pendingTimes = PendingTimes(times, area)
                            days != null -> {
                                if (!times.isExplicit && days.phrase.lastRow != row && phrases.any { it is OtherPhrase && it.token is WordToken }) {
                                    // just some numbers in some text
                                    hasUnboundWeakTimes = true
                                } else {
                                    bind(days, times, area, row)
                                    pendingDays = null
                                }
                            }
                            phrase is AlwaysPhrase && phrase.isDaily || phrase.isAlways -> {
                                addStatement(Effect.Open, SignDay.weekdays, listOf(OpenSpan(0, MINUTES_OF_DAY)), months, setOf(row), area)
                            }
                            else -> interpretFurtherTimes(row, times, phrases, area, areas)
                        }
                    }
                }
                'C' -> {
                    val next = nextContent(i)
                    val days = pendingDays
                    when {
                        i in breakTimes -> Unit
                        isTimesFirstInRow -> pendingClosedRow = row
                        days != null -> {
                            addClosed(days, row)
                            pendingDays = null
                        }
                        kindAt(next) == 'D' && kindAt(nextContent(next)) !in "TCA" -> {
                            // "geschlossen: Samstag"
                            val nextDays = phrases[next] as DaysPhrase
                            addProblem(nextDays.problem, row, areas[next])
                            addClosed(PendingDays(nextDays, area, months), row)
                            i = next
                        }
                        kindAt(next) == 'M' && nextContent(next) == -1 && !hasDays -> {
                            addStatement(Effect.Closed, SignDay.weekdays, emptyList(), (phrases[next] as MonthsPhrase).months, setOf(row), area)
                        }
                        headingMonths != null && lastDays == null && !hasDays -> {
                            addStatement(Effect.Closed, SignDay.weekdays, emptyList(), headingMonths, setOf(row), area)
                        }
                        lastDaysRow == row && kindAt((0 until i).lastOrNull { kinds[it] in "DTCA" } ?: -1) == 'C' -> Unit // "geschlossen / closed"
                        !hasDays && sequence == "C" -> pendingClosedRow = row
                        else -> addUnclearClosed(row, phrases, area)
                    }
                }
                ' ' -> if (phrase is TermPhrase) {
                    when (phrase.kind) {
                        TermKind.Add -> modifier = Effect.Add
                        TermKind.Only -> modifier = Effect.Replace
                        else -> Unit
                    }
                }
            }
            i++
        }
        if (hasMonths && hasDays && headingMonths == null && months != null) {
            isAfterRowWithMonths = true
        } else if (isAfterRowWithMonths && hasDays && headingMonths == null && !hasMonths) {
            addProblem(Code.SeasonAmbiguous, row, areas[0])
        }
    }

    /** Closed but it is not clear when. A date is a sufficient explanation, but is reported already. */
    private fun addUnclearClosed(row: Int, phrases: List<Phrase>, area: Area) {
        val isExplained = phrases.any {
            it is DatePhrase || it is TermPhrase && it.kind in setOf(TermKind.SchoolHoliday, TermKind.FixedDay, TermKind.Season, TermKind.Today, TermKind.ClosedPeriod)
        }
        if (!isExplained) addProblem(Code.RulesConflict, row, area)
    }

    /** Lunch breaks or if it says "closed" for certain times */
    private fun findBreakTimes(phrases: List<Phrase>, kinds: List<Char>): Set<Int> {
        val result = HashSet<Int>()
        for ((i, phrase) in phrases.withIndex()) {
            val isBreak = phrase is TermPhrase && phrase.kind == TermKind.Break
            val isClosed = kinds[i] == 'C'
            if (!isBreak && !isClosed) continue

            val next = (i + 1 until phrases.size).firstOrNull { kinds[it] in "DTCAM" } ?: -1
            val previous = (0 until i).lastOrNull { kinds[it] in "DTCAM" } ?: -1
            if (isBreak) {
                val times = when {
                    next != -1 && kinds[next] == 'T' -> next
                    previous != -1 && kinds[previous] == 'T' -> previous
                    else -> -1
                }
                if (times != -1) result.add(times) else pendingBreakRow = phrase.firstRow
            } else {
                val isAfterTimes = previous != -1 && kinds[previous] == 'T' && (next == -1 || kinds[next] != 'D' && kinds[next] != 'T')
                val isBeforeTimes = kinds.none { it == 'D' } && previous == -1 && next != -1 && kinds[next] == 'T'
                // S-405, "von 13:30-17:00 geschlossen"
                val isOpenEnd = (phrases.getOrNull(previous) as? TimesPhrase)?.times?.any { it.end == null } == true
                if (isAfterTimes && !isOpenEnd && kinds.none { it == 'M' }) { result.add(previous); result.add(i) }
                else if (isBeforeTimes) { result.add(next); result.add(i) }
            }
        }
        // "Lunch break / 12:00-13:00"
        val row = phrases.first().lastRow
        if (pendingBreakRow != -1 && pendingBreakRow == row - 1 && kinds.none { it == 'D' } && kinds.count { it == 'T' } == 1) {
            result.add(kinds.indexOf('T'))
        }
        if (result.isNotEmpty() || pendingBreakRow != row) pendingBreakRow = -1
        return result
    }

    private fun Phrase.toTimes(phrases: List<Phrase>, area: Area, row: Int): TimesPhrase? = when {
        this is TimesPhrase -> this
        else -> {
            // "24 h video surveillance"
            val isOnlyThis = phrases.none { it is OtherPhrase && it.token is WordToken }
            if (isOnlyThis || phrases.hasKind(TermKind.Open) || phrases.any { it is DaysPhrase } || pendingDays != null) {
                val midnight = TimeToken(row, 0, hasMinutes = true)
                TimesPhrase(row, row, listOf(WrittenTime(midnight, midnight.copy(minutes = MINUTES_OF_DAY))))
            } else {
                if (area == Area.Main) hasUnclearAlways = row
                null
            }
        }
    }

    private var hasUnclearAlways = -1

    private fun setPendingDays(days: PendingDays, row: Int) {
        val previous = pendingDays
        if (previous != null) {
            val isTranslation = previous.phrase.days == days.phrase.days
            if (!isTranslation) {
                if (previous.phrase.lastRow == row) {
                    // two days next to each other: maybe the dash in between has not been recognized
                    addProblem(Code.DaysAmbiguous, row, days.area)
                } else {
                    addProblem(Code.TimesMissing, previous.phrase.lastRow, previous.area)
                }
            }
        }
        // "Ruhetag / Montag"
        if (pendingClosedRow != -1 && pendingClosedRow == row - 1 && phrasesByRow[row].none { it is TimesPhrase || it.isClosed }) {
            addClosed(days, row)
            pendingClosedRow = -1
            return
        }
        pendingDays = days
    }

    /** Several times below each other for the same day */
    private fun interpretFurtherTimes(row: Int, times: TimesPhrase, phrases: List<Phrase>, area: Area, areas: List<Area>) {
        val last = lastDays
        val isInSameRow = lastDaysRow == row
        val hasOtherWords = phrases.any { it is OtherPhrase && it.token is WordToken }
        // "9:00-12:00 | Tuesday | 14:00-18:00": is the first time for the day before?
        val isBeforeOtherDays = !isInSameRow && phrases.any { it is DaysPhrase }
        if (last != null && (isInSameRow || isDirectlyAfter(row) && !hasOtherWords && !isBeforeOtherDays)) {
            if (!isInSameRow) checkContinuation(row, last, times, phrases, area)
            bind(last, times, area, row)
        } else if (area == Area.Side) {
            notes.add(SignNote.OtherAreaIgnored(setOf(row)))
        } else if (times.isExplicit || !hasOtherWords) {
            addProblem(Code.DaysMissing, row, areas[0])
        } else {
            hasUnboundWeakTimes = true
        }
    }

    /** Is it really more times for the day above or has the day of this row not been recognized? */
    private fun checkContinuation(row: Int, last: PendingDays, times: TimesPhrase, phrases: List<Phrase>, area: Area) {
        val first = phrases.first()
        if (first is TermPhrase && first.kind == TermKind.And) return

        // each time on its own or, if start and end are in separate columns, all together
        val writtenTimes = times.times.map { it.tokens } + listOf(times.times.flatMap { it.tokens })
        val isSameTimeAgain = statements.any { statement ->
            statement.statement.days == last.phrase.days && statement.tokens.isNotEmpty() &&
                writtenTimes.any { tokens -> tokens.map { it.minutes } == statement.tokens.map { it.minutes } }
        }
        // ": 14:00-18:00"
        val hasTextBefore = first is OtherPhrase && first.token is SymbolToken && first.token.char == ':'

        val nextDays = phrasesByRow.drop(row + 1).firstNotNullOfOrNull { list -> list.firstOrNull { it is DaysPhrase } } as DaysPhrase?
        val nextWeekday = nextDays?.days?.firstOrNull()
        val lastWeekday = last.phrase.days.lastOrNull { it != SignDay.PublicHoliday }
        val isDaySkipped = lastWeekday != null && nextWeekday != null && nextWeekday != SignDay.PublicHoliday &&
            nextWeekday.ordinal == lastWeekday.ordinal + 2

        if (isSameTimeAgain || hasTextBefore || isDaySkipped) addProblem(Code.TextSuspect, row, area)
    }

    private fun interpretExcept(row: Int, phrase: DaysPhrase, area: Area, next: Char, months: Set<Month>?) {
        // "Mo-Fr 9-18 außer Mittwoch nachmittags"
        if (phrase.dayPart != null) {
            addProblem(Code.TimeAmbiguous, row, area)
            return
        }
        if (next in "TA") {
            // "Mo-Fr 9-18, außer Mi 9-12"
            modifier = Effect.Replace
            pendingDays = PendingDays(phrase, area, months)
            return
        }
        val isHolidays = phrase.days == setOf(SignDay.PublicHoliday)
        val index = statements.indexOfLast { it.area == area && it.statement.effect == Effect.Open }
        if (isHolidays) {
            addStatement(Effect.Closed, phrase.days, emptyList(), months, setOf(row), area)
        } else if (index != -1 && lastDaysRow == row && statements[index].statement.days.containsAll(phrase.days)) {
            // "Mo-Fr 9-18 außer mittwochs"
            val last = statements[index]
            statements[index] = AreaStatement(last.statement.copy(days = last.statement.days - phrase.days), last.area, last.tokens)
        } else {
            addProblem(Code.DaysAmbiguous, row, area)
        }
    }

    /** "Mo-Sa 9-18 Uhr, auch an Feiertagen geöffnet" */
    private fun isSameHoursOnHolidays(phrase: DaysPhrase, next: Char, phrases: List<Phrase>): Boolean =
        phrase.days == setOf(SignDay.PublicHoliday) && modifier == Effect.Add && next !in "TCA" && phrases.hasKind(TermKind.Open)

    private fun addSameHoursOnHolidays(row: Int) {
        val open = statements.withIndex().filter { it.value.area != Area.Side }
        val (index, last) = open.singleOrNull() ?: run {
            issues.add(SignIssue(Code.DaysAmbiguous, setOf(row)))
            return
        }
        statements[index] = AreaStatement(last.statement.copy(days = last.statement.days + SignDay.PublicHoliday), last.area, last.tokens)
        modifier = Effect.Open
    }

    private fun addClosed(days: PendingDays, row: Int) {
        // "Mittwoch nachmittags geschlossen"
        if (days.phrase.dayPart != null) addProblem(Code.TimeAmbiguous, row, days.area)
        addStatement(Effect.Closed, days.phrase.days, emptyList(), days.months, setOf(days.phrase.firstRow, row), days.area)
        setLastDays(days, row)
        modifier = Effect.Open
    }

    private fun addBreak(row: Int, times: TimesPhrase, days: PendingDays?, area: Area, months: Set<Month>?) {
        val inRow = lastDays?.takeIf { lastDaysRow == row }
        val breakDays = days ?: inRow
        addStatement(Effect.Break, breakDays?.phrase?.days.orEmpty(), times.toSpans(row, area), breakDays?.months ?: months, setOf(row), area)
        if (days?.phrase?.lastRow == row) {
            pendingDays = null
            setLastDays(days, row)
        }
    }

    private fun setLastDays(days: PendingDays, row: Int) {
        lastDays = days
        lastDaysRow = row
    }

    /** These times are for these days */
    private fun bind(days: PendingDays, times: TimesPhrase, timesArea: Area, row: Int) {
        val isTimesForSomethingElse = timesArea == Area.Side || timesArea == Area.Lunch
        val area = if (days.area == Area.Main || isTimesForSomethingElse) timesArea else days.area
        // e.g. "Mo-Fr: Kitchen 11-14", no matter if below "Restaurant"
        val isLabelAfterDays = days.area == Area.Main && area != Area.Main ||
            days.area is Area.Department && isTimesForSomethingElse
        val isLate = (times.dayPart ?: days.phrase.dayPart) == DayPart.Late
        val onlyUntil = times.times.singleOrNull()?.takeIf { it.start == null && it.end?.minutes != null }

        if (onlyUntil != null && modifier == Effect.Replace) {
            // "Mi nur bis 13 Uhr"
            val end = toMinutes(onlyUntil.end!!, row, area)
            addStatement(Effect.ReplaceEnd, days.phrase.days, listOf(OpenSpan(0, end ?: 0)), days.months, setOf(days.phrase.firstRow, row), area, onlyUntil.tokens)
        } else {
            val spans = times.toSpans(row, area, isLate)
            if (days.phrase.lastRow != row && lastDays !== days && hasUnknownWordsAfterDays(days.phrase)) {
                // "Di: xyz", so whatever is written there about Tuesday, it is not the times in the next row
                addProblem(Code.TextSuspect, days.phrase.lastRow, area)
            }
            if (spans.isNotEmpty()) {
                addStatement(
                    modifier, days.phrase.days, spans, days.months, setOf(days.phrase.firstRow, row), area,
                    tokens = times.times.flatMap { it.tokens },
                    isLabelAfterDays = isLabelAfterDays
                )
            } else if (isLabelAfterDays && area == Area.Side) {
                daysWithOnlyOtherTimes.add(days)
                notes.add(SignNote.OtherAreaIgnored(setOf(row)))
            } else if (area == Area.Side) {
                notes.add(SignNote.OtherAreaIgnored(setOf(row)))
            }
        }
        if (days.phrase.exceptHolidays) {
            addStatement(Effect.Closed, setOf(SignDay.PublicHoliday), emptyList(), days.months, setOf(row), area)
        }
        setLastDays(PendingDays(days.phrase, area, days.months), row)
        modifier = Effect.Open
    }

    private fun hasUnknownWordsAfterDays(days: DaysPhrase): Boolean {
        val phrases = phrasesByRow[days.lastRow]
        return phrases.drop(phrases.indexOf(days) + 1).any { it is OtherPhrase && it.token is WordToken }
    }

    private fun addStatement(
        effect: Effect, days: Set<SignDay>, spans: List<OpenSpan>, months: Set<Month>?, rows: Set<Int>, area: Area,
        tokens: List<TimeToken> = emptyList(), isLabelAfterDays: Boolean = false
    ) {
        statements.add(AreaStatement(Statement(effect, days, spans, months, rows, column), area, tokens, isLabelAfterDays))
        if (area == Area.Main && isAfterLabelledRow && effect != Effect.Break) {
            // after "Kitchen Mo-Fr 11-14", it is not clear if the next row is also about the kitchen
            issues.add(SignIssue(Code.AreaUnclear, rows))
        }
    }

    private fun finishPending() {
        pendingDays?.let { addProblem(Code.TimesMissing, it.phrase.lastRow, it.area) }
        pendingDays = null
        pendingTimes?.let { addProblem(Code.DaysMissing, it.phrase.lastRow, it.area) }
        pendingTimes = null
        if (pendingClosedRow != -1) {
            addUnclearClosed(pendingClosedRow, phrasesByRow[pendingClosedRow], headingArea)
            pendingClosedRow = -1
        }
        modifier = Effect.Open
    }

    //endregion

    //region times to minutes (S-403, S-404)

    private fun TimesPhrase.toSpans(row: Int, area: Area, isLate: Boolean = false): List<OpenSpan> {
        val points = times.filter { it.isPoint }
        if (points.isNotEmpty()) {
            // two times next to each other in a table with the headers "from" and "to"
            if (hasFromToHeader && points.size == 2 && times.size == 2) {
                return listOfNotNull(toSpan(WrittenTime(points[0].start, points[1].start), row, area, isLate))
            }
            addProblem(Code.TimeIncomplete, row, area)
            return emptyList()
        }
        return times.mapNotNull { toSpan(it, row, area, isLate) }
    }

    private fun toMinutes(token: TimeToken, row: Int, area: Area): Int? {
        if (token.isUnusual) notes.add(SignNote.UnusualNotation(setOf(row)))
        if (token.isSuspect) {
            addProblem(Code.TextSuspect, row, area)
            return null
        }
        val minutes = token.minutes
        if (minutes == null || token.isPm != null && minutes >= 13 * 60 || token.isPm != null && minutes < 60) {
            addProblem(Code.TimeInvalid, row, area)
            return null
        }
        return when (token.isPm) {
            true -> if (minutes < 12 * 60) minutes + 12 * 60 else minutes
            false -> if (minutes >= 12 * 60) minutes - 12 * 60 else minutes
            null -> minutes
        }
    }

    private fun toSpan(time: WrittenTime, row: Int, area: Area, isLate: Boolean): OpenSpan? {
        val startToken = time.start
        val endToken = time.end
        if (time.isIncomplete || startToken == null || endToken == null && !time.hasOpenEnd) {
            addProblem(Code.TimeIncomplete, row, area)
            return null
        }
        var start = toMinutes(startToken, row, area) ?: return null
        if (endToken == null) {
            if (isLate && start < 12 * 60) addProblem(Code.TimeAmbiguous, row, area)
            // "ab 5.00 Uhr" for "ab 15.00 Uhr"
            else if (start in 60..<6 * 60 && startToken.isPadded == false) addProblem(Code.TextSuspect, row, area)
            return OpenSpan(start, null)
        }
        var end = toMinutes(endToken, row, area) ?: return null
        if (start == MINUTES_OF_DAY) start = 0

        // "9am-5"
        if (startToken.isPm != null && endToken.isPm == null && end in 60..<13 * 60) {
            addProblem(Code.TimeAmbiguous, row, area)
            return null
        }
        val hasNoAmPm = startToken.isPm == null && endToken.isPm == null
        if (endToken.isPm != null && startToken.isPm == null && start in 60..<13 * 60) {
            // "2-6 pm", "11-2 pm"
            val sameHalf = if (endToken.isPm == (start >= 12 * 60)) start else if (endToken.isPm) start + 12 * 60 else start
            start = if (sameHalf < end) sameHalf else start
        }
        // 0:00 as the end is the end of the day
        if (end == 0) end = MINUTES_OF_DAY

        if (end == start) {
            addProblem(Code.TimeInvalid, row, area)
            return null
        }
        if (end < start) {
            if (hasNoAmPm && !startToken.hasMinutes && !endToken.hasMinutes) {
                addProblem(Code.TimeAmbiguous, row, area)
                return null
            }
            end += MINUTES_OF_DAY
        }
        if (hasNoAmPm) {
            if (isLate && start < 12 * 60) {
                addProblem(Code.TimeAmbiguous, row, area)
            } else if (start in 60..<5 * 60 && end <= 12 * 60 && startToken.isPadded != true) {
                /* Who opens at 1:00 in the morning? Either meant is the afternoon or the first digit
                   got lost, e.g. "1:00-2:00" for "11:00-22:00" */
                addProblem(if (startToken.hasMinutes) Code.TextSuspect else Code.TimeAmbiguous, row, area)
            }
        }
        if (hasNoAmPm && area != Area.Side) checkForLostDigit(startToken, endToken, OpenSpan(start, end), row)

        return OpenSpan(start, end)
    }

    /** A digit may have got lost, e.g. "8:00-3:35" for "8:00-18:35" or "0:30-19:00" for "10:30-19:00".
     *  This is only possible if an hour is written with one digit and the times would also make sense
     *  with another one in front of it. */
    private fun checkForLostDigit(startToken: TimeToken, endToken: TimeToken, span: OpenSpan, row: Int) {
        val start = span.start
        val end = span.end!!
        val isNight = end > MINUTES_OF_DAY
        // "0:00" is the end of the day, "24:00" is, too, but no digit can be missing there
        val writtenEnd = if (isNight || end == MINUTES_OF_DAY) end - MINUTES_OF_DAY else end
        val isStartSuspect = startToken.isPadded == false && withDigitInFront(start).any { it < end }
        val isEndSuspect = endToken.isPadded == false && withDigitInFront(writtenEnd).any { it > start }
        if (!isStartSuspect && !isEndSuspect) return

        rowsWithPossiblyLostDigit.add(row)

        // it is likely if the opening hours are extraordinarily long as they are written
        val length = end - start
        val isUnusual = when {
            isNight -> length > 16 * 60 || length >= 15 * 60 && start < 10 * 60
            end == MINUTES_OF_DAY -> start in 1..<5 * 60
            else -> start < 5 * 60 && length >= 9 * 60
        }
        if (isUnusual) addProblem(Code.TextSuspect, row, Area.Main)
        else if (isNight && isEndSuspect) notes.add(SignNote.ClosesAfterMidnight(setOf(row)))
    }

    /** 1:30 -> 11:30, 21:30 */
    private fun withDigitInFront(minutes: Int): List<Int> =
        listOf(minutes + 10 * 60, minutes + 20 * 60).filter { it < MINUTES_OF_DAY }

    //endregion

    //region results

    /** S-408: only the opening hours of the place itself. */
    private fun selectMainStatements(): List<AreaStatement> {
        val main = statements.filter { it.area == Area.Main }
        val departments = statements.filter { it.area is Area.Department }
        val lunch = statements.filter { it.area == Area.Lunch }
        val side = statements.filter { it.area == Area.Side }

        val result = when {
            main.any { it.statement.effect != Effect.Break } -> main
            departments.map { it.area }.distinct().size == 1 -> departments + main
            else -> {
                if (departments.isNotEmpty()) {
                    // several departments, fine if all have the same opening hours
                    val schedules = departments.groupBy { it.area }.values.map { list -> list.map { it.statement }.resolve().schedule }
                    if (schedules.distinct().size == 1 && schedules.first() != null) {
                        return departments.filter { it.area == departments.first().area } + main
                    }
                }
                if (departments.isNotEmpty() || lunch.isNotEmpty() || side.isNotEmpty()) {
                    issues.add(SignIssue(Code.AreaUnclear, statements.flatMapTo(LinkedHashSet()) { it.statement.rows }))
                }
                main
            }
        }
        if (result.isEmpty() && issues.isEmpty()) {
            if (hasUnclearAlways != -1) issues.add(SignIssue(Code.AreaUnclear, setOf(hasUnclearAlways)))
            else if (hasForeignWords) issues.add(SignIssue(Code.LanguageUnsupported))
        }
        checkDaysWithoutMainTimes(result)
        val ignored = (departments + side + lunch).filter { it !in result }
        if (ignored.isNotEmpty()) {
            notes.add(SignNote.OtherAreaIgnored(ignored.flatMapTo(LinkedHashSet()) { it.statement.rows }))
        }
        if (lunch.any { !isDuring(it.statement, result) }) {
            issues.add(SignIssue(Code.AreaUnclear, lunch.flatMapTo(LinkedHashSet()) { it.statement.rows }))
        }
        return result
    }

    /** "Mo-Fr: ... - Kitchen until 22:00": something about the days themselves should be there, too */
    private fun checkDaysWithoutMainTimes(main: List<AreaStatement>) {
        val mainDays = main.flatMapTo(HashSet()) { it.statement.days }
        for (days in daysWithOnlyOtherTimes) {
            if (!mainDays.containsAll(days.phrase.days)) {
                issues.add(SignIssue(Code.TimesMissing, setOf(days.phrase.lastRow)))
            }
        }
        for (statement in statements) {
            if (statement in main || statement.area is Area.Department) continue
            if (statement.isLabelAfterDays && !mainDays.containsAll(statement.statement.days)) {
                issues.add(SignIssue(Code.TimesMissing, statement.statement.rows))
            }
        }
    }

    private fun isDuring(statement: Statement, main: List<AreaStatement>): Boolean =
        statement.days.all { day ->
            statement.spans.all { span ->
                main.any { m ->
                    m.statement.effect == Effect.Open && day in m.statement.days &&
                    m.statement.spans.any { it.start <= span.start && it.lastMinute >= span.lastMinute }
                }
            }
        }

    /** Look for signs that some of the text has not been read correctly or not at all */
    private fun checkPlausibility(main: List<AreaStatement>) {
        for (row in main.ifEmpty { statements }.flatMapTo(LinkedHashSet()) { it.statement.rows }) {
            if (rows[row].cells.any { it.isMisplaced && it.isRelevant() }) issues.add(SignIssue(Code.LayoutAmbiguous, setOf(row)))
        }
        if (main.isEmpty()) return
        val tokens = main.flatMap { it.tokens }
        val usedRows = main.flatMapTo(LinkedHashSet()) { it.statement.rows }

        // "9-5" on a sign on which other times are given in am and pm
        if (tokens.any { it.isPm != null }) {
            val unclear = main.filter { statement ->
                statement.tokens.any { it.isPm == null && it.minutes != null && it.minutes in 60..<13 * 60 } &&
                    statement.tokens.none { it.isPm != null }
            }
            if (unclear.isNotEmpty()) issues.add(SignIssue(Code.TimeAmbiguous, unclear.flatMapTo(LinkedHashSet()) { it.statement.rows }))
        }
        // "08:00-9:30": others are written with a leading zero, so the first digit probably got lost
        val rowsWithLostDigit = usedRows.filterTo(LinkedHashSet()) { it in rowsWithPossiblyLostDigit }
        if (rowsWithLostDigit.isNotEmpty() && tokens.any { it.isPadded == true }) {
            issues.add(SignIssue(Code.TextSuspect, rowsWithLostDigit))
        }

        for (row in usedRows) {
            val phrases = phrasesByRow[row]
            // some digits are left over that have not been understood
            val hasRest = phrases.any {
                it is OtherPhrase && it.token is NumberToken ||
                // "So" in the middle of a sentence is probably not Sunday, but who knows
                it is TermPhrase && it.kind == TermKind.ShortDay && it.isCapitalized
            }
            val isUncertain = rows[row].cells.any { it.isUncertain && it.isRelevant() }
            if (hasRest || isUncertain) issues.add(SignIssue(Code.TextSuspect, setOf(row)))
        }

        val nearbyRows = (usedRows.min() - 2)..(usedRows.max() + 2)
        for (row in nearbyRows) {
            val phrases = phrasesByRow.getOrNull(row) ?: continue
            val isSuspicious = phrases.any { phrase ->
                val word = (phrase as? OtherPhrase)?.token as? WordToken
                word != null && vocabulary.isSuspiciouslySimilarToImportantWord(word.text)
            }
            if (isSuspicious) issues.add(SignIssue(Code.TextSuspect, setOf(row)))
        }

        checkForMissingRow(main)

        // "Mo-Fr 8-18" on a sign about a parking fee
        val otherPurpose = phrasesByRow.indices.filter { phrasesByRow[it].hasKind(TermKind.OtherPurpose) }
        if (otherPurpose.isNotEmpty() && phrasesByRow.none { it.hasKind(TermKind.Main) }) {
            issues.add(SignIssue(Code.AreaUnclear, otherPurpose.toSet()))
        }
    }

    /** If each day has its own row on the sign but one in the middle is missing, this row has probably
     *  not been recognized */
    private fun checkForMissingRow(main: List<AreaStatement>) {
        val rowsWithDays = main.flatMapTo(HashSet()) { it.statement.rows }
            .count { row -> phrasesByRow[row].any { it is DaysPhrase } }
        val mentioned = main
            .flatMap { it.statement.days }.filter { it != SignDay.PublicHoliday }
            .mapTo(HashSet()) { it.ordinal }
        if (mentioned.size < 5 || rowsWithDays < 4) return
        val missing = (mentioned.min()..mentioned.max()).filter { it !in mentioned }
        if (missing.size == 1) issues.add(SignIssue(Code.TextSuspect))
    }

    private fun SignCell.isRelevant(): Boolean {
        val phrases = PhraseParser(tokenizer.tokenize(listOf(SignRow(listOf(this))))).parse()
        return phrases.any { it is DaysPhrase || it is TimesPhrase || it is TermPhrase && it.kind == TermKind.Closed } ||
            text.any { it.isDigit() }
    }

    //endregion

    companion object {
        private val closedWords = listOf("geschlossen", "ruhetag", "schließtag", "betriebsruhe", "keine sprechstunde", "kein verkauf", "closed")
    }
}
