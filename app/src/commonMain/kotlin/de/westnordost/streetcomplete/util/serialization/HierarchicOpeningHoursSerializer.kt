package de.westnordost.streetcomplete.util.serialization

import de.westnordost.osm_opening_hours.model.Range
import de.westnordost.osm_opening_hours.parser.toOpeningHoursOrNull
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.Months
import de.westnordost.streetcomplete.osm.opening_hours.Off
import de.westnordost.streetcomplete.osm.opening_hours.Times
import de.westnordost.streetcomplete.osm.opening_hours.Weekdays
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Serializes the opening hours exactly as they are (being) entered, i.e. including the order of the
 *  rows and rows that are not complete yet. The latter is why this cannot simply be a valid
 *  `opening_hours` string.
 *
 *  Each line contains the months and then the weekdays and the times of each row, all separated by
 *  tabs. */
object HierarchicOpeningHoursSerializer : KSerializer<HierarchicOpeningHours> {
    override val descriptor = PrimitiveSerialDescriptor(
        "de.westnordost.streetcomplete.util.serialization.HierarchicOpeningHoursSerializer",
        PrimitiveKind.STRING
    )

    override fun serialize(encoder: Encoder, value: HierarchicOpeningHours) {
        encoder.encodeString(value.monthsList.joinToString("\n") { months ->
            val monthsString = months.selectors.joinToString(",")
            val rowStrings = months.weekdaysList.flatMap { weekdays ->
                val days = (weekdays.weekdaysSelectors + weekdays.holidaysSelectors).joinToString(",")
                val times = when (val times = weekdays.times) {
                    is Off -> OFF
                    is Times -> times.selectors.joinToString(",")
                }
                listOf(days, times)
            }
            (listOf(monthsString) + rowStrings).joinToString("\t")
        })
    }

    override fun deserialize(decoder: Decoder): HierarchicOpeningHours =
        HierarchicOpeningHours(decoder.decodeString().split("\n").map { line ->
            val parts = line.split("\t")
            Months(
                selectors = parts.first().parse()?.months.orEmpty(),
                weekdaysList = parts.drop(1).chunked(2) { (daysString, timesString) ->
                    val days = daysString.parse()
                    Weekdays(
                        weekdaysSelectors = days?.weekdays.orEmpty(),
                        holidaysSelectors = days?.holidays.orEmpty(),
                        times = if (timesString == OFF) Off else Times(timesString.parse()?.times.orEmpty())
                    )
                }
            )
        })

    private fun String.parse(): Range? =
        toOpeningHoursOrNull(lenient = false)?.rules?.singleOrNull()?.selector as? Range
}

private const val OFF = "off"
