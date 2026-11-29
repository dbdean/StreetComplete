package de.westnordost.streetcomplete.screens.main.bottom_sheet

import de.westnordost.streetcomplete.data.osm.mapdata.ElementKey
import de.westnordost.streetcomplete.data.osm.mapdata.ElementType
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.testutils.TestMapDataWithGeometry
import de.westnordost.streetcomplete.testutils.node
import de.westnordost.streetcomplete.testutils.p
import de.westnordost.streetcomplete.util.math.contains
import de.westnordost.streetcomplete.util.math.enclosingBoundingBox
import de.westnordost.streetcomplete.util.math.translate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class InsertNodeFormQueryTest {
    @Test fun `snap query uses at least crosshair reach and minimum radius`() {
        val center = p(0.0, 0.0)
        val smallReach = insertNodeSnapQueryBbox(center, 40.0)
        val largeReach = insertNodeSnapQueryBbox(center, 180.0)
        assertTrue(smallReach.contains(center.translate(INSERT_NODE_MIN_SNAP_QUERY_METERS - 5.0, 0.0)))
        assertFalse(largeReach.contains(center.translate(220.0, 0.0)))
        assertTrue(largeReach.contains(center.translate(150.0, 0.0)))
    }

    @Test fun `position-only inside loaded bbox is insufficient when snap reach extends past edge`() {
        val center = p(0.0, 0.0)
        val loaded = center.enclosingBoundingBox(INSERT_NODE_MIN_SNAP_QUERY_METERS)
        val crosshairNearEdge = center.translate(95.0, 0.0)
        assertTrue(loaded.contains(crosshairNearEdge))
        assertFalse(insertNodeSnapQueryCovered(loaded, crosshairNearEdge, 150.0))
    }

    @Test fun `crosshair far from loaded bbox center requires reload`() {
        val center = p(0.0, 0.0)
        val loaded = center.enclosingBoundingBox(100.0)
        val crosshair = center.translate(250.0, 0.0)
        assertFalse(insertNodeSnapQueryCovered(loaded, crosshair, 50.0))
    }

    @Test fun `waterway query needs full 500m box around crosshair`() {
        val center = p(0.0, 0.0)
        val loaded = center.enclosingBoundingBox(500.0)
        val shifted = center.translate(450.0, 0.0)
        assertTrue(loaded.contains(shifted))
        assertFalse(insertNodeWaterwayQueryCovered(loaded, shifted))
    }

    @Test fun `map update inside loaded bbox triggers refresh`() {
        val bbox = p(0.0, 0.0).enclosingBoundingBox(100.0)
        val data = TestMapDataWithGeometry(listOf(node(1, p(0.0, 0.0))))
        assertTrue(mapDataChangeTouchesBBox(bbox, data, emptyList()))
        assertTrue(mapDataChangeTouchesBBox(bbox, TestMapDataWithGeometry(emptyList()), listOf(ElementKey(ElementType.NODE, 1))))
    }

    @Test fun `map update far outside loaded bbox does not trigger refresh`() {
        val bbox = p(0.0, 0.0).enclosingBoundingBox(50.0)
        val data = TestMapDataWithGeometry(listOf(node(2, p(10.0, 10.0))))
        assertFalse(mapDataChangeTouchesBBox(bbox, data, emptyList()))
    }
}