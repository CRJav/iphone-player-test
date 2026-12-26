package com.nuvio.app.features.livetv.sports.clips

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipRunTest {
    private fun state(opening: Boolean = false, playing: Boolean = false, ended: Boolean = false, position: Long = 0L, duration: Long = 20_000L, loading: Boolean = false) =
        ClipState(opening, playing, ended, position, duration, loading)

    @Test
    fun threeFailuresInARowEndIt() {
        val two = ClipRun(9).ended().failed().failed()
        assertEquals(3, two.index)
        assertNull(two.end)
        assertEquals(ClipEnd.NOT_PLAYING, two.failed().end)
        assertNull(two.ended().failed().failed().end)
    }

    @Test
    fun skippingAClipThatNeverPlayedDoesNotForgiveTheFailures() {
        assertEquals(ClipEnd.NOT_PLAYING, ClipRun(9).failed().failed().next(shown = false).failed().end)
        assertNull(ClipRun(9).failed().failed().next(shown = true).failed().end)
    }

    @Test
    fun theEndOfTheListIsTheEndUnlessNothingPlayed() {
        assertEquals(ClipEnd.DONE, ClipRun(1).ended().end)
        assertEquals(ClipEnd.DONE, ClipRun(2).ended().failed().end)
        assertEquals(ClipEnd.NOT_PLAYING, ClipRun(2).failed().failed().end)
        assertEquals(ClipEnd.DONE, ClipRun(0).end)
    }

    @Test
    fun backwardsLoadsAgainAndStopsAtTheFirst() {
        val second = ClipRun(3).next(shown = true)
        assertEquals(0, second.previous().index)
        assertEquals(2, second.previous().load)
        assertEquals(ClipRun(3), ClipRun(3).previous())
    }

    @Test
    fun theOldClipsEndDoesNotEndTheNewOne() {
        val old = state(ended = true, position = 20_000L)
        val watch = ClipWatch(old)
        assertEquals(ClipSignal.NONE, watch.onState(old, 250, true))
        assertEquals(ClipSignal.NONE, watch.onError())
        assertEquals(ClipSignal.NONE, watch.onState(state(opening = true, ended = true, position = 20_000L), 250, true))
        assertFalse(watch.shown)
        watch.onState(state(playing = true, position = 100L), 250, true)
        assertTrue(watch.shown)
        assertEquals(ClipSignal.ENDED, watch.onState(state(ended = true, position = 19_000L), 250, true))
    }

    @Test
    fun aClipThatDoesNotStartIsSkippedAfterTheLimit() {
        val watch = ClipWatch(null)
        repeat(47) { assertEquals(ClipSignal.NONE, watch.onState(state(opening = true), 250, true)) }
        repeat(99) { assertEquals(ClipSignal.NONE, watch.onState(state(opening = true), 250, false)) }
        assertEquals(ClipSignal.FAILED, watch.onState(state(opening = true), 250, true))
    }

    @Test
    fun aSleepingAppDoesNotUseUpTheLimit() {
        val watch = ClipWatch(null)
        assertEquals(ClipSignal.NONE, watch.onState(state(opening = true), 60_000, true))
    }

    @Test
    fun aClipPausedFromOutsideIsNotSkipped() {
        val watch = ClipWatch(null)
        watch.onState(state(playing = true, position = 10L), 250, true)
        repeat(100) { assertEquals(ClipSignal.NONE, watch.onState(state(position = 10L), 250, true)) }
        assertEquals(ClipSignal.FAILED, watch.onError())
    }

    @Test
    fun aClipThatStandsStillInTheMiddleIsSkippedAfterTheLimit() {
        val watch = ClipWatch(null)
        watch.onState(state(playing = true, position = 10L), 250, true)
        repeat(79) { assertEquals(ClipSignal.NONE, watch.onState(state(position = 10L, loading = true), 250, true)) }
        // The page is paused or not in front.
        repeat(99) { assertEquals(ClipSignal.NONE, watch.onState(state(position = 10L, loading = true), 250, false)) }
        // It goes on, so the count starts again.
        assertEquals(ClipSignal.NONE, watch.onState(state(playing = true, position = 260L), 250, true))
        repeat(79) { assertEquals(ClipSignal.NONE, watch.onState(state(position = 260L, loading = true), 250, true)) }
        assertEquals(ClipSignal.FAILED, watch.onState(state(position = 260L, loading = true), 250, true))
    }
}
