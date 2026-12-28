package de.westnordost.streetcomplete.util.ocr

import kotlin.test.Test
import kotlin.test.assertEquals

class CharacterScoresTest {
    private val characters = listOf("", "a", "b", " ")

    @Test fun `repeated characters count once unless there is a blank in between`() {
        assertEquals(ReadText("ab b", 1f), decode(1, 1, 0, 2, 2, 3, 2))
        assertEquals(ReadText("aa", 1f), decode(1, 0, 1))
    }

    @Test fun `nothing recognized`() {
        assertEquals(ReadText("", 0f), decode())
        assertEquals(ReadText("", 0f), decode(0, 0, 0))
    }

    @Test fun `confidence is the average of the first step of each character`() {
        val scores = floatArrayOf(
            0f, 0.5f, 0f, 0f,
            0f, 0.9f, 0f, 0f,
            0f, 0f, 1f, 0f,
        )
        assertEquals(ReadText("ab", 0.75f), decodeCharacterScores(scores, characters))
    }

    private fun decode(vararg steps: Int): ReadText =
        decodeCharacterScores(steps.flatMap { step -> List(4) { if (it == step) 1f else 0f } }.toFloatArray(), characters)
}
