package com.nuvio.app.features.details

import com.nuvio.app.features.details.MetaScreenSectionKey.CAST
import com.nuvio.app.features.details.MetaScreenSectionKey.DETAILS
import com.nuvio.app.features.details.MetaScreenSectionKey.EPISODES
import com.nuvio.app.features.details.MetaScreenSectionKey.MORE_LIKE_THIS
import com.nuvio.app.features.details.MetaScreenSectionKey.REVIEWS
import com.nuvio.app.features.details.MetaScreenSectionKey.TRAILERS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DetailSectionTabsTest {

    private fun group(vararg keys: MetaScreenSectionKey) = DetailSectionGroup(
        key = keys.joinToString("-") { it.name },
        sections = keys.mapIndexed { index, key ->
            MetaScreenSectionItem(
                key = key,
                title = key.name,
                description = "",
                enabled = true,
                order = index,
                tabGroup = null,
            )
        },
    )

    private fun places(groups: List<DetailSectionGroup>, episodeListItems: Int? = null) =
        detailTabStarts(groups, episodeListItems).map { it.key to it.index }

    @Test
    fun onlySectionsThatAreThereHaveATab() {
        assertEquals(emptyList(), places(listOf(group(CAST), group(REVIEWS))))
        assertEquals(
            listOf(EPISODES to 1, DETAILS to 3),
            places(listOf(group(EPISODES), group(CAST), group(DETAILS))),
        )
    }

    @Test
    fun episodesAsItemsOfTheirOwnMoveWhatFollows() {
        val groups = listOf(group(CAST), group(EPISODES), group(DETAILS))
        assertEquals(listOf(EPISODES to 2, DETAILS to 13), places(groups, episodeListItems = 11))
        // A season without episodes has no items: nothing to scroll to.
        assertEquals(listOf(DETAILS to 2), places(groups, episodeListItems = 0))
    }

    @Test
    fun theSectionsOfAGroupBeginTogether() {
        val shared = group(EPISODES, CAST, TRAILERS)
        assertEquals(
            listOf(EPISODES to 1, TRAILERS to 1, DETAILS to 2),
            places(listOf(shared, group(DETAILS)), episodeListItems = 11),
        )
        assertEquals(EPISODES, shownDetailSection(shared, chosen = null, startsWithEpisodes = false))
        assertEquals(TRAILERS, shownDetailSection(shared, chosen = "TRAILERS", startsWithEpisodes = true))
        assertEquals(EPISODES, shownDetailSection(shared, chosen = "DETAILS", startsWithEpisodes = false))
        assertEquals(EPISODES, shownDetailSection(group(CAST, EPISODES), chosen = null, startsWithEpisodes = true))
    }

    // Items: 1 episodes, 2 cast, 3 more like this, 4 details.
    private val starts = detailTabStarts(
        listOf(group(EPISODES), group(CAST), group(MORE_LIKE_THIS), group(DETAILS)),
        episodeListItems = null,
    )

    private fun current(vararg offsets: Pair<Int, Int>, isAtEnd: Boolean = false) =
        currentDetailTab(starts, mapOf(*offsets), line = 160, viewportEnd = 800, isAtEnd = isAtEnd)

    @Test
    fun aSectionIsInViewOnceItReachesThePinnedRow() {
        assertNull(current())
        assertNull(current(0 to 0, 1 to 700))
        assertNull(current(0 to -500, 1 to 161))
        assertEquals(EPISODES, current(0 to -501, 1 to 160, 2 to 500))
        assertEquals(MORE_LIKE_THIS, current(3 to 100, 4 to 400))
    }

    @Test
    fun aSectionWithoutATabKeepsTheMarkOfTheOneBefore() {
        assertEquals(EPISODES, current(1 to -300, 2 to 90, 3 to 500))
        assertEquals(EPISODES, current(2 to -40, 3 to 300))
    }

    @Test
    fun atTheEndTheLastOneOnTheScreenIsInView() {
        assertEquals(DETAILS, current(2 to -200, 3 to 200, 4 to 600, isAtEnd = true))
        assertEquals(MORE_LIKE_THIS, current(2 to -200, 3 to 200, 4 to 800, isAtEnd = true))
    }
}
