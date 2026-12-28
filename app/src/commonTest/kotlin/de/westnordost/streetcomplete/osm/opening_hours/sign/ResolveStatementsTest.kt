package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignDay.*
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.Statement.Effect.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResolveStatementsTest {
    private val workdays = setOf(Monday, Tuesday, Wednesday, Thursday, Friday)

    @Test fun `days that are not mentioned are missing and days that are closed are empty`() {
        val days = plan(Statement(Open, workdays, listOf(9 to 18)), Statement(Closed, setOf(Sunday)))
        assertEquals(listOf(9 to 18), days[Monday])
        assertEquals(emptyList(), days[Sunday])
        assertTrue(Saturday !in days)
        assertTrue(PublicHoliday !in days)
    }

    @Test fun `separate times for the same day add up`() {
        val result = listOf(
            Statement(Open, setOf(Monday), listOf(8 to 12)),
            Statement(Open, setOf(Monday), listOf(14 to 18))
        ).resolve()
        assertEquals(listOf(8 to 12, 14 to 18), result.schedule!!.months[Month.January]!![Monday])
        assertTrue(result.isMerged)
    }

    @Test fun `the same statement twice is not a contradiction`() {
        val days = plan(Statement(Open, workdays, listOf(9 to 18)), Statement(Open, workdays, listOf(9 to 18)))
        assertEquals(listOf(9 to 18), days[Friday])
    }

    @Test fun `overlapping times for the same day are a contradiction`() {
        assertConflict(Statement(Open, workdays, listOf(8 to 18)), Statement(Open, setOf(Friday), listOf(8 to 12)))
    }

    @Test fun `different times for the same day in different columns are a contradiction`() {
        assertConflict(
            Statement(Open, setOf(Monday), listOf(8 to 12), column = 0),
            Statement(Open, setOf(Monday), listOf(14 to 18), column = 1)
        )
    }

    @Test fun `closed on one of several days is an exception`() {
        val days = plan(Statement(Open, workdays, listOf(9 to 18)), Statement(Closed, setOf(Wednesday)))
        assertEquals(emptyList(), days[Wednesday])
        assertEquals(listOf(9 to 18), days[Thursday])
    }

    @Test fun `closed on the only day that is open is a contradiction`() {
        assertConflict(Statement(Open, setOf(Wednesday), listOf(9 to 18)), Statement(Closed, setOf(Wednesday)))
    }

    @Test fun `only replaces other times`() {
        val days = plan(Statement(Open, workdays, listOf(8 to 18)), Statement(Replace, setOf(Friday), listOf(8 to 12)))
        assertEquals(listOf(8 to 12), days[Friday])
        assertEquals(listOf(8 to 18), days[Monday])
    }

    @Test fun `only until shortens other times`() {
        val days = plan(
            Statement(Open, workdays, listOf(8 to 12, 14 to 18)),
            Statement(ReplaceEnd, setOf(Friday), listOf(0 to 16)),
            Statement(ReplaceEnd, setOf(Wednesday), listOf(0 to 12))
        )
        assertEquals(listOf(8 to 12, 14 to 16), days[Friday])
        assertEquals(listOf(8 to 12), days[Wednesday])
    }

    @Test fun `only until without other times is incomplete`() {
        assertIssue(Code.TimeIncomplete, Statement(ReplaceEnd, setOf(Friday), listOf(0 to 16)))
    }

    @Test fun `break is subtracted`() {
        val days = plan(Statement(Open, workdays, listOf(8 to 18)), Statement(Break, emptySet(), listOf(12 to 13)))
        assertEquals(listOf(8 to 12, 13 to 18), days[Monday])
    }

    @Test fun `break that is already considered is fine`() {
        val days = plan(Statement(Open, workdays, listOf(8 to 12, 13 to 18)), Statement(Break, emptySet(), listOf(12 to 13)))
        assertEquals(listOf(8 to 12, 13 to 18), days[Monday])
    }

    @Test fun `break only applies to days that are open at that time`() {
        val days = plan(
            Statement(Open, workdays, listOf(8 to 18)),
            Statement(Open, setOf(Saturday), listOf(8 to 11)),
            Statement(Break, emptySet(), listOf(12 to 13))
        )
        assertEquals(listOf(8 to 11), days[Saturday])
    }

    @Test fun `break that sticks out is a contradiction`() {
        assertConflict(Statement(Open, workdays, listOf(8 to 18)), Statement(Break, emptySet(), listOf(17 to 19)))
        assertConflict(Statement(Open, workdays, listOf(8 to 18)), Statement(Break, emptySet(), listOf(20 to 21)))
    }

    @Test fun `season replaces only the days it mentions`() {
        val schedule = listOf(
            Statement(Open, workdays, listOf(9 to 18)),
            Statement(Open, setOf(Saturday), listOf(9 to 14)),
            Statement(Open, setOf(Saturday), listOf(9 to 12), months = setOf(Month.December))
        ).resolve().schedule!!
        assertEquals(listOf(9 to 14), schedule.months[Month.June]!![Saturday])
        assertEquals(listOf(9 to 12), schedule.months[Month.December]!![Saturday])
        assertEquals(listOf(9 to 18), schedule.months[Month.December]!![Monday])
    }

    @Test fun `overlapping seasons with different times are a contradiction`() {
        assertConflict(
            Statement(Open, workdays, listOf(9 to 18), months = setOf(Month.March, Month.April)),
            Statement(Open, workdays, listOf(9 to 19), months = setOf(Month.April, Month.May)),
        )
    }

    @Test fun `only closed is not enough`() {
        assertIssue(Code.OnlyClosed, Statement(Closed, setOf(Monday)))
    }

    @Test fun `night before a holiday is ambiguous`() {
        assertIssue(
            Code.HolidayNightAmbiguous,
            Statement(Open, SignDay.weekdays, listOf(20 to 26)),
            Statement(Open, setOf(PublicHoliday), listOf(20 to 22))
        )
    }

    private fun plan(vararg statements: Statement): Map<SignDay, List<OpenSpan>> {
        val result = statements.toList().resolve()
        assertEquals(emptyList(), result.issues)
        // the same every month
        return result.schedule!!.months.values.distinct().single()
    }

    private fun assertConflict(vararg statements: Statement) = assertIssue(Code.RulesConflict, *statements)

    private fun assertIssue(code: Code, vararg statements: Statement) {
        val result = statements.toList().resolve()
        assertNull(result.schedule)
        assertEquals(setOf(code), result.issues.map { it.code }.toSet())
    }

    private infix fun Int.to(end: Int) = OpenSpan(this * 60, end * 60)
}
