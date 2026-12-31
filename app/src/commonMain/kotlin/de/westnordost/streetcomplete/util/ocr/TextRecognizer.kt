package de.westnordost.streetcomplete.util.ocr

import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import kotlinx.io.files.Path

/** Reads the text in photos on the device, nothing is transmitted. */
interface TextRecognizer {
    /** Whether it works on this device */
    val isAvailable: Boolean

    /** Recognize all text in the photo. Only one photo is processed at a time. Can be cancelled at any
     *  time.
     *
     *  @param rotationQuarterTurns by how much to rotate the photo clockwise, in addition to its EXIF
     *                              orientation
     *  @param crop which part of the (rotated) photo to look at, null for all of it
     *  @throws TextRecognitionException */
    suspend fun recognize(
        photo: Path,
        rotationQuarterTurns: Int = 0,
        crop: PhotoCropRect? = null
    ): List<RecognizedText>
}

/** Why the text in a photo could not be read. Never contains any recognized text. */
class TextRecognitionException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        NotEnoughMemory,
        /** not a (complete) image file */
        UnreadablePhoto,
        Failed
    }
}
