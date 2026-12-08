package de.westnordost.streetcomplete.quests.is_sidepath

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.westnordost.streetcomplete.data.osm.geometry.ElementGeometry
import de.westnordost.streetcomplete.data.osm.mapdata.Element
import de.westnordost.streetcomplete.data.osm.osmquests.Action
import de.westnordost.streetcomplete.data.osm.osmquests.Answer
import de.westnordost.streetcomplete.data.osm.osmquests.QuestAction
import de.westnordost.streetcomplete.resources.*
import de.westnordost.streetcomplete.ui.common.item_select.ImageWithLabel
import de.westnordost.streetcomplete.ui.common.quest.ItemSelectQuestForm
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun AddIsSidepathForm(
    on: (QuestAction<IsSidepathAnswer>) -> Unit,
    element: Element,
    geometry: ElementGeometry,
) {
    val completingExistingSidepath = element.tags["is_sidepath"] == "yes"
    var step by rememberSaveable {
        mutableStateOf(
            if (completingExistingSidepath) {
                IsSidepathFormStep.ChooseRoad
            } else {
                IsSidepathFormStep.AskIfSidepath
            }
        )
    }

    when (step) {
        IsSidepathFormStep.AskIfSidepath -> {
            val isFootway = element.tags["highway"] == "footway"
            val options = buildList {
                if (isFootway) add(AskIfSidepathOption.Sidewalk)
                add(AskIfSidepathOption.ParallelPath)
                add(AskIfSidepathOption.No)
                add(AskIfSidepathOption.Crossing)
                add(AskIfSidepathOption.TrafficIsland)
            }
            ItemSelectQuestForm(
                on = { action ->
                    when (action) {
                        is Answer -> when (action.value) {
                            AskIfSidepathOption.Sidewalk -> on(Answer(IsSidepathAnswer.IsSidewalk))
                            AskIfSidepathOption.ParallelPath -> step = IsSidepathFormStep.ChooseRoad
                            AskIfSidepathOption.No -> on(Answer(IsSidepathAnswer.No))
                            AskIfSidepathOption.Crossing -> on(Answer(IsSidepathAnswer.IsCrossing))
                            AskIfSidepathOption.TrafficIsland -> on(Answer(IsSidepathAnswer.IsTrafficIsland))
                        }
                        is Action -> on(action)
                    }
                },
                items = options,
                itemContent = { option ->
                    ImageWithLabel(
                        painter = painterResource(option.iconRes),
                        label = stringResource(option.labelRes),
                        modifier = Modifier.padding(4.dp),
                    )
                },
                itemsPerRow = 2,
                submitOnSelection = true,
                showSelectionHint = false,
            )
        }

        IsSidepathFormStep.ChooseRoad -> {
            SidepathChooseRoadForm(
                on = on,
                pathGeometry = geometry,
                mapAnswer = { ofName, ofHighway, ofRef ->
                    IsSidepathAnswer.Yes(ofName, ofHighway, ofRef)
                },
                onBack = if (completingExistingSidepath) {
                    null
                } else {
                    { step = IsSidepathFormStep.AskIfSidepath }
                },
                bottomOptionLabelRes = if (completingExistingSidepath) {
                    Res.string.quest_is_sidepath_road_metadata_not_sidepath
                } else {
                    Res.string.quest_is_sidepath_road_cant_say
                },
                onBottomOptionSelected = if (completingExistingSidepath) {
                    { on(Answer(IsSidepathAnswer.No)) }
                } else {
                    { on(Answer(IsSidepathAnswer.CantSayWhichRoad)) }
                },
                // Completion mode: "can't say" in addition to "No Sidepath", so that a truthful
                // answer exists when the mapper cannot tell which road the path belongs to.
                cantSayOptionLabelRes = if (completingExistingSidepath) {
                    Res.string.quest_is_sidepath_road_cant_say
                } else {
                    null
                },
                onCantSayOptionSelected = if (completingExistingSidepath) {
                    { on(Answer(IsSidepathAnswer.CantSayWhichRoad)) }
                } else {
                    null
                },
                preferredHighway = element.tags["is_sidepath:of"].takeIf { completingExistingSidepath },
                roadSelectionProducesChanges = if (completingExistingSidepath) {
                    // Uses the same writer as the answer: a road whose tags already match only
                    // records check_date:is_sidepath:of, so the truthful road stays selectable
                    // without ever submitting an empty edit.
                    { ofName, ofHighway, ofRef ->
                        sidepathRoadSelectionProducesChanges(
                            element.tags,
                            ofName,
                            ofHighway,
                            ofRef,
                        )
                    }
                } else {
                    { _, _, _ -> true }
                },
            )
        }
    }
}

@Serializable
private enum class AskIfSidepathOption(
    val iconRes: DrawableResource,
    val labelRes: StringResource,
) {
    Sidewalk(Res.drawable.sidepath_answer_sidewalk, Res.string.quest_is_sidepath_answer_sidewalk),
    ParallelPath(Res.drawable.sidepath_answer_parallel_path, Res.string.quest_is_sidepath_answer_parallel_path),
    No(Res.drawable.sidepath_answer_no, Res.string.quest_generic_hasFeature_no),
    Crossing(Res.drawable.sidepath_answer_crossing, Res.string.quest_is_sidepath_answer_is_crossing),
    TrafficIsland(Res.drawable.sidepath_answer_traffic_island, Res.string.quest_is_sidepath_answer_traffic_island),
}

private enum class IsSidepathFormStep {
    AskIfSidepath,
    ChooseRoad,
}
