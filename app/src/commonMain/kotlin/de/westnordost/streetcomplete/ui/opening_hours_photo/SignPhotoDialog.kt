package de.westnordost.streetcomplete.ui.opening_hours_photo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.westnordost.streetcomplete.resources.*
import de.westnordost.streetcomplete.ui.common.Button2
import de.westnordost.streetcomplete.ui.common.ButtonStyle
import de.westnordost.streetcomplete.ui.common.ZoomableImage
import de.westnordost.streetcomplete.ui.poi_photo_ai.PhotoCropEditor
import de.westnordost.streetcomplete.ui.util.photo.decodePhotoPreview
import de.westnordost.streetcomplete.ui.util.photo.rotated
import de.westnordost.streetcomplete.ui.util.photo.toPoiPhotoDisplayImage
import kotlinx.io.files.Path
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Shows the photo in full size to compare it with what has been recognized. Optionally, an area can
 *  be selected and rotated in order to read it again. */
@Composable
internal fun SignPhotoDialog(
    photo: SignPhoto,
    isSelectingArea: Boolean,
    onSelectingAreaChange: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
    onReadArea: (SignPhoto) -> Unit,
) {
    var rotation by remember(photo) { mutableIntStateOf(photo.rotationQuarterTurns) }
    var crop by remember(photo) { mutableStateOf(photo.crop) }
    var image by remember(photo.file, rotation) { mutableStateOf<ImageBitmap?>(null) }
    var isFailed by remember(photo.file, rotation) { mutableStateOf(false) }
    LaunchedEffect(photo.file, rotation) {
        image = decodePhotoPreview(Path(photo.file.path), rotation, MAX_EDGE)
        isFailed = image == null
    }

    fun rotate(clockwise: Boolean) {
        rotation = (rotation + if (clockwise) 1 else 3) % 4
        crop = crop.rotated(clockwise)
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.safeDrawingPadding().padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isSelectingArea) {
                    Text(
                        text = stringResource(Res.string.opening_hours_photo_select_area_hint),
                        style = MaterialTheme.typography.body2
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val currentImage = image
                    when {
                        isFailed -> Text(stringResource(Res.string.opening_hours_photo_no_preview))
                        currentImage == null -> CircularProgressIndicator()
                        isSelectingArea -> PhotoCropEditor(
                            image = remember(currentImage) { currentImage.toPoiPhotoDisplayImage() },
                            crop = crop,
                            onCropChange = { crop = it },
                            modifier = Modifier.fillMaxSize()
                        )
                        else -> {
                            val description = stringResource(Res.string.opening_hours_photo_photo)
                            Box(Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = description }) {
                                ZoomableImage(
                                    image = remember(currentImage) { BitmapPainter(currentImage) },
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    zoomRange = 1f..5f,
                                )
                            }
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Button2(onClick = onDismissRequest, style = ButtonStyle.Text) {
                        Text(stringResource(Res.string.close))
                    }
                    if (isSelectingArea) {
                        IconButton(onClick = { rotate(clockwise = false) }) {
                            Icon(
                                painterResource(Res.drawable.ic_undo_24),
                                stringResource(Res.string.poi_photo_ai_rotate_ccw)
                            )
                        }
                        IconButton(onClick = { rotate(clockwise = true) }) {
                            Icon(
                                painterResource(Res.drawable.ic_undo_24),
                                stringResource(Res.string.poi_photo_ai_rotate_cw),
                                Modifier.scale(-1f, 1f)
                            )
                        }
                        Button2(
                            onClick = { onReadArea(SignPhoto(photo.file, rotation, crop)) },
                            enabled = image != null
                        ) {
                            Text(stringResource(Res.string.opening_hours_photo_read_area))
                        }
                    } else {
                        Button2(onClick = { onSelectingAreaChange(true) }, enabled = image != null) {
                            Text(stringResource(Res.string.opening_hours_photo_select_area))
                        }
                    }
                }
            }
        }
    }
}

/** More than enough for any screen, but much less than what cameras deliver */
private const val MAX_EDGE = 2048
