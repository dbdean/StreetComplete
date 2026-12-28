package de.westnordost.streetcomplete.ui.util.photo

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import de.westnordost.streetcomplete.util.ocr.decodePhoto
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path

actual suspend fun decodePhotoPreview(path: Path, rotationQuarterTurns: Int, maxEdge: Int): ImageBitmap? =
    withContext(Dispatchers.Default) {
        try {
            decodePhoto(path.toString(), rotationQuarterTurns, null, maxEdge).asImageBitmap()
        } catch (_: IOException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

actual fun ImageBitmap.toPoiPhotoDisplayImage() = PoiPhotoDisplayImage(width, height, asAndroidBitmap())
