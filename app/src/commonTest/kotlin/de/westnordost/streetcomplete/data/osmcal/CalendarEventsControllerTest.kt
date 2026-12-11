package de.westnordost.streetcomplete.data.osmcal

import de.westnordost.streetcomplete.data.Database
import de.westnordost.streetcomplete.data.StreetCompleteDatabaseTestCase
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class CalendarEventsControllerTest : StreetCompleteDatabaseTestCase() {

    private lateinit var controller: CalendarEventsController

    override fun onDatabaseInitialized(database: Database) {
        controller = CalendarEventsController(CalendarEventsDao(database))
    }

    @Test
    fun deleteOld_notifies_only_when_rows_deleted() {
        var notifications = 0
        controller.addListener(object : CalendarEventsSource.Listener {
            override fun onUnreadCountChanged() {
                notifications++
            }
        })

        // Nothing to delete
        controller.deleteOld()
        assertEquals(0, notifications)

        val yesterday = Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds()) - 1.days
        controller.putAll(listOf(
            CalendarEvent(
                id = 1L,
                name = "past event",
                startDate = yesterday,
                endDate = null,
                wholeDay = false,
                position = LatLon(0.0, 0.0),
                venue = null,
                address = null,
                notified = false,
            )
        ))
        notifications = 0

        controller.deleteOld()
        assertEquals(1, notifications)
    }
}
