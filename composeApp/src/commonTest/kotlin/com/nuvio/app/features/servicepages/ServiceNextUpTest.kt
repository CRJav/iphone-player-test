package com.nuvio.app.features.servicepages

import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.CachedNextUpItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.parseReleaseDateToEpochMs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServiceNextUpTest {
    private fun episode(id: String, number: Int, at: Long, isFinished: Boolean) = WatchProgressEntry(
        contentType = "series",
        parentMetaId = id,
        parentMetaType = "series",
        videoId = "$id:1:$number",
        title = "Show $id",
        seasonNumber = 1,
        episodeNumber = number,
        lastPositionMs = 600_000L,
        durationMs = 6_000_000L,
        lastUpdatedEpochMs = at,
        isCompleted = isFinished,
    )

    /** What Home saves after episode [seed] was finished. */
    private fun next(id: String, seed: Int, at: Long, released: String? = null, hasAired: Boolean = true) = CachedNextUpItem(
        contentId = id,
        contentType = "series",
        name = "Show $id",
        backdrop = "picture",
        videoId = "$id:1:${seed + 1}",
        season = 1,
        episode = seed + 1,
        released = released,
        hasAired = hasAired,
        lastWatched = at,
        sortTimestamp = at,
        seedSeason = 1,
        seedEpisode = seed,
    )

    private fun ServiceHistory.shown() = continueWatching.map { "${it.parentMetaId} ${it.episodeNumber}" }

    @Test
    fun theNextEpisodeOfAFinishedOneShowsAsNotBegun() {
        val history = ServiceHistory(
            progress = listOf(episode("tt1", 3, at = 10, isFinished = true)),
            nextUp = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)), historyIsLoaded = true),
        )
        val entry = history.continueWatching.single()
        assertEquals(listOf<Any?>("tt1", "tt1:1:4", 1, 4), listOf(entry.parentMetaId, entry.videoId, entry.seasonNumber, entry.episodeNumber))
        assertEquals("picture", entry.background)
        assertEquals(0f, entry.progressFraction)
        assertFalse(entry.isEffectivelyCompleted)
        assertEquals(listOf(10L), history.watchedTitles().map { it.lastAt }, "only the finished episode was watched")
    }

    @Test
    fun aSavedEpisodeEndsWithTheOneItFollows() {
        val saved = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)))
        val goneOn = listOf(episode("tt1", 3, at = 10, isFinished = true), episode("tt1", 4, at = 20, isFinished = true))
        assertEquals(emptyList(), ServiceHistory(progress = goneOn, nextUp = saved).shown(), "another episode was finished")

        assertEquals(listOf("tt1 4"), ServiceHistory(nextUp = saved).shown(), "the history hasn't loaded yet")
        assertEquals(emptyList(), ServiceHistory(nextUp = saved.copy(historyIsLoaded = true)).shown(), "no longer watched")

        val marked = listOf(WatchedItem(id = "tt1", type = "series", name = "", season = 1, episode = 3, markedAtEpochMs = 10))
        assertEquals(listOf("tt1 4"), ServiceHistory(watched = marked, nextUp = saved.copy(historyIsLoaded = true)).shown())
    }

    @Test
    fun dismissedHiddenDroppedAndOldShowsAreLeftOut() {
        val ids = listOf("tt1", "tt2", "tt3", "tt4", "tt5")
        val history = ServiceHistory(
            progress = ids.mapIndexed { index, id -> episode(id, 3, at = 50L - index, isFinished = true) },
            hiddenIds = setOf("tt2"),
            cutoffEpochMs = 47,
            isDropped = { it == "tt3" },
            nextUp = SavedNextUp(
                items = ids.mapIndexed { index, id -> next(id, seed = 3, at = 50L - index) },
                dismissedKeys = setOf("tt1"),
                historyIsLoaded = true,
            ),
        )
        assertEquals(listOf("tt4 4"), history.shown())
    }

    @Test
    fun anEpisodeThatIsNotOutYetWaitsForItsRelease() {
        val release = "2026-12-20T00:00:00Z"
        val releasedAt = requireNotNull(parseReleaseDateToEpochMs(release))
        fun shown(now: Long) = ServiceHistory(
            progress = listOf(episode("tt1", 3, at = 10, isFinished = true)),
            nextUp = SavedNextUp(listOf(next("tt1", seed = 3, at = 10, released = release, hasAired = false))),
            nowEpochMs = now,
        ).continueWatching.map { it.lastUpdatedEpochMs }

        assertEquals(emptyList(), shown(releasedAt - 1))
        assertEquals(listOf(releasedAt), shown(releasedAt), "it has come out and counts from then")
    }

    @Test
    fun aShowIsThereOnceWithWhatIsNewer() {
        val saved = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)), historyIsLoaded = true)
        val finished = episode("tt1", 3, at = 10, isFinished = true)
        val begun = ServiceHistory(progress = listOf(finished, episode("tt1", 5, at = 20, isFinished = false)), nextUp = saved)
        assertEquals(listOf("tt1 5"), begun.shown())
        val leftEarlier = ServiceHistory(progress = listOf(finished, episode("tt1", 2, at = 5, isFinished = false)), nextUp = saved)
        assertEquals(listOf("tt1 4"), leftEarlier.shown())
    }

    @Test
    fun bothKindsStandTogetherNewestFirst() {
        val begun = (1..15).map { episode("tt$it", 1, at = it * 2L, isFinished = false) }
        val finished = (16..30).map { episode("tt$it", 1, at = (it - 15) * 2L + 1, isFinished = true) }
        val history = ServiceHistory(
            progress = begun + finished,
            nextUp = SavedNextUp((16..30).map { next("tt$it", seed = 1, at = (it - 15) * 2L + 1) }, historyIsLoaded = true),
        )
        assertEquals((31L downTo 2L).toList(), history.continueWatching.map { it.lastUpdatedEpochMs })
        assertEquals(listOf("tt30 2", "tt15 1"), history.shown().take(2))
    }

    @Test
    fun onlyContinueWatchingNoticesAnotherSavedList() {
        val progress = listOf(episode("tt1", 3, at = 10, isFinished = true))
        val saved = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)))
        val history = ServiceHistory(progress = progress, nextUp = saved)
        val sameAgain = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)))
        assertTrue(history.hasSameContinueWatchingAs(ServiceHistory(progress = progress, nextUp = sameAgain)))

        listOf(
            SavedNextUp(),
            saved.copy(dismissedKeys = setOf("tt1")),
        ).forEach { changed ->
            val other = ServiceHistory(progress = progress, nextUp = changed)
            assertFalse(history.hasSameContinueWatchingAs(other))
            assertTrue(history.isSameAs(other), "nothing else was watched")
        }
        assertFalse(history.hasSameContinueWatchingAs(ServiceHistory(progress = progress.toList() + progress, nextUp = saved)))
    }

    @Test
    fun whilePlayingOnlyOtherTitlesEpisodesOrTheirOrderCount() {
        val finished = episode("tt1", 3, at = 10, isFinished = true)
        val playing = episode("tt2", 1, at = 30, isFinished = false)
        val other = episode("tt3", 1, at = 20, isFinished = false)
        val saved = SavedNextUp(listOf(next("tt1", seed = 3, at = 10)))
        fun history(vararg progress: WatchProgressEntry, nextUp: SavedNextUp = saved) =
            ServiceHistory(progress = progress.toList(), nextUp = nextUp)
        val before = history(playing, other, finished)

        val goneOn = history(playing.copy(lastPositionMs = 700_000L, lastUpdatedEpochMs = 40), other, finished)
        assertTrue(before.showsSameContinueWatchingAs(goneOn))
        assertFalse(before.hasSameContinueWatchingAs(goneOn), "an opening takes the new position")
        assertTrue(before.hasSameWatchedTitlesAs(goneOn))

        mapOf(
            "a title came" to history(playing, other, finished, episode("tt4", 1, at = 5, isFinished = false)),
            "a title went" to history(playing, finished),
            "another order" to history(playing, other.copy(lastUpdatedEpochMs = 50), finished),
            "another episode" to history(episode("tt2", 2, at = 40, isFinished = false), other, finished),
            "Home has saved nothing" to history(playing, other, finished, nextUp = SavedNextUp()),
            "dismissed" to history(playing, other, finished, nextUp = saved.copy(dismissedKeys = setOf("tt1"))),
        ).forEach { (what, changed) ->
            assertFalse(before.showsSameContinueWatchingAs(changed), what)
            assertTrue(before.hasSameWatchedTitlesAs(changed), what)
        }
        assertFalse(before.hasSameWatchedTitlesAs(history(playing.copy(isCompleted = true), other, finished)))
    }
}
