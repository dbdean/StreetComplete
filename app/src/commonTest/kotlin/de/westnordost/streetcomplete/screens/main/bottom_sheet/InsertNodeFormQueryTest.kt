package de.westnordost.streetcomplete.screens.main.bottom_sheet

import de.westnordost.streetcomplete.data.osm.mapdata.ElementKey
import de.westnordost.streetcomplete.data.osm.mapdata.ElementType
import de.westnordost.streetcomplete.testutils.TestMapDataWithGeometry
import de.westnordost.streetcomplete.testutils.node
import de.westnordost.streetcomplete.testutils.p
import de.westnordost.streetcomplete.util.math.contains
import de.westnordost.streetcomplete.util.math.enclosingBoundingBox
import de.westnordost.streetcomplete.util.math.isCompletelyInside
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

    @Test fun `cache bbox is larger than required query bbox`() {
        val center = p(0.0, 0.0)
        val required = insertNodeSnapQueryBbox(center, 50.0)
        val cache = insertNodeSnapCacheBbox(center, 50.0)
        assertTrue(required.isCompletelyInside(cache))
        assertFalse(cache.isCompletelyInside(required))
    }

    @Test fun `small crosshair moves stay covered by snap cache without new load`() {
        val center = p(0.0, 0.0)
        val loaded = insertNodeSnapCacheBbox(center, 50.0)
        val nearby = center.translate(30.0, 90.0)
        assertTrue(insertNodeSnapQueryCovered(loaded, nearby, 50.0))
    }

    @Test fun `pan beyond cache reserve needs a larger loaded bbox`() {
        val center = p(0.0, 0.0)
        val loaded = insertNodeSnapCacheBbox(center, 50.0)
        val far = center.translate(160.0, 90.0)
        assertFalse(insertNodeSnapQueryCovered(loaded, far, 50.0))
    }

    @Test fun `larger snap reach after zoom outgrows old cache`() {
        val center = p(0.0, 0.0)
        val loaded = insertNodeSnapCacheBbox(center, 50.0)
        assertFalse(insertNodeSnapQueryCovered(loaded, center, 200.0))
    }

    @Test fun `position-only inside loaded bbox is insufficient when snap reach extends past edge`() {
        val center = p(0.0, 0.0)
        val loaded = center.enclosingBoundingBox(INSERT_NODE_MIN_SNAP_QUERY_METERS)
        val crosshairNearEdge = center.translate(95.0, 0.0)
        assertTrue(loaded.contains(crosshairNearEdge))
        assertFalse(insertNodeSnapQueryCovered(loaded, crosshairNearEdge, 150.0))
    }

    @Test fun `small waterway crosshair moves stay inside waterway cache`() {
        val center = p(0.0, 0.0)
        val loaded = insertNodeWaterwayCacheBbox(center)
        val nearby = center.translate(50.0, 90.0)
        assertTrue(insertNodeWaterwayQueryCovered(loaded, nearby))
    }

    @Test fun `waterway pan beyond cache reserve needs reload`() {
        val center = p(0.0, 0.0)
        val loaded = insertNodeWaterwayCacheBbox(center)
        val far = center.translate(520.0, 90.0)
        assertFalse(insertNodeWaterwayQueryCovered(loaded, far))
    }

    @Test fun `stale revision blocks snap until data is applied`() {
        assertFalse(insertNodeSnapDataReady(requestedRevision = 2, appliedRevision = 1))
        assertTrue(insertNodeSnapDataReady(requestedRevision = 2, appliedRevision = 2))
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