package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month

/** A weekday or a public holiday */
enum class SignDay {
    Monday, Tuesday, Wednesday, Thursday, Friday, Saturday, Sunday, PublicHoliday;

    companion object {
        val weekdays: Set<SignDay> = (entries - PublicHoliday).toSet()
    }
}

/** Open from [start] to [end], in minutes since midnight of the day on which it starts. An end after
 *  24 * 60 is on the next day, null means that the end is not known ("from 18:00"). */
data class OpenSpan(val start: Int, val end: Int?) {
    val endsNextDay: Boolean get() = end != null && end > MINUTES_OF_DAY

    /** end for comparisons: everything from the start on */
    val lastMinute: Int get() = end ?: (2 * MINUTES_OF_DAY)
}

const val MINUTES_OF_DAY = 24 * 60

/** The unambiguous meaning of a sign: for every month and day, when it is open.
 *
 *  If a month or day is missing, the sign doesn't mention it. This is different from it being
 *  mentioned as closed, which is an empty list. */
data class Schedule(val months: Map<Month, Map<SignDay, List<OpenSpan>>>)
