package de.westnordost.streetcomplete.osm.opening_hours

import de.westnordost.osm_opening_hours.model.ClockTime
import de.westnordost.osm_opening_hours.model.TimeSpan
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.osm_opening_hours.parser.toOpeningHoursOrNull
import de.westnordost.streetcomplete.osm.opening_hours.sign.meansTheSameAs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpeningHoursParserAndGeneratorTest {

    @Test fun `reject invalid or unsupported syntax`() {
        reject("gibberish")

        reject("Mo 09:00") // time points

        reject("Mo-Fr 09:00-18:30 \"comment text\"") // comments
        reject("08:00-11:00 || 10:00-11:00") // with fallback

        reject("8095652114") // issue #26 in OpeningHoursParser is not crashing parser

        reject("2000 Mo 09:00-18:30") // years
        reject("2000+ Mo 09:00-18:30") // years+
        reject("2000-2044 Mo 09:00-18:30") // year ranges
        reject("2000-2044/8 Mo 09:00-18:30") // year ranges with lap years

        reject("week 01 Mo 06:00-11:30") // week indexing
        reject("week 01,03 Mo 06:00-11:30") // weeks
        reject("week 01-51 Mo 06:00-11:30") // week range indexing
        reject("week 01-51/4 Mo 06:00-11:30") // week range with lap weeks

        reject("Tu-Fr 08:00-10:00; Mo unknown") // unknown modifier
        reject("Mo 09:00-20:00; PH open") // open only accepted with times
        reject("Mo 09:00-20:00 open \"a comment\"") // open only accepted with times
        reject("Mo 09:00-20:00; PH off \"a comment\"") // no comments supported
        reject("Mo 09:00-20:00; PH closed \"a comment\"") // no comments supported

        reject("Mo-Fr") // just weekdays
        reject("PH") // just holidays

        // dates, months, months ranges
        reject("Jan-Dec") // month range, without hours range
        reject("Jun+: Mo 08:30-09:00") // extended ranges for dates
        reject("Jun +Fr: Mo 08:30-09:00") // and all that other stuff...
        reject("Jun -Fr: Mo 08:30-09:00")
        reject("Jun +Fr +4 days: Mo 08:30-09:00")
        reject("Jun 5: Mo 08:30-09:00")
        reject("easter: Mo 08:30-09:00")
        reject("Jul 01-Sep 19 Th 17:30-19:30") // date range not limited to months
        reject("Jul 01-Sep 30 Th 17:30-19:30") // date range with explicit days

        // holidays
        reject("SH 08:00-10:00") // school holiday
        reject("PH Mo 08:00-10:00") // ph on mondays
        reject("PH +5 days 08:00-10:00") // ph with offset
        reject("PH,SH 08:00-10:00") // holiday sequence
        reject("Mo[1] 09:00-18:30") // first monday within month
        reject("Mo +2 days 10:00-12:00") // day offsets

        reject("Mo sunrise-sunset") // event based
        reject("Mo 9:00-sunset") // event based
        reject("Mo sunrise-18:00") // event based
        reject("Mo 10:00-16:00/90") // intervals

        // rules overriding earlier rules
        reject("Th 17:30-19:30; Th 20:00-22:00")
        reject("Mo-Th 17:30-19:30; Mo-Th 10:00-12:00")
        reject("PH 08:00-20:00; PH 10:00-12:00")
        reject("Mo-Th 17:30-19:30; Tu-Su 10:00-12:00")
        reject("Mo-Th 17:30-19:30; Tu 20:00-21:00")
        reject("Oct Mo 08:30-08:31;Oct Mo 18:30-18:40")
        reject("Jan-Feb Mo 08:30-08:31;Oct-Jan Mo 08:30-10:30")
        reject("Th 17:30-19:30, Th 20:00-22:00; Th 01:00-02:00")

        // looping into next day
        reject("Mo-We 20:00-02:00; Th 08:00-16:00")

        // partially month based
        reject("Th 17:30-19:30; Jul-Sep: Mo 17:00-19:00")
        reject("Jul-Sep: Mo 17:00-19:00; Th 17:30-19:30")
    }

    @Test fun `reject rules that are currently not supported but can be reasonably added`() {
        reject("24/7")
        reject("\"some comment\"")
    }

    @Test fun `accepted valid and supported rule`() {
        // time points
        accept("Mo 09:00", allowTimePoints = true)
        // without explicit days of week
        accept("09:00-20:00")
        // simple weekday + time range
        accept("Mo 09:00-20:00")
        accept("Mo: 09:00-20:00", "Mo 09:00-20:00")
        accept("Mo 09:35-20:35")
        accept("Mo 00:00-24:00")
        accept("Mo 10:00-08:00")
        accept("Mo 09:00-20:00 open", "Mo 09:00-20:00")
        accept("Mo 10:00-32:00", "Mo 10:00-08:00")
        accept("Mo 5:00-9:00", "Mo 05:00-09:00")
        accept("Mo 09:00 to 20:00", "Mo 09:00-20:00")
        accept("Mo 09h00-20h00", "Mo 09:00-20:00")
        accept("Mo 09.00-20.00", "Mo 09:00-20:00")
        accept("Mo 9AM-8PM", "Mo 09:00-20:00")
        accept("mo 9h30am to 8h30pm", "Mo 09:30-20:30")
        accept("Mo 5-9", "Mo 05:00-09:00")
        accept("Mon 08:00-18:00", "Mo 08:00-18:00")
        accept("Di 08:00-18:00", "Tu 08:00-18:00")
        accept("Mo       09:00    -   20:00", "Mo 09:00-20:00")
        // time range with open end
        accept("Mo 06:00+")
        accept("Mo 06:00-06:00+")
        accept("Mo 06:00-18:00+")
        // multiple time ranges
        accept("Mo 08:00-12:00,13:00-14:00")
        accept("Mo 08:00-12:00,13:00-14:00,14:00-18:00")
        accept("Mo 08:00-12:00,10:00-16:00")
        // time range wrapping the day
        accept("Mo 06:00-03:00")
        // weekdays and PH
        accept("PH 08:00-10:00")
        accept("PH,Mo-Th 08:00-10:00", "Mo-Th,PH 08:00-10:00")
        accept("Mo-Th,PH 08:00-10:00")
        // weekday ranges
        accept("Mo-Th 08:00-10:00")
        accept("Th-Tu 08:00-10:00")
        accept("Th    -     Tu 08:00   -   10:00", "Th-Tu 08:00-10:00")
        accept("Mo  ,   Tu   08:00  -  10:00", "Mo,Tu 08:00-10:00")
        accept("Mo-Tu 08:00-10:00")
        // multiple weekday ranges
        accept("Mo,We,Fr,Sa 08:00-10:00")
        // with date range
        accept("Jun Th 17:30-19:30", "Jun: Th 17:30-19:30")
        accept("Jun: Th 17:30-19:30")
        accept("Jul-Sep: Mo 17:00-19:00")
        accept("Sep-Feb: Mo 17:00-19:00")
        accept("Jan-Feb: Mo 17:00-19:00")
        // multiple date ranges
        accept("Mar,Oct: Mo-Su 07:00-18:00")
        accept("Apr,Oct-Feb: Mo-Su 07:00-18:00")
        accept("Jun-Jul,Nov-Dec: Mo 08:30-09:00")

        // all together now
        accept("Jun,Sep-Feb: Mo-We,Fr,Sa,PH 15:00-18:00,20:00-02:00+")
    }

    @Test fun `accepted valid and supported rules`() {
        accept("Mo-We 09:00-20:00; Th 08:00-16:00")
        accept("Mo 09:00-20:00; Su 10:00-11:00; Tu 09:00-20:00")
        // months
        accept("Jun: Th 17:30-19:30; Jul-Sep: Mo 17:00-19:00")
        accept("Jun: Th 17:30-19:30; Jun: Fr 10:30-20:30; Jul-Sep: Mo 17:00-19:00")
        accept("Jun: Th 17:30-19:30; Jun: Fr 10:30-20:30; Jul-Sep: Mo 17:00-19:00; Oct: Mo 22:00-23:00")
        accept("Mar-Oct: Tu-Su 10:30-18:00; Mar-Oct: Mo 10:30-14:00; Nov-Dec: Tu-Su 11:00-17:00; Nov-Dec: Mo 11:00-14:00")
        // use ";" if weekdays don't collide
        accept("Su-Tu 09:00-12:00; We-Sa 10:10-10:11")
        accept("Sa-Tu 09:00-12:00; We-Fr 10:10-10:11")
        accept(
            "Mo-We 09:00-20:00, Th 08:00-16:00",
            "Mo-We 09:00-20:00; Th 08:00-16:00"
        )
        accept(
            "Mo 09:00-20:00, Su 10:00-11:00, Tu 09:00-20:00",
            "Mo 09:00-20:00; Su 10:00-11:00; Tu 09:00-20:00"
        )
        accept(
            "Mo-Fr 07:30-18:00, Sa-Su 09:00-18:00",
            "Mo-Fr 07:30-18:00; Sa-Su 09:00-18:00"
        )
        accept(
            "Mo 17:30-19:30, Th 17:00-19:00",
            "Mo 17:30-19:30; Th 17:00-19:00"
        )
        accept("Mo-Sa 07:00-20:00; PH 07:00-07:05")
        // use ";" if weekdays don't collide for months-rules
        accept("Jun: Mo 17:30-19:30; Jul-Sep: Mo 17:00-19:00")
        accept(
            "Jun Mo 17:30-19:30, Jul-Sep Mo 17:00-19:00",
            "Jun: Mo 17:30-19:30; Jul-Sep: Mo 17:00-19:00"
        )
        accept("Jun: Th 17:30-19:30; Jun: Fr 10:30-20:30; Jul-Sep: Th 17:00-19:00")
        accept(
            "Jun Th 17:30-19:30, Jun Fr 10:30-20:30; Jul-Sep Th 17:00-19:00",
            "Jun: Th 17:30-19:30; Jun: Fr 10:30-20:30; Jul-Sep: Th 17:00-19:00"
        )
        // use "," if weekdays collide
        accept("Mo-We 09:00-12:00, Tu 16:00-18:00")
        accept("Mo-We 09:00-20:00, We-Fr 21:00-22:00")
        accept(
            "Mo-Sa 07:00-20:00, PH,Sa 22:00-23:00",
            "Mo-Sa 07:00-20:00, Sa,PH 22:00-23:00"
        )
        accept(
            "Mo-We 09:00-12:00, Tu 16:00-18:00; Sa 12:00-18:00",
            "Mo-We 09:00-12:00, Tu 16:00-18:00, Sa 12:00-18:00"
        )
        // use "," if weekdays collide for months-rules
        accept("Jun: Th 17:30-19:30, Jun-Aug: Th 10:30-14:30")
        accept("Dec-Jun: Th 17:30-19:30, Jun-Aug: Th 10:30-14:30")
        accept(
            "Jun Th 17:30-19:30; Jun Fr 10:30-20:30; Jul-Sep Mo 17:00-19:00, Jul-Sep Mo,Tu 22:00-23:00",
            "Jun: Th 17:30-19:30, Jun: Fr 10:30-20:30, Jul-Sep: Mo 17:00-19:00, Jul-Sep: Mo,Tu 22:00-23:00"
        )
        // merging consecutive rules with same days
        accept(
            "Mo 09:00-20:00, Mo 21:00-22:00",
            "Mo 09:00-20:00,21:00-22:00"
        )
        accept(
            "Mo-Fr 09:00-20:00, Mo-Fr 21:00-22:00",
            "Mo-Fr 09:00-20:00,21:00-22:00"
        )
        accept(
            "Mo-Fr,Su,PH 09:00-20:00, Mo-Fr,Su,PH 21:00-22:00",
            "Mo-Fr,Su,PH 09:00-20:00,21:00-22:00"
        )
        accept(
            "Jun Th 17:30-19:30, Jun Th 10:30-14:30",
            "Jun: Th 17:30-19:30,10:30-14:30"
        )
        accept(
            "Jun Th 17:30-19:30, Jun Th 10:30-14:30; Jul Mo 08:30-11:00",
            "Jun: Th 17:30-19:30,10:30-14:30; Jul: Mo 08:30-11:00"
        )
        // looping into next day
        accept("Mo-We 20:00-02:00, Th 08:00-16:00")
        // off rules
        accept("Tu-Fr 08:00-10:00; Mo off")
        accept("Tu-Fr 08:00-10:00; Sa-Mo off")
        accept(
            "Tu-Fr 08:00-10:00; Mo closed",
            "Tu-Fr 08:00-10:00; Mo off"
        )
        accept("Mo-Fr 08:00-18:00; PH off")
        accept(
            "Tu-Fr 08:00-10:00; Mo closed",
            "Tu-Fr 08:00-10:00; Mo off"
        )
        accept("Tu-Fr 08:00-10:00, We 12:00-18:00; Mo off")
        accept("Tu-Fr 08:00-10:00; Sa 12:00-18:00; Mo,PH off")
        accept(
            "Tu-Fr 08:00-10:00; Mo off, We 12:00-18:00",
            "Tu-Fr 08:00-10:00, We 12:00-18:00; Mo off"
        )
        accept(
            "Tu-Fr 08:00-10:00; Mo off, We 12:00-18:00; PH off",
            "Tu-Fr 08:00-10:00, We 12:00-18:00; Mo off; PH off"
        )
        accept("Mo-Fr 08:00-10:00; We off") // off rules do not collide
        // off rules moved to back
        accept(
            "PH off; Mo-Fr 08:00-18:00",
            "Mo-Fr 08:00-18:00; PH off"
        )
        // off rules are always overwriting
        accept(
            "PH off, Mo-Fr 08:00-18:00",
            "Mo-Fr 08:00-18:00; PH off"
        )
    }

    @Test fun `days off do not close holidays or cut nights short`() {
        // Easter Monday is open
        accept("Mo off; Tu-Sa 10:00-18:00; Su,PH 11:30-22:00")
        accept(
            "Tu-Sa 10:00-18:00; Su,PH 11:30-22:00; Mo off",
            "Mo off; Tu-Sa 10:00-18:00; Su,PH 11:30-22:00"
        )
        // open until 2 on Saturday
        accept("Sa off; Fr 20:00-02:00")
        accept("Fr 20:00-02:00; Sa off", "Sa off; Fr 20:00-02:00")
        // likewise, with open end
        accept("Tu off; Mo 15:00+")
        // but not if it ends at midnight
        accept("Fr 20:00-24:00; Sa off")
        // both
        accept(
            "Fr 20:00-02:00; PH 10:00-12:00; Mo,Sa off",
            "Mo,Sa off; Fr 20:00-02:00; PH 10:00-12:00"
        )
        // holidays being off is not affected
        accept(
            "Fr 20:00-02:00; Sa,PH off",
            "Sa off; Fr 20:00-02:00; PH off"
        )
    }

    @Test fun `days off that precede are removed from other rules`() {
        accept(
            "Mo-Fr 08:00-18:00; We off; PH 10:00-12:00",
            "We off; Mo,Tu,Th,Fr 08:00-18:00; PH 10:00-12:00"
        )
        accept(
            "Mo-Fr 20:00-02:00; We off",
            "We off; Mo,Tu,Th,Fr 20:00-02:00"
        )
        accept(
            "20:00-02:00; We off",
            "We off; Th-Tu 20:00-02:00"
        )
        accept(
            "We,PH 10:00-12:00; We off",
            "We off; PH 10:00-12:00"
        )
        // additive because the last night in June may extend into a Wednesday
        accept(
            "Jan-Dec: Mo-We 20:00-02:00; Jul: Tu off",
            "Jul: Tu off; Aug-Jun: Mo-We 20:00-02:00, Jul: Mo,We 20:00-02:00"
        )
    }

    @Test fun `days off in seasonal opening hours`() {
        accept("Apr-Sep: Mo off; Apr-Sep: Tu-Sa 10:00-18:00; Apr-Sep: Su,PH 11:00-22:00; Oct-Mar: Sa,Su 10:00-18:00; Oct-Mar: PH off")
        // the night from the 30th of September to the 1st of October
        accept(
            "Apr-Sep: Mo-Su 20:00-02:00; Oct-Mar: Mo-Fr 20:00-02:00; Oct-Mar: Sa,Su off",
            "Oct-Mar: Sa,Su off; Apr-Sep: Mo-Su 20:00-02:00, Oct-Mar: Mo-Fr 20:00-02:00"
        )
        accept(
            "Apr-Sep: Mo-Su 18:00-02:00; Oct-Mar: Mo-Su 20:00-02:00",
            "Apr-Sep: Mo-Su 18:00-02:00, Oct-Mar: Mo-Su 20:00-02:00"
        )
    }

    @Test fun `times on holidays replace those of the weekday`() {
        accept(
            "PH 10:00-12:00; Mo-Fr 08:00-18:00",
            "Mo-Fr 08:00-18:00; PH 10:00-12:00"
        )
        accept(
            "Mo-Fr 08:00-12:00, We 14:00-18:00, PH 10:00-12:00",
            "Mo-Fr 08:00-12:00, We 14:00-18:00; PH 10:00-12:00"
        )
        accept(
            "Fr 08:00-18:00, Sa 20:00-02:00, Su,PH 10:00-12:00",
            "Fr 08:00-18:00, Sa 20:00-02:00, Su 10:00-12:00; PH 10:00-12:00"
        )
        accept(
            "Mo-Fr 08:00-18:00, Su,PH 10:00-12:00, PH 14:00-16:00",
            "Mo-Fr 08:00-18:00; Su,PH 10:00-12:00, PH 14:00-16:00"
        )
        // explicitly not in addition to the times of the weekday
        accept(
            "Mo-Fr 08:00-12:00, We 14:00-16:00; PH 14:00-16:00, PH 17:00-18:00",
            "Mo-Fr 08:00-12:00, We 14:00-16:00; PH 14:00-16:00,17:00-18:00"
        )
    }

    @Test fun `times on holidays in addition to those of the weekday stay in addition`() {
        // on a holiday on a weekday, it is also open 08:00-12:00
        val additional = "Mo-Fr 08:00-12:00, We,PH 14:00-16:00, PH 17:00-18:00"
        accept(additional)
        accept("PH 17:00-18:00, Mo-Fr 08:00-12:00, We,PH 14:00-16:00", additional)
        accept("We,PH 14:00-16:00, Mo-Fr 08:00-12:00, PH 17:00-18:00")
        accept(
            "Mo-Fr 08:00-12:00, We,PH 14:00-16:00, Su,PH 10:00-11:00",
            "Mo-Fr 08:00-12:00, We,PH 14:00-16:00, Su 10:00-11:00, PH 10:00-11:00"
        )
        for (oh in listOf(additional, "Mo-Fr 08:00-12:00, We,PH 14:00-16:00, Su,PH 10:00-11:00")) {
            assertTrue(oh.meansTheSameAs(parseAndGenerate(oh, false)!!), oh)
        }
        // if it was to replace the others, the editor could not display it
        reject("Mo-Fr 08:00-12:00, We,PH 14:00-16:00; PH 17:00-18:00")
        // only concerns the same months
        accept("Jan: Mo-Sa 07:00-20:00, Jan: Sa,PH 22:00-23:00; Feb: Mo-Fr 08:00-12:00; Feb: PH 10:00-12:00",
            "Jan: Mo-Sa 07:00-20:00, Jan: Sa,PH 22:00-23:00, Feb: Mo-Fr 08:00-12:00; Feb: PH 10:00-12:00")
    }

    @Test fun `daily times are not understood as additional times of another weekday`() {
        accept(
            "Fr 18:00-20:00, Mo-Su 08:00-12:00",
            "Fr 18:00-20:00, Mo-Su 08:00-12:00"
        )
        val hours = HierarchicOpeningHours(listOf(Months(emptyList(), listOf(
            Weekdays(listOf(Weekday.Friday), emptyList(), Times(listOf(TimeSpan(ClockTime(18), ClockTime(20))))),
            Weekdays(emptyList(), emptyList(), Times(listOf(TimeSpan(ClockTime(8), ClockTime(12)))))
        ))))
        assertEquals("Fr 18:00-20:00, Mo-Su 08:00-12:00", hours.toOpeningHours().toString())
    }

    @Test fun `separate PH rule operator preserved when only times change`() {
        val commaOriginal = "Mo-Fr 08:00-12:00, We 14:00-16:00, PH 17:00-18:00"
        val commaEdited = "Mo-Fr 08:00-13:00, We 14:00-16:00, PH 17:00-18:00"
        val semiOriginal = "Mo-Fr 08:00-12:00, We 14:00-16:00; PH 17:00-18:00"
        val semiEdited = "Mo-Fr 08:00-13:00, We 14:00-16:00; PH 17:00-18:00"

        fun withPrevious(original: String, edited: String) =
            parse(edited, false)!!.toOpeningHours(original).toString()

        assertTrue(withPrevious(commaOriginal, commaEdited).meansTheSameAs(commaEdited))
        assertTrue(withPrevious(semiOriginal, semiEdited).meansTheSameAs(semiEdited))
        assertEquals(", PH 17:00-18:00", withPrevious(commaOriginal, commaEdited).substringAfter("We 14:00-16:00"))
        assertEquals("; PH 17:00-18:00", withPrevious(semiOriginal, semiEdited).substringAfter("We 14:00-16:00"))
    }

    @Test fun `codex review comparison cases keep meaning when tagging with previous value`() {
        val cases = listOf(
            "Mo-Fr 08:00-12:00, PH 17:00-18:00",
            "Mo-Fr 08:00-12:00; PH 17:00-18:00",
            "Mo-Fr 08:00-12:00, We 14:00-16:00, PH 17:00-18:00",
            "Mo-Fr 08:00-12:00, We 14:00-16:00; PH 17:00-18:00",
            "Mo-Fr 08:00-12:00, We 14:00-16:00; PH 14:00-16:00, PH 17:00-18:00",
            "Mo-Fr 08:00-12:00; Su,PH 10:00-11:00, PH 17:00-18:00",
        )
        for (oh in cases) {
            val edited = oh.replace("08:00-12:00", "08:00-13:00")
            val generated = parse(edited, false)!!.toOpeningHours(oh).toString()
            assertTrue(generated.meansTheSameAs(edited), "$oh -> $generated")
        }
        for (oh in cases) {
            val model = parse(oh, false)!!
            val roundTrip = model.toOpeningHours(oh).toString()
            assertTrue(roundTrip.meansTheSameAs(oh), roundTrip)
        }
    }

    @Test fun `confirmed opening hours keep their meaning`() {
        // these would mean something else if they were reordered
        for (oh in listOf(
            "PH off; Mo-Fr 08:00-18:00",
            "Fr 20:00-02:00; Sa off",
            "Mo-Fr 08:00-18:00, PH 10:00-12:00",
            "24/7",
        )) {
            assertEquals(oh, oh.toConfirmedOpeningHours())
        }
        // only syntax is corrected
        assertEquals("PH off; Tu 08:00-18:00", "PH off; Di 8-18".toConfirmedOpeningHours())
        assertEquals("gibberish", "gibberish".toConfirmedOpeningHours())
    }

    private fun parseAndGenerate(oh: String, allowTimePoints: Boolean): String? =
        oh.toOpeningHoursOrNull(lenient = true)
            ?.toHierarchicOpeningHours(allowTimePoints)
            ?.toOpeningHours()?.toString()

    private fun parse(oh: String, allowTimePoints: Boolean): HierarchicOpeningHours? =
        oh.toOpeningHoursOrNull(lenient = true)
            ?.toHierarchicOpeningHours(allowTimePoints)

    @Test fun `isValidButUnrepresentableOpeningHours`() {
        assertFalse("Mo-Fr 08:00-18:00; PH off".isValidButUnrepresentableOpeningHours())
        assertTrue("24/7".isValidButUnrepresentableOpeningHours())
        assertFalse("not valid at all".isValidButUnrepresentableOpeningHours())
    }

    private fun reject(oh: String, allowTimePoints: Boolean = false) {
        assertNull(parse(oh, allowTimePoints))
    }

    private fun accept(oh: String, result: String = oh, allowTimePoints: Boolean = false) {
        assertEquals(result, parseAndGenerate(oh, allowTimePoints))
    }
}
