package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionMediaType.MOVIE
import com.nuvio.app.features.collection.TmdbCollectionMediaType.TV
import com.nuvio.app.features.collection.TmdbNamedTitle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ServicePageLoaderTest {
    private fun title(id: Int, type: String = "movie", name: String = "T$id") =
        MetaPreview(id = "tmdb:$id", type = type, name = name)

    private fun started(id: String, at: Long, type: String = "movie", videoId: String = id) = WatchProgressEntry(
        contentType = type,
        parentMetaId = id,
        parentMetaType = type,
        videoId = videoId,
        title = "Title $id",
        lastPositionMs = 600_000L,
        durationMs = 6_000_000L,
        lastUpdatedEpochMs = at,
    )

    private fun saved(id: String, at: Long, type: String = "movie", tmdbId: Int? = null, imdbId: String? = null) =
        LibraryItem(id = id, type = type, name = "Saved $id", tmdbId = tmdbId, imdbId = imdbId, savedAtEpochMs = at)

    private class FakeSource : ServicePageSource {
        override var profileId = 1
        override val language = "en"
        var time = 1_000L
        var saved = ServiceHistory()
        var asked = mutableListOf<String>()
        var lists: (ServiceQuery) -> List<MetaPreview>? = { emptyList() }
        var providers = mapOf<Int, Set<Int>>()
        var found = mapOf<String, List<TmdbNamedTitle>>()
        var page: String? = null
        var idsFail = false
        var gate: CompletableDeferred<Unit>? = null
        val kept = mutableMapOf<TmdbCollectionMediaType, KeptNetflixTopTen>()

        override fun now() = time
        override fun today() = "2026-12-29"
        override fun history() = saved

        override suspend fun discover(query: ServiceQuery): List<MetaPreview>? {
            asked += "discover"
            return lists(query)
        }

        override suspend fun search(mediaType: TmdbCollectionMediaType, name: String): List<TmdbNamedTitle>? {
            asked += "search"
            return found[name]
        }

        override suspend fun includedOn(mediaType: TmdbCollectionMediaType, tmdbId: Int): Set<Int>? {
            asked += "providers"
            gate?.await()
            return providers[tmdbId]
        }

        override suspend fun genres(mediaType: TmdbCollectionMediaType, tmdbId: Int): List<Int>? {
            asked += "genres"
            return listOf(18, 80, 35)
        }

        override suspend fun tmdbId(mediaType: TmdbCollectionMediaType, imdbId: String): Int? {
            asked += "id"
            if (idsFail) return null
            return imdbId.removePrefix("tt").toInt().takeIf { it < 1000 } ?: NOT_ON_TMDB
        }

        override suspend fun netflixTopTenPage(mediaType: TmdbCollectionMediaType): String? {
            asked += "netflix"
            return page
        }

        override fun keptNetflixTopTen(mediaType: TmdbCollectionMediaType) = kept[mediaType]
        override fun keepNetflixTopTen(mediaType: TmdbCollectionMediaType, list: KeptNetflixTopTen) {
            kept[mediaType] = list
        }
    }

    private fun TestScope.loader(source: FakeSource) =
        ServicePageLoader(source, CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    /** Opens the page, asks for [rows] and gives their states. */
    private fun TestScope.opened(
        loader: ServicePageLoader,
        service: StreamingService,
        vararg rows: String,
    ): List<ServiceRowState> {
        val page = loader.open(service)
        rows.forEach { loader.request(service, it) }
        advanceUntilIdle()
        return rows.map { id -> page.value.rows.single { it.row.id == id }.state }
    }

    private fun ServiceRowState.items() = assertIs<ServiceRowState.Ready>(this).items

    @Test
    fun topTenAndPopularShareTwoRequestsAndNoTitle() = runTest {
        val source = FakeSource()
        source.lists = { query -> (1..12).map { if (query.mediaType == MOVIE) title(it) else title(it, "series") } }
        val loader = loader(source)

        val (films, shows, popular) = opened(loader, StreamingService.HULU, "top10-films", "top10-shows", "popular")

        assertEquals((1..10).toList(), films.items().map { it.rank })
        assertEquals(10, shows.items().size)
        assertEquals(
            listOf("movie:tmdb:11", "series:tmdb:11", "movie:tmdb:12", "series:tmdb:12"),
            popular.items().map { it.key },
        )
        assertEquals(2, source.asked.size)

        opened(loader, StreamingService.HULU, "top10-films", "popular")
        assertEquals(2, source.asked.size, "returning asks for nothing")
    }

    @Test
    fun nothingIsAskedBeforeARowIsNear() = runTest {
        val source = FakeSource()
        val page = loader(source).open(StreamingService.APPLE_TV)
        advanceUntilIdle()
        assertTrue(source.asked.isEmpty())
        assertTrue(page.value.rows.all { it.state == ServiceRowState.Loading })
    }

    @Test
    fun aFailedRowStaysHiddenUntilThePageOpensAgain() = runTest {
        val source = FakeSource().apply { lists = { null } }
        val loader = loader(source)
        assertEquals(listOf<ServiceRowState>(ServiceRowState.Hidden), opened(loader, StreamingService.HULU, "own-series"))
        loader.request(StreamingService.HULU, "own-series")
        advanceUntilIdle()
        assertEquals(1, source.asked.size)

        source.lists = { listOf(title(1, "series")) }
        assertEquals(1, opened(loader, StreamingService.HULU, "own-series").single().items().size)
        assertEquals(2, source.asked.size)
    }

    @Test
    fun anEmptyRowIsHiddenAndNotAskedForAgain() = runTest {
        val source = FakeSource()
        val loader = loader(source)
        repeat(2) {
            assertEquals(
                listOf<ServiceRowState>(ServiceRowState.Hidden),
                opened(loader, StreamingService.HULU, "own-series"),
            )
        }
        assertEquals(1, source.asked.size)
    }

    @Test
    fun aRequestThatThrowsHidesTheRow() = runTest {
        val source = FakeSource().apply { lists = { error("no answer") } }
        assertEquals(
            listOf<ServiceRowState>(ServiceRowState.Hidden),
            opened(loader(source), StreamingService.HULU, "popular"),
        )
    }

    @Test
    fun continueWatchingKeepsOnlyCheckedTitlesOfTheService() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(
            progress = listOf(
                started("tt1", at = 50),
                started("tt2", at = 60),
                started("tt3", at = 70),
                started("tt1000", at = 80),
                started("some:other", at = 90),
                started("tmdb:5", at = 100, type = "livetv"),
                started("tmdb:387", at = 110),
                started("tmdb:1", at = 40),
            ),
        )
        // 3 can't be checked, 1000 has no TMDB id, 2 is somewhere else.
        source.providers = mapOf(1 to setOf(387), 2 to setOf(8), 387 to setOf(386, 9))

        val items = opened(loader(source), StreamingService.PEACOCK, "continue").single().items()

        assertEquals(listOf("tmdb:387", "tt1"), items.map { it.title.id })
        assertEquals(listOf(110L, 50L), items.map { it.progress?.lastUpdatedEpochMs })
    }

    @Test
    fun atMostTwentyTitlesAreChecked() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = (1..30).map { started("tmdb:$it", at = it.toLong()) })
        source.providers = (1..30).associateWith { setOf(15) }
        val items = opened(loader(source), StreamingService.HULU, "continue").single().items()
        assertEquals((30 downTo 11).map { "tmdb:$it" }, items.map { it.title.id })
        assertEquals(20, source.asked.size)
    }

    @Test
    fun myListKeepsOnlyCheckedTitlesOfTheServiceNewestFirst() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(
            saved = listOf(
                saved("tt1", at = 10),
                saved("other:2", at = 60, tmdbId = 2),
                saved("other:5", at = 55, type = "series", imdbId = "tt5"),
                saved("tt3", at = 50),
                saved("tmdb:4", at = 40),
                saved("some:other", at = 70),
                saved("tmdb:1", at = 5),
            ),
        )
        // 3 can't be checked, 4 is somewhere else, 1 is saved under two ids.
        source.providers = mapOf(1 to setOf(15), 2 to setOf(15, 8), 4 to setOf(8), 5 to setOf(15))

        val items = opened(loader(source), StreamingService.HULU, "my-list").single().items()

        assertEquals(listOf("other:2", "other:5", "tt1"), items.map { it.title.id })
    }

    @Test
    fun aFailedMyListCanBeToldFromAnEmptyOne() = runTest {
        val source = FakeSource()
        val loader = loader(source)
        fun myList(vararg ids: String): Pair<ServiceRowState, Boolean> {
            source.saved = ServiceHistory(saved = ids.mapIndexed { index, id -> saved(id, at = index.toLong()) })
            val page = loader.open(StreamingService.HULU)
            loader.request(StreamingService.HULU, "my-list")
            advanceUntilIdle()
            return page.value.rows.single { it.row.id == "my-list" }.let { it.state to it.hasFailed }
        }
        source.providers = mapOf(1 to setOf(15), 4 to setOf(8))

        assertEquals(ServiceRowState.Hidden to false, myList(), "nothing saved")
        assertEquals(ServiceRowState.Hidden to false, myList("tmdb:4", "tt1000"), "elsewhere, and unknown to TMDB")
        assertEquals(ServiceRowState.Hidden to true, myList("tmdb:4", "tmdb:3"), "3 has no answer")
        assertFalse(myList("tmdb:1", "tmdb:3").second, "what there is shows")
        source.idsFail = true
        assertEquals(ServiceRowState.Hidden to true, myList("tt4"), "the id couldn't be asked for")
        source.idsFail = false
        assertEquals(ServiceRowState.Hidden to false, myList("tt4"), "asked again with the next opening")
    }

    @Test
    fun myListLoadsAgainOnlyWhenASavedTitleCameOrWent() = runTest {
        val source = FakeSource()
        source.providers = (1..50).associateWith { setOf(15) }
        source.saved = ServiceHistory(saved = (1..45).map { saved("tmdb:$it", at = it.toLong()) })
        val loader = loader(source)
        opened(loader, StreamingService.HULU)
        assertTrue(source.asked.isEmpty(), "asked only when requested")

        val first = opened(loader, StreamingService.HULU, "my-list").single().items()
        assertEquals((45 downTo 6).map { "tmdb:$it" }, first.map { it.title.id })
        assertEquals(40, source.asked.size)

        // The same titles in a new list, and something watched.
        source.saved = ServiceHistory(
            progress = listOf(started("tmdb:50", at = 1)),
            saved = (1..45).map { saved("tmdb:$it", at = it.toLong()) },
        )
        opened(loader, StreamingService.HULU, "my-list")
        assertEquals(40, source.asked.size)

        source.saved = ServiceHistory(saved = (1..46).map { saved("tmdb:$it", at = it.toLong()) })
        val second = opened(loader, StreamingService.HULU, "my-list").single().items()
        assertEquals("tmdb:46", second.first().title.id)
        assertEquals(41, source.asked.size, "only the new title is checked")
    }

    @Test
    fun anotherProfileNeverSeesTheFirstOnesHistory() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = listOf(started("tmdb:1", at = 1)))
        source.providers = mapOf(1 to setOf(15), 2 to setOf(15))
        source.gate = CompletableDeferred()
        val loader = loader(source)
        val firstPage = loader.open(StreamingService.HULU)
        loader.request(StreamingService.HULU, "continue")
        advanceUntilIdle()

        source.profileId = 2
        source.saved = ServiceHistory(progress = listOf(started("tmdb:2", at = 1)))
        loader.clear()
        source.gate?.complete(Unit)
        val second = opened(loader, StreamingService.HULU, "continue").single()

        assertEquals(listOf("tmdb:2"), second.items().map { it.title.id })
        assertTrue(firstPage.value.rows.all { it.state == ServiceRowState.Loading })
    }

    @Test
    fun becauseYouWatchedLeavesOutWhatWasWatched() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(
            watched = listOf(
                WatchedItem(id = "tt7", type = "movie", name = "Seed", markedAtEpochMs = 90),
                WatchedItem(id = "tmdb:3", type = "movie", name = "Three", markedAtEpochMs = 80),
                WatchedItem(id = "other:4", type = "movie", name = "By Name", markedAtEpochMs = 70),
            ),
        )
        source.lists = { listOf(title(7), title(3), title(4, name = "by name"), title(5), title(6)) }

        val (first, second) = opened(loader(source), StreamingService.HULU, "because-1", "because-2")

        assertEquals("Seed", assertIs<ServiceRowState.Ready>(first).seedTitle)
        assertEquals(listOf("tmdb:5", "tmdb:6"), first.items().map { it.title.id })
        assertEquals(ServiceRowState.Hidden, second, "both seeds lead to the same titles")
    }

    @Test
    fun netflixKeepsItsRanksWhenATitleIsUnsure() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("Known: Season 2", "Nobody", "Twice", "Single", "Known: Season 1"))
        source.lists = { listOf(title(1, "series", "KNOWN"), title(2, "series", "Else")) }
        source.found = mapOf(
            "Nobody" to listOf(TmdbNamedTitle(title(9, "series", "Nobody Else"), null)),
            "Twice" to listOf(10, 11).map { TmdbNamedTitle(title(it, "series", "Twice"), null) },
            "Single" to listOf(12, 13).map { TmdbNamedTitle(title(it, "series", "Other"), "Single") },
        )
        source.providers = mapOf(10 to setOf(8), 11 to setOf(8), 12 to setOf(8, 9), 13 to setOf(9))
        val loader = loader(source)

        val items = opened(loader, StreamingService.NETFLIX, "top10-shows").single().items()

        assertEquals(listOf(1 to "tmdb:1", 4 to "tmdb:12", 5 to "tmdb:1"), items.map { it.rank to it.title.id })
        assertEquals(listOf(2, null, 1), items.map { it.season })
        assertEquals(items.size, items.map { it.key }.distinct().size)

        // A restart within the day shows the kept list without a request; a day later it is read again.
        source.asked.clear()
        assertEquals(items, opened(loader(source), StreamingService.NETFLIX, "top10-shows").single().items())
        assertTrue(source.asked.isEmpty())
        source.time += NETFLIX_TOP_TEN_AGE_MS
        source.page = null
        assertEquals(
            listOf<ServiceRowState>(ServiceRowState.Hidden),
            opened(loader, StreamingService.NETFLIX, "top10-shows"),
        )
    }

    @Test
    fun aNetflixListWithAFailedCheckIsNotKept() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("A", "B", "C", "D", "E"))
        source.lists = { listOf(title(1, name = "A")) }
        source.found = listOf("B", "C", "D").associateWith { emptyList<TmdbNamedTitle>() }
        val items = opened(loader(source), StreamingService.NETFLIX, "top10-films").single().items()
        assertEquals(listOf(1), items.map { it.rank })
        assertTrue(source.kept.isEmpty())
    }

    @Test
    fun netflixPopularIsNotShownAsItsTopTen() = runTest {
        val source = FakeSource()
        source.lists = { query -> listOf(title(1, if (query.mediaType == TV) "series" else "movie")) }
        val (topTen, popular) = opened(loader(source), StreamingService.NETFLIX, "top10-films", "popular")
        assertEquals(ServiceRowState.Hidden, topTen)
        assertEquals(2, popular.items().size)
    }
}
