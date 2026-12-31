package com.nuvio.app.features.servicepages

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals

class ServiceLabelsAndTabsTest {
    private val today = "2026-12-29"

    private fun title(id: String, type: String = "movie", released: String? = null) =
        MetaPreview(id = id, type = type, name = id, rawReleaseDate = released)

    private fun page(vararg states: Pair<String, ServiceRowState>): ServicePageState {
        val byId = states.toMap()
        return ServicePageState(
            StreamingService.NETFLIX,
            servicePageRows(StreamingService.NETFLIX, today)
                .map { ServicePageRow(it, byId[it.id] ?: ServiceRowState.Loading) },
        )
    }

    private fun ready(vararg items: ServiceRowItem) = ServiceRowState.Ready(items.toList())

    @Test
    fun theRankComesFromThePagesOwnTopTen() {
        val ranks = page(
            "top10-films" to ready(ServiceRowItem(title("tmdb:1"), rank = 3)),
            "top10-shows" to ready(
                ServiceRowItem(title("tmdb:1", "series"), rank = 2, season = 2),
                ServiceRowItem(title("tmdb:1", "series"), rank = 7, season = 1),
            ),
            "popular" to ready(ServiceRowItem(title("tmdb:9"))),
        ).topTenRanks()

        assertEquals(3, serviceLabels(title("tmdb:1"), ranks, today).rank)
        assertEquals(2, serviceLabels(title("tmdb:tv:1", "tv"), ranks, today).rank)
        assertEquals(ServiceLabels(), serviceLabels(title("tmdb:9"), ranks, today))
        assertEquals(ServiceLabels(), serviceLabels(title("other:1"), ranks, today))
    }

    @Test
    fun newMeansReleasedInTheLastThirtyDays() {
        fun isNew(released: String?) = serviceLabels(title("tmdb:1", released = released), emptyMap(), today).isNew
        assertEquals(true, isNew("2026-12-29"))
        assertEquals(true, isNew("2026-11-29"))
        assertEquals(false, isNew("2026-11-28"))
        assertEquals(false, isNew("2026-12-30"), "not out yet")
        assertEquals(false, isNew("2026"))
        assertEquals(false, isNew(""))
        assertEquals(false, isNew(null))
    }

    @Test
    fun aTabNamesOnlyRowsThatCanHoldItsType() {
        val films = page().rowsOf(ServiceTab.MOVIES).map { it.row.id }
        val shows = page().rowsOf(ServiceTab.SHOWS).map { it.row.id }
        val both = listOf("continue", "popular", "because-1", "new", "because-2")
        assertEquals(both.toSet(), films.toSet() intersect shows.toSet())
        assertEquals(true, "top10-films" in films && "genre-movie-28" in films)
        assertEquals(true, "top10-shows" in shows && "own-series" in shows && "genre-tv-18" in shows)
        assertEquals(page().rows.map { it.row.id } - "my-list", page().rowsOf(ServiceTab.HOME).map { it.row.id })
        assertEquals(page().rows.size - 1, (films + shows).distinct().size)
    }

    @Test
    fun aTabShowsOnlyItsTypeAndHidesARowLeftEmpty() {
        val film = ServiceRowItem(title("tmdb:1"))
        val show = ServiceRowItem(title("tmdb:2", "series"))
        val page = page("popular" to ready(film, show), "because-1" to ServiceRowState.Ready(listOf(film), "Seed"))
        fun state(tab: ServiceTab, id: String) = page.rowsOf(tab).single { it.row.id == id }.state

        assertEquals(ready(show), state(ServiceTab.SHOWS, "popular"))
        assertEquals(ServiceRowState.Hidden, state(ServiceTab.SHOWS, "because-1"))
        assertEquals(ServiceRowState.Loading, state(ServiceTab.SHOWS, "new"))
        assertEquals(ServiceRowState.Ready(listOf(film), "Seed"), state(ServiceTab.MOVIES, "because-1"))
        assertEquals(ready(film, show), state(ServiceTab.HOME, "popular"))
    }

    @Test
    fun aTopTenOfOpenPlacesStaysOnItsTabAndRanksNoTitle() {
        val open = ServiceRowState.Ready(emptyList(), openPlaces = listOf(NetflixPlace(1, "One")))
        val page = page("top10-films" to open)
        assertEquals(open, page.rowsOf(ServiceTab.MOVIES).single { it.row.id == "top10-films" }.state)
        assertEquals(0, page.topTenRanks().size)
    }
}
