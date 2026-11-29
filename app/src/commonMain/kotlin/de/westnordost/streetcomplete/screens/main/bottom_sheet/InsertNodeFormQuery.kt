package de.westnordost.streetcomplete.screens.main.bottom_sheet

import de.westnordost.streetcomplete.data.osm.mapdata.BoundingBox
import de.westnordost.streetcomplete.data.osm.mapdata.ElementKey
import de.westnordost.streetcomplete.data.osm.mapdata.MapDataWithGeometry
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.util.math.contains
import de.westnordost.streetcomplete.util.math.enclosingBoundingBox
import de.westnordost.streetcomplete.util.math.intersect
import de.westnordost.streetcomplete.util.math.enlargedBy
import de.westnordost.streetcomplete.util.math.isCompletelyInside

/** Minimum query radius around the crosshair (meters), also used before 7d327c6d. */
const val INSERT_NODE_MIN_SNAP_QUERY_METERS = 100.0

/** Radius around crosshair to load ways for waterway-crossing detection (endpoints may sit outside the snap box). */
const val INSERT_NODE_WATERWAY_QUERY_METERS = 500.0

/** Extra margin on loaded map-data so small pans do not re-query while the crosshair stays inside the cache. */
const val INSERT_NODE_SNAP_CACHE_RESERVE_METERS = 50.0

/** Extra margin for the wider waterway query cache. */
const val INSERT_NODE_WATERWAY_CACHE_RESERVE_METERS = 100.0

/** Bounding box that must be covered for snap math (without cache reserve). */
fun insertNodeSnapQueryBbox(center: LatLon, snapReachMeters: Double): BoundingBox =
    center.enclosingBoundingBox(maxOf(snapReachMeters, INSERT_NODE_MIN_SNAP_QUERY_METERS))

/** Bounding box actually loaded for snap map data (larger than [insertNodeSnapQueryBbox]). */
fun insertNodeSnapCacheBbox(center: LatLon, snapReachMeters: Double): BoundingBox =
    insertNodeSnapQueryBbox(center, snapReachMeters).enlargedBy(INSERT_NODE_SNAP_CACHE_RESERVE_METERS)

fun insertNodeWaterwayQueryBbox(center: LatLon): BoundingBox =
    center.enclosingBoundingBox(INSERT_NODE_WATERWAY_QUERY_METERS)

fun insertNodeWaterwayCacheBbox(center: LatLon): BoundingBox =
    insertNodeWaterwayQueryBbox(center).enlargedBy(INSERT_NODE_WATERWAY_CACHE_RESERVE_METERS)

fun insertNodeSnapQueryCovered(loaded: BoundingBox, center: LatLon, snapReachMeters: Double): Boolean =
    insertNodeSnapQueryBbox(center, snapReachMeters).isCompletelyInside(loaded)

fun insertNodeWaterwayQueryCovered(loaded: BoundingBox, center: LatLon): Boolean =
    insertNodeWaterwayQueryBbox(center).isCompletelyInside(loaded)

/** Snap targets are valid only while loaded map data matches the latest invalidation generation. */
fun insertNodeSnapDataReady(requestedRevision: Int, appliedRevision: Int): Boolean =
    requestedRevision == appliedRevision

/** Whether local map-data changes can affect insert-node snapping inside [loaded]. */
fun mapDataChangeTouchesBBox(
    loaded: BoundingBox,
    updated: MapDataWithGeometry,
    deleted: Collection<ElementKey>,
): Boolean {
    if (deleted.isNotEmpty()) return true
    for (node in updated.nodes) {
        if (node.position in loaded) return true
    }
    for (way in updated.ways) {
        for (nodeId in way.nodeIds) {
            val node = updated.getNode(nodeId) ?: continue
            if (node.position in loaded) return true
        }
    }
    return false
}

/** Whether a bbox replacement can affect data already loaded for insert-node. */
fun mapDataReplaceTouchesBBox(loaded: BoundingBox, replaced: BoundingBox): Boolean =
    loaded.intersect(replaced)