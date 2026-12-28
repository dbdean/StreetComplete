package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code.*
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlin.test.assertNull

/** In addition to the shared cases, texts as they are found on photographed signs */
class ReadSignTextTest {

    @Test fun `days and times`() {
        assertValue("Mo-Fr 08:00-12:00,14:00-18:00; Sa 09:00-13:00", "Mo-Fr 8-12 Uhr u. 14-18 Uhr, Sa 9-13 Uhr")
        assertValue("Mo-Fr 08:00-12:00,13:00-17:00", "Mo.-Fr. 8.00-12.00 Uhr\n13.00-17.00 Uhr")
        assertValue("Mo,Th 08:00-12:00; Tu,Fr 14:00-18:00", "Mo + Do 8-12 Uhr, Di + Fr 14-18 Uhr")
        assertValue("Mo-Fr 07:00-19:00; Sa 07:00-14:00; Su 08:00-11:00",
            "Montag bis Freitag 7 bis 19 Uhr Samstag 7 bis 14 Uhr Sonntag 8 bis 11 Uhr")
        assertValue("Mo-Fr 08:00-12:00,14:00-18:00", "Mo-Fr 800-1200 Uhr und 1400-1800 Uhr")
        assertValue("Mo-Fr 09:30-12:00,14:00-18:30", "Mo–Fr: 9³⁰–12⁰⁰ und 14⁰⁰–18³⁰")
        assertValue("Mo-Su 09:00-12:00", "MO=SO\n09:00-12:00 Uhr")
        assertValue("Mo-Sa 10:00-20:00; Su 12:00-18:00; PH 11:00-16:00", "Mon-Sat 10am-8pm\nSun 12-6pm\nBank holidays 11am-4pm")
        assertValue("Mo-Su 00:00-06:00,22:00-24:00", "täglich 0-6 Uhr und 22-24 Uhr")
        assertValue("Mo-Su 17:00-02:00", "täglich 17:00-2:00 Uhr")
        assertValue("Mo,Tu 09:00-17:00", "Montag/Monday 9-17 Uhr\nDienstag/Tuesday 9-17 Uhr")
    }

    @Test fun `days and times in separate rows`() {
        assertValue("Mo-Fr 08:00-12:00,13:00-17:00; Sa 08:00-12:00",
            "Öffnungszeiten\nMo - Fr\n8:00 - 12:00\n13:00 - 17:00\nSa\n8:00 - 12:00")
        assertValue("Mo-Fr 07:00-19:00; Sa,Su,PH 08:00-20:00",
            "ungszeiten:\nMontag bis Freitag\n07:00 Uhr - 19:00 Uhr\nSamstag, Sonn- u. Feiertage\n08:00 Uhr - 20:00 Uhr")
        assertValue("Mo-Sa 06:00-20:00", "von Montag bis Samstag\nvon 06:00 - 20:00 Uhr\ngeöffnet.")
    }

    @Test fun `open 24 hours`() {
        assertIs<SignResult.AlwaysOpen>(readSignText("täglich 0-24 Uhr"))
        assertIs<SignResult.AlwaysOpen>(readSignText("24/7"))
        assertIs<SignResult.AlwaysOpen>(readSignText("24 Stunden geöffnet"))
    }

    @Test fun `video surveillance is not opening hours`() {
        assertValue("Mo-Fr 08:00-18:00; Sa 09:00-14:00", "Mo-Fr 8-18 Uhr\nSa 9-14 Uhr\n24h Videoüberwachung")
        assertNoValue("24h Videoüberwachung")
        assertNoValue("Täglich 24 Stunden Videoüberwachung")
    }

    @Test fun `closed days`() {
        assertValue("Mo-Fr 09:00-18:00; Sa 09:00-13:00; Su,PH off",
            "Mo-Fr 09:00 - 18:00\nSa 09:00 - 13:00\nSo geschlossen\nFeiertage geschlossen")
        assertValue("Tu-Su 11:30-14:00,17:30-23:00; Mo off", "Mo geschlossen, Di-So 11.30-14.00 und 17.30-23.00 Uhr")
        assertValue("Mo,Tu,Th,Fr 08:00-18:00; We off", "Mo-Fr 8-18 Uhr\nMi geschl.")
        assertValue("Tu-Su 10:00-18:00", "täglich außer montags 10-18 Uhr")
        assertValue("Mo-Sa 08:00-20:00", "Täglich geöffnet von 8 bis 20 Uhr außer sonntags")
        assertValue("Mo-Su 10:00-18:00; PH off", "Täglich außer feiertags 10-18 Uhr")
        assertValue("Tu-Su 10:00-18:00; Mo off", "Tuesday - Sunday 10 am - 6 pm\nMonday closed")
        assertIssue(TimeAmbiguous, "Mo-Fr 8-18\nMi nachmittags geschlossen")
        assertValue("Mo,Tu,Th,Fr 08:00-18:00", "Mo-Fr 8-18 Uhr außer Mittwoch")
        assertIssue(TimeAmbiguous, "Mo-Fr 8-18 Uhr außer Mittwoch nachmittags")
        assertIssue(TimeAmbiguous, "Mo-Fr 8-18 Uhr außer Mittwoch vormittags")
        assertIssue(TimeAmbiguous, "Mo-Fr außer Mittwochnachmittag 8-18 Uhr")
    }

    @Test fun `lunch break`() {
        assertValue("Mo 11:00-14:00,15:00-19:00; Tu,We 08:00-14:00,15:00-18:00; Th 08:00-11:00",
            "SPRECHZEITEN\nMONTAG 11 - 19 Uhr\nDIENSTAG 8 - 18 Uhr\nMITTWOCH 8 - 18 Uhr\nDONNERSTAG 8 - 11 Uhr\nvon 14 -15 Uhr MITTAGSPAUSE")
        assertValue("Mo-Su 09:30-13:30", "von 13:30-17:00 ist der Laden zu\nGeöffnet täglich 9:30 - 13:30 h")
    }

    @Test fun `open end`() {
        assertValue("Tu-Su 17:00+", "Dienstag bis Sonntag ab 17 Uhr geöffnet")
    }

    @Test fun months() {
        assertValue("Nov-Mar: Mo-Fr 10:00-16:00; Apr-Oct: Mo-Fr 09:00-18:00",
            "April - Oktober\nMo-Fr 9-18 Uhr\nNovember - März\nMo-Fr 10-16 Uhr")
        assertIssue(TextSuspect, "ovember & Dezember\nMo-Fr 9-18 Uhr")
        assertIssue(TextSuspect, "bis Oktober\nMo-Fr 9-18 Uhr", SeasonAmbiguous)
        assertIssue(SeasonAmbiguous, "bis zur Sommerzeit\nMo-Fr 9-18 Uhr")
    }

    @Test fun `times for something else are ignored or it is asked`() {
        val result = readSignText("Mo, Mi, Do, Fr: ab 15.00 Uhr - Küche bis 22.00 Uhr\nDi: Ruhetag\n" +
            "Sa: ab 11.00 Uhr - Küche bis 22.00 Uhr\nSo & Feiertage: ab 11.00 Uhr - Küche bis 20.00 Uhr")
        assertSameValue("Mo,We-Fr 15:00+; Tu off; Sa,Su,PH 11:00+", result)
        assertTrue(result.notes.any { it is SignNote.OtherAreaIgnored })

        assertIssue(AreaUnclear, "Parken nur mit Parkschein\nMo-Fr 8-18 Uhr")
        assertIssue(AreaUnclear, "Mo-Fr Küche 11-14 Uhr")
        assertIssue(AreaUnclear, "Frühstück 7-10 Uhr\nMo-Fr 7-18 Uhr")
        assertIssue(AreaUnclear, "täglich von 08:00 bis 20:00 Uhr\n90 min. gebührenfrei\nMindestparkgebühr 30 Cent")
        // the time for Mo-Fr got lost
        assertIssue(TimesMissing, "Mo-Fr: - Küche bis 22.00 Uhr\nSa: ab 11.00 Uhr - Küche bis 22.00 Uhr")
    }

    @Test fun `singular and plural of times for something else`() {
        for (heading in listOf("Parkzeit", "Parkzeiten", "Küchenzeit", "Küchenzeiten", "Lieferzeit", "Lieferzeiten")) {
            assertIssue(AreaUnclear, "$heading\nMo-Fr 08:00-18:00")
            assertNoValue("$heading\nMo-Fr 08:00-18:00")
        }
        for (heading in listOf("Küchenzeit", "Lieferzeit")) {
            val result = readSignText("Mo-Fr 8-18 Uhr\n$heading Sa 10-16 Uhr")
            assertSameValue("Mo-Fr 08:00-18:00", result)
            assertTrue(result.notes.any { it is SignNote.OtherAreaIgnored }, heading)
        }
        // same as for "Parkzeit"
        assertEquals(readSignText("Mo-Fr 8-18 Uhr\nParkzeit Sa 10-16 Uhr"), readSignText("Mo-Fr 8-18 Uhr\nParkzeiten Sa 10-16 Uhr"))
    }

    @Test fun `am only at the start`() {
        assertIssue(TimeAmbiguous, "Mon-Fri 9am-5")
        assertNoValue("Mon-Fri 9am-5")
        assertValue("Mo-Fr 09:00-17:00", "Mon-Fri 9am-5pm")
        assertValue("Mo-Fr 09:00-17:00", "Mon-Fri 9am-17:00")
        assertValue("Mo-Fr 18:00-02:00", "Mon-Fri 6pm-2am")
    }

    @Test fun `what can not be displayed in the editor is not simplified`() {
        assertIssue(DateNotExpressible, "Mo-Fr 9:00 - 18:00\nSa 9:00 - 14:00\nAm 24.12. und 31.12. geschlossen")
        assertIssue(CommentNotExpressible, "Mo-Fr 9-18 Uhr\nund nach Vereinbarung")
        assertIssue(DaysNotExpressible, "Sonntag 13-18 Uhr\njeden ersten Sonntag im Monat 9:30-12:30 Uhr")
        assertIssue(DaysNotExpressible, "Mo-Fr 9-18 Uhr\nin den Schulferien 9-12 Uhr")
    }

    @Test fun `valid since`() {
        val result = readSignText("Neue Öffnungszeiten ab 1.7.2026\nMo-Fr 9-18 Uhr")
        assertSameValue("Mo-Fr 09:00-18:00", result)
        assertTrue(result.notes.any { it is SignNote.ValidSince })
        // not yet
        assertIssue(DateNotExpressible, "Neue Öffnungszeiten ab 1.1.2027\nMo-Fr 9-18 Uhr")
        assertIssue(DateNotExpressible, "Neue Öffnungszeiten ab 1.7.\nMo-Fr 9-18 Uhr")
    }

    @Test fun `lost characters are not corrected`() {
        // 18:35
        assertIssue(TextSuspect, "Mo-Fr 08:00-20:05\nSa 08:00-3:35")
        // 10:30
        assertIssue(TextSuspect, "Mo-Fr 0.30-19.00")
        assertIssue(TextSuspect, "Mo-Fr 1.30-19.00")
        assertIssue(TextSuspect, "Mo-Fr 1O:3O-19:00")
        assertIssue(TextSuspect, "Mo, Mi: ab 5.00 Uhr")
        // days
        assertIssue(TextSuspect, "Montagbis Freitag 9-18 Uhr", DaysAmbiguous)
        assertIssue(DaysAmbiguous, "bis Freitag 9-18 Uhr")
        assertIssue(DaysAmbiguous, "von\nbis Freitag 9-18 Uhr")
        assertIssue(TextSuspect, "Mo.-F.: 10.30-19.00")
        assertIssue(TextSuspect, "Mo-Fr 9-18 Uhr\nSamstg 9-14 Uhr")
        assertIssue(TextSuspect, "Di: Ruhet ag\n: ab 11.00 Uhr")
        // Wednesday is missing
        assertIssue(TextSuspect, "Mo 8-12\nDi 8-12\nDo 8-12\nFr 8-12\nSa 9-12")
        // same time again without day
        assertNoValue("Mo 8:00-12:00\n8:00-12:00\nMi 8:00-12:00")
        assertNoValue("Mo 8:00-12:00\n9:00-13:00\nMi 8:00-12:00")
    }

    @Test fun `missing text next to what has been recognized is noticed`() {
        // the time for Mo-Fr got lost, also if the sign starts with the name of the place
        assertIssue(TimesMissing, "Gasthaus Zum Schützen\nMo, Mi, Do, Fr: Küche bis 22.00 Uhr\nDi: Ruhetag\n" +
            "Sa: ab 11.00 Uhr - Küche bis 22.00 Uhr")
        // the list of days continues, but the rest has not been recognized
        for (connector in listOf(",", " u.", " und", " &", " /", " +", " -", " bis")) {
            assertNoValue("Mo-Fr 7:00-19:00\nSamstag$connector\n08:00 - 20:00 Uhr")
        }
        // the first or last day is missing
        assertIssue(DaysAmbiguous, "von Montag\nvon 06:00 - 20:00 Uhr")
        assertIssue(DaysAmbiguous, "Öffnungszeiten:\nbis\nMontag von 9:00 bis 18:00 Uhr")
        assertValue("Mo-Sa 06:00-20:00", "von Montag\nbis Samstag\nvon 06:00 - 20:00 Uhr")
        assertValue("Mo-Th 09:00-18:00", "Montag\nbis\nDonnerstag von 9:00 bis 18:00 Uhr")
        // but here, it does continue
        assertValue("Sa,Su 08:00-20:00", "Samstag,\nSonntag\n08:00 - 20:00 Uhr")
        assertValue("Sa 08:00-20:00", "Samstag, 08:00 - 20:00 Uhr")
    }

    @Test fun `leading zeros alone are not suspicious`() {
        // neither 19:00-18:00 nor 29:00-18:00 makes sense, so no digit got lost
        assertValue("Mo-Fr 09:00-18:00; Sa 08:30-13:00", "Mo-Fr 9:00-18:00\nSa 08:30-13:00")
        // but this may have been 19:30 or 19:00-22:00
        assertIssue(TextSuspect, "Mo-Fr 08:00-9:30")
        assertIssue(TextSuspect, "Mo-Fr 08:30-13:00\nSa 9:00-22:00")
    }

    @Test fun `long opening hours are fine if no digit can have got lost`() {
        assertValue("Mo-Su 06:00-01:00", "täglich 06:00-01:00")
        assertValue("Mo-Fr 04:30-18:00", "Mo-Fr 04:30-18:00")
        assertValue("Mo-Fr 05:00-00:00", "Mo-Fr 05:00-00:00")
        assertIssue(TextSuspect, "Mo-Fr 8:00-1:00")
        assertIssue(TextSuspect, "Mo-Fr 1 - 19 Uhr")
        assertIssue(TextSuspect, "Mo-Fr 06:00 - 0:00 Uhr")
    }

    @Test fun `closing after midnight is pointed out if a digit may have got lost`() {
        // may as well have been 22:00
        assertTrue(readSignText("Mo-Su 11:30-2:00").notes.contains(SignNote.ClosesAfterMidnight(setOf(0))))
        assertTrue(readSignText("Mo-Su 11:30-02:00").notes.none { it is SignNote.ClosesAfterMidnight })
        assertTrue(readSignText("Mo-Su 11:30-22:00").notes.none { it is SignNote.ClosesAfterMidnight })
        assertTrue(readSignText("Mo-Su 6 pm - 2 am").notes.none { it is SignNote.ClosesAfterMidnight })
    }

    @Test fun `texts that are not about opening hours`() {
        for (text in listOf(
            "Bitte Tür schließen\nTel. 0123 456789",
            "Letzte Leerung Mo-Fr 17:00 Uhr",
            "Buslinie 5\nAbfahrt Mo-Fr 7:15 8:15 9:15",
            "Vermietung ab 1.4.2025\nHauptstraße 9-11",
            "Tempo 30\nMo-Fr 7-17 h\nHalteverbot",
            "Konzert am 12.5. um 20 Uhr",
            "Unter 18 Jahren kein Verkauf von Alkohol",
            "Eintritt 5,50 € / 3,00 €",
            "So nicht!",
            "Do it yourself",
            "We are open",
        )) assertNoValue(text)
    }

    @Test fun `rows that have been recognized with low confidence are not trusted`() {
        val rows = listOf(
            SignRow(listOf(SignCell("Mo-Fr"), SignCell("9-18 Uhr", isUncertain = true))),
            SignRow(listOf(SignCell("Sa"), SignCell("9-13 Uhr")))
        )
        val result = readSignRows(rows, SignTestData.vocabulary, SignTestData.today)
        assertEquals(setOf(SignIssue(TextSuspect, setOf(0))), (result as SignResult.Unclear).issues.toSet())
    }

    @Test fun `days that are not mentioned are reported`() {
        val notes = readSignText("Mo-Fr 9-18 Uhr").notes
        assertTrue(SignNote.DaysUnmentioned(setOf(SignDay.Saturday, SignDay.Sunday)) in notes)
        assertTrue(SignNote.HolidaysUnmentioned in notes)
    }

    @Test fun `any text is handled`() {
        val random = Random(7)
        val parts = listOf(
            "Mo", "Di-Fr", "Sa", "Sonntag", "feiertags", "täglich", "-", "bis", "und", ",", "/", ":", "ab", "von", "9", "18", "9:00", "12.30",
            "8-12", "14-18 Uhr", "Uhr", "geschlossen", "Ruhetag", "nur", "außer", "auch", "Küche", "Praxis", "März", "Oktober", "24/7", "24 h",
            "1.", "24.12.", "2026", "nach Vereinbarung", "Mittagspause", "pm", "3 am", "xyz", "€", "\n", "\n", "\n", "\t", "   ", "(", ")", "+", "0", "99:99"
        )
        repeat(3000) {
            val text = List(random.nextInt(14)) { parts.random(random) }.joinToString(if (random.nextInt(4) == 0) "" else " ")
            val result = readSignText(text)
            if (result is SignResult.Unclear) assertTrue(result.issues.isNotEmpty(), text)
        }
        repeat(2000) {
            readSignText(CharArray(random.nextInt(60)) { random.nextInt(32, 0x2100).toChar() }.concatToString())
        }
    }

    private fun assertValue(expected: String, text: String) = assertSameValue(expected, readSignText(text))

    private fun assertSameValue(expected: String, result: SignResult) {
        val value = result.value
        assertTrue(value != null && value.meansTheSameAs(expected), "expected $expected but was $value ($result)")
    }

    private fun assertNoValue(text: String) = assertNull(readSignText(text).value, text)

    private fun assertIssue(code: Code, text: String, alternative: Code? = null) {
        val codes = readSignText(text).issueCodes
        assertTrue(code in codes || alternative != null && alternative in codes, "$text: ${readSignText(text)}")
    }
}
