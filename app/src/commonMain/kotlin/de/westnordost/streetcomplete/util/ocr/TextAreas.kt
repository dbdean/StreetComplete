package de.westnordost.streetcomplete.util.ocr

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val PIXEL_THRESHOLD = 0.3f
private const val AREA_THRESHOLD = 0.6
private const val UNCLIP_RATIO = 1.5
private const val MIN_SIZE = 3

/** Finds the pieces of text given for each pixel how likely it is that it is part of a text.
 *
 *  This is how PaddleOCR does it for its text detection models ("DBPostProcess"): Connected areas
 *  are surrounded by the smallest possible rectangle, which is then enlarged because the model only
 *  marks the inner part of the text.
 *
 *  @return the corners of each piece of text in pixels of the image with the given size */
fun findTextAreas(
    probabilities: FloatArray, width: Int, height: Int,
    imageWidth: Int, imageHeight: Int
): List<List<ImagePoint>> {
    require(probabilities.size == width * height)
    val result = ArrayList<List<ImagePoint>>()
    forEachConnectedArea(probabilities, width, height) { outline ->
        val rect = getSmallestRectangle(outline) ?: return@forEachConnectedArea
        if (min(rect.width, rect.height) < MIN_SIZE) return@forEachConnectedArea
        if (averageWithin(rect, probabilities, width, height) < AREA_THRESHOLD) return@forEachConnectedArea

        val margin = rect.width * rect.height * UNCLIP_RATIO / (2 * (rect.width + rect.height))
        val corners = rect.copy(width = rect.width + 2 * margin, height = rect.height + 2 * margin).corners()
            .map { corner ->
                ImagePoint(
                    (corner.x / width * imageWidth).toFloat().coerceIn(0f, imageWidth - 1f),
                    (corner.y / height * imageHeight).toFloat().coerceIn(0f, imageHeight - 1f)
                )
            }
            .inReadingOrder()
        val (topLeft, topRight, _, bottomLeft) = corners
        if (distance(topLeft, topRight) > MIN_SIZE && distance(topLeft, bottomLeft) > MIN_SIZE) {
            result.add(corners)
        }
    }
    return result
}

/** Calls [block] with the leftmost and rightmost pixels in every row of each connected area */
private inline fun forEachConnectedArea(
    probabilities: FloatArray, width: Int, height: Int,
    block: (outline: List<Point>) -> Unit
) {
    val seen = BooleanArray(probabilities.size)
    val stack = IntArray(probabilities.size)
    val minX = IntArray(height)
    val maxX = IntArray(height)
    for (start in probabilities.indices) {
        if (seen[start] || probabilities[start] <= PIXEL_THRESHOLD) continue

        minX.fill(Int.MAX_VALUE)
        maxX.fill(-1)
        var size = 0
        stack[size++] = start
        seen[start] = true
        while (size > 0) {
            val index = stack[--size]
            val x = index % width
            val y = index / width
            minX[y] = min(minX[y], x)
            maxX[y] = max(maxX[y], x)
            for (nextY in max(0, y - 1)..min(height - 1, y + 1)) {
                for (nextX in max(0, x - 1)..min(width - 1, x + 1)) {
                    val next = nextY * width + nextX
                    if (!seen[next] && probabilities[next] > PIXEL_THRESHOLD) {
                        seen[next] = true
                        stack[size++] = next
                    }
                }
            }
        }
        val outline = ArrayList<Point>()
        for (y in 0 until height) {
            if (maxX[y] == -1) continue
            outline.add(Point(minX[y].toDouble(), y.toDouble()))
            if (maxX[y] != minX[y]) outline.add(Point(maxX[y].toDouble(), y.toDouble()))
        }
        block(outline)
    }
}

private data class Point(val x: Double, val y: Double)

/** @param angle in radians */
private data class Rectangle(val centerX: Double, val centerY: Double, val width: Double, val height: Double, val angle: Double) {
    fun corners(): List<Point> {
        val cos = cos(angle)
        val sin = sin(angle)
        fun corner(x: Double, y: Double) = Point(centerX + cos * x - sin * y, centerY + sin * x + cos * y)
        val x = width / 2
        val y = height / 2
        return listOf(corner(-x, -y), corner(x, -y), corner(x, y), corner(-x, y))
    }
}

/** One side of the smallest rectangle around some points always lies on their convex hull */
private fun getSmallestRectangle(points: List<Point>): Rectangle? {
    if (points.size < 3) return null
    val hull = getConvexHull(points)
    var best: Rectangle? = null
    for (i in hull.indices) {
        val a = hull[i]
        val b = hull[(i + 1) % hull.size]
        val angle = atan2(b.y - a.y, b.x - a.x)
        val cos = cos(angle)
        val sin = sin(angle)
        val minU = hull.minOf { it.x * cos + it.y * sin }
        val maxU = hull.maxOf { it.x * cos + it.y * sin }
        val minV = hull.minOf { -it.x * sin + it.y * cos }
        val maxV = hull.maxOf { -it.x * sin + it.y * cos }
        val width = maxU - minU
        val height = maxV - minV
        if (best == null || width * height < best.width * best.height) {
            val u = (maxU + minU) / 2
            val v = (maxV + minV) / 2
            best = Rectangle(u * cos - v * sin, u * sin + v * cos, width, height, angle)
        }
    }
    return best
}

/** Andrew's monotone chain algorithm */
private fun getConvexHull(points: List<Point>): List<Point> {
    fun half(points: List<Point>): List<Point> {
        val result = ArrayList<Point>()
        for (point in points) {
            while (result.size > 1) {
                val a = result[result.size - 2]
                val b = result[result.size - 1]
                val isLeftTurn = (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x) > 0
                if (isLeftTurn) break
                result.removeAt(result.size - 1)
            }
            result.add(point)
        }
        return result.dropLast(1)
    }
    val sorted = points.sortedWith(compareBy({ it.x }, { it.y }))
    return half(sorted) + half(sorted.reversed())
}

private fun averageWithin(rect: Rectangle, probabilities: FloatArray, width: Int, height: Int): Double {
    val corners = rect.corners()
    val minX = max(0, floor(corners.minOf { it.x }).toInt())
    val maxX = min(width - 1, ceil(corners.maxOf { it.x }).toInt())
    val minY = max(0, floor(corners.minOf { it.y }).toInt())
    val maxY = min(height - 1, ceil(corners.maxOf { it.y }).toInt())
    var sum = 0.0
    var count = 0
    for (y in minY..maxY) for (x in minX..maxX) {
        var hasPositive = false
        var hasNegative = false
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val z = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            if (z > 1e-6) hasPositive = true else if (z < -1e-6) hasNegative = true
        }
        if (!hasPositive || !hasNegative) {
            sum += probabilities[y * width + x]
            count++
        }
    }
    return if (count == 0) 0.0 else sum / count
}

/** top left, top right, bottom right, bottom left */
private fun List<ImagePoint>.inReadingOrder(): List<ImagePoint> {
    val sorted = sortedBy { it.x }
    val (topLeft, bottomLeft) = sorted.take(2).sortedBy { it.y }
    val (topRight, bottomRight) = sorted.drop(2).sortedBy { it.y }
    return listOf(topLeft, topRight, bottomRight, bottomLeft)
}

internal fun distance(a: ImagePoint, b: ImagePoint): Float = hypot(b.x - a.x, b.y - a.y)
