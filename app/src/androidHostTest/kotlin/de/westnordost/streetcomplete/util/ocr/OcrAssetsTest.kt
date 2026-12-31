package de.westnordost.streetcomplete.util.ocr

import org.junit.Test
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The models and the characters must fit together: if there are more or less characters or if they
 *  are in a different order, wrong text will be read without any error. */
class OcrAssetsTest {
    private val directory = File("src/androidMain/assets/ocr")

    @Test fun `files are the ones that have been tested`() {
        assertEquals(
            mapOf(
                "characters_latin.txt" to "c3ab00106e4a4d151a8575b1129b91901a68a35b79a81fd63faab00418b87d75",
                "detection.onnx" to "a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d",
                "recognition_latin.onnx" to "7888113072263cb471b93f66dd5e2ad70548dc526fa1ace760d0d973dd121498",
            ),
            directory.listFiles()!!.associate { it.name to it.sha256() }.toSortedMap()
        )
    }

    @Test fun `one character per line`() {
        val text = File(directory, "characters_latin.txt").readText()
        assertFalse('\r' in text)
        // no empty line at the end because that would be an additional character
        assertFalse(text.endsWith("\n"))
        val characters = text.split("\n")
        assertEquals(836, characters.size)
        assertTrue(characters.none { it.isEmpty() })
        assertTrue("0123456789:.-ÄÖÜäöüß".all { it.toString() in characters })
    }

    private fun File.sha256(): String =
        MessageDigest.getInstance("SHA-256").digest(readBytes()).joinToString("") { "%02x".format(it) }
}
