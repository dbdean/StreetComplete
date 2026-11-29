package de.westnordost.streetcomplete.util.math

import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.testutils.node
import de.westnordost.streetcomplete.testutils.way
import kotlin.test.Test
import kotlin.time.measureTime

/** Manual hot-path timing (no pass/fail threshold). Run on developer machine or log in CI. */
internal class InsertNodeTargetsPerformanceTest {

    @Test fun logSnapCostSmallAndDenseScene() {
        val small = smallStreetGrid(waysPerSide = 5)
        val dense = smallStreetGrid(waysPerSide = 40)
        val pans = (0 until 20).map { LatLon(0.0001 * it, 0.0001 * (it % 7)) }

        val smallIndex = buildInsertNodeSnapIndex(small)
        val denseIndex = buildInsertNodeSnapIndex(dense)

        val smallMs = measureTime {
            repeat(100) {
                for (pos in pans) {
                    pos.getInsertNodeTargets(
                        ways = small,
                        maxDistance = 10.0,
                        snapToVertexDistance = 5.0,
                        ambiguityDistance = 10.0 / 6,
                        index = smallIndex,
                    )
                }
            }
        }.inWholeMilliseconds

        val denseMs = measureTime {
            repeat(50) {
                for (pos in pans) {
                    pos.getInsertNodeTargets(
                        ways = dense,
                        maxDistance = 10.0,
                        snapToVertexDistance = 5.0,
                        ambiguityDistance = 10.0 / 6,
                        index = denseIndex,
                    )
                }
            }
        }.inWholeMilliseconds

        val smallWays = small.size
        val denseWays = dense.size
        println(
            "InsertNode snap: small=$smallWays ways 100×${pans.size}pans=${smallMs}ms; " +
                "dense=$denseWays ways 50×${pans.size}pans=${denseMs}ms",
        )
    }

    private fun smallStreetGrid(waysPerSide: Int): List<Pair<de.westnordost.streetcomplete.data.osm.mapdata.Way, List<LatLon>>> {
        val nodePositions = HashMap<Long, LatLon>()
        var nodeId = 1L
        val result = ArrayList<Pair<de.westnordost.streetcomplete.data.osm.mapdata.Way, List<LatLon>>>()
        var wayId = 1L
        for (row in 0 until waysPerSide) {
            val y = row * 0.0001
            val horizNodes = (0 until waysPerSide).map { col ->
                val id = nodeId++
                val pos = LatLon(y, col * 0.0001)
                nodePositions[id] = pos
                id
            }
            result += way(wayId++, horizNodes) to horizNodes.map { nodePositions.getValue(it) }
        }
        for (col in 0 until waysPerSide) {
            val x = col * 0.0001
            val vertNodes = (0 until waysPerSide).map { row ->
                val id = nodeId++
                val pos = LatLon(row * 0.0001, x)
                nodePositions[id] = pos
                id
            }
            result += way(wayId++, vertNodes) to vertNodes.map { nodePositions.getValue(it) }
        }
        return result
    }
}