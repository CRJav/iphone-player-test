package com.nuvio.app.features.details

import com.nuvio.app.features.details.MetaScreenSectionKey.ACTIONS
import com.nuvio.app.features.details.MetaScreenSectionKey.CAST
import com.nuvio.app.features.details.MetaScreenSectionKey.COLLECTION
import com.nuvio.app.features.details.MetaScreenSectionKey.COMMENTS
import com.nuvio.app.features.details.MetaScreenSectionKey.DETAILS
import com.nuvio.app.features.details.MetaScreenSectionKey.EPISODES
import com.nuvio.app.features.details.MetaScreenSectionKey.MORE_LIKE_THIS
import com.nuvio.app.features.details.MetaScreenSectionKey.OVERVIEW
import com.nuvio.app.features.details.MetaScreenSectionKey.REVIEWS
import com.nuvio.app.features.details.MetaScreenSectionKey.TRAILERS
import com.nuvio.app.features.details.MetaScreenSectionKey.WHERE_TO_WATCH
import kotlin.test.Test
import kotlin.test.assertEquals

class MetaScreenSectionOrderTest {

    private val newDefault = listOf(
        OVERVIEW, ACTIONS, CAST, TRAILERS, EPISODES, COLLECTION, DETAILS,
        WHERE_TO_WATCH, REVIEWS, COMMENTS, MORE_LIKE_THIS,
    )

    private val oldDefault = listOf(
        "ACTIONS", "OVERVIEW", "PRODUCTION", "CAST", "COMMENTS", "TRAILERS",
        "EPISODES", "DETAILS", "COLLECTION", "MORE_LIKE_THIS",
    )

    @Test
    fun `nothing saved gives the default order`() {
        assertEquals(newDefault, metaSectionOrder(emptyList()))
        assertEquals(newDefault, metaSectionOrder(listOf("GONE")))
    }

    @Test
    fun `the untouched old order moves to the new default`() {
        assertEquals(newDefault, metaSectionOrder(oldDefault))
        assertEquals(newDefault, metaSectionOrder(oldDefault - "PRODUCTION"))
    }

    @Test
    fun `a custom order stays and gets the new sections after details`() {
        assertEquals(
            listOf(
                CAST, ACTIONS, OVERVIEW, DETAILS, WHERE_TO_WATCH, REVIEWS,
                COMMENTS, TRAILERS, EPISODES, COLLECTION, MORE_LIKE_THIS,
            ),
            metaSectionOrder(
                listOf(
                    "CAST", "ACTIONS", "OVERVIEW", "DETAILS", "PRODUCTION",
                    "COMMENTS", "TRAILERS", "EPISODES", "COLLECTION", "MORE_LIKE_THIS",
                ),
            ),
        )
    }

    @Test
    fun `only production moved is still a custom order`() {
        assertEquals(
            listOf(
                ACTIONS, OVERVIEW, CAST, COMMENTS, TRAILERS, EPISODES,
                DETAILS, WHERE_TO_WATCH, REVIEWS, COLLECTION, MORE_LIKE_THIS,
            ),
            metaSectionOrder((oldDefault - "PRODUCTION") + "PRODUCTION"),
        )
    }

    @Test
    fun `an order saved with the new sections is never moved`() {
        val lookingLikeTheOldOne = listOf(
            ACTIONS, OVERVIEW, CAST, COMMENTS, TRAILERS, EPISODES,
            DETAILS, WHERE_TO_WATCH, REVIEWS, COLLECTION, MORE_LIKE_THIS,
        )

        assertEquals(lookingLikeTheOldOne, metaSectionOrder(lookingLikeTheOldOne.map { it.name }))
    }

    @Test
    fun `one missing section goes directly after details`() {
        val saved = newDefault - WHERE_TO_WATCH

        assertEquals(newDefault, metaSectionOrder(saved.map { it.name }))
    }

    @Test
    fun `switches and tab groups stay with their section`() {
        val saved = oldDefault.mapIndexed { index, key ->
            StoredMetaScreenSectionPreference(
                key = key,
                enabled = key != "CAST",
                order = index,
                tabGroup = 2.takeIf { key == "TRAILERS" || key == "PRODUCTION" },
            )
        }

        val result = normalizedSectionPreferences(saved.reversed())

        assertEquals(newDefault.map { it.name }, result.map { it.key })
        assertEquals(newDefault.indices.toList(), result.map { it.order })
        assertEquals(listOf("CAST"), result.filterNot { it.enabled }.map { it.key })
        assertEquals(listOf("TRAILERS"), result.filter { it.tabGroup != null }.map { it.key })
    }
}
