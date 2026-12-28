package de.westnordost.streetcomplete.util.ocr

/** Text and the average confidence of its characters */
data class ReadText(val text: String, val confidence: Float)

/** Turns the output of a text recognition model into text.
 *
 *  For each step from left to right, the model outputs a score for each character. The same character
 *  in successive steps counts once, unless there is a blank in between. This is known as "greedy CTC
 *  decoding".
 *
 *  @param scores the scores for all characters for the first step, then for the second step, ...
 *  @param characters the characters the model knows. The first one is the blank */
fun decodeCharacterScores(scores: FloatArray, characters: List<String>): ReadText {
    require(scores.size % characters.size == 0)
    val text = StringBuilder()
    var confidence = 0f
    var count = 0
    var last = 0
    for (step in 0 until scores.size / characters.size) {
        val offset = step * characters.size
        var best = 0
        for (i in 1 until characters.size) {
            if (scores[offset + i] > scores[offset + best]) best = i
        }
        if (best != 0 && best != last) {
            text.append(characters[best])
            confidence += scores[offset + best]
            count++
        }
        last = best
    }
    return ReadText(text.toString(), if (count == 0) 0f else confidence / count)
}
