package de.westnordost.streetcomplete.util.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import de.westnordost.streetcomplete.ui.util.photo.rotated
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Decode (a part of) a photo so that it is upright and neither side is longer than [maxEdge]. Never
 *  decodes more of it than necessary.
 *
 *  @param crop refers to the photo as displayed, i.e. after it has been rotated
 *  @throws IOException if it is not an image or is damaged */
internal fun decodePhoto(path: String, rotationQuarterTurns: Int, crop: PhotoCropRect?, maxEdge: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) throw IOException("Not an image")

    val quarterTurns = (getExifQuarterTurns(path) + rotationQuarterTurns).mod(4)
    var rect = crop ?: PhotoCropRect()
    repeat(quarterTurns) { rect = rect.rotated(clockwise = false) }

    val region = Rect(
        (rect.left * width).roundToInt().coerceIn(0, width - 1),
        (rect.top * height).roundToInt().coerceIn(0, height - 1),
        0, 0
    )
    region.right = (rect.right * width).roundToInt().coerceIn(region.left + 1, width)
    region.bottom = (rect.bottom * height).roundToInt().coerceIn(region.top + 1, height)

    // the decoder can only halve the size, the remainder is scaled below
    val longEdge = max(region.width(), region.height())
    val options = BitmapFactory.Options()
    options.inSampleSize = 1
    while (longEdge / (options.inSampleSize * 2) >= maxEdge) options.inSampleSize *= 2

    @Suppress("DEPRECATION") // the replacement requires API level 31
    val decoder = BitmapRegionDecoder.newInstance(path, false) ?: throw IOException("Not decodable")
    val decoded = try {
        decoder.decodeRegion(region, options) ?: throw IOException("Not decodable")
    } catch (e: IllegalArgumentException) {
        throw IOException(e)
    } finally {
        decoder.recycle()
    }

    val scale = min(1f, maxEdge.toFloat() / max(decoded.width, decoded.height))
    if (scale == 1f && quarterTurns == 0) return decoded
    val matrix = Matrix()
    matrix.postScale(
        max(1f, (decoded.width * scale).toInt().toFloat()) / decoded.width,
        max(1f, (decoded.height * scale).toInt().toFloat()) / decoded.height
    )
    matrix.postRotate(90f * quarterTurns)
    val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (result !== decoded) decoded.recycle()
    return result
}

private fun getExifQuarterTurns(path: String): Int =
    when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 1
        ExifInterface.ORIENTATION_ROTATE_180 -> 2
        ExifInterface.ORIENTATION_ROTATE_270 -> 3
        else -> 0
    }
