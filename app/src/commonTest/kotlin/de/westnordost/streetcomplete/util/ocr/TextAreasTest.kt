package de.westnordost.streetcomplete.util.ocr

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextAreasTest {
    private val width = 200
    private val height = 100

    @Test fun `nothing found`() {
        assertEquals(emptyList(), find { _, _ -> 0f })
        // not likely enough
        assertEquals(emptyList(), find { x, y -> if (x in 50..100 && y in 40..60) 0.29f else 0f })
        assertEquals(emptyList(), find { x, y -> if (x in 50..100 && y in 40..60) 0.55f else 0f })
        // too small
        assertEquals(emptyList(), find { x, y -> if (x in 50..100 && y in 40..41) 1f else 0f })
    }

    @Test fun `rectangle is enlarged`() {
        val quad = find { x, y -> if (x in 50..100 && y in 40..60) 1f else 0f }.single()
        // 50 * 20 * 1.5 / (2 * (50 + 20)) = 10.7
        assertQuad(quad, 39.3f, 29.3f, 110.7f, 29.3f, 110.7f, 70.7f, 39.3f, 70.7f)
    }

    @Test fun `coordinates are those of the image`() {
        val quad = findTextAreas(probabilities { x, y -> if (x in 50..100 && y in 40..60) 1f else 0f }, width, height, 400, 400).single()
        assertQuad(quad, 78.6f, 117.1f, 221.4f, 117.1f, 221.4f, 282.9f, 78.6f, 282.9f)
    }

    @Test fun `does not go beyond the image`() {
        val quad = find { x, y -> if (x < 60 && y < 20) 1f else 0f }.single()
        assertTrue(quad.all { it.x in 0f..199f && it.y in 0f..99f })
    }

    @Test fun `separate areas`() {
        val quads = find { x, y -> if (y in 20..30 && (x in 20..60 || x in 90..150) || y in 60..75 && x in 20..150) 1f else 0f }
        assertEquals(3, quads.size)
    }

    @Test fun `slanted text`() {
        // descends by 0.2 pixels per pixel
        val quad = find { x, y -> if (x in 30..150 && abs(y - 20 - 0.2 * x) <= 6) 1f else 0f }.single()
        val (topLeft, topRight, bottomRight, bottomLeft) = quad
        assertTrue(topLeft.x < topRight.x && topLeft.y < bottomLeft.y && topRight.y < bottomRight.y)
        val slope = (topRight.y - topLeft.y) / (topRight.x - topLeft.x)
        assertTrue(abs(slope - 0.2f) < 0.03f, "$slope")
    }

    private fun find(probability: (x: Int, y: Int) -> Float) =
        findTextAreas(probabilities(probability), width, height, width, height)

    private fun probabilities(probability: (x: Int, y: Int) -> Float) =
        FloatArray(width * height) { probability(it % width, it / width) }

    private fun assertQuad(quad: List<ImagePoint>, vararg expected: Float) {
        val actual = quad.flatMap { listOf(it.x, it.y) }
        assertTrue(actual.zip(expected.toList()).all { (a, b) -> abs(a - b) < 0.2f }, "$actual")
    }
}
