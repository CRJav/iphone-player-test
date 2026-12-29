package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionFilters
import com.nuvio.app.features.player.PlayerSettingsUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamingServiceTest {
    private fun catalog(id: String) = CollectionSource(addonId = "aio", type = "movie", catalogId = id)

    private fun tmdb(ids: String?, region: String? = null) = CollectionSource(
        provider = "tmdb",
        tmdbSourceType = "DISCOVER",
        filters = TmdbCollectionFilters(withWatchProviders = ids, watchRegion = region),
    )

    private fun recognized(title: String, vararg sources: CollectionSource, collection: String = "My lists") =
        streamingServiceOf(
            Collection(id = "c", title = collection),
            CollectionFolder(id = "f", title = title, sources = sources.toList()),
        )

    private fun inServices(title: String, vararg sources: CollectionSource) =
        recognized(title, *sources, collection = " streaming SERVICES ")

    @Test
    fun anExactNameCountsInAnyCollection() {
        assertEquals(StreamingService.NETFLIX, recognized("  NETFLIX "))
        assertEquals(StreamingService.DISNEY_PLUS, recognized("Disney  Plus"))
        assertEquals(StreamingService.APPLE_TV, recognized("Apple TV+"))
        assertEquals(StreamingService.PEACOCK, recognized("Peacock TV"))
        assertEquals(StreamingService.PARAMOUNT_PLUS, recognized("Paramount+"))
        assertEquals(StreamingService.HULU, recognized("Hulu", tmdb("15", "US"), catalog("some.other.catalog")))
        assertNull(recognized("Netflix Kids"))
    }

    @Test
    fun anotherNameNeedsIdsAndTheServicesCollection() {
        val netflix = catalog("tmdb.discover.movie.streaming_netflix_8_0.mp73mjyu")
        assertEquals(StreamingService.NETFLIX, inServices("Films", netflix))
        assertNull(recognized("Films", netflix))
        assertNull(inServices("Films"))
        assertEquals(
            StreamingService.APPLE_TV,
            inServices("A", catalog("tmdb.discover.series.streaming_apple_tv_350_4.abc")),
        )
    }

    @Test
    fun maxIsAnOrdinaryWordOutsideTheServicesCollection() {
        assertNull(recognized("Max"))
        assertEquals(StreamingService.HBO_MAX, inServices("Max"))
        assertEquals(StreamingService.HBO_MAX, recognized("Max", tmdb("1899")))
        assertEquals(StreamingService.HBO_MAX, recognized("HBO Max"))
    }

    @Test
    fun oneOrBothIdsOfAServiceAreThatService() {
        for (sources in listOf(
            listOf(tmdb("386|387")),
            listOf(tmdb("386,387")),
            listOf(tmdb("386"), tmdb("387")),
            listOf(tmdb("386")),
            listOf(tmdb("387")),
            listOf(catalog("tmdb.discover.movie.streaming_peacock_386_1"), tmdb("387")),
        )) {
            assertEquals(StreamingService.PEACOCK, inServices("P", *sources.toTypedArray()))
            assertEquals(StreamingService.PEACOCK, recognized("Peacock", *sources.toTypedArray()))
        }
        assertEquals(StreamingService.PARAMOUNT_PLUS, inServices("P", tmdb("2303|2616")))
        assertEquals(StreamingService.PARAMOUNT_PLUS, inServices("P", tmdb("2303"), tmdb("2616")))
        assertEquals(StreamingService.PARAMOUNT_PLUS, inServices("P", tmdb("2616")))
    }

    @Test
    fun thePlansWithAdsAreTheSameService() {
        assertEquals(StreamingService.NETFLIX, inServices("N", tmdb("8|1796")))
        assertEquals(StreamingService.PRIME_VIDEO, inServices("P", tmdb("2100")))
    }

    @Test
    fun anythingUncertainIsNotRecognized() {
        for (sources in listOf(
            listOf(tmdb("8|15")),
            listOf(tmdb("8"), tmdb("15")),
            listOf(tmdb("8|99999")),
            listOf(tmdb("8|abc")),
            listOf(catalog("tmdb.discover.movie.streaming_other_99999_0")),
            listOf(tmdb("8", region = "DE")),
        )) {
            assertNull(inServices("Netflix", *sources.toTypedArray()), "$sources")
            assertNull(inServices("Films", *sources.toTypedArray()), "$sources")
        }
        assertNull(inServices("Netflix", tmdb("15")))
        assertNull(streamingServiceOf(null, CollectionFolder(id = "f", title = "Films", sources = listOf(tmdb("8")))))
    }

    @Test
    fun thePageOpensOnAnIphoneWithTheSwitchOnAndAKey() {
        val folder = CollectionFolder(id = "f", title = "Hulu")
        fun page(enabled: Boolean = true, key: Boolean = true, iphone: Boolean = true) =
            servicePageFor(null, folder, enabled = enabled, hasTmdbKey = key, iphone = iphone)

        assertEquals(StreamingService.HULU, page())
        assertNull(page(enabled = false))
        assertNull(page(key = false))
        assertNull(page(iphone = false))
        assertNull(servicePageFor(null, folder.copy(title = "Other"), enabled = true, hasTmdbKey = true, iphone = true))
        assertTrue(PlayerSettingsUiState().streamingServicePages)
    }
}
