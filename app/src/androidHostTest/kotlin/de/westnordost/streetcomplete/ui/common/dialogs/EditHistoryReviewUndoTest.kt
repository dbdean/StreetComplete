package de.westnordost.streetcomplete.ui.common.dialogs

import android.app.Application
import androidx.compose.material.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import de.westnordost.osmfeatures.FeatureDictionary
import de.westnordost.streetcomplete.data.osm.edits.ElementEditsController
import de.westnordost.streetcomplete.data.osmnotes.edits.NoteEditsController
import de.westnordost.streetcomplete.data.osmnotes.edits.NoteEditsUploader
import de.westnordost.streetcomplete.data.upload.UploadController
import de.westnordost.streetcomplete.screens.main.edithistory.EditHistorySidebar
import de.westnordost.streetcomplete.screens.main.edithistory.EditItem
import de.westnordost.streetcomplete.testutils.edit
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.io.files.FileSystem
import kotlinx.io.files.SystemFileSystem
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS")
class EditHistoryReviewUndoTest {
    @get:Rule val compose = createComposeRule()

    private val elementEdit = edit(id = 199L)
    private val noteEdits = mock<NoteEditsController>()
    private val elementEdits = mock<ElementEditsController> {
        every { editNeedsUserAttention(any()) } returns true
        every { get(199L) } returns elementEdit
    }
    private val uploadController = mock<UploadController>()
    private val koin = koinApplication {
        modules(module {
            single<ElementEditsController> { elementEdits }
            single<NoteEditsController> { noteEdits }
            single { NoteEditsUploader(noteEdits, mock(), mock(), mock(), mock(), mock()) }
            single<UploadController> { uploadController }
            single<Lazy<FeatureDictionary>>(named("FeatureDictionaryLazy")) { lazy { error("unused") } }
            single<de.westnordost.streetcomplete.util.platform.PlatformToaster> { mock() }
            single<FileSystem> { SystemFileSystem }
        })
    }

    @After fun close() { koin.close() }

    private fun show(onUndo: suspend () -> Boolean) {
        compose.setContent {
            KoinIsolatedContext(koin) {
                MaterialTheme {
                    EditHistorySidebar(
                        editItems = listOf(EditItem(elementEdit, false, false)),
                        selectedEdit = elementEdit,
                        isUploading = false,
                        onSelectEdit = {},
                        onUndoEdit = { onUndo() },
                        onDismissRequest = {},
                        getEditElement = { null },
                        getNoteCreationAttempt = { null },
                    )
                }
            }
        }
    }

    @Test fun `sidebar exposes both review info and undo buttons for edit needing attention`() {
        var undos = 0
        show { undos++; true }

        compose.onNodeWithContentDescription("Needs review").assertIsDisplayed()
        compose.onNodeWithContentDescription("Undo").assertIsDisplayed()

        compose.onNodeWithContentDescription("Undo").performClick()
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil { undos == 1 }
        assertEquals(1, undos)
    }

    @Test fun `review dialog offers undo for unresolved edit`() {
        var undos = 0
        show { undos++; true }

        compose.onNodeWithContentDescription("Needs review").performClick()
        compose.onNodeWithText("Local edit #199").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil { undos == 1 }
        assertEquals(1, undos)
    }
}
