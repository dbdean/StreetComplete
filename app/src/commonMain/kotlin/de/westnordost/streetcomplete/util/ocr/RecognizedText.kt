package de.westnordost.streetcomplete.util.ocr

data class ImagePoint(val x: Float, val y: Float)

/** A piece of text and where it is in the photo.
 *
 *  @param confidence from 0 to 1
 *  @param quad the corners top left, top right, bottom right, bottom left (as seen by a reader) */
data class RecognizedText(val text: String, val confidence: Float, val quad: List<ImagePoint>)
