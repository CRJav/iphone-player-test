package com.nuvio.app.features.livetv.ondemand

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.continueWatchingEntries
import com.nuvio.app.features.watchprogress.continueWatchingPlaces
import kotlin.test.Test
import kotlin.test.assertEquals

class VodContinueTwinsTest {
    private val provider = "livetv-ondemand:movie:list:7"

    private fun film(id: String, title: String, minutes: Int, time: Long) = WatchProgressEntry(
        contentType = "movie",
        parentMetaId = id,
        parentMetaType = "movie",
        videoId = id,
        title = title,
        lastPositionMs = 5 * 60_000L,
        durationMs = minutes * 60_000L,
        lastUpdatedEpochMs = time,
    )

    private fun episode(id: String, title: String, time: Long) = film(id, title, 45, time).copy(
        contentType = "series", parentMetaType = "series", videoId = "$id:1:1", seasonNumber = 1, episodeNumber = 1,
    )

    private fun shown(entries: List<WatchProgressEntry>) = entries.continueWatchingEntries().map { it.parentMetaId }

    /** What is left after "remove" on the card of [id]. */
    private fun without(id: String, entries: List<WatchProgressEntry>): List<String> {
        val gone = VodContinueTwins.twinsOf(id, entries.continueWatchingPlaces(limit = 20)) + id
        return shown(entries.filterNot { it.parentMetaId in gone })
    }

    @Test
    fun twoFilmsOfDifferentLengthBothShowAndGoOneByOne() {
        listOf(1L to 2L, 2L to 1L).forEach { (addOnTime, providerTime) ->
            val entries = listOf(film("tt1", "Dune", 137, addOnTime), film(provider, "Dune (2021)", 155, providerTime))
            assertEquals(setOf("tt1", provider), shown(entries).toSet())
            assertEquals(listOf(provider), without("tt1", entries))
            assertEquals(listOf("tt1"), without(provider, entries))
        }
    }

    @Test
    fun oneFilmFromBothSidesIsOneCard() {
        val entries = listOf(film("tt1", "Dune", 155, 1L), film(provider, "Dune (2021)", 156, 2L))
        assertEquals(listOf(provider), shown(entries))
        assertEquals(emptyList(), without(provider, entries))
    }

    @Test
    fun withoutEvidenceItIsOneTitle() {
        assertEquals(listOf(provider), shown(listOf(film("tt1", "Dune", 0, 1L), film(provider, "Dune (2021)", 155, 2L))))
    }

    @Test
    fun seriesOfDifferentYearsBothShow() {
        val series = "livetv-ondemand:series:list:8"
        val entries = listOf(episode("tt1", "Battlestar Galactica (1978)", 1L), episode(series, "Battlestar Galactica (2004)", 2L))
        assertEquals(listOf(series, "tt1"), shown(entries))
        // The length of an episode says nothing about the series.
        val same = listOf(episode("tt1", "Battlestar Galactica", 1L).copy(durationMs = 90 * 60_000L), entries.last())
        assertEquals(listOf(series), shown(same))
    }

    @Test
    fun aTitleIsComparedOnlyWithThoseThatShow() {
        val middle = film(provider, "Dune", 146, 2L)
        val entries = listOf(film("tt1", "Dune", 155, 3L), middle, film("tt2", "Dune", 137, 1L))
        assertEquals(listOf("tt1", "tt2"), shown(entries))
        assertEquals(listOf("tt2"), without("tt1", entries))
        assertEquals(listOf("tt1"), without("tt2", entries))
        assertEquals(emptyList(), VodContinueTwins.twinsOf("tt2", entries.continueWatchingPlaces(limit = 20)))
        // With the newest place it is the card itself, and both others are like it.
        assertEquals(listOf(provider), shown(entries - middle + middle.copy(lastUpdatedEpochMs = 4L)))
    }

    @Test
    fun filmsFromAddOnsNeverHideEachOtherAlone() {
        val addOns = listOf(film("tt1", "Dune", 155, 3L), film("tmdb:7", "Dune", 155, 2L))
        assertEquals(listOf("tt1", "tmdb:7"), shown(addOns))
        // The provider's is another film, so it is no reason to hide one of them either.
        assertEquals(listOf("tt1", "tmdb:7", provider), shown(addOns + film(provider, "Dune", 137, 1L)))
    }
}
