package de.westnordost.streetcomplete.quests.water_dog_bowl

import androidx.compose.runtime.Composable
import de.westnordost.streetcomplete.data.meta.CountryInfo
import de.westnordost.streetcomplete.data.osm.geometry.ElementGeometry
import de.westnordost.streetcomplete.data.osm.mapdata.Element
import de.westnordost.streetcomplete.data.osm.osmquests.OsmFilterQuestType
import de.westnordost.streetcomplete.data.osm.osmquests.QuestAction
import de.westnordost.streetcomplete.data.user.achievements.EditTypeAchievement.CITIZEN
import de.westnordost.streetcomplete.data.user.achievements.EditTypeAchievement.OUTDOORS
import de.westnordost.streetcomplete.osm.Tags
import de.westnordost.streetcomplete.resources.*
import de.westnordost.streetcomplete.ui.common.quest.YesNoQuestForm
import de.westnordost.streetcomplete.util.ktx.toYesNo

class AddWaterDogBowl : OsmFilterQuestType<Boolean>() {

    override val elementFilter = """
        nodes, ways with
          (
            amenity ~ drinking_water|water_point
            or man_made ~ water_tap|drinking_fountain
          )
          and access !~ no|private
          and !dog
    """
    override val changesetComment = "Survey whether drinking water has a bowl for dogs"
    override val wikiLink = "Key:dog"
    override val icon = Res.drawable.quest_water_dog_bowl
    override val title = Res.string.quest_waterDogBowl_title
    override val achievements = listOf(CITIZEN, OUTDOORS)

    @Composable
    override fun Form(on: (QuestAction<Boolean>) -> Unit, element: Element, geometry: ElementGeometry, countryInfo: CountryInfo) {
        YesNoQuestForm(on)
    }

    override fun applyAnswerTo(answer: Boolean, tags: Tags, geometry: ElementGeometry, timestampEdited: Long) {
        tags["dog"] = answer.toYesNo()
    }
}
