package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignTestData.ExceptionReason.Kind
import de.westnordost.streetcomplete.util.ocr.ImagePoint
import de.westnordost.streetcomplete.util.ocr.RecognizedText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Texts at certain positions in a photo → rows of text → opening hours */
class SignLayoutTest {
    private val vocabulary = SignTestData.vocabulary

    //region photographed from an angle

    private val angles = listOf<Pair<String, (ImagePoint) -> ImagePoint>>(
        "straight" to { it },
        "rotated 10° clockwise" to { it.rotated(10f) },
        "rotated 10° counterclockwise" to { it.rotated(-10f) },
        "from the left" to { it.projected(0.0002f, 0f) },
        "from the right" to { it.projected(-0.0002f, 0f) },
        "from below" to { it.projected(0f, 0.0003f) },
        "from above right and tilted" to { it.projected(-0.0001f, -0.0002f).rotated(6f) },
    )

    @Test fun `angle and order of the texts do not matter for the shared cases`() {
        val random = Random(4)
        var count = 0
        for (case in SignTestData.cases) {
            if (SignTestData.exceptions[case.id]?.kind == Kind.not_applicable) continue
            val rows = case.input.split("\n").map { row -> row.split("\t", "   ").map { it.trim() }.filter { it.isNotEmpty() } }
            // is not relevant for the layout if there is just one text
            if (rows.sumOf { it.size } < 2) continue
            count++
            val expected = readSignText(case.input)
            for ((name, transform) in angles) {
                val texts = place(rows).map { it.transformed(transform) }.shuffled(random)
                val actual = readSign(texts, vocabulary, SignTestData.today).result
                assertEquals(expected.value, actual.value, "${case.id} $name")
                assertEquals(expected.issueCodes.toSet(), actual.issueCodes.toSet(), "${case.id} $name")
            }
        }
        assertTrue(count >= 40, "only $count cases")
    }

    @Test fun `table with days and times far apart`() {
        val rows = listOf(
            listOf("Öffnungszeiten"),
            listOf("Montag", "8:00 - 12:00", "14:00 - 18:00"),
            listOf("Dienstag", "8:00 - 12:30", "14:00 - 18:30"),
            listOf("Mittwoch", "geschlossen"),
            listOf("Donnerstag", "9:00 - 12:00", "15:00 - 20:00"),
            listOf("Freitag", "9:00 - 13:00"),
        )
        for ((name, transform) in angles) {
            val texts = place(rows, columnWidth = 700f).map { it.transformed(transform) }.shuffled(Random(1))
            assertValue(
                "Mo 08:00-12:00,14:00-18:00; Tu 08:00-12:30,14:00-18:30; We off; Th 09:00-12:00,15:00-20:00; Fr 09:00-13:00",
                texts, name
            )
        }
    }

    //endregion

    //region arrangement

    @Test fun `start and end in separate columns`() {
        assertValue("Mo,Tu 09:00-18:00; Sa 09:00-16:00", place(listOf(
            listOf("", "von", "bis"),
            listOf("Montag", "09:00", "18:00"),
            listOf("Dienstag", "09:00", "18:00"),
            listOf("Samstag", "09:00", "16:00"),
        )))
    }

    @Test fun `missing day in a table with separate columns for start and end`() {
        assertIssue(Code.TextSuspect, place(listOf(
            listOf("", "von", "bis"),
            listOf("Donnerstag", "09:00", "18:00"),
            listOf("Freitag", "09:00", "18:00"),
            listOf("", "09:00", "18:00"),
        )))
    }

    @Test fun `two times next to each other are not a time span without a header`() {
        assertIssue(Code.TimeIncomplete, place(listOf(listOf("Montag", "09:00", "18:00"))))
    }

    @Test fun `days as columns`() {
        assertValue("Mo,Tu 09:00-12:00,14:00-18:00; We 09:00-12:00", place(listOf(
            listOf("Montag", "Dienstag", "Mittwoch"),
            listOf("9-12 Uhr", "9-12 Uhr", "9-12 Uhr"),
            listOf("14-18 Uhr", "14-18 Uhr"),
        )))
    }

    @Test fun `days as columns with a label in front of the times`() {
        for (label in listOf("Küche", "April", "Halle 2")) {
            val texts = place(listOf(
                listOf("", "Mo-Fr", "Sa"),
                listOf(label, "08:00-18:00", "08:00-13:00"),
            ))
            val readout = readSign(texts, vocabulary, SignTestData.today)
            assertNull(readout.result.value, label)
            assertTrue(Code.LayoutAmbiguous in readout.result.issueCodes, "$label ${readout.result}")
            // is still shown to the user
            assertTrue(readout.rows.any { label in it.text }, "$label ${readout.rows}")
        }
    }

    @Test fun `days in two columns next to each other`() {
        assertValue("Mo,Tu 09:00-12:00; Th,Fr 14:00-18:00; We,Sa off", place(listOf(
            listOf("Montag", "9:00-12:00", "Donnerstag", "14:00-18:00"),
            listOf("Dienstag", "9:00-12:00", "Freitag", "14:00-18:00"),
            listOf("Mittwoch", "geschlossen", "Samstag", "geschlossen"),
        )))
    }

    @Test fun `different places next to each other`() {
        val result = read(place(listOf(
            listOf("Bäckerei", "", "Metzgerei", ""),
            listOf("Mo-Fr", "7:00-18:00", "Mo-Fr", "8:00-19:00"),
            listOf("Sa", "7:00-12:00", "Sa", "8:00-14:00"),
        )))
        assertNull(result.value)
    }

    @Test fun `text beside does not disturb`() {
        assertValue("Mo-Fr 08:00-18:00; Sa 09:00-13:00", place(listOf(
            listOf("Mo-Fr", "8:00-18:00", "Blumen Meier"),
            listOf("Sa", "9:00-13:00", "Inh. A. Meier"),
        )))
    }

    @Test fun `small and large texts next to each other are not in the same row`() {
        val large = text("Markt", 0f, 0f, 200f)
        val small = listOf(text("Mo-Fr", 700f, 0f, 30f), text("9-18 Uhr", 1000f, 0f, 30f), text("Sa 9-13 Uhr", 700f, 60f, 30f))
        val rows = (small + large).toSignRows(vocabulary).map { it.text }
        assertTrue("Mo-Fr 9-18 Uhr" in rows.map { it.replace(Regex("\\s+"), " ") }, rows.toString())
        assertValue("Mo-Fr 09:00-18:00; Sa 09:00-13:00", small + large)
    }

    @Test fun `if it is unclear which row it is, nothing is filled in`() {
        // the times are in the middle between two rows
        val texts = listOf(
            text("Montag", 0f, 0f, 40f), text("Dienstag", 0f, 50f, 40f), text("Mittwoch", 0f, 100f, 40f),
            text("9:00-12:00", 400f, 23f, 40f), text("14:00-18:00", 400f, 73f, 40f)
        )
        assertNull(read(texts).value)
    }

    //endregion

    //region broken input

    @Test fun `no usable text`() {
        assertEquals(SignResult.Empty, read(emptyList()))
        assertEquals(SignResult.Empty, read(listOf(text(" ", 0f, 0f, 40f))))
        assertEquals(SignResult.Empty, read(listOf(RecognizedText("Mo-Fr 9-18", 1f, emptyList()))))
    }

    @Test fun `any position is handled`() {
        val random = Random(9)
        val parts = listOf("Mo", "Di-Fr", "Sa", "9-18 Uhr", "14:00", "-", "geschlossen", "Küche", "xyz", "von", "bis")
        repeat(1000) {
            val texts = List(random.nextInt(20)) {
                RecognizedText(parts.random(random), random.nextFloat(), List(4) { ImagePoint(random.nextFloat() * 100, random.nextFloat() * 100) })
            }
            read(texts)
        }
        // all on the same spot
        read(List(5) { RecognizedText("Mo 9-18", 1f, List(4) { ImagePoint(0f, 0f) }) })
    }

    @Test fun `low confidence`() {
        val texts = place(listOf(listOf("Mo-Fr", "9-18 Uhr")))
        assertEquals("Mo-Fr 09:00-18:00", read(texts).value)
        assertIssue(Code.TextSuspect, texts.map { it.copy(confidence = 0.5f) })
    }

    //endregion

    private fun read(texts: List<RecognizedText>) = readSign(texts, vocabulary, SignTestData.today).result

    private fun assertValue(expected: String, texts: List<RecognizedText>, message: String = "") {
        val result = read(texts)
        assertTrue(result.value?.meansTheSameAs(expected) == true, "$message expected $expected but was ${result.value} $result")
    }

    private fun assertIssue(code: Code, texts: List<RecognizedText>) {
        assertTrue(code in read(texts).issueCodes, read(texts).toString())
    }

    /** Place the texts on a sign, empty texts leave out a column */
    private fun place(rows: List<List<String>>, columnWidth: Float? = null): List<RecognizedText> {
        val height = 40f
        val columns = rows.maxOf { it.size }
        val widths = (0 until columns).map { column ->
            columnWidth ?: (rows.maxOf { row -> row.getOrNull(column)?.takeIf { row.size > 1 }?.length ?: 0 } * height / 2 + 3 * height)
        }
        return rows.flatMapIndexed { y, row ->
            row.mapIndexedNotNull { x, text ->
                if (text.isEmpty()) null else text(text, widths.take(x).sum(), y * 1.7f * height, height)
            }
        }
    }

    private fun text(text: String, x: Float, y: Float, height: Float): RecognizedText {
        val width = text.length * height / 2
        return RecognizedText(text, 0.98f, listOf(
            ImagePoint(x, y), ImagePoint(x + width, y), ImagePoint(x + width, y + height), ImagePoint(x, y + height)
        ))
    }

    private fun RecognizedText.transformed(transform: (ImagePoint) -> ImagePoint) = copy(quad = quad.map(transform))
}

private fun ImagePoint.rotated(degrees: Float): ImagePoint {
    val angle = degrees * PI.toFloat() / 180
    return ImagePoint(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle))
}

private fun ImagePoint.projected(horizontal: Float, vertical: Float): ImagePoint {
    val z = 1 + x * horizontal + y * vertical
    return ImagePoint(x / z, y / z)
}
