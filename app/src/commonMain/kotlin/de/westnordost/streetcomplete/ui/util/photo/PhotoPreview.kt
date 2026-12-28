package de.westnordost.streetcomplete.ui.util.photo

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.io.files.Path

/** Decode a photo so that it is upright (EXIF + quarter turns) and neither side is longer than
 *  [maxEdge], without ever decoding more of it than necessary. Returns null if it can't be decoded. */
expect suspend fun decodePhotoPreview(path: Path, rotationQuarterTurns: Int, maxEdge: Int): ImageBitmap?

expect fun ImageBitmap.toPoiPhotoDisplayImage(): PoiPhotoDisplayImage
