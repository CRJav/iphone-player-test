package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.livetv.ondemand.VodContinueTwins
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountHistoryTapTest {
    private val time = TURNED_ON + 1L

    private fun place(id: String, episode: Int, videoId: String = "$id:1:$episode") = WatchProgressEntry(
        contentType = "series",
        parentMetaId = id,
        parentMetaType = "series",
        videoId = videoId,
        title = "Made up",
        seasonNumber = 1,
        episodeNumber = episode,
        lastPositionMs = 5_000L,
        durationMs = 90_000L,
        lastUpdatedEpochMs = time,
    )

    private fun main(vararg episodes: Int) =
        episodes.map { MetaVideo(id = "tt1:1:$it", title = "Made up", season = 1, episode = it) }

    private fun List<HistoryKey>.identities() = map { it.identity }.toSet()

    private val series = mark("tt1", time).copy(type = "series")

    @Test
    fun unmarkingNamesExactlyTheMarksThatWereTapped() {
        val items = listOf(series, mark("tt1", time, episode = 1), mark("tt1", time, episode = 2))
        assertEquals(setOf("watched|tt1|null|null", "watched|tt1|1|1", "watched|tt1|1|2"), marksToDelete(items).identities())
        assertEquals(setOf("watched|tt1|1|2"), marksToDelete(items.takeLast(1)).identities())
    }

    @Test
    fun aToggleTakesThePlacesOfItsEpisodesAndNotOfTheSeriesOrOthers() {
        val known = listOf(
            place("tt1", 1),
            place("tt1", 2).copy(progressKey = "older key"),
            place("tt1", 3),
            place("tt2", 1),
        )
        val items = listOf(series, mark("tt1", time, episode = 1), mark("tt1", time, episode = 2))
        assertEquals(
            setOf("progress|tt1_s1e1", "progress|tt1_s1e2", "progress|older key"),
            placesToDelete(items, listOf("tt1:1:1", "tt1:1:2"), "tt1", known).identities(),
        )
    }

    @Test
    fun aFilmHasAPlaceOfItsOwn() {
        assertEquals(
            setOf("progress|tt5"),
            placesToDelete(listOf(mark("tt5", time)), listOf("tt5"), "tt5", emptyList()).identities(),
        )
    }

    @Test
    fun whatStaysOnThePhoneNamesNothing() {
        val onDemand = "livetv-ondemand:movie:list:7"
        val item = mark("tmdb:7", time).copy(videoId = onDemand)
        val entry = movie("tmdb:7", time).copy(videoId = onDemand)
        assertTrue(marksToDelete(listOf(item)).isEmpty())
        assertTrue(placesToDelete(listOf(item), listOf(onDemand), "tmdb:7", listOf(entry)).isEmpty())
        assertTrue(placesOfCard("tmdb:7", emptyList(), listOf(entry)).isEmpty())
    }

    @Test
    fun removingFromContinueWatchingNamesEveryPlaceOfThatTitleOnly() {
        val known = listOf(place("tt1", 1), place("tt1", 2), place("tt2", 1), movie("tt3", time))
        assertEquals(
            setOf("progress|tt1_s1e1", "progress|tt1_s1e2"),
            placesOfCard("tt1", emptyList(), known).identities(),
        )
    }

    @Test
    fun aTwinByNameIsNotDeletedInTheAccount() {
        val onDemand = "livetv-ondemand:movie:list:7"
        val known = listOf(
            movie(onDemand, time + 2, "Dune (2021)"), movie("tt2", time + 1, "Dune (2021)"), movie("tt1", time, "Dune"),
            movie("tt3", time, "Other"),
        )
        assertEquals(setOf("tt1", "tt2"), VodContinueTwins.twinsOf(onDemand, known).toSet())
        // On Demand without an IMDb id: nothing in the account is surely this film.
        assertTrue(placesOfCard(onDemand, listOf("tt1", "tt2"), known).isEmpty())
        assertEquals(setOf("progress|tt2"), placesOfCard("tt2", listOf("tt1", onDemand), known).identities())
        // A tmdb: entry is one with tt2 only when it carries that id itself.
        val byName = known + movie("tmdb:7", time, "Dune (2021)")
        assertEquals(setOf("progress|tt2"), placesOfCard("tt2", listOf("tmdb:7"), byName).identities())
        val byId = known + movie("tmdb:7", time, "Dune (2021)").copy(videoId = "tt2")
        assertEquals(setOf("progress|tt2", "progress|tmdb:7"), placesOfCard("tt2", listOf("tt1", "tmdb:7"), byId).identities())
    }

    @Test
    fun twoFilmsOfOneTitleAreNeverTakenForEachOther() {
        val known = listOf(movie("tmdb:7", time, "Dune"), movie("tt1", time, "Dune"))
        assertEquals(setOf("progress|tmdb:7"), placesOfCard("tmdb:7", listOf("tt1"), known).identities())
        assertEquals(setOf("progress|tt1"), placesOfCard("tt1", listOf("tmdb:7"), known).identities())
        listOf("tmdb:7", "tt1").forEach { id ->
            assertEquals(setOf("progress|$id"), placesToDelete(listOf(mark(id, time)), listOf(id), id, known).identities())
        }
        // The same keys are hidden when a place leaves the phone.
        assertEquals(listOf("progress|tmdb:7"), known.first().placeKeys().map { it.identity })
    }

    @Test
    fun twinsComeFromThePlacesGivenOnly() {
        val onDemand = "livetv-ondemand:movie:list:7"
        val first = listOf(movie(onDemand, time, "Dune (2021)"), movie("tt1", time, "Dune"))
        VodContinueTwins.collapse(first)
        // Another profile has the same card without a twin.
        assertTrue(VodContinueTwins.twinsOf(onDemand, first.take(1)).isEmpty())
        // Without an On Demand copy two films of one name are two cards.
        assertTrue(VodContinueTwins.twinsOf("tt1", listOf(movie("tt1", time, "Dune"), movie("tt2", time, "Dune"))).isEmpty())
    }

    @Test
    fun onlyTheTapOrPlaybackThatCompletedASeriesMarksIt() {
        fun now(vararg episodes: Int) = WatchedNow(1, episodes.map { mark("tt1", time, episode = it) })
        assertTrue(mayMarkSeries(series, main(1, 2), now(2)))
        // Opened its page, read the account, everything was marked before, or only an extra was watched.
        assertFalse(mayMarkSeries(series, main(1, 2), null))
        assertFalse(mayMarkSeries(series, main(1, 2), now()))
        assertFalse(mayMarkSeries(series, main(1, 2), now(3)))
    }

    @Test
    fun theSeriesMarkStaysOnThePhoneWithItsEpisode() {
        val onPhone = mark("tmdb:7", time, episode = 1).copy(videoId = "livetv-ondemand:series:list:7:1:1")
        val tmdbSeries = series.copy(id = "tmdb:7")
        assertFalse(tmdbSeries.staysOnPhone())
        assertTrue(WatchedNow(1, listOf(onPhone)).seriesMark(tmdbSeries).staysOnPhone())
        assertEquals(series, WatchedNow(1, listOf(mark("tt1", time, episode = 1))).seriesMark(series))
    }

    @Test
    fun aMarkMadeWhilePlayingCountsAtTheEndOfThatPlaybackOnce() {
        val marks = PlaybackMarks()
        val item = mark("tt1", time, episode = 2)
        val entry = place("tt1", 2)
        assertEquals(1, marks.marked(1, item, entry, isNew = true, isFinal = false).marked.size)
        assertEquals(1, marks.marked(1, item, entry, isNew = false, isFinal = false).marked.size)
        assertEquals(1, marks.marked(1, item, entry, isNew = false, isFinal = true).marked.size)
        // Played again later: it was marked already.
        assertTrue(marks.marked(1, item, entry, isNew = false, isFinal = true).marked.isEmpty())
    }

    @Test
    fun aMarkMadeWhilePlayingBelongsToItsEpisodeAndProfile() {
        val marks = PlaybackMarks()
        marks.marked(1, mark("tt1", time, episode = 2), place("tt1", 2), isNew = true, isFinal = false)
        assertTrue(
            marks.marked(2, mark("tt1", time, episode = 2), place("tt1", 2), isNew = false, isFinal = true).marked.isEmpty(),
        )
        marks.marked(1, mark("tt1", time, episode = 2), place("tt1", 2), isNew = true, isFinal = false)
        assertTrue(
            marks.marked(1, mark("tt1", time, episode = 3), place("tt1", 3), isNew = false, isFinal = true).marked.isEmpty(),
        )
    }
}
