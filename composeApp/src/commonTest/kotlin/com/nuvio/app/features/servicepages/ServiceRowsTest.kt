package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionFilters
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.TmdbCollectionSourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServiceRowsTest {
    private val ids = mapOf(
        StreamingService.NETFLIX to "8",
        StreamingService.PRIME_VIDEO to "9",
        StreamingService.HULU to "15",
        StreamingService.DISNEY_PLUS to "337",
        StreamingService.APPLE_TV to "350",
        StreamingService.HBO_MAX to "1899",
        StreamingService.PEACOCK to "386|387",
        StreamingService.PARAMOUNT_PLUS to "2303|2616",
    )

    @Test
    fun everyRequestOfAPageAsksForItsOwnServiceAndNeverForRentOrBuy() {
        assertEquals(StreamingService.entries.toSet(), ids.keys)
        for ((service, expected) in ids) {
            val queries = servicePageRows(service, today = "2026-12-29").flatMap { it.queries } +
                TmdbCollectionMediaType.entries.flatMap { queriesLike(service, it, listOf(18, 35, 80)) }
            for (query in queries) {
                val parameters = query.parameters("en")
                assertEquals(expected, parameters["with_watch_providers"], "$query")
                assertEquals("US", parameters["watch_region"], "$query")
                assertEquals("flatrate|free|ads", parameters["with_watch_monetization_types"], "$query")
            }
        }
    }

    @Test
    fun everyPageHasItsOwnSeriesRow() {
        val networks = StreamingService.entries.associateWith { service ->
            servicePageRows(service, "2026-12-29").single { it.kind == ServiceRowKind.OWN_SERIES }
                .queries.single().parameters("en")["with_networks"]
        }
        assertEquals("3353", networks[StreamingService.PEACOCK])
        assertEquals("4330", networks[StreamingService.PARAMOUNT_PLUS])
        assertEquals("49", networks[StreamingService.HBO_MAX])
        assertTrue(networks.values.none { it.isNullOrBlank() })
    }

    @Test
    fun newReleasesAreOutAndHaveAFewVotes() {
        val (films, shows) = servicePageRows(StreamingService.HULU, "2026-12-29")
            .single { it.kind == ServiceRowKind.NEW_RELEASES }.queries.map { it.parameters("en") }
        assertEquals("primary_release_date.desc", films["sort_by"])
        assertEquals("2026-12-29", films["primary_release_date.lte"])
        assertEquals("20", films["vote_count.gte"])
        assertEquals("first_air_date.desc", shows["sort_by"])
        assertEquals("2026-12-29", shows["first_air_date.lte"])
        assertEquals("10", shows["vote_count.gte"])
    }

    @Test
    fun rowIdsAreUnique() {
        for (service in StreamingService.entries) {
            val rowIds = servicePageRows(service, "2026-12-29").map { it.id }
            assertEquals(rowIds.distinct(), rowIds)
        }
    }

    @Test
    fun otherCollectionsStillAskForEverything() {
        val filters = TmdbCollectionFilters(withWatchProviders = "8")
        val query = TmdbCollectionSourceResolver.buildDiscoverQuery(
            source = CollectionSource(provider = "tmdb", filters = filters),
            sourceType = TmdbCollectionSourceType.DISCOVER,
            mediaType = TmdbCollectionMediaType.MOVIE,
            language = "en",
            page = 1,
            filters = filters,
        )
        assertEquals("flatrate|free|ads|rent|buy", query["with_watch_monetization_types"])
    }

    @Test
    fun continueWatchingStandsWhereTheServiceHasIt() {
        val places = StreamingService.entries.associateWith { service ->
            servicePageRows(service, "2026-12-29").indexOfFirst { it.kind == ServiceRowKind.CONTINUE_WATCHING }
        }
        assertEquals(1, places[StreamingService.NETFLIX])
        assertEquals(1, places[StreamingService.DISNEY_PLUS])
        assertEquals(2, places[StreamingService.HULU])
        assertEquals(2, places[StreamingService.PARAMOUNT_PLUS])
        val first = listOf(
            StreamingService.APPLE_TV, StreamingService.HBO_MAX, StreamingService.PEACOCK, StreamingService.PRIME_VIDEO,
        )
        assertEquals(listOf<Int?>(0, 0, 0, 0), first.map { places[it] })
    }

    @Test
    fun netflixBeginsWithTheWideCardAndHasItsTopTenAfterContinueWatching() {
        assertEquals(
            listOf("popular", "continue", "top10-films", "top10-shows"),
            servicePageRows(StreamingService.NETFLIX, "2026-12-29").take(4).map { it.id },
        )
    }
}
