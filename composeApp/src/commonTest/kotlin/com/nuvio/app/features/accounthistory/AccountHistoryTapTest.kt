package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.details.MetaVideo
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
        assertTrue(placesOfTitles(listOf("tmdb:7"), listOf(entry)).isEmpty())
    }

    @Test
    fun removingFromContinueWatchingNamesEveryPlaceOfTheseTitlesOnly() {
        val known = listOf(place("tt1", 1), place("tt1", 2), place("tt2", 1), movie("tt3", time))
        assertEquals(
            setOf("progress|tt1_s1e1", "progress|tt1_s1e2", "progress|tt3"),
            placesOfTitles(listOf("tt1", "tt3"), known).identities(),
        )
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
