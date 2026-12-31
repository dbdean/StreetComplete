package de.westnordost.streetcomplete.ui.opening_hours_photo

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ContentAlpha
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.westnordost.osm_opening_hours.model.Weekday
import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignIssue.Code
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignNote
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignRow
import de.westnordost.streetcomplete.osm.opening_hours.sign.Vocabulary
import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import de.westnordost.streetcomplete.resources.*
import de.westnordost.streetcomplete.ui.common.Button2
import de.westnordost.streetcomplete.ui.common.ButtonStyle
import de.westnordost.streetcomplete.ui.common.Details
import de.westnordost.streetcomplete.ui.common.opening_hours.getDisplayName
import de.westnordost.streetcomplete.ui.common.opening_hours.joinToLocalizedString
import de.westnordost.streetcomplete.ui.util.photo.decodePhotoPreview
import de.westnordost.streetcomplete.ui.util.photo.rememberHasCamera
import de.westnordost.streetcomplete.ui.util.photo.rememberTakePhotoLauncher
import de.westnordost.streetcomplete.util.ktx.systemTimeNow
import de.westnordost.streetcomplete.util.ktx.toLocalDate
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException.Reason
import de.westnordost.streetcomplete.util.ocr.TextRecognizer
import de.westnordost.streetcomplete.util.readBundledText
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.path
import kotlinx.io.files.Path
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.getKoin
import java.io.File

/** Enter opening hours by taking a photo of the sign. It is read on the device.
 *
 *  Shows nothing if that's not possible on this device.
 *
 *  @param onAlwaysOpen called when it should be suggested to answer that it's always open */
@Composable
fun OpeningHoursPhotoImport(
    openingHours: HierarchicOpeningHours,
    onChange: (HierarchicOpeningHours) -> Unit,
    onAlwaysOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val koin = getKoin()
    val recognizer = remember(koin) { koin.getOrNull<TextRecognizer>() }
    if (recognizer?.isAvailable != true || !rememberHasCamera()) return

    val files = remember { OpeningHoursPhotoFiles(File(FileKit.cacheDir.path)) }
    val session = rememberOpeningHoursPhotoSession(files, recognizer, openingHours, onChange, onAlwaysOpen)
    val scope = rememberCoroutineScope()

    val takePhoto = rememberTakePhotoLauncher { file -> session.onPhotoTaken(file != null, scope) }

    // don't open the camera twice if tapped twice
    var isCameraOpening by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        isCameraOpening = false
        onPauseOrDispose { }
    }

    OpeningHoursPhotoImport(
        session = session,
        openingHours = openingHours,
        onTakePhoto = {
            if (!isCameraOpening) {
                takePhoto(PlatformFile(session.createPhotoFile()))
                isCameraOpening = true
            }
        },
        onAlwaysOpen = onAlwaysOpen,
        modifier = modifier,
    )
}

@Composable
internal fun rememberOpeningHoursPhotoSession(
    files: OpeningHoursPhotoFiles,
    recognizer: TextRecognizer,
    openingHours: HierarchicOpeningHours,
    onChange: (HierarchicOpeningHours) -> Unit,
    onAlwaysOpen: () -> Unit,
): OpeningHoursPhotoSession {
    val currentOpeningHours by rememberUpdatedState(openingHours)
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnAlwaysOpen by rememberUpdatedState(onAlwaysOpen)
    // still the same if everything is recreated, e.g. because the app was killed while the camera was open
    val awaited = rememberSaveable { mutableStateOf<String?>(null) }
    val session = remember {
        val editor = object : OpeningHoursEditor {
            override var openingHours: HierarchicOpeningHours
                get() = currentOpeningHours
                set(value) { currentOnChange(value) }
            override fun suggestAlwaysOpen() { currentOnAlwaysOpen() }
        }
        OpeningHoursPhotoSession(
            files, editor, recognizer, ::loadVocabulary, { systemTimeNow().toLocalDate() }, awaited
        )
    }
    DisposableEffect(session) {
        session.open()
        onDispose { session.close() }
    }
    return session
}

private suspend fun loadVocabulary() = Vocabulary(
    supported = listOf("de", "en").map { readBundledText("opening_hours_sign/$it.json") },
    unsupported = listOf(readBundledText("opening_hours_sign/unsupported.json"))
)

@Composable
internal fun OpeningHoursPhotoImport(
    session: OpeningHoursPhotoSession,
    openingHours: HierarchicOpeningHours,
    onTakePhoto: () -> Unit,
    onAlwaysOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var isPhotoShown by remember { mutableStateOf(false) }
    var isSelectingArea by remember { mutableStateOf(false) }
    var isCameraBroken by remember { mutableStateOf(false) }
    val reading = session.reading
    val result = session.result

    fun takePhoto() {
        isCameraBroken = try {
            onTakePhoto()
            false
        } catch (_: Exception) {
            session.onPhotoTaken(false, scope)
            true
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when {
            reading != null -> Reading(photo = reading, onClickCancel = session::cancelReading)
            result != null -> Result(
                result = result,
                isEditorEmpty = openingHours.isEmpty(),
                onClickPhoto = { isPhotoShown = true },
                onClickSelectArea = { isSelectingArea = true; isPhotoShown = true },
                onClickNewPhoto = ::takePhoto,
                onClickApply = session::apply,
                onClickUndo = session::undo,
                onClickDismiss = session::dismiss,
                onClickAlwaysOpen = onAlwaysOpen,
            )
            else -> Button2(onClick = ::takePhoto, style = ButtonStyle.Outlined) {
                Icon(painterResource(Res.drawable.ic_camera_24), null)
                Text(stringResource(Res.string.opening_hours_photo_read_sign), Modifier.padding(start = 8.dp))
            }
        }
        if (isCameraBroken) {
            Text(stringResource(Res.string.opening_hours_photo_error_camera), color = MaterialTheme.colors.error)
        }
        SmallText(stringResource(Res.string.opening_hours_photo_privacy))
    }

    if (isPhotoShown && result != null) {
        SignPhotoDialog(
            photo = result.photo,
            isSelectingArea = isSelectingArea,
            onSelectingAreaChange = { isSelectingArea = it },
            onDismissRequest = { isPhotoShown = false; isSelectingArea = false },
            onReadArea = { photo ->
                isPhotoShown = false
                isSelectingArea = false
                session.read(photo, scope)
            }
        )
    }
}

@Composable
private fun Reading(photo: SignPhoto, onClickCancel: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Thumbnail(photo)
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(
            text = stringResource(Res.string.opening_hours_photo_reading),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
        )
        Button2(onClick = onClickCancel, style = ButtonStyle.Text) {
            Text(stringResource(Res.string.cancel))
        }
    }
}

@Composable
private fun Result(
    result: SignPhotoResult,
    isEditorEmpty: Boolean,
    onClickPhoto: () -> Unit,
    onClickSelectArea: () -> Unit,
    onClickNewPhoto: () -> Unit,
    onClickApply: () -> Unit,
    onClickUndo: () -> Unit,
    onClickDismiss: () -> Unit,
    onClickAlwaysOpen: () -> Unit,
) {
    val outcome = result.outcome
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Thumbnail(result.photo, Modifier.clickable(
            onClickLabel = stringResource(Res.string.opening_hours_photo_enlarge),
            role = Role.Button,
            onClick = onClickPhoto
        ).testTag("opening_hours_photo_thumbnail"))
        Text(
            text = stringResource(outcome.getTitle(isEditorEmpty)),
            modifier = Modifier
                .weight(1f)
                .align(Alignment.CenterVertically)
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = if (outcome is SignPhotoOutcome.Failed) MaterialTheme.colors.error else LocalContentColor.current
        )
        IconButton(onClick = onClickDismiss) {
            Icon(
                painter = painterResource(Res.drawable.ic_clear_24),
                contentDescription = stringResource(Res.string.opening_hours_photo_remove)
            )
        }
    }

    if (outcome is SignPhotoOutcome.Offered) {
        Text(outcome.hours.toOpeningHours().toString(), fontFamily = FontFamily.Monospace)
    }
    for (issue in outcome.issues.distinctBy { it.messageResource to it.rows }) {
        Remark(stringResource(issue.messageResource), issue.rows, result.rows)
    }
    for (note in outcome.notes) {
        Note(note, result.rows)
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (outcome) {
            is SignPhotoOutcome.Applied -> {
                TextButton(Res.string.opening_hours_photo_undo, onClickUndo)
            }
            is SignPhotoOutcome.Offered -> {
                TextButton(
                    if (isEditorEmpty) Res.string.opening_hours_photo_apply else Res.string.opening_hours_photo_replace,
                    onClickApply
                )
                if (!isEditorEmpty) TextButton(Res.string.opening_hours_photo_keep, onClickDismiss)
            }
            is SignPhotoOutcome.AlwaysOpen -> {
                TextButton(Res.string.quest_openingHours_answer_247, onClickAlwaysOpen)
            }
            is SignPhotoOutcome.SameAsEntered -> {}
            is SignPhotoOutcome.Unclear, SignPhotoOutcome.NoHours, SignPhotoOutcome.NoText,
            is SignPhotoOutcome.Failed -> {
                TextButton(Res.string.opening_hours_photo_select_area, onClickSelectArea)
            }
        }
        TextButton(Res.string.opening_hours_photo_new_photo, onClickNewPhoto)
    }

    if (result.rows.isNotEmpty()) {
        val expandRecognizedText = outcome.notes.any { it is SignNote.DaysUnmentioned }
        RecognizedText(
            result.rows,
            outcome.issues.flatMapTo(HashSet()) { it.rows },
            result.photo,
            initiallyExpanded = expandRecognizedText,
        )
    }
}

/** The recognized text, with the rows that are a problem emphasized. Initially only shown if there
 *  are any problems. */
@Composable
private fun RecognizedText(
    rows: List<SignRow>,
    emphasizedRows: Set<Int>,
    photo: SignPhoto,
    initiallyExpanded: Boolean = false,
) {
    var isExpanded by remember(photo) {
        mutableStateOf(emphasizedRows.isNotEmpty() || initiallyExpanded)
    }
    Details(
        expanded = isExpanded,
        onExpandedChange = { isExpanded = it },
        summary = { Text(stringResource(Res.string.opening_hours_photo_recognized_text)) }
    ) {
        Text(
            text = buildAnnotatedString {
                rows.forEachIndexed { i, row ->
                    if (i > 0) append('\n')
                    if (i in emphasizedRows) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(row.text) }
                    } else {
                        append(row.text)
                    }
                }
            },
            modifier = Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.body2
        )
    }
}

@Composable
private fun Note(note: SignNote, rows: List<SignRow>) {
    when (note) {
        is SignNote.DaysUnmentioned -> {
            // weekdays come first and in the same order
            val days = note.days.sorted().map { Weekday.entries[it.ordinal].getDisplayName() }
            WarningText(stringResource(Res.string.opening_hours_photo_note_days, days.joinToLocalizedString()))
        }
        SignNote.HolidaysUnmentioned -> SmallText(stringResource(Res.string.opening_hours_photo_note_holidays))
        SignNote.RulesMerged -> SmallText(stringResource(Res.string.opening_hours_photo_note_merged))
        is SignNote.OtherAreaIgnored ->
            Remark(stringResource(Res.string.opening_hours_photo_note_other_area), note.rows, rows)
        is SignNote.ValidSince ->
            Remark(stringResource(Res.string.opening_hours_photo_note_valid_since), note.rows, rows)
        is SignNote.ClosesAfterMidnight ->
            Remark(stringResource(Res.string.opening_hours_photo_note_after_midnight), note.rows, rows)
        is SignNote.UnusualNotation ->
            Remark(stringResource(Res.string.opening_hours_photo_note_unusual), note.rows, rows)
    }
}

/** [text] and to which of the [allRows] it refers, unless these are too many to be helpful */
@Composable
private fun Remark(text: String, rows: Set<Int>, allRows: List<SignRow>) {
    val quotes = rows.sorted().mapNotNull { allRows.getOrNull(it)?.text }
        .takeIf { it.size <= MAX_QUOTED_ROWS }.orEmpty()
        .map { stringResource(Res.string.opening_hours_photo_rows, it) }
    SmallText((listOf(text) + quotes).joinToString(" "))
}

private const val MAX_QUOTED_ROWS = 2

@Composable
private fun SmallText(text: String) {
    Text(
        text = text,
        color = LocalContentColor.current.copy(alpha = LocalContentAlpha.current * ContentAlpha.medium),
        style = MaterialTheme.typography.body2
    )
}

@Composable
private fun WarningText(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colors.error,
        style = MaterialTheme.typography.body2
    )
}

@Composable
private fun TextButton(text: StringResource, onClick: () -> Unit) {
    Button2(onClick = onClick, style = ButtonStyle.Text) { Text(stringResource(text)) }
}

@Composable
private fun Thumbnail(photo: SignPhoto, modifier: Modifier = Modifier) {
    var image by remember(photo.file, photo.rotationQuarterTurns) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(photo.file, photo.rotationQuarterTurns) {
        image = decodePhotoPreview(Path(photo.file.path), photo.rotationQuarterTurns, THUMBNAIL_EDGE)
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = LocalContentColor.current.copy(alpha = 0.1f)
    ) {
        Box(modifier.size(72.dp)) {
            image?.let {
                Image(
                    bitmap = it,
                    contentDescription = stringResource(Res.string.opening_hours_photo_photo),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
        }
    }
}

private const val THUMBNAIL_EDGE = 384

private val SignPhotoOutcome.issues: List<SignIssue>
    get() = (this as? SignPhotoOutcome.Unclear)?.issues.orEmpty()

private val SignPhotoOutcome.notes: List<SignNote>
    get() = when (this) {
        is SignPhotoOutcome.Applied -> notes
        is SignPhotoOutcome.Offered -> notes
        is SignPhotoOutcome.SameAsEntered -> notes
        is SignPhotoOutcome.AlwaysOpen -> notes
        else -> emptyList()
    }

private fun SignPhotoOutcome.getTitle(isEditorEmpty: Boolean): StringResource = when (this) {
    is SignPhotoOutcome.Applied -> Res.string.opening_hours_photo_applied
    is SignPhotoOutcome.Offered ->
        if (isEdited) Res.string.opening_hours_photo_offered_edited
        else if (isEditorEmpty) Res.string.opening_hours_photo_offered_empty
        else Res.string.opening_hours_photo_offered
    is SignPhotoOutcome.SameAsEntered -> Res.string.opening_hours_photo_same
    is SignPhotoOutcome.AlwaysOpen -> Res.string.opening_hours_photo_always_open
    is SignPhotoOutcome.Unclear -> Res.string.opening_hours_photo_unclear
    SignPhotoOutcome.NoHours -> Res.string.opening_hours_photo_no_hours
    SignPhotoOutcome.NoText -> Res.string.opening_hours_photo_no_text
    is SignPhotoOutcome.Failed -> when (reason) {
        Reason.NotEnoughMemory -> Res.string.opening_hours_photo_error_memory
        Reason.UnreadablePhoto -> Res.string.opening_hours_photo_error_photo
        Reason.Failed -> Res.string.opening_hours_photo_error
    }
}

private val SignIssue.messageResource: StringResource get() = when (code) {
    Code.DaysMissing -> Res.string.opening_hours_photo_issue_days_missing
    Code.TimesMissing -> Res.string.opening_hours_photo_issue_times_missing
    Code.TimeIncomplete -> Res.string.opening_hours_photo_issue_time_incomplete
    Code.TimeAmbiguous -> Res.string.opening_hours_photo_issue_time_ambiguous
    Code.TimeInvalid -> Res.string.opening_hours_photo_issue_time_invalid
    Code.TimeApproximate -> Res.string.opening_hours_photo_issue_time_approximate
    Code.DaysAmbiguous -> Res.string.opening_hours_photo_issue_days_ambiguous
    Code.SeasonAmbiguous -> Res.string.opening_hours_photo_issue_season_ambiguous
    Code.RulesConflict -> Res.string.opening_hours_photo_issue_conflict
    Code.HolidayNightAmbiguous -> Res.string.opening_hours_photo_issue_holiday_night
    Code.SelectorUnsupported -> Res.string.opening_hours_photo_issue_unsupported
    Code.OnlyClosed -> Res.string.opening_hours_photo_issue_only_closed
    Code.AreaUnclear -> Res.string.opening_hours_photo_issue_area
    // the only suspicion that doesn't refer to any text
    Code.TextSuspect ->
        if (rows.isEmpty()) Res.string.opening_hours_photo_issue_missing_row
        else Res.string.opening_hours_photo_issue_text
    Code.LanguageUnsupported -> Res.string.opening_hours_photo_issue_language
    Code.AppointmentOnly -> Res.string.opening_hours_photo_issue_appointment
    Code.LayoutAmbiguous -> Res.string.opening_hours_photo_issue_layout
    Code.DateNotExpressible -> Res.string.opening_hours_photo_issue_dates
    Code.DaysNotExpressible -> Res.string.opening_hours_photo_issue_special_days
    Code.CommentNotExpressible -> Res.string.opening_hours_photo_issue_comment
    Code.NotExpressible, Code.Mismatch -> Res.string.opening_hours_photo_issue_not_expressible
    Code.TooLong -> Res.string.opening_hours_photo_issue_too_long
}
