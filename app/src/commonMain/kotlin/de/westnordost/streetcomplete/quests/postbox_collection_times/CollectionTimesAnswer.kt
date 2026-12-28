package de.westnordost.streetcomplete.quests.postbox_collection_times

import de.westnordost.streetcomplete.osm.opening_hours.HierarchicOpeningHours

sealed interface CollectionTimesAnswer {
    data object NoSign : CollectionTimesAnswer
}

/** Existing times confirmed unchanged */
data class UnchangedCollectionTimes(val times: String) : CollectionTimesAnswer

data class CollectionTimes(val times: HierarchicOpeningHours) : CollectionTimesAnswer
