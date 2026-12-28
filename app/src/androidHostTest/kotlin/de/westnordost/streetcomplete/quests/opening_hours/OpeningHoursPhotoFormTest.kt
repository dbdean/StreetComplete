package de.westnordost.streetcomplete.quests.opening_hours

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.westnordost.osmfeatures.FeatureDictionary
import de.westnordost.streetcomplete.Prefs
import de.westnordost.streetcomplete.data.meta.CountryInfo
import de.westnordost.streetcomplete.data.meta.IncompleteCountryInfo
import de.westnordost.streetcomplete.data.osm.edits.MapDataWithEditsSource
import de.westnordost.streetcomplete.data.osm.mapdata.Element
import de.westnordost.streetcomplete.data.osm.osmquests.Answer
import de.westnordost.streetcomplete.data.osm.osmquests.OsmElementQuestType
import de.westnordost.streetcomplete.data.osm.osmquests.QuestAction
import de.westnordost.streetcomplete.data.preferences.Preferences
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import de.westnordost.streetcomplete.testutils.inMemoryPrefs
import de.westnordost.streetcomplete.testutils.node
import de.westnordost.streetcomplete.ui.common.quest.LocalElement
import de.westnordost.streetcomplete.ui.common.quest.LocalQuestType
import de.westnordost.streetcomplete.ui.opening_hours_photo.FakeTextRecognizer
import de.westnordost.streetcomplete.ui.opening_hours_photo.OpeningHoursPhotoFiles
import de.westnordost.streetcomplete.ui.opening_hours_photo.OpeningHoursPhotoImport
import de.westnordost.streetcomplete.ui.opening_hours_photo.rememberOpeningHoursPhotoSession
import de.westnordost.streetcomplete.ui.opening_hours_photo.texts
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException
import de.westnordost.streetcomplete.util.ocr.TextRecognizer
import dev.mokkery.mock
import io.github.vinceglb.filekit.initializer.FileKitInitializer
import kotlinx.io.files.SystemFileSystem
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS")
class OpeningHoursPhotoFormTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val recognizer = FakeTextRecognizer()
    private val actions = ArrayList<QuestAction<OpeningHoursAnswer>>()
    private val preferences = inMemoryPrefs()
    private val koin = koinApplication {
        modules(module {
            single<Preferences> { preferences }
            single<MapDataWithEditsSource> { mock() }
            single { FeatureDictionary.create(SystemFileSystem, "src/commonMain/composeResources/files/osmfeatures/default") }
        })
    }

    private val country = CountryInfo("DE", listOf(
        IncompleteCountryInfo(officialLanguages = listOf("de"), workweek = "Mo-Fr")
    ))

    @Before fun initFileKit() {
        FileKitInitializer().create(RuntimeEnvironment.getApplication())
    }

    @After fun closeKoin() { koin.close() }

    @Test fun `filled in hours are answered with ok`() {
        showForm()
        compose.onNodeWithText("The photo stays on your device.").assertExists()
        compose.onNodeWithContentDescription("OK").assertDoesNotExist()

        read("Mo-Fr 8:00-18:00 Uhr")
        waitFor("Filled in from the photo, please check")
        compose.onNodeWithText("Please check completeness. No times recognized for: Saturday, Sunday")
            .assertExists()
        compose.onNodeWithText("Public holidays are not mentioned on the sign.").assertExists()
        compose.onNodeWithText("Mo-Fr 8:00-18:00 Uhr").assertExists()
        // nothing is saved without confirmation
        assertEquals(0, actions.size)

        compose.onNodeWithContentDescription("OK").performClick()
        compose.waitForIdle()
        assertEquals("Mo-Fr 08:00-18:00", answeredHours())
    }

    @Test fun `undo empties the form again`() {
        showForm()
        read("Mo-Fr 8:00-18:00 Uhr")
        waitFor("Filled in from the photo, please check")
        click("Undo")
        waitFor("Read from the photo:")
        compose.onNodeWithContentDescription("OK").assertDoesNotExist()
        click("Fill in")
        waitFor("Filled in from the photo, please check")
        compose.onNodeWithContentDescription("OK").assertExists()
    }

    @Test fun `what has been edited is not said to be from the photo after undo`() {
        showForm()
        read("Mo-Fr 8:00-18:00 Uhr\nSa 9:00-13:00 Uhr")
        waitFor("Filled in from the photo, please check")
        compose.onAllNodesWithContentDescription("Delete").onLast().performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Undo", ignoreCase = true).performScrollTo()
        click("Undo")
        waitFor("Your previous input:")
        compose.onNodeWithText("Read from the photo:").assertDoesNotExist()
        compose.onNodeWithText("Mo-Fr 08:00-18:00").assertExists()
        click("Fill in")
        compose.onNodeWithContentDescription("OK").performClick()
        assertEquals("Mo-Fr 08:00-18:00", answeredHours())
    }

    @Test fun `replace existing hours`() {
        showForm("Mo 10:00-12:00")
        read("Mo-Fr 8:00-18:00 Uhr")
        waitFor("Something else has already been entered. Read from the photo:")
        compose.onNodeWithText("Mo-Fr 08:00-18:00").assertExists()
        click("Replace")
        compose.onNodeWithContentDescription("OK").performClick()
        assertEquals("Mo-Fr 08:00-18:00", answeredHours())
    }

    @Test fun `keep existing hours`() {
        showForm("Mo 10:00-12:00")
        read("Mo-Fr 8:00-18:00 Uhr")
        waitFor("Something else has already been entered. Read from the photo:")
        click("Keep")
        compose.onNodeWithText("Read sign").assertExists()
        compose.onNodeWithContentDescription("OK").performClick()
        assertEquals("Mo 10:00-12:00", answeredHours())
    }

    @Test fun `unclear sign shows reason and recognized text but fills in nothing`() {
        showForm()
        read("Mo-Fr 8:00-18:00 Uhr\nSa nach Vereinbarung")
        waitFor("Nothing filled in because the sign is not entirely clear")
        compose.onNodeWithText("Mo-Fr 8:00-18:00 Uhr\nSa nach Vereinbarung").assertExists()
        compose.onNodeWithText("Select area").assertExists()
        compose.onNodeWithText("New photo").assertExists()
        compose.onNodeWithContentDescription("OK").assertDoesNotExist()
    }

    @Test fun `cancel reading`() {
        showForm()
        recognizer.answerLater()
        click("Read sign")
        waitFor("Reading the sign…")
        click("Cancel")
        compose.onNodeWithText("Read sign").assertExists()
        assertEquals(0, actions.size)
    }

    @Test fun `errors are explained`() {
        showForm()
        recognizer.answer = { throw TextRecognitionException(TextRecognitionException.Reason.NotEnoughMemory) }
        click("Read sign")
        waitFor("Not enough free memory. Close other apps and try again.")
        recognizer.answer = { throw TextRecognitionException(TextRecognitionException.Reason.UnreadablePhoto) }
        click("New photo")
        waitFor("The photo cannot be read. Take a new one.")
        read("nothing of interest", button = "New photo")
        waitFor("No opening hours found on the photo")
    }

    @Test fun `always open has to be confirmed`() {
        showForm()
        read("24 Stunden geöffnet")
        waitFor("In other words, is it open any time, every day?")
        assertEquals(0, actions.size)
        click("Yes, I am sure")
        assertEquals(AlwaysOpen, assertIs<Answer<*>>(actions.single()).value)
    }

    @Test fun `not shown if text recognition is not possible`() {
        setHasCamera(true)
        showOriginalForm(null)
        compose.onNodeWithText("Read sign").assertDoesNotExist()
    }

    @Test fun `not shown if text recognition is not available on this device`() {
        setHasCamera(true)
        showOriginalForm(FakeTextRecognizer(isAvailable = false))
        compose.onNodeWithText("Read sign").assertDoesNotExist()
    }

    @Test fun `not shown without camera`() {
        setHasCamera(false)
        showOriginalForm(recognizer)
        compose.onNodeWithText("Read sign").assertDoesNotExist()
    }

    @Test fun `shown with camera and text recognition`() {
        setHasCamera(true)
        showOriginalForm(recognizer)
        compose.onNodeWithText("Read sign").assertExists()
    }

    private fun setHasCamera(value: Boolean) {
        shadowOf(RuntimeEnvironment.getApplication().packageManager)
            .setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, value)
    }

    private fun showOriginalForm(textRecognizer: TextRecognizer?) {
        if (textRecognizer != null) koin.koin.declare(textRecognizer)
        setContent(null) { element ->
            AddOpeningHoursForm(on = { actions.add(it) }, element = element, countryInfo = country)
        }
    }

    /** the same only that "taking a photo" does not involve any other app */
    private fun showForm(existing: String? = null) {
        setContent(existing) { element ->
            AddOpeningHoursForm(
                on = { actions.add(it) },
                element = element,
                countryInfo = country,
                photoImport = { hours, onChange, onAlwaysOpen ->
                    val files = OpeningHoursPhotoFiles(folder.root)
                    val session = rememberOpeningHoursPhotoSession(files, recognizer, hours, onChange, onAlwaysOpen)
                    val scope = rememberCoroutineScope()
                    OpeningHoursPhotoImport(
                        session = session,
                        openingHours = hours,
                        onTakePhoto = {
                            session.createPhotoFile()
                            session.onPhotoTaken(true, scope)
                        },
                        onAlwaysOpen = onAlwaysOpen
                    )
                }
            )
        }
        // "is this still correct?"
        if (existing != null) click("No")
    }

    private fun setContent(
        existing: String?,
        form: @Composable (Element) -> Unit
    ) {
        Prefs.preferences = preferences
        val element = node(tags = mapOf("shop" to "bakery") + listOfNotNull(existing?.let { "opening_hours" to it }))
        val quest: OsmElementQuestType<*> = AddOpeningHours()
        compose.setContent {
            KoinIsolatedContext(koin) {
                MaterialTheme {
                    CompositionLocalProvider(LocalQuestType provides quest, LocalElement provides element) {
                        form(element)
                    }
                }
            }
        }
    }

    private fun read(text: String, button: String = "Read sign") {
        recognizer.answer = { texts(text) }
        click(button)
    }

    private fun click(text: String) {
        compose.onNodeWithText(text, ignoreCase = true).performClick()
        compose.waitForIdle()
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun answeredHours(): String {
        val answer = assertIs<Answer<*>>(actions.single()).value
        return assertIs<RegularOpeningHours>(answer).hours.toOpeningHours().toString()
    }
}
