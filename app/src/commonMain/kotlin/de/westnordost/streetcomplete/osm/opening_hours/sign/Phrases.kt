package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code

/** Several tokens that together have a meaning */
internal sealed interface Phrase {
    val firstRow: Int
    /** the same as [firstRow] unless it continues in the next row, e.g. "Monday to / Friday" */
    val lastRow: Int
}

/** @param problem if it is not clear which days are meant */
internal data class DaysPhrase(
    override val firstRow: Int,
    override val lastRow: Int,
    val days: Set<SignDay>,
    val isExcept: Boolean = false,
    /** "daily except holidays" */
    val exceptHolidays: Boolean = false,
    /** if only a part of the day is meant, e.g. "Monday evenings" */
    val dayPart: DayPart? = null,
    val isSingleDay: Boolean = false,
    val problem: Code? = null
) : Phrase

internal data class TimesPhrase(
    override val firstRow: Int,
    override val lastRow: Int,
    val times: List<WrittenTime>,
    val dayPart: DayPart? = null
) : Phrase {
    /** whether this can't be anything else than times */
    val isExplicit: Boolean get() = times.any { it.isExplicit }
}

/** Times as they are written on the sign
 *
 *  @param start null if only the end is given
 *  @param end null if only the start is given */
internal data class WrittenTime(
    val start: TimeToken?,
    val end: TimeToken?,
    val hasOpenEnd: Boolean = false,
    /** something is missing, e.g. "9:00 -" */
    val isIncomplete: Boolean = false
) {
    val tokens: List<TimeToken> get() = listOfNotNull(start, end)
    val isExplicit: Boolean get() =
        hasOpenEnd || tokens.any { it.isExplicit } || start?.hasMinutes == true && end?.hasMinutes == true
    val isPoint: Boolean get() = start != null && end == null && !hasOpenEnd && !isIncomplete
}

internal data class MonthsPhrase(
    override val firstRow: Int,
    override val lastRow: Int,
    val months: Set<Month>,
    val problem: Code? = null
) : Phrase

internal data class AlwaysPhrase(override val firstRow: Int, val isDaily: Boolean) : Phrase {
    override val lastRow get() = firstRow
}

internal data class DatePhrase(override val firstRow: Int, val token: DateToken, val isSince: Boolean) : Phrase {
    override val lastRow get() = firstRow
}

/** A term that stands for itself */
internal data class TermPhrase(override val firstRow: Int, val term: Term, val isCapitalized: Boolean) : Phrase {
    override val lastRow get() = firstRow
    val kind: TermKind get() = term.kind
}

/** Something that is not understood or not relevant */
internal data class OtherPhrase(override val firstRow: Int, val token: Token) : Phrase {
    override val lastRow get() = firstRow
}

/** Combines the tokens to phrases */
internal class PhraseParser(private val tokens: List<Token>) {
    private val phrases = ArrayList<Phrase>()
    private var i = 0

    fun parse(): List<Phrase> {
        while (i < tokens.size) {
            val phrase = parseDays() ?: parseMonths() ?: parseTimes() ?: parseOther()
            if (phrase != null) phrases.add(phrase)
        }
        return phrases
    }

    private fun token(index: Int): Token? = tokens.getOrNull(index)
    private fun kind(index: Int): TermKind? = (token(index) as? TermToken)?.kind
    private fun dayPart(index: Int): DayPart? = (token(index) as? TermToken)?.takeIf { it.kind == TermKind.PartOfDay }?.term?.dayPart
    private fun symbol(index: Int): Char? = (token(index) as? SymbolToken)?.char

    private fun parseOther(): Phrase? {
        val token = tokens[i++]
        return when (token) {
            is TermToken -> TermPhrase(token.row, token.term, token.isCapitalized)
            is DateToken -> DatePhrase(token.row, token, isSince = isPrecededBySince(i - 1))
            is AlwaysToken -> AlwaysPhrase(token.row, token.isDaily)
            is RowBreak -> null
            else -> OtherPhrase(token.row, token)
        }
    }

    private fun isPrecededBySince(index: Int): Boolean {
        var j = index - 1
        while (kind(j) == TermKind.Preposition) j--
        return kind(j) == TermKind.Since
    }

    /** Skip breaks between pieces of text that are next to each other */
    private fun skipCells(index: Int): Int {
        var j = index
        while (token(j) is CellBreak) j++
        return j
    }

    private fun skipCellsAndRow(index: Int): Int {
        var j = skipCells(index)
        if (token(j) is RowBreak) j = skipCells(j + 1)
        return j
    }

    private fun skipPrepositions(index: Int): Int {
        var j = index
        while (kind(j) == TermKind.Preposition) j++
        return j
    }

    //region days

    private data class DayAtom(val days: Set<SignDay>, val next: Int, val problem: Code? = null, val dayPart: DayPart? = null) {
        val single: SignDay? get() = days.singleOrNull()
    }

    private fun dayAtom(index: Int): DayAtom? {
        val token = token(index) as? TermToken ?: return null
        val day = SignDay.entries.getOrNull(token.term.value)
        val next = index + 1
        return when (token.kind) {
            TermKind.Day -> DayAtom(setOf(day!!), next, dayPart = token.term.dayPart)
            TermKind.ShortDay -> if (isShortDay(index)) DayAtom(setOf(day!!), next) else null
            TermKind.ForeignDay -> DayAtom(setOf(day!!), next, Code.LanguageUnsupported)
            TermKind.ShortForeignDay ->
                if (isTime(skipCells(next)) || isRangeToShortDay(index)) DayAtom(setOf(day!!), next, Code.LanguageUnsupported) else null
            TermKind.Daily -> DayAtom(SignDay.weekdays, next)
            TermKind.Weekend -> DayAtom(setOf(SignDay.Saturday, SignDay.Sunday), next)
            TermKind.Workdays -> DayAtom(SignDay.weekdays - SignDay.Saturday - SignDay.Sunday, next)
            TermKind.WorkdaysAmbiguous -> DayAtom(emptySet(), next, Code.DaysAmbiguous)
            else -> null
        }
    }

    private fun isRangeToShortDay(index: Int): Boolean =
        symbol(index + 1) == '-' && kind(index + 2) in shortDayKinds || symbol(index - 1) == '-' && kind(index - 2) in shortDayKinds

    /** Abbreviations like "So", "Do", "We" are also common words, so it depends on what is next to it */
    private fun isShortDay(index: Int): Boolean {
        val isConnectedToNext = symbol(index + 1)?.let { it in "-,/&+" } == true || kind(index + 1) in listKinds
        val isNextDay = isConnectedToNext && skipCellsAndRow(index + 2).let { kind(skipPrepositions(it)) in allDayKinds }
        if (!(tokens[index] as TermToken).isCapitalized) {
            val isPreviousDay = (symbol(index - 1)?.let { it in "-,/&+" } == true || kind(index - 1) in listKinds) && kind(index - 2) in allDayKinds
            return isNextDay || isPreviousDay || isTime(skipCells(index + 1))
        }

        val isAmbiguous = (tokens[index] as TermToken).term.isAmbiguous
        // "So xyz", but not "So xyz Montag"
        val isFewWords = tokens.withIndex().none { (i, token) ->
            token.row == tokens[index].row && i != index && token is TermToken && token.kind in allDayKinds
        } && tokens.count { it.row == tokens[index].row && it is WordToken } <= 2

        val next = token(index + 1)
        val isNextOk = isConnectedToNext || isTime(index + 1) || when (next) {
            null, is RowBreak, is CellBreak, is SymbolToken, is AlwaysToken -> true
            is TermToken -> next.kind in kindsAroundDays || next.kind in allDayKinds && next.isCapitalized || !isAmbiguous
            // "Mi xyz": it is a day but nothing is known about it
            is WordToken -> !isAmbiguous || isFewWords
            else -> false
        }
        val previous = token(index - 1)
        val isPreviousOk = when (previous) {
            null, is RowBreak, is CellBreak, is SymbolToken, is TimeToken, is NumberToken, is OtherNumberToken, is DateToken, is AlwaysToken -> true
            is TermToken -> previous.kind in kindsAroundDays || previous.kind in allDayKinds && previous.isCapitalized || !isAmbiguous
            // "Praxis Mo-Fr"
            is WordToken -> !isAmbiguous || isNextDay || isTime(index + 1)
            else -> false
        }
        return isNextOk && isPreviousOk
    }

    private fun parseDays(): DaysPhrase? {
        val start = i
        val isExcept = kind(i) == TermKind.Except
        val firstIndex = if (isExcept) skipPrepositions(i + 1) else i
        val first = dayAtom(firstIndex) ?: return null

        val days = LinkedHashSet(first.days)
        var problem = first.problem
        var dayPart = first.dayPart
        var atomCount = 1
        var last = first
        var next = first.next
        var isAfterRange = false
        var hasRange = false
        val excluded = HashSet<SignDay>()

        // "M0-Fr", "Die, Mi": the unknown word before was probably a day, too
        if (!isExcept && isConnectedToUnknownWord(firstIndex - 1, -1)) problem = problem ?: Code.TextSuspect
        // "| bis Freitag": the first day is missing
        if (isEndOfUnknown(firstIndex)) problem = problem ?: Code.DaysAmbiguous

        while (true) {
            // e.g. "Montagvormittag", "Montag vormittags"
            dayPart(next)?.let { dayPart = it; next++ }

            var j = skipCells(next)
            // connector may be at the start of the next row, e.g. "Montag / bis / Freitag"
            val isAtRowStart = token(j) is RowBreak
            if (isAtRowStart) j = skipCells(j + 1)
            val isWord = token(j) is TermToken

            // a wide or decorated dash is sometimes recognized as "="
            val isDash = symbol(j) == '-' || symbol(j) == '=' && dayAtom(skipCells(j + 1)) != null

            // to
            if (isDash && !isAtRowStart || kind(j) == TermKind.Until) {
                val k = if (isWord) skipCellsAndRow(j + 1) else skipCells(j + 1)
                // "Sonn- und Feiertage"
                if (symbol(j) == '-' && (kind(k) == TermKind.And || symbol(k)?.let { it in ",/&" } == true)) {
                    next = j + 1
                    continue
                }
                val end = dayAtom(k)
                if (end != null) {
                    val from = last.single
                    val to = end.single
                    if (from == null || to == null || from == SignDay.PublicHoliday || to == SignDay.PublicHoliday) {
                        problem = problem ?: Code.DaysAmbiguous
                    } else {
                        val range = from..to
                        // "Mo - Mi - Fr" may be a list, too
                        if (isAfterRange) problem = problem ?: Code.DaysAmbiguous
                        days.addAll(range)
                    }
                    problem = problem ?: end.problem
                    dayPart = dayPart ?: end.dayPart
                    isAfterRange = true
                    hasRange = true
                    last = end
                    next = end.next
                    atomCount++
                    continue
                }
                if (isConnectedToUnknownWord(j, 1)) problem = problem ?: Code.TextSuspect
                // "Montag -" at the end of a row followed by "Freitag" in the next
                if (symbol(j) == '-' && token(k) is RowBreak && dayAtom(skipCells(k + 1)) != null) {
                    problem = problem ?: Code.DaysAmbiguous
                }
                if (isAtEndOfRow(j)) problem = problem ?: Code.TextSuspect
                break
            }
            // and
            if (symbol(j)?.let { it in ",/&+" } == true || kind(j) == TermKind.And) {
                val k = skipPrepositions(skipCellsAndRow(j + 1))
                // "Mo, Di, und Mi"
                val l = if (kind(k) == TermKind.And || symbol(k) == '&') skipPrepositions(skipCells(k + 1)) else k
                val other = dayAtom(l)
                // "Mo 8-12, / Di 8-12": is a new entry if the row before has more than just days
                if (other != null) {
                    days.addAll(other.days)
                    problem = problem ?: other.problem
                    dayPart = dayPart ?: other.dayPart
                    isAfterRange = false
                    last = other
                    next = other.next
                    atomCount++
                    continue
                }
                if (isConnectedToUnknownWord(j, 1) || isAtEndOfRow(j)) problem = problem ?: Code.TextSuspect
                break
            }
            if (isAtRowStart) break
            // "Mo-Fr außer Mi 9-18"
            if (kind(j) == TermKind.Except && !isExcept) {
                val k = skipPrepositions(j + 1)
                val other = dayAtom(k)
                if (other?.single != null && other.dayPart == null && isTime(skipCells(other.next))) {
                    // "Mo-Fr 9-18, außer Mi 9-12" is not that
                    excluded.addAll(other.days)
                    next = other.next
                }
            }
            // the same day again in another language, e.g. "Montag Monday"
            val same = dayAtom(j)
            if (same != null && same.days == last.days && atomCount == 1) {
                // is always understood, no matter which language it is
                if (problem == Code.LanguageUnsupported || same.problem == Code.LanguageUnsupported) problem = null
                next = same.next
                continue
            }
            break
        }
        // "from Monday": the last day is missing
        if (!hasRange && first.single != null && kind(skipCellsBack(firstIndex - 1)) == TermKind.From) {
            problem = problem ?: Code.DaysAmbiguous
        }
        i = next
        return DaysPhrase(
            firstRow = tokens[start].row,
            lastRow = tokens[next - 1].row,
            days = days - excluded,
            isExcept = isExcept,
            exceptHolidays = SignDay.PublicHoliday in excluded,
            dayPart = dayPart,
            isSingleDay = atomCount == 1 && days.size == 1,
            problem = problem
        )
    }

    private fun isConnector(index: Int): Boolean =
        symbol(index)?.let { it in "-,/&+=" } == true || kind(index) == TermKind.And || kind(index) == TermKind.Until

    /** Whether there is a connector at [index] and an unknown word directly next to it */
    private fun isConnectedToUnknownWord(index: Int, direction: Int): Boolean {
        if (!isConnector(index)) return false
        return when (val other = token(index + direction)) {
            is WordToken -> symbol(index) == '-' || symbol(index) == '=' || other.text.length <= 4
            is TermToken -> symbol(index) in setOf('-', '=') && other.kind !in kindsAroundDays && other.kind !in allDayKinds
            else -> false
        }
    }

    /** e.g. "Saturday," at the end of a row: it should continue, but the rest has not been recognized */
    private fun isAtEndOfRow(connector: Int): Boolean =
        token(skipCells(connector + 1)).let { it == null || it is RowBreak }

    /** Whether it is e.g. "to Friday" or "- March" and there is nothing before it */
    private fun isEndOfUnknown(index: Int): Boolean {
        val directlyBefore = skipCellsBack(index - 1)
        // "to" may be in a row of its own
        val isInNextRow = token(directlyBefore) is RowBreak
        val previous = if (isInNextRow) skipCellsBack(directlyBefore - 1) else directlyBefore
        if (kind(previous) != TermKind.Until && (symbol(previous) != '-' || isInNextRow)) return false
        val beforeConnector = skipCellsBack(previous - 1)
        return when (token(beforeConnector)) {
            null, is RowBreak -> true
            else -> kind(beforeConnector) == TermKind.From && !isInNextRow
        }
    }

    private fun skipCellsBack(index: Int): Int {
        var j = index
        while (token(j) is CellBreak) j--
        return j
    }

    private operator fun SignDay.rangeTo(end: SignDay): List<SignDay> {
        val count = SignDay.weekdays.size
        val length = (end.ordinal - ordinal + count) % count
        return (0..length).map { SignDay.entries[(ordinal + it) % count] }
    }

    //endregion

    //region months

    private fun parseMonths(): MonthsPhrase? {
        val start = i
        if (kind(i) != TermKind.Month) return null
        // "may" is also an ordinary word in English
        val token = tokens[i] as TermToken
        if (!token.isCapitalized && token.term.value == Month.May.ordinal) return null

        // "von Anfang März", "ab Ende März", "ab März"
        var j = i - 1
        var problem: Code? = null
        if (kind(j) == TermKind.PartialMonth) problem = Code.DateNotExpressible
        if (kind(j) == TermKind.MonthEnd) { j--; problem = Code.DateNotExpressible }
        while (kind(j) == TermKind.Preposition) j--
        if (kind(j) == TermKind.Since || kind(j) == TermKind.Until) problem = problem ?: Code.SeasonAmbiguous
        // "24.-31. August"
        if ((token(i - 1) as? NumberToken)?.isOrdinal == true) problem = Code.DateNotExpressible

        // "Jnuar bis März", "ovember & Dezember", "| bis März"
        val connector = skipCellsBack(i - 1)
        if (isConnectedToUnknownWord(connector, -1) || isEndOfUnknown(i) ||
            isConnector(connector) && token(skipCellsBack(connector - 1)) is WordToken
        ) {
            problem = problem ?: Code.TextSuspect
        }

        val chain = mutableListOf(token.term.value)
        val months = linkedSetOf(Month.entries[token.term.value])
        var rangesInChain = 0
        var next = i + 1
        while (true) {
            var k = skipCells(next)
            val isRange = symbol(k) == '-' || kind(k) == TermKind.Until
            val isList = symbol(k)?.let { it in ",/&+" } == true || kind(k) == TermKind.And
            if (!isRange && !isList) break
            k = skipCellsAndRow(k + 1)
            var isEnd = false
            if (kind(k) == TermKind.MonthEnd) { k++; isEnd = true }
            if (kind(k) == TermKind.PartialMonth && kind(k + 1) == TermKind.Month) { k++; problem = Code.DateNotExpressible }
            if (kind(k) != TermKind.Month) {
                // "April bis 15. Oktober"
                if (isRange && token(k) is DateToken) problem = Code.DateNotExpressible
                else if (token(k) is WordToken || isRange) problem = problem ?: Code.TextSuspect
                break
            }
            val month = (tokens[k] as TermToken).term.value
            if (isRange) {
                val from = chain.last()
                val length = (month - from + 12) % 12
                for (m in 0..length) months.add(Month.entries[(from + m) % 12])
                rangesInChain++
                // "März - April - Mai - Oktober" may be a range or a list
                if (rangesInChain > 1 && length > 1) problem = problem ?: Code.SeasonAmbiguous
            } else {
                if (isEnd) problem = Code.DateNotExpressible
                months.add(Month.entries[month])
                rangesInChain = 0
            }
            chain.add(month)
            next = k + 1
        }
        i = next
        return MonthsPhrase(tokens[start].row, tokens[next - 1].row, months, problem)
    }

    //endregion

    //region times

    /** @param token null if there is no time (yet) */
    private class TimeAtom(val token: TimeToken, val next: Int, val isPlainNumber: Boolean = false)

    private fun timeAtom(index: Int): TimeAtom? {
        val token = token(index)
        return when {
            token is TimeToken -> {
                // "9:00 | Uhr"
                val clock = skipCells(index + 1)
                if (kind(clock) == TermKind.Clock) TimeAtom(token.copy(isExplicit = true), clock + 1)
                else TimeAtom(token, index + 1)
            }
            token is NumberToken -> {
                val clock = skipCells(index + 1)
                val hasClock = kind(clock) == TermKind.Clock
                val next = if (hasClock) clock + 1 else index + 1
                val digits = token.digits
                val hour = if (digits.length <= 2) digits.toInt() else digits.dropLast(2).toIntOrNull() ?: return null
                val minute = if (digits.length <= 2) 0 else digits.takeLast(2).toInt()
                if (digits.length > 4) return null
                val isValid = hour in 0..23 && minute in 0..59 || hour == 24 && minute == 0
                TimeAtom(
                    TimeToken(
                        row = token.row,
                        minutes = if (isValid) hour * 60 + minute else null,
                        hasMinutes = digits.length > 2,
                        isExplicit = hasClock,
                        isPadded = if (digits.length <= 2) isPadded(digits) else null,
                        // "800-1200" is not unusual but could also be something else
                        isSuspect = digits.length == 3 && minute !in setOf(0, 15, 30, 45),
                    ),
                    next,
                    isPlainNumber = true
                )
            }
            kind(index) == TermKind.Noon -> TimeAtom(TimeToken(token!!.row, 12 * 60, hasMinutes = true), index + 1)
            kind(index) == TermKind.Midnight -> TimeAtom(TimeToken(token!!.row, 0, hasMinutes = true), index + 1)
            kind(index) == TermKind.Half -> {
                val hour = (token(index + 1) as? NumberToken)?.digits?.toIntOrNull()?.takeIf { it in 1..24 }
                    ?: (token(index + 1) as? TimeToken)?.takeIf { !it.hasMinutes }?.minutes?.div(60)
                    ?: return null
                val clock = if (kind(index + 2) == TermKind.Clock) index + 3 else index + 2
                TimeAtom(TimeToken(token!!.row, hour * 60 - 30, hasMinutes = true), clock)
            }
            else -> null
        }
    }

    private fun isTime(index: Int): Boolean =
        token(index).let { it is TimeToken || it is AlwaysToken || it is NumberToken && !it.isOrdinal } ||
        kind(index) in timeStartKinds

    private fun isDash(index: Int) = symbol(index) == '-' || kind(index) == TermKind.Until

    private class TimeSpanAtom(val time: WrittenTime, val next: Int)

    private fun timeSpan(index: Int): TimeSpanAtom? {
        var j = index
        val prefix = kind(j).takeIf { it == TermKind.From || it == TermKind.Since || it == TermKind.Until }
        if (prefix != null) j = skipCells(j + 1)
        while (kind(j) == TermKind.Preposition) j = skipCells(j + 1)
        val start = timeAtom(j) ?: return null
        val afterStart = skipCells(start.next)

        // "bis 18 Uhr"
        if (prefix == TermKind.Until) {
            if (start.isPlainNumber && !start.token.isExplicit) return null
            return TimeSpanAtom(WrittenTime(null, start.token), start.next)
        }

        val isBetweenAnd = prefix == TermKind.From && kind(afterStart) == TermKind.And
        if (isDash(afterStart) || isBetweenAnd) {
            var k = skipCells(afterStart + 1)
            // "9:00 bis / 12:00"
            if (token(k) is RowBreak && timeAtom(skipCells(k + 1)) != null) k = skipCells(k + 1)
            while (kind(k) == TermKind.Preposition) k++
            if (kind(k) == TermKind.OpenEnd) {
                return TimeSpanAtom(WrittenTime(start.token, null, hasOpenEnd = true), k + 1)
            }
            val end = timeAtom(k)
            if (end != null) {
                val isEndOrdinal = (token(k) as? NumberToken)?.isOrdinal == true
                val isStartOrdinal = (token(j) as? NumberToken)?.isOrdinal == true
                // "1. - 14."
                if (isStartOrdinal && isEndOrdinal) return null
                return TimeSpanAtom(WrittenTime(start.token, end.token), end.next)
            }
            // "ab 15:00 Uhr - Küche ..."
            if (prefix == TermKind.Since) return TimeSpanAtom(WrittenTime(start.token, null, hasOpenEnd = true), start.next)
            if (start.isPlainNumber && !start.token.isExplicit) {
                // "Mo-Fr 9-"
                val isAfterDay = phrases.lastOrNull() is DaysPhrase
                return if (isAfterDay) TimeSpanAtom(WrittenTime(start.token, null, isIncomplete = true), afterStart + 1) else null
            }
            return TimeSpanAtom(WrittenTime(start.token, null, isIncomplete = true), afterStart + 1)
        }
        // "ab 18 Uhr", "from 6 pm"
        if (prefix == TermKind.Since) {
            return TimeSpanAtom(WrittenTime(start.token, null, hasOpenEnd = true), start.next)
        }
        if (start.isPlainNumber && !start.token.isExplicit) return null
        if (symbol(start.next) == '+') {
            return TimeSpanAtom(WrittenTime(start.token, null, hasOpenEnd = true), start.next + 1)
        }
        return TimeSpanAtom(WrittenTime(start.token, null), start.next)
    }

    private fun parseTimes(): TimesPhrase? {
        val start = i
        var dayPart = dayPart(i)
        val j = if (dayPart != null) i + 1 else i
        val first = timeSpan(j) ?: return null
        val times = mutableListOf(first.time)
        var next = first.next
        while (true) {
            var k = skipCells(next)
            dayPart(k)?.let { dayPart = it; next = k + 1; k = skipCells(next) }
            val isConnected = symbol(k)?.let { it in ",/&+;" } == true || kind(k) == TermKind.And
            if (isConnected) k = skipCells(k + 1)
            // "8-12 Uhr, nachmittags 14-18 Uhr"
            val nextDayPart = dayPart(k)
            if (nextDayPart != null) k = skipCells(k + 1)
            val other = timeSpan(k) ?: break
            dayPart = nextDayPart ?: dayPart
            times.add(other.time)
            next = other.next
        }
        i = next
        return TimesPhrase(tokens[start].row, tokens[next - 1].row, times, dayPart)
    }

    //endregion

    companion object {
        private val shortDayKinds = setOf(TermKind.ShortDay, TermKind.ShortForeignDay, TermKind.Day, TermKind.ForeignDay)
        private val allDayKinds = shortDayKinds + setOf(TermKind.Weekend, TermKind.Daily)
        private val listKinds = setOf(TermKind.And, TermKind.Until)
        private val timeStartKinds = setOf(TermKind.From, TermKind.Since, TermKind.Half, TermKind.Noon, TermKind.Midnight)
        private val kindsAroundDays = setOf(
            TermKind.Closed, TermKind.Open, TermKind.Break, TermKind.Add, TermKind.Only, TermKind.Except,
            TermKind.From, TermKind.Since, TermKind.And, TermKind.Until, TermKind.Clock,
            TermKind.PartOfDay, TermKind.AlwaysOpen, TermKind.Appointment,
            TermKind.Month, TermKind.Season, TermKind.Main, TermKind.Department, TermKind.Side, TermKind.Lunch,
            TermKind.OpenEnd, TermKind.InMonth, TermKind.Ordinal, TermKind.Preposition, TermKind.Phone, TermKind.Midnight
        )
    }
}
