package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionMediaType.MOVIE
import com.nuvio.app.features.collection.TmdbCollectionMediaType.TV
import com.nuvio.app.features.collection.TmdbNamedTitle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.simkl.simklLibraryStatusDefinition
import com.nuvio.app.features.tmdb.TmdbRegionWatchProviders
import com.nuvio.app.features.tmdb.TmdbWatchProvider
import com.nuvio.app.features.tmdb.TmdbWatchProvidersResponse
import com.nuvio.app.features.tracking.TrackingListStatus
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.CachedNextUpItem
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
    private fun title(id: Int, type: String = "movie", name: String = "T$id", date: String? = null) =
        MetaPreview(id = "tmdb:$id", type = type, name = name, rawReleaseDate = date)

    private fun named(vararg titles: MetaPreview) = titles.map { TmdbNamedTitle(it, null) }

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

    private fun watched(id: String, at: Long, type: String = "movie", name: String = "Watched $id") =
        WatchedItem(id = id, type = type, name = name, markedAtEpochMs = at)

    private class FakeSource : ServicePageSource {
        override var profileId = 1
        override var language = "en"
        var time = 1_000L
        var day = "2026-12-29"
        var saved = ServiceHistory()
        var historyLoads = 0
        var asked = mutableListOf<String>()
        val queries = mutableListOf<ServiceQuery>()
        var lists: (ServiceQuery) -> List<MetaPreview>? = { emptyList() }
        var providers = mapOf<Int, Set<Int>>()
        var found = mapOf<String, List<TmdbNamedTitle>>()
        var page: String? = null
        var idsFail = false
        var seeds: (Int) -> SeedTitle? = { SeedTitle("Seed $it", listOf(18, 80, 35)) }
        var gate: CompletableDeferred<Unit>? = null
        val kept = mutableMapOf<TmdbCollectionMediaType, KeptNetflixTopTen>()

        override fun now() = time
        override fun today() = day
        override fun loadHistory() {
            historyLoads++
        }
        override fun history() = saved

        override suspend fun discover(query: ServiceQuery): List<MetaPreview>? {
            asked += "discover"
            queries += query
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

        override suspend fun seed(mediaType: TmdbCollectionMediaType, tmdbId: Int): SeedTitle? {
            asked += "seed"
            return seeds(tmdbId)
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
    fun aNextEpisodeIsCheckedAndComesWithTheNextOpening() = runTest {
        val source = FakeSource()
        source.providers = mapOf(1 to setOf(15), 2 to setOf(8), 3 to setOf(15))
        val progress = listOf(started("tmdb:1", at = 10))
        source.saved = ServiceHistory(progress = progress)
        val loader = loader(source)
        assertEquals(1, opened(loader, StreamingService.HULU, "continue").single().items().size)

        // Home has saved two; 2 is somewhere else.
        source.saved = ServiceHistory(
            progress = progress,
            nextUp = SavedNextUp(
                listOf(2, 3).map { id ->
                    CachedNextUpItem(
                        contentId = "tmdb:$id",
                        contentType = "series",
                        name = "Show $id",
                        videoId = "tmdb:$id:1:2",
                        season = 1,
                        episode = 2,
                        lastWatched = 20,
                        sortTimestamp = 20,
                        seedSeason = 1,
                        seedEpisode = 1,
                    )
                },
            ),
        )
        val items = opened(loader, StreamingService.HULU, "continue").single().items()
        assertEquals(listOf("tmdb:3", "tmdb:1"), items.map { it.title.id })
        assertEquals(listOf(2, null), items.map { it.progress?.episodeNumber })
        assertEquals(List(3) { "providers" }, source.asked, "one check for each title and nothing else")
    }

    @Test
    fun continueWatchingStopsAtTwentyTitles() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = (1..30).map { started("tmdb:$it", at = it.toLong()) })
        source.providers = (1..30).associateWith { setOf(15) }
        val items = opened(loader(source), StreamingService.HULU, "continue").single().items()
        assertEquals((30 downTo 11).map { "tmdb:$it" }, items.map { it.title.id })
        assertEquals(20, source.asked.size)
    }

    @Test
    fun continueWatchingLooksFurtherUntilItIsFull() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = (1..100).map { started("tmdb:$it", at = it.toLong()) })
        source.providers = (1..100).associateWith { if (it % 2 == 0) setOf(15) else setOf(8) }
        val items = opened(loader(source), StreamingService.HULU, "continue").single().items()
        assertEquals((100 downTo 62 step 2).map { "tmdb:$it" }, items.map { it.title.id })
        assertEquals(40, source.asked.size, "nothing is asked once it is full")
    }

    @Test
    fun continueWatchingAsksForAtMostSixtyTitlesAndKnownOnesDoNotCount() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = (1..100).map { started("tmdb:$it", at = it.toLong()) })
        source.providers = (1..110).associateWith { if (it % 40 == 1) setOf(15) else setOf(8) }
        val loader = loader(source)
        val first = opened(loader, StreamingService.HULU, "continue").single().items()
        assertEquals(listOf("tmdb:81", "tmdb:41"), first.map { it.title.id })
        assertEquals(60, source.asked.size)

        // Ten new ones, then the sixty known ones, then the forty that are left.
        source.saved = ServiceHistory(progress = (1..110).map { started("tmdb:$it", at = it.toLong()) })
        val second = opened(loader, StreamingService.HULU, "continue").single().items()
        assertEquals(listOf("tmdb:81", "tmdb:41", "tmdb:1"), second.map { it.title.id })
        assertEquals(110, source.asked.size)
    }

    @Test
    fun aTitleWithALookupOfItsIdCountsOnce() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(progress = (1..100).map { started("tt$it", at = it.toLong()) })
        source.providers = (1..100).associateWith { setOf(8) }
        opened(loader(source), StreamingService.HULU, "continue")
        assertEquals(mapOf("id" to 60, "providers" to 60), source.asked.groupingBy { it }.eachCount())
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

        assertEquals("Seed 7", assertIs<ServiceRowState.Ready>(first).seedTitle, "TMDB's name, not the history's")
        assertEquals(listOf("tmdb:5", "tmdb:6"), first.items().map { it.title.id })
        assertEquals(ServiceRowState.Hidden, second, "both seeds lead to the same titles")
    }

    @Test
    fun aSeedWithoutANameMakesWayForTheNextOne() = runTest {
        for (answer in listOf(null, SeedTitle(" ", listOf(7)))) {
            val source = FakeSource()
            source.saved = ServiceHistory(watched = listOf(watched("tmdb:7", at = 90), watched("tmdb:3", at = 80)))
            source.seeds = { id -> if (id == 7) answer else SeedTitle("Seed $id", listOf(id)) }
            source.lists = { query -> listOf(title(100 + query.genreIds.first())) }
            val loader = loader(source)
            val row = opened(loader, StreamingService.HULU, "because-1").single()
            assertEquals("Seed 3", assertIs<ServiceRowState.Ready>(row).seedTitle)
            assertEquals(listOf("tmdb:103"), row.items().map { it.title.id })

            source.seeds = { id -> SeedTitle("Seed $id", listOf(id)) }
            val again = opened(loader, StreamingService.HULU, "because-1").single()
            assertEquals("Seed 7", assertIs<ServiceRowState.Ready>(again).seedTitle, "a blank name isn't kept")
        }
    }

    @Test
    fun twoBecauseRowsNeverStartFromTheSameTitle() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(
            watched = listOf(watched("tmdb:7", at = 90), watched("tmdb:3", at = 80), watched("tmdb:5", at = 70)),
        )
        val all = { id: Int -> SeedTitle("Seed $id", listOf(id)) }
        source.lists = { query -> listOf(title(100 + query.genreIds.first())) }
        source.seeds = { id -> if (id == 7) null else all(id) }
        val loader = loader(source)
        fun ServiceRowState.seed() = assertIs<ServiceRowState.Ready>(this).seedTitle
        assertEquals("Seed 3", opened(loader, StreamingService.HULU, "because-1").single().seed())

        // The second row comes near later, and now the newest title has an answer.
        source.seeds = all
        loader.request(StreamingService.HULU, "because-2")
        advanceUntilIdle()
        val page = loader.open(StreamingService.HULU)
        assertEquals("Seed 5", page.value.rows.single { it.row.id == "because-2" }.state.seed())

        val both = opened(loader, StreamingService.HULU, "because-1", "because-2")
        assertEquals(listOf<String?>("Seed 7", "Seed 5"), both.map { it.seed() })
    }

    @Test
    fun aWatchedTitleFromElsewhereLeadsToTitlesOfTheService() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(watched = listOf(watched("tmdb:7", at = 90)))
        source.providers = mapOf(7 to setOf(8))
        val onHulu = listOf(title(1), title(2))
        source.lists = { query -> if (query.parameters("en")["with_watch_providers"] == "15") onHulu else listOf(title(3)) }
        val row = opened(loader(source), StreamingService.HULU, "because-1").single()
        assertEquals("Seed 7", assertIs<ServiceRowState.Ready>(row).seedTitle)
        assertEquals(onHulu, row.items().map { it.title })
    }

    @Test
    fun everyRequestOfEveryPageStaysOnItsService() = runTest {
        for ((service, ids) in PROVIDER_IDS) {
            val source = FakeSource()
            source.saved = ServiceHistory(watched = listOf(watched("tmdb:7", at = 90), watched("tmdb:8", at = 80, type = "series")))
            source.page = netflixTable(listOf("A", "B", "C", "D", "E"))
            val rows = servicePageRows(service, source.day).map { it.id }
            opened(loader(source), service, *rows.toTypedArray())

            assertEquals(setOf(MOVIE, TV), source.queries.filter { it.genreIds == listOf(18, 80) }.map { it.mediaType }.toSet())
            assertTrue(source.queries.size >= 13, "$service")
            for (query in source.queries) {
                val parameters = query.parameters("en")
                assertEquals(ids, parameters["with_watch_providers"], "$query")
                assertEquals("US", parameters["watch_region"], "$query")
                assertEquals("flatrate|free|ads", parameters["with_watch_monetization_types"], "$query")
            }
        }
    }

    @Test
    fun netflixKeepsItsRanksWhenATitleIsUnsure() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("Known: Season 2", "Nobody", "Twice", "Single", "Known: Season 1"))
        source.lists = { listOf(title(1, "series", "KNOWN"), title(2, "series", "Else")) }
        source.found = mapOf(
            "Known" to emptyList(),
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

        // A restart within the day shows the kept list without a request; a day later it is read again. When that fails, the
        // old one stays for one more day.
        source.asked.clear()
        assertEquals(items, opened(loader(source), StreamingService.NETFLIX, "top10-shows").single().items())
        assertTrue(source.asked.isEmpty())
        source.time += NETFLIX_TOP_TEN_AGE_MS
        source.page = null
        assertEquals(items, opened(loader, StreamingService.NETFLIX, "top10-shows").single().items())
        assertTrue("netflix" in source.asked)
        source.time += ANSWER_AGE_MS
        assertEquals(
            listOf<ServiceRowState>(ServiceRowState.Hidden),
            opened(loader, StreamingService.NETFLIX, "top10-shows"),
        )
    }

    @Test
    fun aNetflixPlaceWithoutACertainTitleIsShownWithNetflixsNameAndKept() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("A", "B &amp; C", "D", "E", "F"))
            .replace("/a.jpg", "https://dnm.nflximg.net/a.jpg")
        source.lists = { listOf(title(1, name = "A"), title(4, name = "E")) }
        source.found = listOf("A", "B & C", "D", "E", "F").associateWith { emptyList<TmdbNamedTitle>() }
        fun row() = assertIs<ServiceRowState.Ready>(
            opened(loader(source), StreamingService.NETFLIX, "top10-films").single(),
        )

        val row = row()
        assertEquals(listOf(1, 4), row.items.map { it.rank })
        assertEquals(NetflixPlace(2, "B & C", "https://dnm.nflximg.net/a.jpg"), row.openPlaces.first())
        assertEquals((1..5).toList(), row.entries.map { it.rank })
        assertEquals(5, row.entries.map { it.key }.distinct().size)
        source.asked.clear()
        assertEquals(row, row(), "after a restart")
        assertTrue(source.asked.isEmpty())
    }

    @Test
    fun aKeptNetflixListOfAnOlderVersionIsReadOnceMore() = runTest {
        val source = FakeSource()
        val names = listOf("A", "B", "C", "D", "E")
        source.kept[MOVIE] = KeptNetflixTopTen(
            readAt = source.time,
            language = "en",
            titles = listOf(KeptNetflixTitle(rank = 1, id = "tmdb:7", type = "movie", name = "Old")),
            version = 1,
        )
        source.page = netflixTable(names)
        source.lists = { listOf(title(1, name = "A")) }
        source.found = names.associateWith { emptyList<TmdbNamedTitle>() }
        repeat(2) {
            val row = opened(loader(source), StreamingService.NETFLIX, "top10-films").single()
            assertEquals(listOf("tmdb:1"), row.items().map { it.title.id })
        }
        assertEquals(1, source.asked.count { it == "netflix" })
        assertEquals(NETFLIX_TOP_TEN_VERSION, source.kept.getValue(MOVIE).version)
    }

    @Test
    fun aNetflixListWithoutAnyCertainTitleIsShownAndKept() = runTest {
        val source = FakeSource()
        val names = listOf("A", "B", "C", "D", "E")
        source.page = netflixTable(names)
        source.found = names.associateWith { emptyList<TmdbNamedTitle>() }
        repeat(2) {
            val row = opened(loader(source), StreamingService.NETFLIX, "top10-films").single()
            assertEquals(names, assertIs<ServiceRowState.Ready>(row).openPlaces.map { it.name })
        }
        assertEquals(1, source.asked.count { it == "netflix" })
    }

    @Test
    fun withoutThePopularTitlesAMissingNetflixTitleIsAFailure() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("A", "B", "C", "D", "E"))
        source.lists = { null }
        source.found = listOf("A", "B", "C", "D").associateWith { emptyList<TmdbNamedTitle>() } +
            ("E" to named(title(5, name = "E")))
        source.providers = mapOf(5 to setOf(8))
        val row = opened(loader(source), StreamingService.NETFLIX, "top10-films").single()
        assertEquals(ServiceRowState.Ready(listOf(ServiceRowItem(title(5, name = "E"), rank = 5))), row)
        assertTrue(source.kept.isEmpty())
    }

    @Test
    fun aNetflixListWithAFailedCheckIsNotKept() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("A", "B", "C", "D", "E"))
        source.lists = { listOf(title(1, name = "A")) }
        source.found = listOf("A", "B", "C", "D").associateWith { emptyList<TmdbNamedTitle>() }
        val row = opened(loader(source), StreamingService.NETFLIX, "top10-films").single()
        assertEquals(listOf(1), row.items().map { it.rank })
        assertEquals(listOf(2, 3, 4), assertIs<ServiceRowState.Ready>(row).openPlaces.map { it.rank }, "5 has failed")
        assertTrue(source.kept.isEmpty())
    }

    @Test
    fun aSecondTitleOfTheSameNameLeavesThePlaceEmpty() = runTest {
        fun ranks(vararg found: MetaPreview, providers: Map<Int, Set<Int>>): List<Pair<Int?, String>> {
            val source = FakeSource()
            source.page = netflixTable(listOf("Same", "B", "C", "D", "Other"))
            source.lists = { listOf(title(1, name = "Same"), title(9, name = "Other")) }
            source.found = listOf("B", "C", "D", "Other").associateWith { emptyList<TmdbNamedTitle>() } +
                ("Same" to named(*found))
            source.providers = providers
            return opened(loader(source), StreamingService.NETFLIX, "top10-films").single().items()
                .map { it.rank to it.title.id }
        }
        val other = 5 to "tmdb:9"
        val both = listOf(1 to "tmdb:1", other)
        val second = title(2, name = "Same", date = "2020-01-01")

        assertEquals(both, ranks(title(1, name = "Same"), providers = emptyMap()), "the same title, known to be there")
        assertEquals(listOf(other), ranks(second, providers = mapOf(2 to setOf(8))), "both are on Netflix")
        assertEquals(both, ranks(second, providers = mapOf(2 to setOf(9))), "the second is elsewhere")
        assertEquals(both, ranks(title(2, name = "Same"), providers = mapOf(2 to emptySet())), "no date isn't recent")
        for (date in listOf("2026-10-30", "2026-12-29", "2027-01-05")) {
            val recent = title(2, name = "Same", date = date)
            assertEquals(listOf(other), ranks(recent, providers = mapOf(2 to emptySet())), "$date may be the one")
        }
        for (date in listOf("2026-10-29", "2027-01-06")) {
            assertEquals(both, ranks(title(2, name = "Same", date = date), providers = mapOf(2 to emptySet())), date)
        }
    }

    /** What stands at Netflix's first place for a film called "Ann's Big Day" when TMDB [found] these for a name. */
    private fun TestScope.firstPlace(
        source: FakeSource,
        found: Map<String, List<MetaPreview>>,
        providers: Map<Int, Set<Int>>,
        year: Int? = 2018,
    ): String? {
        source.page = netflixTable(listOf("Ann&#x27;s Big Day", "B", "C", "D", "Other")) + netflixData("Ann\\'s Big Day" to year)
        source.lists = { listOf(title(9, name = "Other")) }
        source.found = listOf("B", "C", "D", "Other").associateWith { emptyList<TmdbNamedTitle>() } +
            found.mapValues { (_, titles) -> named(*titles.toTypedArray()) }
        source.providers = providers
        return opened(loader(source), StreamingService.NETFLIX, "top10-films").single().items()
            .firstOrNull { it.rank == 1 }?.title?.id
    }

    @Test
    fun aFilmIsFoundWithoutItsOwnerByNameYearAndService() = runTest {
        val full = "Ann's Big Day"
        val right = title(1, name = "Big Day", date = "2018-11-08")
        val older = title(2, name = "Big Day", date = "2000-11-08")
        val onNetflix = mapOf(1 to setOf(8), 2 to setOf(8), 3 to setOf(8), 4 to setOf(9))

        val source = FakeSource()
        assertEquals("tmdb:1", firstPlace(source, mapOf(full to listOf(right, older), "Big Day" to listOf(right)), onNetflix))
        assertEquals(6, source.asked.count { it == "search" }, "both names are searched for")
        assertEquals(1, source.asked.count { it == "providers" }, "another year isn't asked for")
        val shorter = FakeSource()
        assertEquals("tmdb:1", firstPlace(shorter, mapOf(full to listOf(older), "Big Day" to listOf(older, right)), onNetflix))
        assertEquals(6, shorter.asked.count { it == "search" })
        val second = title(3, name = "Big Day", date = "2018-01-01")
        val both = mapOf(full to listOf(right), "Big Day" to listOf(second))
        assertEquals(null, firstPlace(FakeSource(), both, onNetflix), "only the shorter name's search knows the second")

        fun place(vararg found: MetaPreview, providers: Map<Int, Set<Int>> = onNetflix, year: Int? = 2018) =
            firstPlace(FakeSource(), mapOf(full to found.toList(), "Big Day" to emptyList()), providers, year)
        assertEquals(null, place(right, year = null), "without a year")
        assertEquals(null, place(right, year = 2019), "from another year")
        assertEquals(null, place(right, providers = mapOf(1 to setOf(9))), "elsewhere")
        assertEquals(null, place(right, title(3, name = "Big Day", date = "2018-01-01")), "two fit")
        assertEquals("tmdb:1", place(right, title(4, name = "Big Day", date = "2018-01-01")), "the second is elsewhere")
        assertEquals(null, place(right, title(4, name = "Big Day", date = "2026-12-01")), "a recent one may be it")
        assertEquals(null, place(right, title(4, name = full, date = "1990-01-01")), "there is one with the whole name")
        assertEquals("tmdb:3", place(right, title(3, name = full, date = "1990-01-01")), "the whole name comes first")
    }

    @Test
    fun aFailedRequestForTheShorterNameIsAFailure() = runTest {
        val full = "Ann's Big Day"
        val right = title(1, name = "Big Day", date = "2018-11-08")
        val searchFails = FakeSource()
        assertEquals(null, firstPlace(searchFails, mapOf(full to emptyList()), emptyMap()))
        assertTrue(searchFails.kept.isEmpty())
        val checkFails = FakeSource()
        assertEquals(null, firstPlace(checkFails, mapOf(full to listOf(right), "Big Day" to emptyList()), emptyMap()))
        assertTrue(checkFails.kept.isEmpty())
    }

    @Test
    fun netflixsPageIsAskedForAgainOnlyAfterAWhileOrByTheUser() = runTest {
        val source = FakeSource()
        val loader = loader(source)
        val hidden = listOf<ServiceRowState>(ServiceRowState.Hidden)
        fun pages() = source.asked.count { it == "netflix" }
        assertEquals(hidden, opened(loader, StreamingService.NETFLIX, "top10-films"))
        assertEquals(1, pages())

        source.time += FAILURE_WAIT_MS - 1
        val page = loader.open(StreamingService.NETFLIX)
        assertEquals(ServiceRowState.Hidden, page.value.rows.single { it.row.id == "top10-films" }.state, "it stays as it is")
        assertEquals(hidden, opened(loader, StreamingService.NETFLIX, "top10-films"))
        assertEquals(1, pages())

        source.time += 1
        opened(loader, StreamingService.NETFLIX, "top10-films")
        assertEquals(2, pages())

        loader.open(StreamingService.NETFLIX, isRetry = true)
        loader.request(StreamingService.NETFLIX, "top10-films")
        advanceUntilIdle()
        assertEquals(3, pages(), "the user doesn't wait")
    }

    @Test
    fun onlyTheNetflixMatchThatFailedIsRepeated() = runTest {
        val source = FakeSource()
        source.page = netflixTable(listOf("A", "B", "C", "D", "E"))
        source.lists = { listOf(title(1, name = "A")) }
        val noMatch = listOf("A", "B", "C", "D").associateWith { emptyList<TmdbNamedTitle>() }
        source.found = noMatch
        source.providers = mapOf(5 to setOf(8))
        val loader = loader(source)
        assertEquals(listOf(1), opened(loader, StreamingService.NETFLIX, "top10-films").single().items().map { it.rank })

        source.asked.clear()
        source.found = noMatch + ("E" to named(title(5, name = "E")))
        source.time += FAILURE_WAIT_MS - 1
        assertEquals(listOf(1), opened(loader, StreamingService.NETFLIX, "top10-films").single().items().map { it.rank })
        assertTrue(source.asked.isEmpty())

        source.time += 1
        assertEquals(listOf(1, 5), opened(loader, StreamingService.NETFLIX, "top10-films").single().items().map { it.rank })
        assertEquals(listOf("search", "providers"), source.asked)
        assertEquals(1_000L, source.kept.getValue(MOVIE).readAt, "as old as its oldest answer")
    }

    @Test
    fun aRowEndsWithTheOldestAnswerItWasMadeFrom() = runTest {
        val hour = ANSWER_AGE_MS / 24
        val source = FakeSource()
        source.lists = { query -> (1..12).map { title(it, if (query.mediaType == MOVIE) "movie" else "series") } }
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "top10-films")
        source.time += 23 * hour
        // The films are from the first hour, the shows are new.
        opened(loader, StreamingService.HULU, "popular")
        assertEquals(2, source.asked.size)

        source.time += hour
        val page = loader.open(StreamingService.HULU)
        advanceUntilIdle()
        val shown = page.value.rows.filter { it.state is ServiceRowState.Ready }.map { it.row.id }
        assertEquals(listOf("top10-films", "popular"), shown, "the old titles stay meanwhile")
        assertEquals(2, source.asked.size, "nothing is asked before a row is near")

        opened(loader, StreamingService.HULU, "popular", "top10-films", "top10-shows").forEach { it.items() }
        assertEquals(listOf(MOVIE, TV, MOVIE), source.queries.map { it.mediaType }, "the shows are still good")
    }

    @Test
    fun withoutNewTitlesTheOldOnesStayForOneMoreDay() = runTest {
        val source = FakeSource().apply { lists = { listOf(title(1, "series")) } }
        val loader = loader(source)
        fun row() = opened(loader, StreamingService.HULU, "own-series").single()
        val old = row()
        assertEquals(1, old.items().size)

        source.lists = { null }
        source.time += ANSWER_AGE_MS
        assertEquals(old, row())
        assertEquals(2, source.asked.size)
        source.time += ANSWER_AGE_MS - 1
        assertEquals(old, row())
        assertEquals(3, source.asked.size, "each opening tries again")

        source.time += 1
        val page = loader.open(StreamingService.HULU)
        assertEquals(ServiceRowState.Loading, page.value.rows.single { it.row.id == "own-series" }.state)
        assertEquals(ServiceRowState.Hidden, row())
        assertTrue(page.value.rows.single { it.row.id == "own-series" }.hasFailed)

        source.lists = { listOf(title(2, "series")) }
        assertEquals(listOf("tmdb:2"), row().items().map { it.title.id })
    }

    @Test
    fun oldTitlesEndAlsoInARowThatIsNeverNear() = runTest {
        val source = FakeSource().apply { lists = { listOf(title(1, "series")) } }
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "own-series")
        fun state() = loader.open(StreamingService.HULU).value.rows.single { it.row.id == "own-series" }.state
        source.time += ANSWER_AGE_MS
        assertIs<ServiceRowState.Ready>(state())
        source.time += ANSWER_AGE_MS
        assertEquals(ServiceRowState.Loading, state())
        assertEquals(1, source.asked.size)
    }

    @Test
    fun oldTitlesNeverOutlastTheirProfileLanguageOrHistory() = runTest {
        for (change in listOf<(FakeSource) -> Unit>({ it.profileId = 2 }, { it.language = "de" })) {
            val source = FakeSource().apply { lists = { listOf(title(1, "series")) } }
            val loader = loader(source)
            opened(loader, StreamingService.HULU, "own-series")
            source.time += ANSWER_AGE_MS
            loader.open(StreamingService.HULU)
            source.lists = { null }
            change(source)
            assertTrue(loader.open(StreamingService.HULU).value.rows.all { it.state == ServiceRowState.Loading })
            assertEquals(ServiceRowState.Hidden, opened(loader, StreamingService.HULU, "own-series").single())
        }

        val source = FakeSource()
        source.saved = ServiceHistory(progress = listOf(started("tmdb:1", at = 1), started("tmdb:2", at = 2)))
        source.providers = mapOf(1 to setOf(15), 2 to setOf(15))
        val loader = loader(source)
        assertEquals(2, opened(loader, StreamingService.HULU, "continue").single().items().size)
        source.time += ANSWER_AGE_MS
        source.providers = emptyMap()
        source.saved = ServiceHistory(progress = listOf(started("tmdb:1", at = 1)))
        val left = opened(loader, StreamingService.HULU, "continue").single().items()
        assertEquals(listOf("tmdb:1"), left.map { it.title.id }, "a removed title doesn't stay")
    }

    @Test
    fun aHistoryThatArrivesLateComesInWithoutAnOpening() = runTest {
        val source = FakeSource()
        source.lists = { null }
        source.providers = mapOf(1 to setOf(15), 2 to setOf(15))
        val loader = loader(source)
        assertEquals(
            List<ServiceRowState>(2) { ServiceRowState.Hidden },
            opened(loader, StreamingService.HULU, "continue", "own-series"),
        )
        val page = loader.open(StreamingService.HULU)
        loader.request(StreamingService.HULU, "own-series")
        advanceUntilIdle()
        source.asked.clear()
        source.historyLoads = 0
        fun state(rowId: String) = page.value.rows.single { it.row.id == rowId }.state

        val playing = started("tmdb:1", at = 10)
        source.saved = ServiceHistory(progress = listOf(playing), saved = listOf(saved("tmdb:2", at = 1)))
        loader.renewHistory(StreamingService.HULU)
        advanceUntilIdle()
        assertEquals(listOf("tmdb:1"), state("continue").items().map { it.title.id })
        assertEquals(listOf("providers"), source.asked, "what has failed isn't asked for again")
        assertEquals(ServiceRowState.Loading, state("my-list"), "it hasn't been near yet")

        // The title plays on in the small window.
        val before = state("continue")
        source.saved = ServiceHistory(
            progress = listOf(playing.copy(lastPositionMs = 700_000L, lastUpdatedEpochMs = 20)),
            saved = listOf(saved("tmdb:2", at = 1)),
        )
        loader.renewHistory(StreamingService.HULU)
        advanceUntilIdle()
        assertEquals(before, state("continue"))
        assertEquals(0, source.historyLoads)

        val after = opened(loader, StreamingService.HULU, "continue").single().items()
        assertEquals(listOf<Long?>(700_000L), after.map { it.progress?.lastPositionMs }, "an opening shows the new position")
        assertEquals(listOf("providers"), source.asked)
    }

    @Test
    fun aNameAndAPictureThatComeLaterAreShown() = runTest {
        val source = FakeSource()
        source.providers = mapOf(1 to setOf(15))
        val bare = started("tmdb:1", at = 10).copy(title = "tmdb:1")
        source.saved = ServiceHistory(progress = listOf(bare))
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "continue")
        source.saved = ServiceHistory(progress = listOf(bare.copy(title = "Film", background = "picture")))
        loader.renewHistory(StreamingService.HULU)
        advanceUntilIdle()
        val state = loader.open(StreamingService.HULU).value.rows.single { it.row.id == "continue" }.state
        assertEquals(listOf("Film" to "picture"), state.items().map { it.title.name to it.title.banner })
        assertEquals(1, source.asked.count { it == "providers" })
    }

    @Test
    fun whatHasLeftTheHistoryIsGoneBeforeTheNewRowHasLoaded() = runTest {
        val source = FakeSource()
        source.lists = { listOf(title(900)) }
        source.providers = mapOf(1 to setOf(8), 2 to setOf(8))
        source.saved = ServiceHistory(
            watched = listOf(watched("tmdb:5", at = 5)),
            saved = listOf(saved("tmdb:1", at = 1), saved("tmdb:2", at = 2)),
        )
        val loader = loader(source)
        opened(loader, StreamingService.NETFLIX, "because-1", "my-list")
        val page = loader.open(StreamingService.NETFLIX)
        fun state(rowId: String) = page.value.rows.single { it.row.id == rowId }.state
        assertEquals("Seed 5", assertIs<ServiceRowState.Ready>(state("because-1")).seedTitle)

        source.seeds = { null }
        source.saved = ServiceHistory(watched = listOf(watched("tmdb:6", at = 6)), saved = listOf(saved("tmdb:1", at = 1)))
        loader.renewHistory(StreamingService.NETFLIX)
        assertEquals(ServiceRowState.Loading, state("because-1"))
        assertEquals(listOf("tmdb:1"), state("my-list").items().map { it.title.id })
        advanceUntilIdle()
        assertEquals(ServiceRowState.Hidden, state("because-1"), "nothing comes back of a title no longer watched")
        assertEquals(listOf("tmdb:1"), state("my-list").items().map { it.title.id })
    }

    @Test
    fun aTitleThatHasLeftTheServiceNeverComesBackAfterAFailure() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(
            progress = listOf(started("tmdb:1", at = 1), started("tmdb:2", at = 2)),
            saved = listOf(saved("tmdb:1", at = 1), saved("tmdb:2", at = 2)),
        )
        source.providers = mapOf(1 to setOf(15), 2 to setOf(15))
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "continue", "my-list").forEach { assertEquals(2, it.items().size) }

        source.time += ANSWER_AGE_MS
        source.providers = mapOf(1 to emptySet<Int>())
        repeat(2) {
            opened(loader, StreamingService.HULU, "continue", "my-list").forEach { row ->
                assertEquals(listOf("tmdb:2"), row.items().map { it.title.id })
            }
        }
    }

    @Test
    fun oldTitlesThatWaitLoseWhatHasLeftTheHistory() = runTest {
        val source = FakeSource()
        val film = saved("tmdb:42", at = 3)
        val show = saved("tmdb:42", at = 2, type = "series")
        val other = saved("tmdb:1", at = 1)
        source.saved = ServiceHistory(saved = listOf(film, show, other))
        source.providers = mapOf(1 to setOf(8), 42 to setOf(8))
        val loader = loader(source)
        assertEquals(3, opened(loader, StreamingService.NETFLIX, "my-list").single().items().size)
        source.time += ANSWER_AGE_MS
        val page = loader.open(StreamingService.NETFLIX)
        fun shown() = page.value.rows.single { it.row.id == "my-list" }.state.items().map { it.key }
        assertEquals(listOf("movie:tmdb:42", "series:tmdb:42", "movie:tmdb:1"), shown())

        source.asked.clear()
        source.saved = ServiceHistory(saved = listOf(film, other))
        loader.renewHistory(StreamingService.NETFLIX)
        assertEquals(listOf("movie:tmdb:42", "movie:tmdb:1"), shown(), "the show with the film's number is gone")
        source.saved = ServiceHistory(saved = listOf(film))
        loader.open(StreamingService.NETFLIX)
        assertEquals(listOf("movie:tmdb:42"), shown())
        advanceUntilIdle()
        assertTrue(source.asked.isEmpty(), "the row isn't near yet")
    }

    @Test
    fun aBecauseRowGivesUpAfterTwoFailedNamesAndKeepsItsOldTitles() = runTest {
        val source = FakeSource()
        source.lists = { listOf(title(900)) }
        val first = watched("tt5", at = 5)
        source.saved = ServiceHistory(watched = listOf(first))
        val loader = loader(source)
        opened(loader, StreamingService.NETFLIX, "because-1")

        source.asked.clear()
        source.seeds = { null }
        source.saved = ServiceHistory(watched = (6..15).map { watched("tmdb:$it", at = it.toLong()) } + first)
        val state = opened(loader, StreamingService.NETFLIX, "because-1").single()
        assertEquals("Seed 5", assertIs<ServiceRowState.Ready>(state).seedTitle)
        assertEquals(2, source.asked.count { it == "seed" })
    }

    @Test
    fun anIdStaysButATitleUnknownToTmdbIsLookedUpAgain() = runTest {
        val source = FakeSource()
        source.saved = ServiceHistory(saved = listOf(saved("tt1", at = 1), saved("tt1000", at = 2)))
        source.providers = mapOf(1 to setOf(15))
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "my-list")
        assertEquals(mapOf("id" to 2, "providers" to 1), source.asked.groupingBy { it }.eachCount())

        source.time += ANSWER_AGE_MS
        opened(loader, StreamingService.HULU, "my-list")
        assertEquals(mapOf("id" to 3, "providers" to 2), source.asked.groupingBy { it }.eachCount())
    }

    @Test
    fun onANewDayOnlyTheNewReleasesAreAskedForAnew() = runTest {
        val source = FakeSource().apply { lists = { listOf(title(1, "series")) } }
        val loader = loader(source)
        opened(loader, StreamingService.HULU, "new", "own-series")
        val before = loader.open(StreamingService.HULU).value.rows.map { it.row.id }
        assertEquals(3, source.queries.size)

        source.day = "2026-12-30"
        source.time += 1
        val rows = loader.open(StreamingService.HULU).value.rows
        assertEquals(before, rows.map { it.row.id })
        assertIs<ServiceRowState.Ready>(rows.single { it.row.id == "new" }.state, "yesterday's stay until today's are there")
        assertIs<ServiceRowState.Ready>(rows.single { it.row.id == "own-series" }.state)
        advanceUntilIdle()
        assertEquals(3, source.queries.size, "asked only when the row is near")

        opened(loader, StreamingService.HULU, "new", "own-series")
        assertEquals(listOf<String?>("2026-12-30", "2026-12-30"), source.queries.drop(3).map { it.releasedUpTo })
    }

    @Test
    fun onlyAnOpeningNoticesAnotherProfileOrLanguage() = runTest {
        for (change in listOf<(FakeSource) -> Unit>({ it.profileId = 2 }, { it.language = "de" })) {
            val source = FakeSource().apply { lists = { listOf(title(1, "series")) } }
            val loader = loader(source)
            val first = loader.open(StreamingService.HULU)
            loader.request(StreamingService.HULU, "popular")
            // Before the request has been sent.
            change(source)
            loader.request(StreamingService.HULU, "own-series")
            advanceUntilIdle()
            assertTrue(source.asked.isEmpty(), "nothing is asked for the page of the first one")
            assertTrue(first.value.rows.none { it.state is ServiceRowState.Ready })

            val second = loader.open(StreamingService.HULU)
            assertTrue(second.value.rows.all { it.state == ServiceRowState.Loading })
            loader.request(StreamingService.HULU, "own-series")
            advanceUntilIdle()
            assertIs<ServiceRowState.Ready>(second.value.rows.single { it.row.id == "own-series" }.state)
            assertTrue(first.value.rows.none { it.state is ServiceRowState.Ready })
        }
    }

    @Test
    fun aRequestReadsTheHistoryButDoesNotLoadIt() = runTest {
        val source = FakeSource()
        source.providers = mapOf(1 to setOf(15))
        val loader = loader(source)
        val page = loader.open(StreamingService.HULU)
        assertEquals(1, source.historyLoads)

        // The library has become ready after the opening.
        source.saved = ServiceHistory(saved = listOf(saved("tmdb:1", at = 1)))
        loader.request(StreamingService.HULU, "my-list")
        advanceUntilIdle()
        assertEquals(1, page.value.rows.single { it.row.id == "my-list" }.state.items().size)
        assertEquals(1, source.historyLoads)
    }

    @Test
    fun completedAndDroppedTitlesTakeNoPlaceInMyList() {
        fun simkl(id: Int, status: TrackingListStatus) =
            saved("tmdb:$id", at = id.toLong()).copy(listKeys = setOf(simklLibraryStatusDefinition(status)!!.key))
        val done = (101..150).map { id ->
            when (id % 4) {
                0 -> simkl(id, TrackingListStatus.COMPLETED)
                1 -> simkl(id, TrackingListStatus.DROPPED)
                2 -> saved("tmdb:$id", at = id.toLong()).copy(status = TrackingListStatus.COMPLETED)
                else -> saved("tmdb:$id", at = id.toLong()).copy(status = TrackingListStatus.DROPPED)
            }
        }
        val open = listOf(
            simkl(4, TrackingListStatus.PLAN_TO_WATCH),
            saved("tmdb:3", at = 3).copy(status = TrackingListStatus.WATCHING),
            saved("tmdb:2", at = 2).copy(listKeys = setOf("trakt:watchlist")),
            saved("tmdb:1", at = 1),
        )
        assertEquals(
            listOf(4, 3, 2, 1).map { TitleId.Tmdb(it) },
            ServiceHistory(saved = done + open).savedTitles.map { it.id },
        )
    }

    @Test
    fun rentingAndBuyingAreNotPartOfAService() {
        fun offers(vararg ids: Int) = ids.map { TmdbWatchProvider(id = it) }
        val onlyToPayFor = TmdbRegionWatchProviders(rent = offers(8), buy = offers(8, 9))
        val both = TmdbRegionWatchProviders(flatrate = offers(8), free = offers(1), ads = offers(2), rent = offers(3), buy = offers(4))
        assertEquals(emptySet(), TmdbWatchProvidersResponse(mapOf("US" to onlyToPayFor, "DE" to both)).includedIn("US"))
        assertEquals(setOf(8, 1, 2), TmdbWatchProvidersResponse(mapOf("US" to both)).includedIn("US"))
        assertEquals(emptySet(), TmdbWatchProvidersResponse().includedIn("US"))
    }

    @Test
    fun aGenreRowPutsWhatStandsAboveItLastAndIsNeverReordered() = runTest {
        val source = FakeSource()
        source.lists = { query ->
            when (query.genreIds) {
                emptyList<Int>() -> if (query.mediaType == MOVIE) listOf(title(1), title(2)) else emptyList()
                listOf(28) -> listOf(title(1), title(3), title(2), title(4))
                listOf(35) -> listOf(title(4), title(1), title(5), title(6))
                else -> listOf(title(6), title(5), title(7))
            }
        }
        val loader = loader(source)
        fun ids(row: String) = opened(loader, StreamingService.NETFLIX, row).single().items().map { it.title.id }

        assertEquals(listOf("tmdb:6", "tmdb:5", "tmdb:7"), ids("genre-movie-53"), "nothing above it has loaded")
        assertEquals(listOf("tmdb:1", "tmdb:2"), ids("popular"))
        assertEquals(listOf("tmdb:3", "tmdb:4", "tmdb:1", "tmdb:2"), ids("genre-movie-28"))
        assertEquals(listOf("tmdb:5", "tmdb:6", "tmdb:4", "tmdb:1"), ids("genre-movie-35"), "the row below doesn't count")
        assertEquals(listOf("tmdb:6", "tmdb:5", "tmdb:7"), ids("genre-movie-53"), "it is shown already")
        assertEquals(5, source.asked.size, "two for the popular row and one for each genre")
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
