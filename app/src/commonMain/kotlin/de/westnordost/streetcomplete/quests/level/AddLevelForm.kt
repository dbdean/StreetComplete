package de.westnordost.streetcomplete.quests.level

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import de.westnordost.osmfeatures.FeatureDictionary
import de.westnordost.streetcomplete.data.osm.edits.MapDataWithEditsSource
import de.westnordost.streetcomplete.data.osm.geometry.ElementGeometry
import de.westnordost.streetcomplete.data.osm.mapdata.Element
import de.westnordost.streetcomplete.data.osm.osmquests.Answer
import de.westnordost.streetcomplete.data.osm.osmquests.QuestAction
import de.westnordost.streetcomplete.osm.level.Level
import de.westnordost.streetcomplete.osm.level.levelsIntersect
import de.westnordost.streetcomplete.osm.level.parseLevelsOrNull
import de.westnordost.streetcomplete.osm.level.parseSelectableLevels
import de.westnordost.streetcomplete.resources.Res
import de.westnordost.streetcomplete.resources.quest_level_all_levels
import de.westnordost.streetcomplete.resources.quest_level_multiple_levels
import de.westnordost.streetcomplete.resources.quest_level_single_level
import de.westnordost.streetcomplete.screens.main.map.getIcon
import de.westnordost.streetcomplete.screens.main.map.getTitle
import de.westnordost.streetcomplete.ui.common.quest.AnswerItem
import de.westnordost.streetcomplete.ui.common.quest.LocalMapMarkersCallback
import de.westnordost.streetcomplete.ui.common.quest.Marker
import de.westnordost.streetcomplete.ui.common.quest.QuestForm
import de.westnordost.streetcomplete.util.ktx.toShortString
import de.westnordost.streetcomplete.util.math.enclosingBoundingBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
fun AddLevelForm(
    on: (QuestAction<String>) -> Unit,
    filterPredicate: (element: Element) -> Boolean,
    geometry: ElementGeometry,
    mapDataSource: MapDataWithEditsSource = koinInject(),
    featureDictionary: FeatureDictionary = koinInject(),
) {

    var level by rememberSaveable { mutableStateOf<Double?>(null) }
    var toLevel by rememberSaveable { mutableStateOf<Double?>(null) }
    var isRangeMode by rememberSaveable { mutableStateOf(false) }
    var selectableLevels by rememberSerializable { mutableStateOf<List<Double>>(emptyList()) }
    var elementsAndGeometry by rememberSerializable { mutableStateOf<List<Pair<Element, ElementGeometry>>>(emptyList()) }
    var allLevelsRange by rememberSaveable { mutableStateOf<String?>(null) }

    val position = geometry.center
    LaunchedEffect(position) {
        val bbox = position.enclosingBoundingBox(50.0)
        val mapData = withContext(Dispatchers.IO) { mapDataSource.getMapDataWithGeometry(bbox) }
        val elementsWithLevels = mapData.filter(filterPredicate)

        elementsAndGeometry = elementsWithLevels.mapNotNull { e ->
            mapData.getGeometry(e.type, e.id)?.let { geometry -> e to geometry }
        }

        selectableLevels = parseSelectableLevels(elementsWithLevels.map { it.tags })
        allLevelsRange = findAllLevelsRange(mapData, position)
    }

    fun getMarkers(from: Double?, to: Double?, rangeMode: Boolean): List<Marker> {
        val selected = when {
            rangeMode && from != null && to != null -> listOf(Level.Range(minOf(from, to), maxOf(from, to)))
            from != null -> listOf(Level.Single(from))
            else -> return emptyList()
        }
        return elementsAndGeometry
            .filter { (element, _) ->
                parseLevelsOrNull(element.tags).levelsIntersect(selected)
            }
            .map { (element, geometry) ->
                Marker(
                    geometry = geometry,
                    icon = getIcon(featureDictionary, element),
                    title = getTitle(element.tags)
                )
            }
    }

    val mapMarkersCallback = LocalMapMarkersCallback.current
    LaunchedEffect(level, toLevel, isRangeMode) {
        mapMarkersCallback?.invoke(getMarkers(level, toLevel, isRangeMode))
    }

    val isComplete = if (isRangeMode) level != null && toLevel != null && level != toLevel else level != null

    QuestForm(
        on = on,
        isComplete = isComplete,
        onClickOk = {
            val answer = if (isRangeMode) formatLevelRange(level!!, toLevel!!) else level!!.toShortString()
            on(Answer(answer))
        },
        otherAnswers = {
            listOfNotNull(
                allLevelsRange?.let { range ->
                    AnswerItem(stringResource(Res.string.quest_level_all_levels, range)) {
                        on(Answer(range))
                    }
                },
                AnswerItem(
                    stringResource(if (isRangeMode) Res.string.quest_level_single_level else Res.string.quest_level_multiple_levels)
                ) {
                    isRangeMode = !isRangeMode
                },
            )
        },
    ) {
        if (isRangeMode) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LevelForm(
                    level = level,
                    onLevelChange = { level = it },
                    selectableLevels = selectableLevels,
                )
                Text("–", style = MaterialTheme.typography.h6)
                LevelForm(
                    level = toLevel,
                    onLevelChange = { toLevel = it },
                    selectableLevels = selectableLevels,
                )
            }
        } else {
            LevelForm(
                level = level,
                onLevelChange = { level = it },
                selectableLevels = selectableLevels,
            )
        }
    }
}
