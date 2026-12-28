package de.westnordost.streetcomplete.util.ocr

import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.ceil
import kotlin.math.max

private const val HEIGHT = 48
private const val MIN_WIDTH = 320
private const val MAX_WIDTH = 3200

/** Reads single lines of text, with the model PP-OCRv5 mobile recognition for Latin script
 *
 *  @param characters all characters known to the model, the first is the blank */
internal class TextLineReader(
    private val session: OrtSession,
    private val characters: List<String>,
    private val runner: CancellableRunner
) {
    /** @param quad corners of the line of text */
    fun read(image: Bitmap, quad: List<ImagePoint>): ReadText {
        val line = cutOut(image, quad)
        val lineWidth = line.width
        val pixels = line.getPixels()
        line.recycle()

        // is filled up with zeroes
        val width = max(MIN_WIDTH, lineWidth)
        val count = width * HEIGHT
        val input = allocateFloats(3 * count)
        for (y in 0 until HEIGHT) for (x in 0 until lineWidth) {
            val pixel = pixels[y * lineWidth + x]
            val i = y * width + x
            input.put(i, (pixel and 255) / 127.5f - 1)
            input.put(count + i, (pixel shr 8 and 255) / 127.5f - 1)
            input.put(2 * count + i, (pixel shr 16 and 255) / 127.5f - 1)
        }
        val shape = longArrayOf(1, 3, HEIGHT.toLong(), width.toLong())
        val (scores, outputShape) = runner.run(session, input, shape, shrinkMemory = true)
        check(outputShape.last() == characters.size.toLong()) { "Characters don't match the model" }
        return decodeCharacterScores(scores, characters)
    }

    /** Straighten the line of text and scale it to the height the model expects */
    private fun cutOut(image: Bitmap, quad: List<ImagePoint>): Bitmap {
        val (topLeft, topRight, bottomRight, bottomLeft) = quad
        val quadWidth = max(distance(topLeft, topRight), distance(bottomLeft, bottomRight))
        val quadHeight = max(distance(topLeft, bottomLeft), distance(topRight, bottomRight))
        val isVertical = quadHeight / quadWidth >= 1.5f

        val corners = if (isVertical) listOf(topRight, bottomRight, bottomLeft, topLeft) else quad
        val width = max(1, (if (isVertical) quadHeight else quadWidth).toInt())
        val height = max(1, (if (isVertical) quadWidth else quadHeight).toInt())

        // first straighten at the resolution of the image, then scale
        val w = width.toFloat()
        val h = height.toFloat()
        val matrix = Matrix()
        matrix.setPolyToPoly(
            corners.flatMap { listOf(it.x, it.y) }.toFloatArray(), 0,
            floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0,
            4
        )
        val straightened = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(straightened).drawBitmap(image, matrix, Paint(Paint.FILTER_BITMAP_FLAG))

        val scaledWidth = ceil(HEIGHT.toDouble() * width / height).toInt().coerceIn(1, MAX_WIDTH)
        val scaled = Bitmap.createScaledBitmap(straightened, scaledWidth, HEIGHT, true)
        if (scaled !== straightened) straightened.recycle()
        return scaled
    }
}
