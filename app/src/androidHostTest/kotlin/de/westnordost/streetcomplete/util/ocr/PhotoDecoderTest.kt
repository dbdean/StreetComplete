package de.westnordost.streetcomplete.util.ocr

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoDecoderTest {
    @get:Rule val folder = TemporaryFolder()

    // as seen by the user: red    green
    //                      blue   white
    private val upright = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)

    @Test fun `photo is upright for any orientation`() {
        // corners as stored in the file, i.e. before the rotation is applied
        val stored = mapOf(
            ExifInterface.ORIENTATION_NORMAL to upright,
            ExifInterface.ORIENTATION_ROTATE_90 to listOf(Color.GREEN, Color.WHITE, Color.RED, Color.BLUE),
            ExifInterface.ORIENTATION_ROTATE_180 to listOf(Color.WHITE, Color.BLUE, Color.GREEN, Color.RED),
            ExifInterface.ORIENTATION_ROTATE_270 to listOf(Color.BLUE, Color.RED, Color.WHITE, Color.GREEN),
        )
        for ((orientation, colors) in stored) {
            val isTurned = orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_ROTATE_270
            val file = createPhoto(if (isTurned) 300 else 400, if (isTurned) 400 else 300, colors, orientation)

            val bitmap = decodePhoto(file.path, 0, null, 1000)
            assertEquals(400 to 300, bitmap.width to bitmap.height, "$orientation")
            bitmap.assertCorners(upright, "$orientation")

            // only the right half as seen by the user
            val right = decodePhoto(file.path, 0, PhotoCropRect(0.5f, 0f, 1f, 1f), 1000)
            assertEquals(200 to 300, right.width to right.height, "$orientation")
            right.assertCorners(listOf(Color.GREEN, Color.GREEN, Color.WHITE, Color.WHITE), "$orientation")
        }
    }

    @Test fun `additional rotation`() {
        val file = createPhoto(400, 300, upright, ExifInterface.ORIENTATION_NORMAL)
        val bitmap = decodePhoto(file.path, 1, null, 1000)
        assertEquals(300 to 400, bitmap.width to bitmap.height)
        bitmap.assertCorners(listOf(Color.BLUE, Color.RED, Color.WHITE, Color.GREEN))

        // the crop refers to the photo as displayed, i.e. rotated
        val top = decodePhoto(file.path, 1, PhotoCropRect(0f, 0f, 1f, 0.5f), 1000)
        assertEquals(300 to 200, top.width to top.height)
        top.assertCorners(listOf(Color.BLUE, Color.RED, Color.BLUE, Color.RED))
    }

    @Test fun `is not larger than requested`() {
        val file = createPhoto(4000, 1000, upright, ExifInterface.ORIENTATION_ROTATE_90)
        for (edge in listOf(3000, 2000, 1999, 300)) {
            val bitmap = decodePhoto(file.path, 0, null, edge)
            assertEquals(edge, bitmap.height)
            assertTrue(abs(edge / 4 - bitmap.width) <= 1, "${bitmap.width}")
        }
        // enlarging doesn't make sense
        assertEquals(4000, decodePhoto(file.path, 0, null, 5000).height)
    }

    @Test fun `unreadable files`() {
        assertFailsWith<IOException> { decodePhoto(File(folder.root, "missing.jpg").path, 0, null, 1000) }
        assertFailsWith<IOException> { decodePhoto(folder.newFile().path, 0, null, 1000) }
        val text = folder.newFile().apply { writeText("not an image") }
        assertFailsWith<IOException> { decodePhoto(text.path, 0, null, 1000) }
    }

    private fun createPhoto(width: Int, height: Int, corners: List<Int>, orientation: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(
            IntArray(width * height) { i ->
                corners[(if (i % width < width / 2) 0 else 1) + (if (i / width < height / 2) 0 else 2)]
            },
            0, width, 0, 0, width, height
        )
        val file = folder.newFile()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file
    }

    private fun Bitmap.assertCorners(expected: List<Int>, message: String = "") {
        val actual = listOf(5 to 5, width - 6 to 5, 5 to height - 6, width - 6 to height - 6)
            .map { (x, y) -> getPixel(x, y) }
        assertTrue(
            actual.zip(expected).all { (a, b) ->
                abs(Color.red(a) - Color.red(b)) < 40 &&
                abs(Color.green(a) - Color.green(b)) < 40 &&
                abs(Color.blue(a) - Color.blue(b)) < 40
            },
            "$message ${actual.map { it.toUInt().toString(16) }}"
        )
    }
}
