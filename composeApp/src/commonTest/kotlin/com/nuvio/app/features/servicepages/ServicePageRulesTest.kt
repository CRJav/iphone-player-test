package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServicePageRulesTest {
    private fun rows(vararg states: Pair<String, ServiceRowState>): List<ServicePageRow> {
        val byId = states.toMap()
        return servicePageRows(StreamingService.APPLE_TV, "2026-12-29")
            .map { ServicePageRow(it, byId[it.id] ?: ServiceRowState.Loading) }
    }

    private fun ready(vararg ids: String) =
        ServiceRowState.Ready(ids.map { ServiceRowItem(MetaPreview(id = it, type = "movie", name = it)) })

    @Test
    fun theTopCardWaitsForThePopularRow() {
        val films = "top10-films" to ready("tmdb:5", "tmdb:6")
        val shows = "top10-shows" to ready("tmdb:7", "tmdb:8")
        val popular = "popular" to ready("tmdb:3", "tmdb:4")
        fun top(vararg states: Pair<String, ServiceRowState>) = topCardOf(rows(*states))?.id
        assertNull(top())
        assertNull(top("continue" to ready("tmdb:1"), "my-list" to ready("tmdb:2")))
        assertNull(top(films, shows), "they have only been faster")
        assertTrue(mayGetTopCard(rows(films, shows), emptySet()))
        // The row shows its first title large itself.
        assertEquals("tmdb:4", top(popular))
        assertEquals("tmdb:4", top(films, shows, popular))
        assertEquals("tmdb:3", top(films, "popular" to ready("tmdb:3")))
    }

    @Test
    fun withoutThePopularRowTheFirstTopTenGivesTheTopCard() {
        val nothing = ServiceRowState.Hidden
        val films = "top10-films" to ready("tmdb:5", "tmdb:6")
        val shows = "top10-shows" to ready("tmdb:7", "tmdb:8")
        assertEquals("tmdb:5", topCardOf(rows("popular" to nothing, films, shows))?.id)
        assertNull(topCardOf(rows("popular" to nothing, shows)), "the films come first and are still loading")
        assertEquals("tmdb:7", topCardOf(rows("popular" to nothing, "top10-films" to nothing, shows))?.id)
        // Closed and asked for again.
        assertEquals("tmdb:5", topCardOf(rows(films), closed = setOf("popular"))?.id)
        assertEquals("tmdb:7", topCardOf(rows(shows), closed = setOf("popular", "top10-films"))?.id)

        val none = rows("popular" to nothing, "top10-films" to nothing, "top10-shows" to nothing, "new" to ready("tmdb:9"))
        assertNull(topCardOf(none))
        assertFalse(mayGetTopCard(none, emptySet()))
        assertFalse(mayGetTopCard(rows(), setOf("popular", "top10-films", "top10-shows")))
    }

    @Test
    fun aPlaceWithoutATitleIsNeverOnTop() {
        val nothing = "popular" to ServiceRowState.Hidden
        val open = ServiceRowState.Ready(emptyList(), openPlaces = listOf(NetflixPlace(1, "One")))
        assertEquals("tmdb:7", topCardOf(rows(nothing, "top10-films" to open, "top10-shows" to ready("tmdb:7")))?.id)
        val films = ready("tmdb:5").copy(openPlaces = open.openPlaces)
        assertEquals("tmdb:5", topCardOf(rows(nothing, "top10-films" to films))?.id, "the first certain one")
        val none = rows(nothing, "top10-films" to open, "top10-shows" to open)
        assertNull(topCardOf(none))
        assertFalse(mayGetTopCard(none, emptySet()))
        assertNull(topCardOf(rows(nothing, "top10-films" to open)), "the shows are still loading")
    }

    @Test
    fun eachTabHasATopCardOfItsOwnType() {
        fun ready(vararg titles: Pair<String, String>) =
            ServiceRowState.Ready(titles.map { (id, type) -> ServiceRowItem(MetaPreview(id = id, type = type, name = id)) })
        val states = mapOf(
            "popular" to ready("tmdb:1" to "movie", "tmdb:2" to "movie", "tmdb:3" to "movie"),
            "top10-films" to ready("tmdb:5" to "movie"),
            "top10-shows" to ready("tmdb:7" to "series", "tmdb:8" to "series"),
        )
        val page = ServicePageState(
            StreamingService.NETFLIX,
            servicePageRows(StreamingService.NETFLIX, "2026-12-29")
                .map { ServicePageRow(it, states[it.id] ?: ServiceRowState.Loading) },
        )
        assertEquals("tmdb:2", topCardOf(page.rowsOf(ServiceTab.HOME))?.id)
        assertEquals("tmdb:2", topCardOf(page.rowsOf(ServiceTab.MOVIES))?.id)
        assertEquals("tmdb:7", topCardOf(page.rowsOf(ServiceTab.SHOWS))?.id, "nothing popular is a show")
    }

    @Test
    fun aGenreRowBeginsWithWhatIsNotAboveIt() {
        val page = rows(
            "popular" to ready("tmdb:1"),
            "new" to ready("tmdb:2"),
            "genre-movie-28" to ready("tmdb:3"),
            "genre-movie-35" to ServiceRowState.Hidden,
            "genre-movie-53" to ready("tmdb:4"),
        )
        val above = titlesAbove(page, "genre-movie-35")
        assertEquals(setOf(1, 3).map { ServiceTitleKey(TmdbCollectionMediaType.MOVIE, TitleId.Tmdb(it)) }.toSet(), above)

        val items = ready("tmdb:3", "other:1", "tmdb:movie:1", "tmdb:4", "tmdb:2").items
        assertEquals(
            listOf("other:1", "tmdb:4", "tmdb:2", "tmdb:3", "tmdb:movie:1"),
            shownLast(items, above).map { it.title.id },
        )
        assertEquals(items, shownLast(items, emptySet()))
        val film = ServiceRowItem(MetaPreview(id = "tmdb:1", type = "movie", name = "A"))
        val show = ServiceRowItem(MetaPreview(id = "tmdb:1", type = "series", name = "A"))
        assertEquals(listOf(show, film), shownLast(listOf(film, show), above), "a show isn't the film with its number")
    }

    @Test
    fun aTopOfSeveralTakesTurnsBetweenTheFirstTwoRows() {
        fun top(vararg states: Pair<String, ServiceRowState>) = topTitlesOf(rows(*states))?.map { it.id }
        fun pictures(vararg ids: String) = ServiceRowState.Ready(
            ids.map { ServiceRowItem(MetaPreview(id = it, type = "movie", name = it, poster = "picture")) },
        )

        assertNull(top("continue" to pictures("tmdb:1"), "top10-films" to pictures("tmdb:2")), "the second row may still come")
        assertEquals(
            listOf("tmdb:1", "tmdb:5", "tmdb:2", "tmdb:3", "tmdb:6"),
            top(
                "top10-films" to pictures("tmdb:1", "tmdb:2", "tmdb:3", "tmdb:4"),
                "top10-shows" to pictures("tmdb:5", "tmdb:1", "tmdb:6", "tmdb:7"),
            ),
        )
        assertEquals(
            listOf("tmdb:3"),
            top("top10-films" to ServiceRowState.Hidden, "top10-shows" to ServiceRowState.Hidden, "popular" to pictures("tmdb:3")),
        )
        assertEquals(listOf("tmdb:2"), top("top10-films" to ready("tmdb:1"), "top10-shows" to pictures("tmdb:2")))
        val hidden = servicePageRows(StreamingService.NETFLIX, "2026-12-29").map { ServicePageRow(it, ServiceRowState.Hidden) }
        assertEquals(emptyList<MetaPreview>(), topTitlesOf(hidden))
    }

    @Test
    fun theFirstListRowHasTheLargeCardsAndKeepsThem() {
        assertEquals("top10-films", largeRowOf(rows("continue" to ready("tmdb:1")), kept = null), "not Continue watching")
        val withoutFilms = rows("top10-films" to ServiceRowState.Hidden, "top10-shows" to ready("tmdb:2"))
        assertEquals("top10-shows", largeRowOf(withoutFilms, kept = null))
        val filmsAreBack = rows("top10-films" to ready("tmdb:1"), "top10-shows" to ready("tmdb:2"))
        assertEquals("top10-shows", largeRowOf(filmsAreBack, kept = "top10-shows"))
        assertEquals("top10-shows", largeRowOf(withoutFilms, kept = "top10-films"), "a closed row can't keep them")
        val closed = servicePageRows(StreamingService.HULU, "2026-12-29").map { ServicePageRow(it, ServiceRowState.Hidden) }
        assertNull(largeRowOf(closed, kept = "popular"))
    }

    @Test
    fun aClosedRowStaysClosedWhileItIsAskedForAgain() {
        val hidden = rows("top10-films" to ServiceRowState.Hidden, "top10-shows" to ready("tmdb:2"))
        val closed = closedRows(hidden, before = emptySet())
        assertEquals(setOf("top10-films"), closed, "a row that is asked for the first time is open")
        assertEquals(closed, closedRows(rows(), before = closed))
        assertEquals(emptySet(), closedRows(rows("top10-films" to ready("tmdb:1")), before = closed))
        assertEquals(emptySet(), closedRows(rows(), before = emptySet()))

        assertEquals("top10-shows", largeRowOf(rows(), kept = null, closed = closed))
        val all = rows().mapTo(mutableSetOf()) { it.row.id }
        assertEquals(emptyList<MetaPreview>(), topTitlesOf(rows(), closed = all))
        assertNull(topTitlesOf(rows(), closed = closed))
    }

    @Test
    fun aPendingPlayIsPressedOnceTheTitleCanBePlayed() {
        fun next(pending: Boolean = true, canPlay: Boolean, show: Boolean = false, episodes: Boolean = false, loading: Boolean) =
            pendingPlay(pending, canPlay, show, episodes, loading)

        assertEquals(PendingPlay.PRESS, next(canPlay = true, loading = true))
        assertEquals(PendingPlay.WAIT, next(canPlay = false, loading = true))
        assertEquals(PendingPlay.DROP, next(canPlay = false, loading = false))
        assertEquals(PendingPlay.WAIT, next(canPlay = true, show = true, loading = true))
        assertEquals(PendingPlay.PRESS, next(canPlay = true, show = true, episodes = true, loading = false))
        assertEquals(PendingPlay.DROP, next(canPlay = true, show = true, loading = false))
        assertEquals(PendingPlay.NONE, next(pending = false, canPlay = true, loading = false))
    }

    @Test
    fun theInfoLineLeavesOutWhatIsNotKnown() {
        assertEquals("Drama · 2024 · 2 seasons · TV-MA", serviceInfoLine("Drama", "2024-2026", "2 seasons", "TV-MA"))
        assertEquals("2024", serviceInfoLine(null, "2024", " ", ""))
        assertEquals("", serviceInfoLine(null, "soon", null, null))
    }

    @Test
    fun aSwipeEndsAtACardOfTheRow() {
        assertEquals(2f, settledCard(position = 1.4f, travel = 0.3f, lastPosition = 9f))
        assertEquals(1f, settledCard(position = 1.4f, travel = 0f, lastPosition = 9f))
        assertEquals(0f, settledCard(position = 0.4f, travel = -3f, lastPosition = 9f))
        assertEquals(9f, settledCard(position = 8f, travel = 4f, lastPosition = 9f))
    }

    @Test
    fun aSavedTitleComesBackAsItWas() {
        val title = MetaPreview(id = "tmdb:1", type = "series", name = "One", banner = "b", releaseInfo = "2024")
        assertEquals(SAVED_TITLE_SIZE, title.saved().size)
        assertEquals(title, savedTitle(title.saved()))
    }
}
