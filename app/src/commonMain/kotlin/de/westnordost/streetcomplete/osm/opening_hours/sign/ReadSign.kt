package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import de.westnordost.streetcomplete.util.ocr.RecognizedText
import kotlinx.datetime.LocalDate

/** From rows of text to opening hours, or the reasons why there are none.
 *
 *  Opening hours are only returned if there is no doubt about anything on the sign and what the
 *  editor will write into the tag has been verified to mean the same. */
fun readSignRows(rows: List<SignRow>, vocabulary: Vocabulary, today: LocalDate?): SignResult {
    if (rows.all { it.text.isBlank() }) return SignResult.Empty

    val reading = rows.interpret(vocabulary, today)
    if (reading.issues.isNotEmpty()) return SignResult.Unclear(reading.issues)
    if (reading.statements.isEmpty()) return SignResult.NoHours

    val resolved = reading.statements.resolve()
    val schedule = resolved.schedule ?: return SignResult.Unclear(resolved.issues)

    val notes = buildList {
        addAll(reading.notes)
        val days = schedule.months.values.flatMapTo(HashSet()) { it.keys }
        val unmentioned = SignDay.weekdays - days
        if (unmentioned.isNotEmpty()) add(SignNote.DaysUnmentioned(unmentioned))
        if (SignDay.PublicHoliday !in days) add(SignNote.HolidaysUnmentioned)
        if (resolved.isMerged) add(SignNote.RulesMerged)
    }

    if (schedule.isAlwaysOpen()) return SignResult.AlwaysOpen(notes)

    val allRows = reading.statements.flatMapTo(LinkedHashSet()) { it.rows }
    val hours = schedule.toHierarchicOpeningHours()
        ?: return SignResult.Unclear(listOf(SignIssue(Code.NotExpressible, allRows)))
    if (hours.isTooLong()) return SignResult.Unclear(listOf(SignIssue(Code.TooLong, allRows)))
    if (!hours.toOpeningHours().toString().meansTheSameAs(schedule)) {
        return SignResult.Unclear(listOf(SignIssue(Code.Mismatch, allRows)))
    }
    return SignResult.Hours(hours, notes)
}

/** The text on a sign, [rows] from top to bottom, and what has been understood of it */
data class SignReadout(val rows: List<SignRow>, val result: SignResult)

/** Read the opening hours from the texts recognized in a photo of a sign */
fun readSign(texts: List<RecognizedText>, vocabulary: Vocabulary, today: LocalDate?): SignReadout {
    val rows = texts.toSignRows(vocabulary)
    return SignReadout(rows, readSignRows(rows, vocabulary, today))
}
