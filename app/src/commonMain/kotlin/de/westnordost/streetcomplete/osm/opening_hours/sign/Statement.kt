package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month

/** One thing that is written on the sign, for example "Mo-Fr 9-18" or "Lunch break 12-13" */
data class Statement(
    val effect: Effect,
    /** Empty only for [Effect.Break]: applies to all days with opening hours */
    val days: Set<SignDay>,
    val spans: List<OpenSpan> = emptyList(),
    /** null if it applies all year round */
    val months: Set<Month>? = null,
    /** Indices of the rows on the sign from which this has been read */
    val rows: Set<Int> = emptySet(),
    /** Separate columns on the same sign are interpreted independently of one another */
    val column: Int = 0,
) {
    enum class Effect {
        /** open at these times */
        Open,
        /** open at these times in addition to others ("also") */
        Add,
        /** open at these times instead of others ("only") */
        Replace,
        /** open as usual, but no longer than until the end of the given span ("only until") */
        ReplaceEnd,
        /** closed all day */
        Closed,
        /** closed at these times */
        Break,
    }
}
