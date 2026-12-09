package de.westnordost.streetcomplete.screens.main.edithistory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Icon
import androidx.compose.material.LocalMinimumInteractiveComponentEnforcement
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.westnordost.streetcomplete.data.edithistory.Edit
import de.westnordost.streetcomplete.data.osm.edits.ElementEdit
import de.westnordost.streetcomplete.data.osm.geometry.ElementPointGeometry
import de.westnordost.streetcomplete.data.osm.mapdata.ElementType
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.data.osm.osmquests.OsmQuestHidden
import de.westnordost.streetcomplete.quests.recycling.AddRecyclingType
import de.westnordost.streetcomplete.resources.*
import de.westnordost.streetcomplete.screens.main.controls.MapButton
import de.westnordost.streetcomplete.ui.common.UndoIcon
import de.westnordost.streetcomplete.ui.ktx.selectionFrame
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** One item in the edit history sidebar list. Selectable and when selected, an undo button is
 *  clickable. */
@OptIn(ExperimentalMaterialApi::class)
@Composable
fun EditHistoryItem(
    selected: Boolean,
    onSelect: () -> Unit,
    onUndo: () -> Unit,
    onReviewInfo: (() -> Unit)? = null,
    edit: Edit,
    modifier: Modifier = Modifier,
    undoEnabled: Boolean = true,
) {
    val backgroundColor = when {
        edit.isSynced == true -> MaterialTheme.colors.onSurface.copy(alpha = 0.1f)
        else -> MaterialTheme.colors.surface
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(backgroundColor)
            .selectionFrame(selected)
            .selectable(
                selected = selected,
                onClick = onSelect
            ),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .padding(4.dp)
        ) {
            EditImage(edit)
        }
        AnimatedVisibility(
            visible = selected,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            if (onReviewInfo != null) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MapButton(onClick = onReviewInfo, enabled = undoEnabled, contentPadding = 4.dp) {
                            Icon(painterResource(Res.drawable.ic_info_outline_24), stringResource(Res.string.element_review_attention))
                        }
                        MapButton(onClick = onUndo, enabled = undoEnabled, contentPadding = 4.dp) {
                            UndoIcon()
                        }
                    }
                }
            } else {
                MapButton(onClick = onUndo, enabled = undoEnabled, contentPadding = 8.dp) {
                    UndoIcon()
                }
            }
        }
    }
}

@Preview
@Composable
private fun PreviewEditsColumnItem() {
    var selected by remember { mutableStateOf(false) }
    EditHistoryItem(
        selected = selected,
        onSelect = { selected = !selected },
        onUndo = {},
        modifier = Modifier.width(80.dp),
        edit = OsmQuestHidden(ElementType.NODE, 1L, AddRecyclingType(), ElementPointGeometry(LatLon(0.0, 0.0)), 1L),
    )
}
