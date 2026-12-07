package de.westnordost.streetcomplete.quests.parking_capacity

import de.westnordost.streetcomplete.Prefs
import de.westnordost.streetcomplete.data.osm.edits.update_tags.StringMapEntryAdd
import de.westnordost.streetcomplete.quests.answerAppliedTo
import de.westnordost.streetcomplete.testutils.inMemoryPrefs
import de.westnordost.streetcomplete.testutils.way
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddDisabledParkingCapacityTest {

    private lateinit var quest: AddDisabledParkingCapacity

    private val parkingTags = mapOf(
        "amenity" to "parking",
        "parking" to "surface",
        "access" to "yes",
    )

    @BeforeTest fun setUp() {
        Prefs.preferences = inMemoryPrefs()
        quest = AddDisabledParkingCapacity()
    }

    @Test fun `applicable without capacity disabled`() {
        assertTrue(quest.isApplicableTo(way(tags = parkingTags)))
    }

    @Test fun `applicable to paved parking`() {
        assertTrue(quest.isApplicableTo(way(tags = parkingTags + mapOf("surface" to "asphalt"))))
    }

    @Test fun `not applicable to unpaved parking`() {
        assertFalse(quest.isApplicableTo(way(tags = parkingTags + mapOf("surface" to "gravel"))))
        assertFalse(quest.isApplicableTo(way(tags = parkingTags + mapOf("surface" to "unpaved"))))
    }

    @Test fun `not applicable when markings is no`() {
        assertFalse(quest.isApplicableTo(way(tags = parkingTags + mapOf("markings" to "no"))))
    }

    @Test fun `zero sets capacity disabled no`() {
        assertEquals(
            setOf(StringMapEntryAdd("capacity:disabled", "no")),
            quest.answerAppliedTo(0, parkingTags),
        )
    }

    @Test fun `unclear count sets capacity disabled yes`() {
        assertEquals(
            setOf(StringMapEntryAdd("capacity:disabled", "yes")),
            quest.answerAppliedTo(-1, parkingTags),
        )
    }

    @Test fun `positive count sets capacity disabled`() {
        assertEquals(
            setOf(StringMapEntryAdd("capacity:disabled", "3")),
            quest.answerAppliedTo(3, parkingTags),
        )
    }

    @Test fun `no markings answer sets markings no and closes quest`() {
        assertEquals(
            setOf(StringMapEntryAdd("markings", "no")),
            quest.answerAppliedTo(PARKING_NO_MARKINGS, parkingTags),
        )
        assertFalse(quest.isApplicableTo(way(tags = parkingTags + mapOf("markings" to "no"))))
    }

    @Test fun `invalid negative sentinel rejected`() {
        assertFailsWith<IllegalArgumentException> {
            quest.answerAppliedTo(-3, parkingTags)
        }
    }
}
