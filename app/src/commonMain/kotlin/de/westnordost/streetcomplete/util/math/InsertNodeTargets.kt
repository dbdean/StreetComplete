package de.westnordost.streetcomplete.util.math

import de.westnordost.streetcomplete.data.osm.edits.create.InsertIntoWayAt
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.data.osm.mapdata.Way

/** Possible targets for "insert node into way" near a position.
 *
 *  Every candidate describes exactly the topology the resulting edit will have:
 *  - [VertexOfWay]: an existing node, with all loaded ways that contain it
 *  - [PositionOnWaySegment]: a new node in exactly one way
 *  - [PositionOnWaysSegment]: a new node in a segment that several ways already share (same nodes),
 *    so inserting into all of them keeps the existing topology
 *
 *  Crossing connections of unconnected ways are not computed here (never auto-selected).
 */
data class InsertNodeTargets(
    val candidates: List<PositionOnWay>,
    /** candidate that is unambiguous enough to be selected without user interaction, or null */
    val preselected: PositionOnWay?,
)

/** Precomputed topology for loaded ways. Build once per [MapDataWithGeometry] load, reuse on every crosshair move. */
data class InsertNodeSnapIndex(
    val nodeToWayIds: Map<Long, Set<Long>>,
    val segmentToWays: Map<Pair<Long, Long>, List<Pair<Way, List<LatLon>>>>,
)

fun buildInsertNodeSnapIndex(ways: Collection<Pair<Way, List<LatLon>>>): InsertNodeSnapIndex {
    val nodeToWayIds = HashMap<Long, MutableSet<Long>>()
    val segmentToWays = HashMap<Pair<Long, Long>, MutableList<Pair<Way, List<LatLon>>>>()
    for ((way, positions) in ways) {
        for (nodeId in way.nodeIds) {
            nodeToWayIds.getOrPut(nodeId) { mutableSetOf() }.add(way.id)
        }
        for (i in 0 until positions.size - 1) {
            val pair = orderedNodePair(way.nodeIds[i], way.nodeIds[i + 1])
            segmentToWays.getOrPut(pair) { mutableListOf() }.add(way to positions)
        }
    }
    return InsertNodeSnapIndex(nodeToWayIds, segmentToWays)
}

/** Returns the possible targets for "insert node into way" at this position.
 *
 *  @param ways all loaded ways with complete geometry. Used to find out which ways share a node or
 *              segment, so that existing topology is preserved.
 *  @param isCandidate whether a way may be offered as target (e.g. level filter)
 *  @param maxDistance max distance from this position to a way
 *  @param snapToVertexDistance existing vertices within this distance are preferred over new nodes
 *  @param ambiguityDistance if the second-best candidate is not at least this much further away
 *                           than the best one, nothing is preselected
 *  @param allowPreselection false to always require an explicit choice (e.g. if geometry of some
 *                           nearby ways is incomplete)
 */
fun LatLon.getInsertNodeTargets(
    ways: Collection<Pair<Way, List<LatLon>>>,
    isCandidate: (Way) -> Boolean = { true },
    maxDistance: Double,
    snapToVertexDistance: Double,
    ambiguityDistance: Double,
    allowPreselection: Boolean = true,
    index: InsertNodeSnapIndex = buildInsertNodeSnapIndex(ways),
): InsertNodeTargets {
    if (ways.isEmpty()) return InsertNodeTargets(emptyList(), null)

    val nodeToWayIds = index.nodeToWayIds
    val segmentToWays = index.segmentToWays

    // Per way, prefer an existing vertex within [snapToVertexDistance] over inserting on a segment
    // on that way (legacy SCEE behaviour). Only consider segments on ways whose nearest snap is
    // not a vertex — avoids blocking the whole way when another vertex is merely nearby (T-junctions).
    val vertexDistance = minOf(maxDistance, snapToVertexDistance)
    val vertices = LinkedHashMap<Long, Pair<VertexOfWay, Double>>()
    val nearestSegments = ArrayList<NearestSegment>(ways.size)
    for ((way, positions) in ways) {
        if (!isCandidate(way)) continue
        var bestSegment: NearestSegment? = null
        for (i in 0 until positions.size - 1) {
            val distance = distanceToArc(positions[i], positions[i + 1])
            if (distance > maxDistance) continue
            if (bestSegment == null || distance < bestSegment.distance) {
                bestSegment = NearestSegment(way, i, positions[i], positions[i + 1], distance)
            }
        }
        var bestVertexNode: Long? = null
        var bestVertexDist = Double.MAX_VALUE
        var bestVertexPos: LatLon? = null
        for ((i, nodeId) in way.nodeIds.withIndex()) {
            val distance = distanceTo(positions[i])
            if (distance > vertexDistance) continue
            if (distance < bestVertexDist) {
                bestVertexDist = distance
                bestVertexNode = nodeId
                bestVertexPos = positions[i]
            }
        }
        val vertexWins = bestVertexNode != null &&
            bestVertexDist <= (bestSegment?.distance ?: Double.MAX_VALUE)
        if (vertexWins) {
            val nodeId = bestVertexNode!!
            val wayIds = nodeToWayIds.getValue(nodeId)
            val existing = vertices[nodeId]
            if (existing == null || bestVertexDist < existing.second) {
                vertices[nodeId] = VertexOfWay(wayIds, bestVertexPos!!, nodeId) to bestVertexDist
            }
        } else if (bestSegment != null) {
            nearestSegments.add(bestSegment)
        }
    }

    // group by actually shared segments (same two nodes), never by mere geometric overlap
    val segmentGroups = nearestSegments
        .groupBy { it.nodeIdPair }
        .values
        .map { group ->
            val first = group.minBy { it.distance }
            val position = nearestPointOnArc(first.pos1, first.pos2)
            val sharingWays = segmentToWays.getValue(first.nodeIdPair)
            val target: PositionOnWay = if (sharingWays.size <= 1) {
                PositionOnWaySegment(first.way.id, position, first.pos1 to first.pos2)
            } else {
                PositionOnWaysSegment(position, sharingWays.map { (way, positions) ->
                    val i = way.indexOfSegment(first.nodeIdPair)
                    InsertIntoWayAt(way.id, positions[i], positions[i + 1])
                })
            }
            target to first.distance
        }
        .sortedBy { it.second }

    val sortedVertices = vertices.values.sortedBy { it.second }
    val preselected = if (!allowPreselection) {
        null
    } else if (sortedVertices.isNotEmpty()) {
        // legacy SCEE: vertex within snap radius wins over segment targets, even if a segment is closer
        val (vertex, distance) = sortedVertices.first()
        val ambiguous = sortedVertices.getOrNull(1)?.let { (other, otherDist) ->
            other.nodeId != vertex.nodeId && otherDist - distance <= ambiguityDistance
        } ?: false
        if (ambiguous) null else vertex
    } else if (segmentGroups.isNotEmpty()) {
        val (segment, distance) = segmentGroups.first()
        val ambiguous = segmentGroups.getOrNull(1)?.let { it.second - distance <= ambiguityDistance } ?: false
        if (ambiguous) null else segment
    } else {
        null
    }

    return InsertNodeTargets(
        candidates = sortedVertices.map { it.first } + segmentGroups.map { it.first },
        preselected = preselected,
    )
}

/** All ids of ways whose topology an edit at this target touches */
val PositionOnWay.affectedWayIds: List<Long> get() = when (this) {
    is VertexOfWay -> wayIds.toList()
    is PositionOnWaySegment -> listOf(wayId)
    is PositionOnWaysSegment -> insertIntoWaysAt.map { it.wayId }
    is PositionOnCrossingWaySegments -> insertIntoWaysAt.map { it.wayId }
}

private fun orderedNodePair(a: Long, b: Long): Pair<Long, Long> =
    if (a <= b) a to b else b to a

private class NearestSegment(
    val way: Way,
    val index: Int,
    val pos1: LatLon,
    val pos2: LatLon,
    val distance: Double,
) {
    /** unordered pair of node ids of this segment */
    val nodeIdPair: Pair<Long, Long> = orderedNodePair(way.nodeIds[index], way.nodeIds[index + 1])
}

private fun Way.indexOfSegment(nodeIdPair: Pair<Long, Long>): Int =
    (0 until nodeIds.size - 1).first { i ->
        orderedNodePair(nodeIds[i], nodeIds[i + 1]) == nodeIdPair
    }