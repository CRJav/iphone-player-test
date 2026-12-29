package com.nuvio.app.features.servicepages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StageTitleEpisodeTest {
    private fun next(
        now: TitlePictureChange = TitlePictureChange.UNKNOWN,
        show: Boolean = true,
        episode: Boolean = false,
        failed: Boolean = false,
        loading: Boolean = false,
    ) = titlePictureChange(now, show, episode, failed, loading)

    @Test
    fun aFilmHasItsTrailerAtOnce() {
        assertEquals(TitlePictureChange.TRAILER, next(show = false, loading = true))
        assertEquals(TitlePictureChange.TRAILER, StageTitleEpisode(isShow = false).change)
    }

    @Test
    fun aShowWaitsUntilItsEpisodesAreKnown() {
        assertEquals(TitlePictureChange.UNKNOWN, next(loading = true))
        assertEquals(TitlePictureChange.TO_EPISODE, next(episode = true, loading = true))
        assertEquals(TitlePictureChange.TRAILER, next())
    }

    @Test
    fun theEpisodeAndTheTrailerNeverBothCome() {
        assertEquals(TitlePictureChange.TRAILER, next(now = TitlePictureChange.TRAILER, episode = true))
        assertEquals(TitlePictureChange.TO_EPISODE, next(now = TitlePictureChange.TO_EPISODE))
    }

    @Test
    fun aPictureThatFailsGivesWayToTheTrailerOnlyBeforeItWasShown() {
        val episode = StageTitleEpisode(isShow = true)
        episode.update(hasEpisode = true, isLoading = false)
        episode.failed()
        assertEquals(TitlePictureChange.TRAILER, episode.change)

        val shown = StageTitleEpisode(isShow = true)
        shown.update(hasEpisode = true, isLoading = false)
        shown.shown()
        shown.failed()
        assertEquals(TitlePictureChange.TO_EPISODE, shown.change)
    }

    @Test
    fun theLineLeavesOutWhatIsNotKnown() {
        assertEquals("S1 E1 · First night (48 min)", episodeLine("S1 E1", "First night", "48 min"))
        assertEquals("S1 E1 · First night", episodeLine("S1 E1", "First night", ""))
        assertEquals("First night (48 min)", episodeLine(null, "First night", "48 min"))
    }

    @Test
    fun everyServiceHasExactlyOneArrangement() {
        val withOwnFile = setOf(StreamingService.NETFLIX, StreamingService.APPLE_TV)
        StreamingService.entries.forEach { service ->
            val arrangements = listOf(service in withOwnFile, service.stageSettings != null, service.shelfSettings != null)
            assertEquals(1, arrangements.count { it }, service.title)
        }
        // Only Hulu shows the next episode, and it has no previews on its page.
        val withEpisode = StreamingService.entries
            .filter { (it.stageSettings?.title ?: it.shelfSettings?.title)?.showsNextEpisode == true }
        assertEquals(listOf(StreamingService.HULU), withEpisode)
        assertTrue(StreamingService.HULU.shelfSettings?.hasPreviews == false)
    }
}
