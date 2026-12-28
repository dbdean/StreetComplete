package de.westnordost.streetcomplete.ui.util.photo

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.io.files.Path

actual suspend fun decodePhotoPreview(path: Path, rotationQuarterTurns: Int, maxEdge: Int): ImageBitmap? = null

actual fun ImageBitmap.toPoiPhotoDisplayImage() = PoiPhotoDisplayImage(width, height, this)
