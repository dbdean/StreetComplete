package de.westnordost.streetcomplete.util.ocr

import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import kotlin.math.max

private const val LONG_EDGE = 960
private const val MULTIPLE_OF = 128

// see inference.yml of the model. The model expects the channels in the order blue, green, red
private const val MEAN_1 = 0.485f
private const val MEAN_2 = 0.456f
private const val MEAN_3 = 0.406f
private const val STD_1 = 0.229f
private const val STD_2 = 0.224f
private const val STD_3 = 0.225f

/** Finds where in the image there is text, with the model PP-OCRv5 mobile detection */
internal class TextDetector(private val session: OrtSession, private val runner: CancellableRunner) {

    fun detect(image: Bitmap): List<List<ImagePoint>> {
        val scale = LONG_EDGE.toFloat() / max(image.width, image.height)
        val width = toMultiple(image.width * scale)
        val height = toMultiple(image.height * scale)

        val scaled = Bitmap.createScaledBitmap(image, width, height, true)
        val pixels = scaled.getPixels()
        if (scaled !== image) scaled.recycle()

        val count = width * height
        val input = allocateFloats(3 * count)
        for (i in 0 until count) {
            val pixel = pixels[i]
            input.put(i, ((pixel and 255) / 255f - MEAN_1) / STD_1)
            input.put(count + i, ((pixel shr 8 and 255) / 255f - MEAN_2) / STD_2)
            input.put(2 * count + i, ((pixel shr 16 and 255) / 255f - MEAN_3) / STD_3)
        }
        val shape = longArrayOf(1, 3, height.toLong(), width.toLong())
        val (probabilities) = runner.run(session, input, shape, shrinkMemory = false)
        return findTextAreas(probabilities, width, height, image.width, image.height)
    }

    private fun toMultiple(size: Float): Int =
        max(MULTIPLE_OF, (size + MULTIPLE_OF - 1).toInt() / MULTIPLE_OF * MULTIPLE_OF)
}

internal fun Bitmap.getPixels(): IntArray =
    IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
