package de.westnordost.streetcomplete.ui.opening_hours_photo

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignNote
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignReadout
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignResult
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignRow
import de.westnordost.streetcomplete.osm.opening_hours.sign.Vocabulary
import de.westnordost.streetcomplete.osm.opening_hours.sign.meansTheSameAs
import de.westnordost.streetcomplete.osm.opening_hours.sign.readSign
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import de.westnordost.streetcomplete.util.logs.Log
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException
import de.westnordost.streetcomplete.util.ocr.TextRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.io.files.Path
import java.io.File

/** The part of the form the photo import has access to. */
interface OpeningHoursEditor {
    var openingHours: HierarchicOpeningHours

    /** Suggest the answer "open 24/7", which the user still has to confirm */
    fun suggestAlwaysOpen()
}

/** Which part of a photo to read, see [de.westnordost.streetcomplete.util.ocr.TextRecognizer] */
data class SignPhoto(
    val file: File,
    val rotationQuarterTurns: Int = 0,
    val crop: PhotoCropRect = PhotoCropRect(),
)

/** What came of a [photo], [rows] being the text that has been recognized */
data class SignPhotoResult(
    val photo: SignPhoto,
    val rows: List<SignRow>,
    val outcome: SignPhotoOutcome,
)

sealed interface SignPhotoOutcome {
    /** [hours] have been filled into the editor, in which there was [previous] */
    data class Applied(
        val hours: HierarchicOpeningHours,
        val previous: HierarchicOpeningHours,
        val notes: List<SignNote>,
        val isEdited: Boolean = false
    ) : SignPhotoOutcome

    /** [hours] are not in the editor because there is something else in it.
     *
     *  @param isEdited whether these are not what has been read but what the user made of it */
    data class Offered(
        val hours: HierarchicOpeningHours,
        val notes: List<SignNote>,
        val isEdited: Boolean = false
    ) : SignPhotoOutcome

    /** That's what is already in the editor */
    data class SameAsEntered(val notes: List<SignNote>) : SignPhotoOutcome

    data class AlwaysOpen(val notes: List<SignNote>) : SignPhotoOutcome

    data class Unclear(val issues: List<SignIssue>) : SignPhotoOutcome
    data object NoHours : SignPhotoOutcome
    data object NoText : SignPhotoOutcome
    data class Failed(val reason: TextRecognitionException.Reason) : SignPhotoOutcome
}

/** Reads opening hours from photos of signs into an [editor].
 *
 *  Never changes anything that has been entered in the editor without being told to and doesn't
 *  change anything at all if the sign is not completely clear. There is only one photo at a time,
 *  all others are deleted immediately.
 *
 *  @param awaited name of the file the camera app is supposed to write to, if it is open. Should be
 *    saved because the app may be killed in the meantime. */
@Stable
class OpeningHoursPhotoSession(
    private val files: OpeningHoursPhotoFiles,
    private val editor: OpeningHoursEditor,
    private val recognizer: TextRecognizer,
    private val loadVocabulary: suspend () -> Vocabulary,
    private val today: () -> LocalDate,
    awaited: MutableState<String?> = mutableStateOf(null),
) {
    var result: SignPhotoResult? by mutableStateOf(null)
        private set

    /** The photo that is currently being read, if any */
    var reading: SignPhoto? by mutableStateOf(null)
        private set

    private var job: Job? = null
    private var vocabulary: Vocabulary? = null

    private var awaited: String? by awaited

    /** To be called when the form is shown (again). Removes what is left from before. */
    fun open() = files.deleteAll(except = awaited ?: reading?.file?.name)

    /** Get the file to pass to the camera app */
    fun createPhotoFile(): File {
        awaited?.let(files::get)?.delete()
        return files.create().also { awaited = it.name }
    }

    /** To be called when the camera app is done. Has no effect if it wasn't opened or was already
     *  done, e.g. because it was opened twice.
     *
     *  What the camera app returns is not of interest, the photo is in the file it was told to use.
     *
     *  @param isTaken false if no photo has been taken */
    fun onPhotoTaken(isTaken: Boolean, scope: CoroutineScope) {
        val file = awaited?.let(files::get)
        awaited = null
        when {
            file == null -> return
            isTaken -> read(SignPhoto(file), scope)
            else -> file.delete()
        }
    }

    /** Read [photo], which may be the current one, e.g. just another part of it. Replaces a reading
     *  that is still in progress. */
    fun read(photo: SignPhoto, scope: CoroutineScope) {
        cancelReading(keep = photo.file)
        reading = photo
        job = scope.launch {
            val newResult = getResult(photo)
            val oldFile = result?.photo?.file
            reading = null
            result = newResult
            if (oldFile != photo.file) oldFile?.delete()
            if (newResult.outcome is SignPhotoOutcome.AlwaysOpen && editor.openingHours.isEmpty()) {
                editor.suggestAlwaysOpen()
            }
        }
    }

    /** Back to what was before the reading started */
    fun cancelReading() = cancelReading(keep = null)

    private fun cancelReading(keep: File?) {
        job?.cancel()
        job = null
        val file = reading?.file
        reading = null
        if (file != keep && file != result?.photo?.file) file?.delete()
    }

    /** Replace what is in the editor with the hours from the photo */
    fun apply() {
        val current = result ?: return
        val offered = current.outcome as? SignPhotoOutcome.Offered ?: return
        val applied = SignPhotoOutcome.Applied(offered.hours, editor.openingHours, offered.notes, offered.isEdited)
        editor.openingHours = offered.hours
        result = current.copy(outcome = applied)
    }

    /** Restore what was in the editor before. What is in the editor now can still be restored with
     *  [apply], even if it has been edited in the meantime. */
    fun undo() {
        val current = result ?: return
        val applied = current.outcome as? SignPhotoOutcome.Applied ?: return
        val hours = editor.openingHours.takeIf { !it.isEmpty() } ?: applied.hours
        editor.openingHours = applied.previous
        result = current.copy(
            outcome = SignPhotoOutcome.Offered(hours, applied.notes, applied.isEdited || hours != applied.hours)
        )
    }

    /** Done with the photo. What is in the editor stays as it is. */
    fun dismiss() {
        cancelReading()
        result?.photo?.file?.delete()
        result = null
    }

    /** To be called when the form is left. If the camera app is still open, its file is not deleted:
     *  The form may just be recreated. */
    fun close() = dismiss()

    private suspend fun getResult(photo: SignPhoto): SignPhotoResult =
        try {
            val texts = recognizer.recognize(Path(photo.file.path), photo.rotationQuarterTurns, photo.crop)
            val vocabulary = vocabulary ?: loadVocabulary().also { vocabulary = it }
            val readout = withContext(Dispatchers.Default) { readSign(texts, vocabulary, today()) }
            SignPhotoResult(photo, readout.rows, getOutcome(readout))
        } catch (e: CancellationException) {
            throw e
        } catch (e: TextRecognitionException) {
            Log.w(TAG, "Reading the photo failed: ${e.reason}, ${e.cause?.let { it::class.simpleName }}")
            SignPhotoResult(photo, emptyList(), SignPhotoOutcome.Failed(e.reason))
        } catch (e: Exception) {
            // neither crash nor log the message because it may contain text from the photo
            Log.w(TAG, "Reading the photo failed: ${e::class.simpleName}")
            SignPhotoResult(photo, emptyList(), SignPhotoOutcome.Failed(TextRecognitionException.Reason.Failed))
        }

    /** Fills in the hours, if they are clear and nothing else has been entered */
    private fun getOutcome(readout: SignReadout): SignPhotoOutcome = when (val read = readout.result) {
        is SignResult.Hours -> {
            val entered = editor.openingHours
            // if the user didn't touch what was read before, it is not an input to be protected
            val untouched = (result?.outcome as? SignPhotoOutcome.Applied)?.takeIf { !it.isEdited && it.hours == entered }
            when {
                entered.isEmpty() || untouched != null -> {
                    editor.openingHours = read.hours
                    SignPhotoOutcome.Applied(read.hours, untouched?.previous ?: entered, read.notes)
                }
                entered.meansTheSameAs(read.hours) -> SignPhotoOutcome.SameAsEntered(read.notes)
                else -> SignPhotoOutcome.Offered(read.hours, read.notes)
            }
        }
        is SignResult.AlwaysOpen -> SignPhotoOutcome.AlwaysOpen(read.notes)
        is SignResult.Unclear -> SignPhotoOutcome.Unclear(read.issues)
        SignResult.NoHours -> SignPhotoOutcome.NoHours
        SignResult.Empty -> SignPhotoOutcome.NoText
    }

    companion object {
        private const val TAG = "OpeningHoursPhoto"
    }
}

private fun HierarchicOpeningHours.meansTheSameAs(other: HierarchicOpeningHours): Boolean =
    this == other || isComplete()
        && toOpeningHours().toString().meansTheSameAs(other.toOpeningHours().toString())
