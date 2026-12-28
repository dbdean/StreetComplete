package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours

/** What has been understood of a sign. Only [Hours] and [AlwaysOpen] are safe to be filled in. */
sealed interface SignResult {
    /** These are the opening hours, as they will be displayed in and written by the editor */
    data class Hours(val hours: HierarchicOpeningHours, val notes: List<SignNote>) : SignResult

    data class AlwaysOpen(val notes: List<SignNote>) : SignResult

    /** There may be opening hours on the sign, but they are ambiguous, incomplete or can't be
     *  displayed in the editor */
    data class Unclear(val issues: List<SignIssue>) : SignResult

    /** Nothing on the sign looks like opening hours */
    data object NoHours : SignResult

    /** No text at all */
    data object Empty : SignResult
}

/** Why the opening hours can't be filled in and which [rows] of the sign are to blame for this */
data class SignIssue(val code: Code, val rows: Set<Int> = emptySet()) {
    /** The [id]s are those of the specification shared with the OsmOpeningHours browser tool */
    enum class Code(val id: String) {
        DaysMissing("days_missing"),
        TimesMissing("times_missing"),
        TimeIncomplete("time_incomplete"),
        TimeAmbiguous("time_ambiguous"),
        TimeInvalid("time_invalid"),
        TimeApproximate("time_approximate"),
        DaysAmbiguous("days_ambiguous"),
        SeasonAmbiguous("season_ambiguous"),
        RulesConflict("rules_conflict"),
        HolidayNightAmbiguous("day_scope_ambiguous"),
        SelectorUnsupported("selector_unsupported"),
        OnlyClosed("only_closed"),
        AreaUnclear("area_unclear"),
        TextSuspect("ocr_suspect"),
        LanguageUnsupported("language_unsupported"),
        AppointmentOnly("appointment_only"),
        LayoutAmbiguous("layout_ambiguous"),
        /** the editor can't display single dates and years */
        DateNotExpressible("not_expressible"),
        /** the editor can't display e.g. first Sunday in the month, school holidays, every other week */
        DaysNotExpressible("not_expressible"),
        /** the editor can't display comments, e.g. by appointment, in good weather */
        CommentNotExpressible("not_expressible"),
        NotExpressible("not_expressible"),
        TooLong("value_too_long"),
        Mismatch("mismatch"),
    }
}

/** Something the user should know about opening hours that have been filled in */
sealed interface SignNote {
    /** These weekdays are not mentioned on the sign. Not mentioned means closed for data consumers */
    data class DaysUnmentioned(val days: Set<SignDay>) : SignNote
    /** On public holidays, the hours of the weekday apply */
    data object HolidaysUnmentioned : SignNote
    /** There are times for something else on the sign, e.g. for the kitchen */
    data class OtherAreaIgnored(val rows: Set<Int>) : SignNote
    /** Different times for the same day have been combined */
    data object RulesMerged : SignNote
    /** According to the sign, the opening hours apply since this (past) date */
    data class ValidSince(val rows: Set<Int>) : SignNote
    /** It closes after midnight, unless the first digit has not been recognized, e.g. "11:00-2:00"
     *  for "11:00-22:00" */
    data class ClosesAfterMidnight(val rows: Set<Int>) : SignNote
    /** An unusual but unambiguous notation of the time */
    data class UnusualNotation(val rows: Set<Int>) : SignNote
}
