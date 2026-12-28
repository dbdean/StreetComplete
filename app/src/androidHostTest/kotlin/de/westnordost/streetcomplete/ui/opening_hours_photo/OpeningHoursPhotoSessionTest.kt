package de.westnordost.streetcomplete.ui.opening_hours_photo

import android.app.Application
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.sign.Vocabulary
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.toRepresentableHierarchicOpeningHours
import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import de.westnordost.streetcomplete.util.ocr.ImagePoint
import de.westnordost.streetcomplete.util.ocr.RecognizedText
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException.Reason
import de.westnordost.streetcomplete.util.ocr.TextRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.io.files.Path
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpeningHoursPhotoSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val editor = FakeEditor()
    private val recognizer = FakeTextRecognizer()
    /** what is still there after the app has been killed */
    private var awaited: MutableState<String?> = mutableStateOf(null)
    private lateinit var files: OpeningHoursPhotoFiles
    private lateinit var session: OpeningHoursPhotoSession

    @Before fun setUp() {
        files = OpeningHoursPhotoFiles(folder.root)
        session = newSession()
    }

    @Test fun `clear sign is filled into empty editor`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")

        assertEquals("Mo-Fr 08:00-18:00", editor.value)
        assertIs<SignPhotoOutcome.Applied>(session.result?.outcome)
        assertNull(session.reading)
    }

    @Test fun `undo and apply again`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        session.undo()
        assertTrue(editor.openingHours.isEmpty())
        assertFalse(assertIs<SignPhotoOutcome.Offered>(session.result?.outcome).isEdited)
        session.apply()
        assertEquals("Mo-Fr 08:00-18:00", editor.value)
    }

    @Test fun `undo does not lose what has been edited in the meantime`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        editor.value = "Mo-Sa 08:00-18:00"
        session.undo()
        assertTrue(editor.openingHours.isEmpty())
        assertTrue(assertIs<SignPhotoOutcome.Offered>(session.result?.outcome).isEdited)
        session.apply()
        assertEquals("Mo-Sa 08:00-18:00", editor.value)
        // still not what has been read from the photo
        session.undo()
        assertTrue(assertIs<SignPhotoOutcome.Offered>(session.result?.outcome).isEdited)

        // so, another photo does not overwrite it either
        session.apply()
        takePhoto("Sa 9:00-12:00 Uhr")
        assertEquals("Mo-Sa 08:00-18:00", editor.value)
        assertFalse(assertIs<SignPhotoOutcome.Offered>(session.result?.outcome).isEdited)
        session.apply()
        assertEquals("Sa 09:00-12:00", editor.value)
        session.undo()
        assertEquals("Mo-Sa 08:00-18:00", editor.value)
    }

    @Test fun `existing input is only replaced when asked to`() = runTest {
        editor.value = "Mo 10:00-12:00"
        takePhoto("Mo-Fr 8:00-18:00 Uhr")

        assertEquals("Mo 10:00-12:00", editor.value)
        assertIs<SignPhotoOutcome.Offered>(session.result?.outcome)

        session.apply()
        assertEquals("Mo-Fr 08:00-18:00", editor.value)

        session.undo()
        assertEquals("Mo 10:00-12:00", editor.value)
    }

    @Test fun `existing input can be kept`() = runTest {
        editor.value = "Mo 10:00-12:00"
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        session.dismiss()

        assertEquals("Mo 10:00-12:00", editor.value)
        assertNull(session.result)
        assertNoPhotos()
    }

    @Test fun `input made while reading is not overwritten`() = runTest {
        val reading = recognizer.answerLater()
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        testScheduler.runCurrent()
        editor.value = "Mo 10:00-12:00"
        reading.complete(texts("Mo-Fr 8:00-18:00 Uhr"))
        awaitResult()

        assertEquals("Mo 10:00-12:00", editor.value)
        assertIs<SignPhotoOutcome.Offered>(session.result?.outcome)
    }

    @Test fun `same as existing input`() = runTest {
        editor.value = "Mo-Th 08:00-18:00; Fr 08:00-18:00"
        takePhoto("Mo-Fr 8:00-18:00 Uhr")

        assertEquals("Mo-Th 08:00-18:00; Fr 08:00-18:00", editor.value)
        assertIs<SignPhotoOutcome.SameAsEntered>(session.result?.outcome)
    }

    @Test fun `unclear signs change nothing`() = runTest {
        for (text in listOf("Mo-Fr 8:00-", "Mo-Fr 8:00-18:00 Uhr und nach Vereinbarung", "Fahrräder abstellen verboten", null)) {
            for (existing in listOf(null, "Mo 10:00-12:00")) {
                editor.value = existing
                takePhoto(text)
                assertEquals(existing, editor.value, text)
                val outcome = session.result!!.outcome
                assertTrue(
                    outcome is SignPhotoOutcome.Unclear || outcome is SignPhotoOutcome.NoHours || outcome is SignPhotoOutcome.NoText,
                    "$text: $outcome"
                )
                session.undo()
                session.apply()
                assertEquals(existing, editor.value, text)
            }
        }
    }

    @Test fun `always open is only suggested`() = runTest {
        takePhoto("24 Stunden geöffnet")
        assertIs<SignPhotoOutcome.AlwaysOpen>(session.result?.outcome)
        assertEquals(1, editor.suggestions)
        assertTrue(editor.openingHours.isEmpty())

        // not directly if something else has been entered
        editor.value = "Mo 10:00-12:00"
        takePhoto("24 Stunden geöffnet")
        assertIs<SignPhotoOutcome.AlwaysOpen>(session.result?.outcome)
        assertEquals(1, editor.suggestions)
        assertEquals("Mo 10:00-12:00", editor.value)
    }

    @Test fun `errors change nothing`() = runTest {
        editor.value = "Mo 10:00-12:00"
        for (reason in Reason.entries) {
            recognizer.answer = { throw TextRecognitionException(reason) }
            session.createPhotoFile()
        session.onPhotoTaken(true, this)
            awaitResult()
            assertEquals(SignPhotoOutcome.Failed(reason), session.result?.outcome)
        }
        recognizer.answer = { throw IndexOutOfBoundsException() }
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        awaitResult()
        assertEquals(SignPhotoOutcome.Failed(Reason.Failed), session.result?.outcome)
        assertEquals("Mo 10:00-12:00", editor.value)
        assertEquals(1, photos.size)
    }

    @Test fun `other area of the same photo`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        val photo = session.result!!.photo
        val area = photo.copy(rotationQuarterTurns = 1, crop = PhotoCropRect(0f, 0f, 0.5f, 0.5f))
        recognizer.answer = { texts("Mo-Fr 9:00-17:00 Uhr") }
        session.read(area, this)
        awaitResult()

        // the user has not touched what was filled in before, so no need to ask
        assertEquals("Mo-Fr 09:00-17:00", editor.value)
        assertEquals(area, session.result?.photo)
        assertEquals(area, recognizer.photos.last())
        assertTrue(photo.file.exists())
        // this goes back to the user's input, not to the previous reading
        session.undo()
        assertTrue(editor.openingHours.isEmpty())
    }

    @Test fun `other area after filled in hours were edited`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        editor.value = "Mo-Sa 08:00-18:00"
        recognizer.answer = { texts("Mo-Fr 9:00-17:00 Uhr") }
        session.read(session.result!!.photo, this)
        awaitResult()

        assertEquals("Mo-Sa 08:00-18:00", editor.value)
        assertIs<SignPhotoOutcome.Offered>(session.result?.outcome)
    }

    @Test fun `cancelled reading has no effect`() = runTest {
        val reading = recognizer.answerLater()
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        testScheduler.runCurrent()
        assertNotNull(session.reading)
        session.cancelReading()
        reading.complete(texts("Mo-Fr 8:00-18:00 Uhr"))
        settle()

        assertNull(session.reading)
        assertNull(session.result)
        assertTrue(editor.openingHours.isEmpty())
        assertNoPhotos()
    }

    @Test fun `cancelling the reading of another area returns to the previous result`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        val result = session.result!!
        recognizer.answerLater()
        session.read(result.photo.copy(rotationQuarterTurns = 1), this)
        testScheduler.runCurrent()
        session.cancelReading()
        settle()

        assertEquals(result, session.result)
        assertTrue(result.photo.file.exists())
    }

    @Test fun `new photo replaces the one that is being read`() = runTest {
        val first = recognizer.answerLater()
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        testScheduler.runCurrent()
        takePhoto("Mo-Fr 9:00-17:00 Uhr")
        first.complete(texts("Mo-Fr 8:00-18:00 Uhr"))
        settle()

        assertEquals("Mo-Fr 09:00-17:00", editor.value)
        assertEquals(listOf(session.result!!.photo.file.name), photos)
    }

    @Test fun `closing while reading`() = runTest {
        val reading = recognizer.answerLater()
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        testScheduler.runCurrent()
        session.close()
        reading.complete(texts("Mo-Fr 8:00-18:00 Uhr"))
        settle()

        assertTrue(editor.openingHours.isEmpty())
        assertNull(session.result)
        assertNoPhotos()
    }

    @Test fun `no photo taken`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        val result = session.result
        session.createPhotoFile()
        session.onPhotoTaken(false, this)

        assertEquals(result, session.result)
        assertEquals(1, photos.size)
    }

    @Test fun `camera opened several times`() = runTest {
        session.createPhotoFile()
        session.createPhotoFile()
        assertEquals(1, photos.size)
        session.onPhotoTaken(false, this)
        assertNoPhotos()
    }

    @Test fun `form is recreated while the camera is open`() = runTest {
        val file = session.createPhotoFile()
        session.close()
        assertTrue(file.exists())

        session = newSession()
        recognizer.answer = { texts("Mo-Fr 8:00-18:00 Uhr") }
        session.onPhotoTaken(true, this)
        awaitResult()
        assertEquals("Mo-Fr 08:00-18:00", editor.value)
        assertEquals(file, session.result?.photo?.file)
        session.close()
        assertNoPhotos()
    }

    @Test fun `app is killed while the camera is open`() = runTest {
        takePhoto("Mo-Fr 8:00-18:00 Uhr")
        editor.value = null
        val file = session.createPhotoFile()
        assertEquals(2, photos.size)

        // not closed, but only the saved state is still there
        awaited = mutableStateOf(awaited.value)
        session = newSession()
        session.open()
        assertEquals(listOf(file.name), photos)

        recognizer.answer = { texts("Sa 9:00-12:00 Uhr") }
        session.onPhotoTaken(true, this)
        awaitResult()
        assertEquals("Sa 09:00-12:00", editor.value)
    }

    @Test fun `app is killed while the camera is open and then no photo is taken`() = runTest {
        session.createPhotoFile()
        awaited = mutableStateOf(awaited.value)
        session = newSession()
        session.open()
        session.onPhotoTaken(false, this)
        assertNoPhotos()
        assertNull(session.reading)
    }

    @Test fun `return of a camera that is not awaited is ignored`() = runTest {
        session.onPhotoTaken(true, this)
        assertNull(session.reading)

        // opened twice
        session.createPhotoFile()
        session.createPhotoFile()
        recognizer.answer = { texts("Mo-Fr 8:00-18:00 Uhr") }
        session.onPhotoTaken(true, this)
        awaitResult()
        val result = session.result
        session.onPhotoTaken(true, this)
        session.onPhotoTaken(false, this)
        settle()
        assertEquals(result, session.result)
        assertEquals(1, recognizer.photos.size)
        assertEquals(1, photos.size)
    }

    @Test fun `opening the form removes what is left from before`() {
        files.create()
        files.create()
        session.open()
        assertNoPhotos()
    }

    @Test fun `opening the form does not remove the photo that is already being read`() = runTest {
        files.create()
        val file = session.createPhotoFile()
        recognizer.answer = { texts("Mo-Fr 8:00-18:00 Uhr") }
        session.onPhotoTaken(true, this)
        session.open()
        assertEquals(listOf(file.name), photos)
        awaitResult()
        assertEquals("Mo-Fr 08:00-18:00", editor.value)
    }

    @Test fun `only files that were created here can be accessed`() {
        val file = files.create()
        assertEquals(file, files.get(file.name))
        for (name in listOf(
            "", ".", "..", "sign_", "sign_.jpg", "other.jpg", "sign_1.png", "sign_..jpg", "sign_../sign_1.jpg", "../sign_1.jpg",
            "/opening_hours_photo/${file.name}", "content://provider/opening_hours_photo/${file.name}", file.path,
            "sign_a/b.jpg", "sign_a\\b.jpg", "sign_a%2Fb.jpg", "sign_1.jpg/", "sign_1.jpg\n", "sign_\u0000.jpg"
        )) {
            assertNull(files.get(name), name)
        }
        // already deleted
        file.delete()
        assertEquals(file, files.get(file.name))
    }

    @Test fun `abandoned photos are deleted on app start`() {
        val now = System.currentTimeMillis()
        val old = files.create().apply { setLastModified(now - 2 * 60 * 60 * 1000) }
        val recent = files.create()
        val other = File(old.parentFile, "other.jpg").apply { createNewFile(); setLastModified(0) }
        OpeningHoursPhotoFiles.deleteAbandoned(folder.root, now)

        assertFalse(old.exists())
        assertTrue(recent.exists())
        files.deleteAll()
        assertFalse(recent.exists())
        assertTrue(other.exists())
    }

    @After fun tearDown() {
        session.close()
    }

    private val photos: List<String> get() =
        File(folder.root, "opening_hours_photo").list().orEmpty().toList()

    private fun assertNoPhotos() = assertEquals(emptyList(), photos)

    private fun newSession() = OpeningHoursPhotoSession(
        files, editor, recognizer, ::testVocabulary, { LocalDate(2026, 12, 26) }, awaited
    )

    private fun TestScope.takePhoto(text: String?) {
        recognizer.answer = { if (text != null) texts(text) else emptyList() }
        session.createPhotoFile()
        session.onPhotoTaken(true, this)
        awaitResult()
    }

    /** interpreting the text runs on a real background thread */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.awaitResult() {
        repeat(500) {
            testScheduler.runCurrent()
            if (session.reading == null) return
            Thread.sleep(10)
        }
        error("No result")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.settle() {
        repeat(5) {
            testScheduler.runCurrent()
            Thread.sleep(20)
        }
        testScheduler.runCurrent()
    }
}

private class FakeEditor : OpeningHoursEditor {
    override var openingHours = HierarchicOpeningHours()
    var suggestions = 0

    override fun suggestAlwaysOpen() { suggestions++ }

    var value: String?
        get() = if (openingHours.isEmpty()) null else openingHours.toOpeningHours().toString()
        set(value) {
            openingHours = value?.toRepresentableHierarchicOpeningHours() ?: HierarchicOpeningHours()
        }
}

internal class FakeTextRecognizer(override val isAvailable: Boolean = true) : TextRecognizer {
    var answer: suspend () -> List<RecognizedText> = { emptyList() }
    val photos = ArrayList<SignPhoto>()

    fun answerLater(): CompletableDeferred<List<RecognizedText>> =
        CompletableDeferred<List<RecognizedText>>().also { deferred -> answer = { deferred.await() } }

    override suspend fun recognize(photo: Path, rotationQuarterTurns: Int, crop: PhotoCropRect?): List<RecognizedText> {
        photos.add(SignPhoto(File(photo.toString()), rotationQuarterTurns, crop!!))
        return answer()
    }
}

/** each line of text below the other */
internal fun texts(text: String): List<RecognizedText> = text.lines().mapIndexed { i, line ->
    val top = 100f + 60f * i
    val right = 100f + 20f * line.length
    RecognizedText(line, 0.99f, listOf(
        ImagePoint(100f, top), ImagePoint(right, top), ImagePoint(right, top + 40f), ImagePoint(100f, top + 40f)
    ))
}

internal fun testVocabulary(): Vocabulary {
    fun read(name: String) =
        File("src/commonMain/composeResources/files/opening_hours_sign/$name.json").readText()
    return Vocabulary(supported = listOf(read("de"), read("en")), unsupported = listOf(read("unsupported")))
}
